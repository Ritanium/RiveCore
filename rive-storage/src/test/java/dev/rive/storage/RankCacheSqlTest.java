package dev.rive.storage;

import dev.rive.api.RankService;
import dev.rive.common.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RankCacheSqlTest {
    @TempDir Path dir;
    private static final Map<String,Integer> WEIGHTS=Map.of("default",0,"vip",10,"elite",20,"staff",100);
    private static final Map<String,String> HUB=Map.of("server","hub");
    private final UUID id=UUID.randomUUID();
    private Database open(String server) {
        var logger=Logger.getAnonymousLogger();
        logger.setLevel(Level.OFF);
        var db=new Database(new Settings(server,"jdbc:sqlite:"+dir.resolve("ranks.db"),"","",1),logger);
        db.open().join();
        return db;
    }
    private RankService.Definition visible(RankService service) {
        return service.presentation(id,HUB).toCompletableFuture().join();
    }

    @Test void offlinePromotionsEditsAndRevocationsUseJournalBeforeMutationCompletes() throws Exception {
        try (var db=open("hub")) {
            var access=new Access(db,List.of());
            var track=new RankTrack("support",List.of("vip","elite"));
            var initial=access.seed(WEIGHTS,List.of()).join();
            try (var cache=new RankCache(db,initial,30,10000);
                 var events=LiveChanges.watchPolicy(db,cache::invalidate,cache::invalidateGraph)) {
                var service=cache.service();
                assertEquals(HUB,new Profiles(db).serverContext());
                assertThrows(UnsupportedOperationException.class,()->new Profiles(db).serverContext().clear());
                assertEquals("default",visible(service).id());
                access.move(Actor.CONSOLE,id,track,true,"add").join();
                assertTrue(service.cachedPrimary(id,HUB).isEmpty());
                assertEquals("vip",visible(service).id());
                access.move(Actor.CONSOLE,id,track,true,"promote").join();
                assertEquals("elite",visible(service).id());
                access.move(Actor.CONSOLE,id,track,false,"demote").join();
                assertEquals("vip",visible(service).id());
                assertEquals(0,cache.stats().graphLoads());
                access.edit(Actor.CONSOLE,"setprefix","vip","[Gold]").join();
                assertTrue(service.cachedPresentation(id,HUB).isEmpty());
                assertEquals("[Gold]",visible(service).prefix());
                access.edit(Actor.CONSOLE,"setsuffix","vip","!").join();
                access.edit(Actor.CONSOLE,"setcolor","vip","gold").join();
                access.edit(Actor.CONSOLE,"setweight","vip","15").join();
                access.edit(Actor.CONSOLE,"setmeta","vip","tag special").join();
                access.edit(Actor.CONSOLE,"inherit","vip","default").join();
                access.edit(Actor.CONSOLE,"rename","vip","gold").join();
                var gold=visible(service);
                assertEquals("gold",gold.id());
                assertEquals(15,gold.weight());
                assertEquals("!",gold.suffix());
                assertEquals("gold",gold.color());
                assertEquals("special",gold.metadata().get("tag"));
                assertEquals(Set.of("default"),gold.parents());
                assertEquals(access.ranks().join(),service.ranks().toCompletableFuture().join());
                assertEquals(access.primary(id,HUB).join(),service.primary(id,HUB).toCompletableFuture().join());
                var grant=access.issue(Actor.CONSOLE,id,"staff",0,Long.MAX_VALUE,"hub","private").join();
                assertEquals("staff",visible(service).id());
                access.edit(Actor.CONSOLE,"sethidden","staff","true").join();
                assertEquals(gold,visible(service));
                assertTrue(service.cachedPrimary(id,HUB).orElseThrow().hidden());
                access.revoke(Actor.CONSOLE,id,grant,"remove").join();
                assertTrue(service.cachedPrimary(id,HUB).isEmpty());
                assertEquals(gold,service.primary(id,HUB).toCompletableFuture().join());
                access.edit(Actor.CONSOLE,"create","newrank","").join();
                assertTrue(service.ranks().toCompletableFuture().join().stream().anyMatch(rank->rank.id().equals("newrank")));
                access.edit(Actor.CONSOLE,"delete","newrank","").join();
                assertFalse(service.ranks().toCompletableFuture().join().stream().anyMatch(rank->rank.id().equals("newrank")));
            }
        }
    }

    @Test void storageHitsStayOffWorkersAndRestartRecoversOfflineAccountWithoutProfile() {
        for (int run=0;run<2;run++) try (var db=open("hub")) {
            var access=new Access(db,List.of());
            var graph=access.seed(WEIGHTS,List.of()).join();
            if (run==0) access.issue(Actor.CONSOLE,id,"vip",0,Long.MAX_VALUE,"hub","test").join();
            try (var cache=new RankCache(db,graph,30,10000)) {
                var service=cache.service();
                assertTrue(new Profiles(db).find(id).join().isEmpty());
                assertTrue(service.cachedPrimary(id,HUB).isEmpty());
                assertEquals("vip",visible(service).id());
                var latch=new CountDownLatch(1);
                var started=new CountDownLatch(1);
                var worker=db.enqueue(()->{
                    started.countDown();
                    try {return latch.await(10,TimeUnit.SECONDS);}
                    catch (InterruptedException ex) {throw new CompletionException(ex);}
                });
                try {
                    assertTrue(started.await(5,TimeUnit.SECONDS));
                    for (int i=0;i<100;i++) {
                        assertTrue(service.primary(id,HUB).toCompletableFuture().isDone());
                        assertTrue(service.presentation(id,HUB).toCompletableFuture().isDone());
                        assertTrue(service.cachedPrimary(id,HUB).isPresent());
                        assertTrue(service.cachedPresentation(UUID.randomUUID(),HUB).isEmpty());
                        assertTrue(service.ranks().toCompletableFuture().isDone());
                    }
                    assertEquals(0,db.queueStats().queued());
                    assertEquals(1,cache.stats().loads());
                } catch (InterruptedException error) {throw new AssertionError(error);}
                finally {latch.countDown();}
                assertTrue(worker.join());
            }
        }
    }

    @Test void remotePollRefreshesOfflineScopesAndPermissionsStillReadAuthoritativeData() {
        try (var hub=open("hub");var game=open("game")) {
            var writer=new Access(hub,List.of());
            var guard=new Access(game,List.of());
            var graph=writer.seed(WEIGHTS,List.of()).join();
            try (var cache=new RankCache(game,graph,30,10000)) {
                var service=cache.service();
                var world=Map.of("server","hub","world","nether");
                assertEquals("default",visible(service).id());
                writer.issue(Actor.CONSOLE,id,"vip",0,Long.MAX_VALUE,"hub","remote").join();
                var first=LiveChanges.after(game,0).join();
                first.refreshPolicy(cache::invalidate,cache::invalidateGraph);
                assertTrue(service.cachedPresentation(id,HUB).isEmpty());
                assertEquals("vip",visible(service).id());
                assertEquals("default",service.cachedPrimary(id,new Profiles(game).serverContext()).orElseThrow().id());
                writer.set(Actor.CONSOLE,"user",id.toString(),"test.view",true,world,Long.MAX_VALUE).join();
                assertTrue(guard.check(id,"test.view",world).toCompletableFuture().join().allowed());
                assertFalse(guard.check(id,"test.view",HUB).toCompletableFuture().join().allowed());
                var second=LiveChanges.after(game,first.revision()).join();
                second.refreshPolicy(cache::invalidate,cache::invalidateGraph);
                assertTrue(service.cachedPrimary(id,HUB).isEmpty());
                visible(service);
                writer.set(Actor.CONSOLE,"rank","vip","test.edit",true,HUB,Long.MAX_VALUE).join();
                writer.edit(Actor.CONSOLE,"setprefix","vip","[Updated]").join();
                var third=LiveChanges.after(game,second.revision()).join();
                assertTrue(third.graph());
                third.refreshPolicy(cache::invalidate,cache::invalidateGraph);
                assertTrue(service.cachedPrimary(id,HUB).isEmpty());
                assertEquals("[Updated]",visible(service).prefix());
                assertTrue(guard.check(id,"test.edit",HUB).toCompletableFuture().join().allowed());
                writer.set(Actor.CONSOLE,"user",id.toString(),"test.edit",false,HUB,Long.MAX_VALUE).join();
                assertFalse(guard.check(id,"test.edit",HUB).toCompletableFuture().join().allowed());
                assertEquals(1,cache.stats().graphLoads());
                for (String action:List.of("permission.panel","permission.import","rank.setmeta","permission.rank"))
                    assertTrue(LiveChanges.graphAction(action));
            }
        }
    }

    @Test void sqlFailureDropsFlightAndRecoveryReadsRealAccount() {
        try (var db=open("hub")) {
            var access=new Access(db,List.of());
            var graph=access.seed(WEIGHTS,List.of()).join();
            access.issue(Actor.CONSOLE,id,"vip",0,Long.MAX_VALUE,"hub","fixture").join();
            try (var cache=new RankCache(db,graph,30,10000)) {
                db.write(tx->tx.update("ALTER TABLE rank_grants RENAME TO unavailable_grants")).join();
                assertThrows(CompletionException.class,()->visible(cache.service()));
                assertTrue(cache.service().cachedPrimary(id,HUB).isEmpty());
                assertEquals(0,cache.stats().loading());
                db.write(tx->tx.update("ALTER TABLE unavailable_grants RENAME TO rank_grants")).join();
                assertEquals("vip",visible(cache.service()).id());
                assertEquals(2,cache.stats().loads());
            }
        }
    }
}
