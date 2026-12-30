package dev.rive.paper;

import dev.rive.common.Policy.*;
import dev.rive.storage.Access;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PermissionRefreshesTest {
    private record Session(UUID id) {}
    private final Deque<Runnable> main=new ArrayDeque<>();
    private final PermissionRefreshes requests=new PermissionRefreshes(main::add);
    private final Graph graph=new Graph(Map.of("default",new Rank("default",0,"","","white")),Map.of(),List.of());
    private Account account(UUID id,boolean allow) {
        return new Account(id,graph,List.of(new Rule(id.toString(),"example.use",allow,Map.of(),Long.MAX_VALUE)),List.of());
    }
    private void drain() {while (!main.isEmpty()) main.removeFirst().run();}

    @Test void delayedGrantCannotReplaceANewerDenialOrDropAnUnrelatedResult() {
        var first=UUID.randomUUID();
        var second=UUID.randomUUID();
        var delayed=new CompletableFuture<Map<UUID,Account>>();
        var applied=new HashMap<UUID,Account>();
        requests.load(List.of(first,second),id->id,ids->delayed,applied::put);
        var denial=account(first,false);
        requests.load(List.of(first),id->id,ids->CompletableFuture.completedFuture(Map.of(first,denial)),applied::put);
        assertTrue(applied.isEmpty());
        drain();
        assertSame(denial,applied.get(first));
        var other=account(second,true);
        delayed.complete(Map.of(first,account(first,true),second,other));
        drain();
        assertEquals(Map.of(first,denial,second,other),applied);
        assertEquals(new PermissionRefreshes.RefreshStats(2,3,0,1),requests.stats());
    }

    @Test void queuedFailureCannotDisconnectAReplacementSession() {
        var previous=new Session(UUID.randomUUID());
        var replacement=new Session(previous.id());
        var current=account(previous.id(),true);
        var applied=new ArrayList<Session>();
        requests.load(List.of(previous),Session::id,ids->CompletableFuture.failedFuture(new IllegalStateException()),
                (p,value)->fail("Old connection received a failure"));
        requests.cancel(previous.id());
        requests.load(List.of(replacement),Session::id,ids->CompletableFuture.completedFuture(Map.of(previous.id(),current)),
                (p,value)->{assertSame(current,value);applied.add(p);});
        drain();
        assertEquals(1,applied.size());
        assertSame(replacement,applied.getFirst());
        assertEquals(1,requests.stats().discarded());
    }

    @Test void batchesAreBoundedAndOnlyCurrentRequestsReceiveFailures() {
        var ids=Stream.generate(UUID::randomUUID).limit(2L*Access.ACCOUNT_BATCH_SIZE+1).toList();
        var sizes=new ArrayList<Integer>();
        var failed=new HashSet<UUID>();
        requests.load(ids,id->id,batch->{
            sizes.add(batch.size());
            return CompletableFuture.failedFuture(new IllegalStateException());
        },(id,value)->{assertNull(value);assertTrue(failed.add(id));});
        requests.cancel(ids.getFirst());
        drain();
        assertEquals(List.of(Access.ACCOUNT_BATCH_SIZE,Access.ACCOUNT_BATCH_SIZE,1),sizes);
        assertEquals(new HashSet<>(ids.subList(1,ids.size())),failed);
        requests.load(ids,id->id,batch->CompletableFuture.completedFuture(Map.of()),(id,value)->fail("closed"));
        requests.clear();
        drain();
        assertEquals(0,requests.stats().pending());
    }
}
