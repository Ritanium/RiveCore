package dev.rive.storage;

import dev.rive.api.RankService.Definition;
import dev.rive.common.Policy.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RankCacheTest {
    private static final Map<String,String> HUB=Map.of("server","hub","world","world");
    private static Graph graph(String prefix) {
        var base=new Rank("default",0,"","","white");
        var staff=new Rank("staff",100,"private","","red",Map.of("hidden","true","staff","true"));
        var vip=new Rank("vip",20,prefix,"!","gold",Map.of("donor","true","display_name","VIP"));
        return new Graph(Map.of("default",base,"staff",staff,"vip",vip),
                Map.of("vip",Set.of("default","staff")),List.of());
    }
    private static Grant grant(UUID id,String rank,long start,long end,String scope) {
        return new Grant(UUID.randomUUID(),id,rank,"console","test",0,start,end,scope,"",0);
    }
    private static Account vip(UUID id,Graph graph) {
        return new Account(id,graph,List.of(),List.of(grant(id,"vip",0,Long.MAX_VALUE,"*")));
    }
    private static final class Reads implements RankCache.Source {
        final Graph initial=RankCacheTest.graph("");
        final AtomicLong nanos=new AtomicLong(),now=new AtomicLong(1);
        final AtomicInteger queries=new AtomicInteger(),graphs=new AtomicInteger();
        Supplier<CompletableFuture<Graph>> loadGraph=()->CompletableFuture.completedFuture(initial);
        BiFunction<List<UUID>,Graph,CompletableFuture<Map<UUID,Account>>> read=(ids,g)->{
            var rows=new HashMap<UUID,Account>();
            ids.forEach(id->rows.put(id,vip(id,g)));
            return CompletableFuture.completedFuture(rows);
        };
        @Override public CompletableFuture<Graph> graph() {
            graphs.incrementAndGet();
            return loadGraph.get();
        }
        @Override public CompletableFuture<Map<UUID,Account>> accounts(List<UUID> ids,Graph graph) {
            queries.incrementAndGet();
            assertTrue(ids.size()<=Access.ACCOUNT_BATCH_SIZE);
            assertEquals(ids.size(),Set.copyOf(ids).size());
            return read.apply(ids,graph);
        }
        RankCache cache(int capacity) {return new RankCache(this,initial,1,capacity,nanos::get,now::get);}
    }

    @Test void exactActivationAndExpiryWithoutEventsRespectContextAndVisibility() {
        var reads=new Reads();
        var id=UUID.randomUUID();
        reads.read=(ids,g)->CompletableFuture.completedFuture(Map.of(id,new Account(id,g,List.of(),List.of(
                grant(id,"vip",10,30,"*"),grant(id,"staff",20,40,"hub")))));
        try (var cache=reads.cache(5)) {
            var service=cache.service();
            assertTrue(service.cachedPresentation(id,HUB).isEmpty());
            assertTrue(service.cachedPrimary(id,HUB).isEmpty());
            assertEquals(0,reads.queries.get());
            assertEquals("default",service.primary(id,HUB).toCompletableFuture().join().id());
            reads.now.set(10);
            var vip=service.cachedPresentation(id,HUB).orElseThrow();
            assertEquals("vip",vip.id());
            assertTrue(vip.prefix().isEmpty());
            assertEquals("!",vip.suffix());
            assertEquals("gold",vip.color());
            assertTrue(vip.donor());
            assertEquals(Set.of("default"),vip.parents());
            assertThrows(UnsupportedOperationException.class,()->vip.parents().clear());
            assertThrows(UnsupportedOperationException.class,()->vip.metadata().clear());
            reads.now.set(20);
            assertTrue(service.cachedPrimary(id,HUB).orElseThrow().hidden());
            assertEquals("vip",service.cachedPrimary(id,Map.of("server","game")).orElseThrow().id());
            assertEquals(vip,service.presentation(id,HUB).toCompletableFuture().join());
            reads.now.set(30);
            assertEquals("default",service.cachedPresentation(id,HUB).orElseThrow().id());
            assertEquals("staff",service.primary(id,HUB).toCompletableFuture().join().id());
            reads.now.set(40);
            assertEquals("default",service.cachedPrimary(id,HUB).orElseThrow().id());
            assertEquals(1,reads.queries.get());
            assertEquals(0,reads.graphs.get());
        }
    }

    @Test void concurrentConsumersAndOverlappingBatchesShareOneReadAndCopyContext() throws Exception {
        var reads=new Reads();
        var id=UUID.randomUUID();
        var gate=new CompletableFuture<Map<UUID,Account>>();
        reads.read=(ids,g)->gate;
        try (var cache=reads.cache(10);var pool=Executors.newFixedThreadPool(8)) {
            var service=cache.service();
            var context=new HashMap<>(HUB);
            var requests=new ArrayList<CompletableFuture<Definition>>();
            var submissions=IntStream.range(0,128).mapToObj(i->pool.submit(()->
                    (i%2==0?service.primary(id,context):service.presentation(id,context)).toCompletableFuture())).toList();
            for (var submission:submissions) requests.add(submission.get(5,TimeUnit.SECONDS));
            var batch=service.presentations(List.of(id,id),context).toCompletableFuture();
            requests.removeFirst().cancel(false);
            context.clear();
            assertTrue(service.cachedPrimary(id,HUB).isEmpty());
            assertEquals(1,reads.queries.get());
            assertEquals(1,cache.stats().loading());
            gate.complete(Map.of(id,new Account(id,reads.initial,List.of(),List.of(grant(id,"vip",0,100,"hub")))));
            for (var request:requests) assertEquals("vip",request.join().id());
            assertEquals(Map.of(id,service.cachedPresentation(id,HUB).orElseThrow()),batch.join());
            assertEquals(0,cache.stats().loading());
        }
    }

    @Test void coldBatchChunksOnlyMissesAndNeverReturnsMutableData() {
        var reads=new Reads();
        try (var cache=reads.cache(1000)) {
            var service=cache.service();
            var ids=IntStream.range(0,260).mapToObj(i->UUID.randomUUID()).toList();
            service.presentations(ids.subList(0,4),HUB).toCompletableFuture().join();
            var results=service.presentations(ids,HUB).toCompletableFuture().join();
            assertEquals(260,results.size());
            assertThrows(UnsupportedOperationException.class,results::clear);
            assertEquals(3,reads.queries.get());
            assertEquals(260,cache.stats().loads());
            assertEquals(4,cache.stats().hits());
            assertEquals(results,service.presentations(ids,HUB).toCompletableFuture().join());
            assertEquals(3,reads.queries.get());
            assertTrue(service.presentations(List.of(),HUB).toCompletableFuture().join().isEmpty());
            assertThrows(CompletionException.class,()->service.presentations(Collections.nCopies(10001,ids.getFirst()),HUB)
                    .toCompletableFuture().join());
        }
    }

    @Test void pinsSurviveEvictionAndQuitRestartsIdleTimeRejoinRequiresFreshRead() {
        var reads=new Reads();
        var a=UUID.randomUUID();
        var b=UUID.randomUUID();
        var c=UUID.randomUUID();
        var player=UUID.randomUUID();
        try (var cache=reads.cache(2)) {
            var service=cache.service();
            cache.pin(player);
            var first=cache.onlineAccounts(List.of(player)).join().get(player);
            assertTrue(cache.current(first));
            for (var id:List.of(a,b,a,c)) service.presentation(id,HUB).toCompletableFuture().join();
            assertEquals(2,cache.stats().offline());
            assertEquals(1,cache.stats().evictions());
            assertTrue(service.cachedPrimary(b,HUB).isEmpty());
            assertTrue(service.cachedPrimary(a,HUB).isPresent());
            reads.nanos.set(TimeUnit.MINUTES.toNanos(1));
            assertTrue(service.cachedPresentation(c,HUB).isEmpty());
            cache.cleanUp();
            assertEquals(0,cache.stats().offline());
            assertTrue(service.cachedPrimary(player,HUB).isPresent());
            cache.unpin(player);
            assertFalse(cache.current(first));
            reads.nanos.addAndGet(TimeUnit.SECONDS.toNanos(50));
            assertTrue(service.cachedPresentation(player,HUB).isPresent());
            reads.nanos.addAndGet(TimeUnit.SECONDS.toNanos(50));
            assertTrue(service.cachedPrimary(player,HUB).isPresent());
            assertEquals(4,reads.queries.get());
            cache.pin(player);
            assertTrue(service.cachedPresentation(player,HUB).isEmpty());
            assertNotSame(first,cache.onlineAccounts(List.of(player)).join().get(player));
            assertEquals(5,reads.queries.get());
        }
    }

    @Test void supersededAccountCannotOverwriteNewerLoadOrCompleteAStaleBatch() {
        var reads=new Reads();
        var id=UUID.randomUUID();
        var gate=new CompletableFuture<Map<UUID,Account>>();
        reads.read=(ids,g)->gate;
        try (var cache=reads.cache(5)) {
            var service=cache.service();
            var old=service.primary(id,HUB).toCompletableFuture();
            cache.invalidate(Set.of(id));
            reads.read=(ids,g)->CompletableFuture.completedFuture(Map.of(id,new Account(id,g,List.of(),List.of())));
            assertEquals("default",service.presentation(id,HUB).toCompletableFuture().join().id());
            gate.complete(Map.of(id,vip(id,reads.initial)));
            assertThrows(CompletionException.class,old::join);
            assertEquals("default",service.cachedPrimary(id,HUB).orElseThrow().id());
            var pending=new CompletableFuture<Map<UUID,Account>>();
            reads.read=(ids,g)->pending;
            var other=UUID.randomUUID();
            var batch=service.presentations(List.of(id,other),HUB).toCompletableFuture();
            cache.invalidate(Set.of(id));
            pending.complete(Map.of(other,vip(other,reads.initial)));
            assertThrows(CompletionException.class,batch::join);
            assertTrue(service.cachedPresentation(id,HUB).isEmpty());
        }
    }

    @Test void graphSingleFlightAndLateResponseAfterInvalidation() {
        var reads=new Reads();
        var id=UUID.randomUUID();
        var gate=new CompletableFuture<Graph>();
        reads.loadGraph=()->gate;
        try (var cache=reads.cache(2)) {
            var service=cache.service();
            cache.invalidateGraph();
            assertTrue(service.presentations(List.of(),HUB).toCompletableFuture().isDone());
            assertEquals(0,reads.graphs.get());
            var old=service.presentation(id,HUB).toCompletableFuture();
            var list=service.ranks().toCompletableFuture();
            assertEquals(1,reads.graphs.get());
            cache.invalidateGraph();
            reads.loadGraph=()->CompletableFuture.completedFuture(graph("new"));
            assertEquals("new",service.presentation(id,HUB).toCompletableFuture().join().prefix());
            gate.complete(reads.initial);
            assertThrows(CompletionException.class,old::join);
            assertThrows(CompletionException.class,list::join);
            assertEquals("new",service.cachedPresentation(id,HUB).orElseThrow().prefix());
            assertEquals(2,reads.graphs.get());
            assertEquals(1,reads.queries.get());
        }
    }

    @Test void invalidatedSessionReadCannotReplaceAReconnectedPlayer() {
        var reads=new Reads();
        var id=UUID.randomUUID();
        var first=new CompletableFuture<Map<UUID,Account>>();
        var fresh=new CompletableFuture<Map<UUID,Account>>();
        reads.read=(ids,graph)->first;
        try (var cache=reads.cache(5)) {
            cache.pin(id);
            var previous=cache.onlineAccounts(List.of(id));
            var consumer=cache.service().primary(id,HUB).toCompletableFuture();
            assertEquals(1,reads.queries.get());
            cache.unpin(id);
            cache.pin(id);
            reads.read=(ids,graph)->fresh;
            var current=cache.onlineAccounts(List.of(id));
            first.complete(Map.of(id,vip(id,reads.initial)));
            assertFalse(cache.current(previous.join().get(id)));
            assertThrows(CompletionException.class,consumer::join);
            assertTrue(cache.service().cachedPresentation(id,HUB).isEmpty());
            assertEquals(1,cache.stats().loading());
            fresh.complete(Map.of(id,new Account(id,reads.initial,List.of(),List.of())));
            assertTrue(cache.current(current.join().get(id)));
            assertEquals("default",cache.service().cachedPrimary(id,HUB).orElseThrow().id());
        }
    }

    @Test void inconsistentOrIncompleteBatchesRemainMisses() {
        var reads=new Reads();
        var id=UUID.randomUUID();
        reads.read=(ids,graph)->CompletableFuture.completedFuture(Map.of());
        try (var cache=reads.cache(1)) {
            var service=cache.service();
            assertThrows(CompletionException.class,()->service.presentation(id,HUB).toCompletableFuture().join());
            reads.read=(ids,graph)->CompletableFuture.completedFuture(Map.of(id,new Account(id,graph,List.of(),
                    List.of(grant(id,"unknown",0,100,"*")))));
            assertThrows(CompletionException.class,()->service.primary(id,HUB).toCompletableFuture().join());
            assertTrue(service.cachedPrimary(id,HUB).isEmpty());
            assertEquals(0,cache.stats().loading());
        }
    }

    @Test void failuresNeverFabricateADefaultAndSubsequentRequestsRetry() {
        var reads=new Reads();
        var id=UUID.randomUUID();
        var normal=reads.read;
        try (var cache=reads.cache(2)) {
            var service=cache.service();
            reads.read=(ids,g)->CompletableFuture.failedFuture(new RejectedExecutionException());
            assertThrows(CompletionException.class,()->service.primary(id,HUB).toCompletableFuture().join());
            assertTrue(service.cachedPrimary(id,HUB).isEmpty());
            assertEquals(0,cache.stats().loading());
            reads.read=normal;
            cache.invalidateGraph();
            reads.loadGraph=()->CompletableFuture.failedFuture(new IllegalStateException());
            assertThrows(CompletionException.class,()->service.presentation(id,HUB).toCompletableFuture().join());
            reads.loadGraph=()->CompletableFuture.completedFuture(reads.initial);
            assertEquals("vip",service.presentation(id,HUB).toCompletableFuture().join().id());
            assertEquals(2,cache.stats().failures());
            cache.suspend();
            assertTrue(service.cachedPresentation(id,HUB).isEmpty());
            assertThrows(CompletionException.class,()->service.primary(id,HUB).toCompletableFuture().join());
            cache.resume();
            assertEquals("vip",service.primary(id,HUB).toCompletableFuture().join().id());
        }
    }

    @Test void closeResolvesBothPinnedAndPublicReadsAndDiscardsLateCompletion() {
        var reads=new Reads();
        var gate=new CompletableFuture<Map<UUID,Account>>();
        reads.read=(ids,g)->gate;
        var id=UUID.randomUUID();
        var cache=reads.cache(1);
        cache.pin(id);
        var online=cache.onlineAccounts(List.of(id));
        var publicView=cache.service().presentation(id,HUB).toCompletableFuture();
        cache.close();
        assertTrue(online.isCompletedExceptionally());
        assertTrue(publicView.isCompletedExceptionally());
        gate.complete(Map.of(id,vip(id,reads.initial)));
        assertTrue(cache.service().cachedPresentation(id,HUB).isEmpty());
        assertEquals(0,cache.stats().online());
        assertEquals(0,cache.stats().offline());
    }

    @Test void shutdownAndBackpressureBoundOutstandingWaitersEvenWhenCancelled() {
        var reads=new Reads();
        var gate=new CompletableFuture<Graph>();
        reads.loadGraph=()->gate;
        var cache=reads.cache(1);
        cache.invalidateGraph();
        var service=cache.service();
        var ids=IntStream.range(0,10000).mapToObj(i->UUID.randomUUID()).toList();
        var first=service.presentations(ids,HUB).toCompletableFuture();
        service.presentations(ids,HUB).toCompletableFuture().cancel(false);
        service.presentations(ids,HUB);
        assertThrows(CompletionException.class,()->service.presentations(ids,HUB).toCompletableFuture().join());
        assertEquals(1,cache.stats().rejected());
        cache.close();
        assertTrue(first.isCompletedExceptionally());
        gate.complete(reads.initial);
        assertEquals(0,reads.queries.get());
        assertTrue(service.ranks().toCompletableFuture().isCompletedExceptionally());
    }
}
