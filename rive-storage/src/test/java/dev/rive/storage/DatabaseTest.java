package dev.rive.storage;

import dev.rive.common.*;
import dev.rive.api.AuditService.*;
import java.util.*;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DatabaseTest {
    @TempDir Path dir;
    Database db;
    @BeforeEach void setup() {
        db = new Database(new Settings("test","jdbc:sqlite:" + dir.resolve("test.db"),"","",2),Logger.getAnonymousLogger());
        db.open().join();
    }
    @AfterEach void close() { db.close(); }
    @Test void permissionBatchIsBoundedAndPreservesIndividualRulesAndGrants() {
        var access=new Access(db,List.of());
        var graph=access.seed(Map.of("default",0,"mod",100),List.of()).join();
        var ids=java.util.stream.Stream.generate(UUID::randomUUID).limit(Access.ACCOUNT_BATCH_SIZE).toList();
        var first=ids.getFirst();
        var last=ids.getLast();
        var outside=UUID.randomUUID();
        long now=System.currentTimeMillis();
        access.set(Actor.CONSOLE,"user",first.toString(),"feature.*",true,Map.of(),Long.MAX_VALUE).join();
        access.set(Actor.CONSOLE,"user",last.toString(),"feature.test",false,Map.of("world","spawn"),Long.MAX_VALUE).join();
        access.set(Actor.CONSOLE,"user",outside.toString(),"feature.test",true,Map.of(),Long.MAX_VALUE).join();
        access.issue(Actor.CONSOLE,first,"mod",0,Long.MAX_VALUE,"test","active").join();
        access.issue(Actor.CONSOLE,last,"mod",now+60000,Long.MAX_VALUE,"test","later").join();
        access.issue(Actor.CONSOLE,last,"mod",0,now-10000,"*","expired").join();
        var revoked=access.issue(Actor.CONSOLE,last,"mod",0,Long.MAX_VALUE,"*","old").join();
        access.revoke(Actor.CONSOLE,last,revoked,"expired role").join();
        access.issue(Actor.CONSOLE,outside,"mod",0,Long.MAX_VALUE,"test","unrelated").join();
        db.read(tx->{
            assertTrue(Access.loadBatch(tx,List.of(),graph).isEmpty());
            assertEquals(Access.load(tx,first,graph),Access.loadBatch(tx,List.of(first),graph).get(first));
            var values=Access.loadBatch(tx,ids,graph);
            assertEquals(new HashSet<>(ids),values.keySet());
            for (var id:ids) assertEquals(Access.load(tx,id,graph),values.get(id));
            assertEquals("later",values.get(last).grants().getFirst().reason());
            assertEquals(1,values.get(last).grants().size());
            assertThrows(IllegalArgumentException.class,()->Access.loadBatch(tx,
                    Collections.nCopies(Access.ACCOUNT_BATCH_SIZE+1,first),graph));
            return true;
        }).join();
    }
    @Test void sessionsAreIdempotentAndSurviveRestart() {
        var p = new Profiles(db);
        var id = UUID.randomUUID();
        var session = UUID.randomUUID();
        p.join(id,"Ada",session,20).join();
        p.leave(id,session,30).join();
        assertEquals(0,p.leave(id,session,40).join());
        p.join(id,"NewAda",UUID.randomUUID(),50).join();
        close();
        setup();
        var after = new Profiles(db).lookup("newADA").join().orElseThrow();
        assertEquals(20,after.firstJoin());
        assertEquals(10,after.playedMillis());
        assertEquals(2,db.read(tx -> tx.first("SELECT COUNT(*) FROM username_history",r -> r.getInt(1))).join().orElseThrow());
    }
    @Test void profileHistoryOnlyContainsTheRequestedAccountAndCompletedLogins() {
        var profiles=new Profiles(db);
        var id=UUID.randomUUID();
        var first=UUID.randomUUID();
        var repeat=UUID.randomUUID();
        profiles.join(id,"Ada",first,100).join();
        profiles.leave(id,first,150).join();
        profiles.join(id,"Ada",repeat,200).join();
        profiles.leave(id,repeat,280).join();
        profiles.join(id,"NewAda",UUID.randomUUID(),300).join();
        var other=UUID.randomUUID();
        var foreign=UUID.randomUUID();
        profiles.join(other,"Private",foreign,400).join();
        profiles.leave(other,foreign,450).join();
        assertEquals(List.of(new Profiles.NameChange("NewAda",300),new Profiles.NameChange("Ada",100)),
                profiles.names(id).join());
        assertEquals(List.of(new Profiles.CompletedSession("test",200,280),new Profiles.CompletedSession("test",100,150)),
                profiles.completedSessions(id).join());
        assertTrue(profiles.names(UUID.randomUUID()).join().isEmpty());
        assertTrue(profiles.completedSessions(UUID.randomUUID()).join().isEmpty());
    }
    @Test void profileHistoryBoundsBothQueriesBeforeRendering() {
        var profiles=new Profiles(db);
        var id=UUID.randomUUID();
        profiles.join(id,"First",UUID.randomUUID(),1).join();
        db.write(tx->{
            for (int n=2;n<=103;n++) {
                tx.update("INSERT INTO username_history VALUES (?,?,?)",id,"Player"+n,n);
                tx.update("INSERT INTO player_sessions VALUES (?,?,?,?,?)",UUID.randomUUID(),id,"local",n,n+1);
            }
            return true;
        }).join();
        var names=profiles.names(id).join();
        var sessions=profiles.completedSessions(id).join();
        assertEquals(100,names.size());
        assertEquals(100,sessions.size());
        assertEquals(103,names.getFirst().recorded());
        assertEquals(4,names.getLast().recorded());
        assertEquals(103,sessions.getFirst().started());
        assertEquals(4,sessions.getLast().started());
    }
    @Test void directRulesAreScopedSortedAndIncludeExpiredValues() {
        var access=new Access(db,Set.of());
        access.seed(Map.of("default",0),List.of("group.test")).join();
        String user=UUID.randomUUID().toString();
        access.set(Actor.CONSOLE,"user",user,"example.z",false,Map.of(),Long.MAX_VALUE).join();
        access.set(Actor.CONSOLE,"user",user,"example.a",true,Map.of("world","hub"),123L).join();
        access.set(Actor.CONSOLE,"user",user,"example.a",false,Map.of(),Long.MAX_VALUE).join();
        var rows=access.directRules("user",user).join();
        assertEquals(List.of("example.a","example.a","example.z"),rows.stream().map(Policy.Rule::pattern).toList());
        assertFalse(rows.getFirst().allow());
        assertEquals(new Policy.Rule(user,"example.a",true,Map.of("world","hub"),123L),rows.get(1));
        assertTrue(access.directRules("user",UUID.randomUUID().toString()).join().isEmpty());
        assertEquals("group.test",access.directRules("rank","DEFAULT").join().getFirst().pattern());
        assertThrows(CompletionException.class,()->access.directRules("rank","missing").join());
        assertThrows(IllegalArgumentException.class,()->access.directRules("other",user));
    }

    @Test void previewRollsBackDataAndWriteGuardOnSuccessAndFailure() {
        String insert = "INSERT INTO imports VALUES (?, ?, ?)";
        var count = (Database.Work<Integer>) tx ->
                tx.first("SELECT COUNT(*) FROM imports", r -> r.getInt(1)).orElseThrow();
        int staged = db.preview(tx -> {
            tx.update(insert, "batch", 1L, "console");
            return count.run(tx);
        }).join();
        assertEquals(1, staged);
        assertEquals(0, db.read(count).join());
        assertThrows(CompletionException.class, () -> db.preview(tx -> {
            tx.update(insert, "batch", 1L, "console");
            throw new IllegalArgumentException("invalid");
        }).join());
        assertEquals(0, db.read(count).join());
        assertEquals(0L, db.read(tx -> tx.first("SELECT revision FROM rive_lock WHERE id=1",
                r -> r.getLong(1)).orElseThrow()).join());
        assertEquals(1, db.write(tx -> tx.update(insert, "batch", 1L, "console")).join());
        assertEquals(1, db.read(count).join());
    }
    @Test void rollbackDoesNotEmitEvent() {
        var events = new ArrayList<Object>();
        db.subscribe(events::add);
        assertThrows(CompletionException.class, () -> db.change(Actor.CONSOLE,"test","change","",tx -> {
            tx.update("UPDATE rive_lock SET revision=5");
            throw new IllegalArgumentException("bad");
        }).join());
        assertEquals(0,db.read(tx -> tx.first("SELECT revision FROM rive_lock",r -> r.getInt(1))).join().orElseThrow());
        assertTrue(events.isEmpty());
    }
    @Test void rankAndGrantReadModelsAreScopedAndImmutable() {
        var access=new Access(db,List.of());
        var id=UUID.randomUUID();
        access.seed(Map.of("default",0,"vip",5),List.of()).join();
        access.edit(Actor.CONSOLE,"inherit","vip","default").join();
        var vip=access.ranks().join().getFirst();
        assertEquals(Set.of("default"),vip.parents());
        assertThrows(UnsupportedOperationException.class,()->vip.parents().clear());
        assertTrue(access.grant(UUID.randomUUID()).join().isEmpty());
        var grant=access.issue(Actor.CONSOLE,id,"vip",1,Long.MAX_VALUE,"test","membership").join();
        var assignment=access.grant(grant).join().orElseThrow();
        assertTrue(assignment.active(1,"test"));
        assertFalse(assignment.active(1,"elsewhere"));
        assertEquals(vip,access.primary(id,Map.of("server","test")).join());
        assertEquals("default",access.primary(id,Map.of("server","elsewhere")).join().id());
        access.revoke(Actor.CONSOLE,id,grant,"done").join();
        assertFalse(access.historyOfGrants(id).join().getFirst().active(2,"test"));
    }
    @Test void auditBoundsAndWorkerNotifications() throws Exception {
        var reader=new AuditTrail(db);
        var ids=new ArrayList<UUID>();
        var threads=new ArrayList<String>();
        try (var listen=db.subscribe(change->{
            ids.add(change.correlation());
            threads.add(Thread.currentThread().getName());
        })) {
            db.change(Actor.CONSOLE,"alpha","save","reason",tx->new Database.Delta<>(1,"old","new")).join();
            assertThrows(CompletionException.class,()->db.change(Actor.CONSOLE,"beta","reject","reason",tx->{
                throw new IllegalArgumentException("invalid");
            }).join());
        }
        db.change(Actor.CONSOLE,"beta","later","reason",tx->new Database.Delta<>(2,"","")).join();
        assertEquals(1,ids.size());
        assertTrue(threads.getFirst().startsWith("rive-sql-"));
        var all=reader.search(new Query(Field.ALL,"",0,Long.MAX_VALUE,100)).join();
        assertEquals(2,all.size());
        var entry=reader.search(new Query(Field.SUBJECT,"alpha",0,Long.MAX_VALUE,10)).join().getFirst();
        assertEquals(ids.getFirst(),entry.correlation());
        long time=entry.timestamp();
        assertEquals(List.of(entry),reader.search(new Query(Field.ACTION,"save",time,time+1,10)).join());
        assertTrue(reader.search(new Query(Field.ACTION,"save",0,time,10)).join().isEmpty());
        assertEquals(1,reader.search(new Query(Field.ACTOR,"console",0,Long.MAX_VALUE,1)).join().size());
        assertEquals(all,reader.search(new Query(Field.SERVER,"test",0,Long.MAX_VALUE,10)).join());
        assertThrows(IllegalArgumentException.class,()->new Query(Field.ALL,"",0,1,101));
    }
    @Test void placeholderBatchesUseOnlyRequestedProfilesAndHandleMissingBalances() {
        var ids=new ArrayList<UUID>();
        for (int i=0;i<130;i++) ids.add(UUID.randomUUID());
        db.write(tx->{
            for (UUID id:ids) tx.update("INSERT INTO players VALUES (?,?,?,?,?,?)",id,"Test","test",10,20,30);
            tx.update("INSERT INTO balances VALUES (?,?,?)",ids.getLast(),"coins",42);
            return ids.size();
        }).join();
        var actor=new Actor(ids.getFirst().toString(),"Test");
        new Tickets(db,0).submit(actor,"","help","message",0,"").join();
        new Moderation(db,new Access(db,List.of())).issue(Actor.CONSOLE,ids.getFirst(),"warn",0,"*",false,"warning").join();
        var metrics=new PlaceholderMetrics(db);
        var snapshot=metrics.read(ids,"coins",150,true,true).join();
        assertEquals(130,snapshot.players().size());
        assertEquals(1,snapshot.openReports());
        assertEquals(new PlaceholderMetrics.Stats(10,20,30,150,1),snapshot.players().get(ids.getFirst()));
        assertEquals(new PlaceholderMetrics.Stats(10,20,30,42,0),snapshot.players().get(ids.getLast()));
        var restricted=metrics.read(List.of(ids.getFirst(),UUID.randomUUID()),"",0,false,false).join();
        assertEquals(Map.of(ids.getFirst(),new PlaceholderMetrics.Stats(10,20,30,0,0)),restricted.players());
        assertEquals(0,restricted.openReports());
    }
    @Test void privateReadsRecordOnlyMetadataAndRefuseResultsWhenAuditCannotCommit() {
        var audit=new AuditTrail(db);
        var id=UUID.randomUUID();
        var value=java.util.concurrent.CompletableFuture.completedFuture("private evidence URL");
        var reading=audit.read(Actor.CONSOLE,id,"evidence",value).toCompletableFuture();
        assertEquals(value.join(),reading.join());
        assertEquals("ok",audit.search(new Query(Field.SUBJECT,id.toString(),0,Long.MAX_VALUE,10))
                .join().getFirst().outcome());
        assertEquals(List.of(""),db.read(tx->tx.rows("SELECT old_value||new_value||reason FROM audit_logs",r->r.getString(1))).join());
        assertThrows(CompletionException.class,()->audit.read(Actor.CONSOLE,id,"history",
                java.util.concurrent.CompletableFuture.failedFuture(new IllegalArgumentException("denied"))).toCompletableFuture().join());
        assertEquals(1,audit.denied(Actor.CONSOLE,id,"history").join());
        db.change(Actor.CONSOLE,id.toString(),"command.inspect","",tx->Database.Delta.request()).join();
        assertEquals(Set.of("ok","requested","denied"),new HashSet<>(audit.search(
                new Query(Field.ALL,"",0,Long.MAX_VALUE,10)).join().stream().map(Entry::outcome).toList()));
        db.write(tx->tx.update("CREATE TRIGGER refuse_audit BEFORE INSERT ON audit_logs BEGIN SELECT RAISE(IGNORE); END")).join();
        assertThrows(CompletionException.class,()->audit.read(Actor.CONSOLE,id,"history",value).toCompletableFuture().join());
        assertThrows(CompletionException.class,()->db.change(Actor.CONSOLE,"test","change","",tx->{
            tx.update("INSERT INTO imports VALUES ('test',0,'console')");
            return new Database.Delta<>(true,"","changed");
        }).join());
        assertEquals(0,db.read(tx->tx.first("SELECT COUNT(*) FROM imports",r->r.getInt(1)).orElseThrow()).join());
        assertEquals(3,audit.search(new Query(Field.ALL,"",0,Long.MAX_VALUE,10)).join().size());
    }
    @Test void permissionsAndGrants() {
        var a = new Access(db,List.of());
        var id = UUID.randomUUID();
        var actor = new Actor(id.toString(),"Sam");
        a.seed(Map.of("default",0,"mod",5,"owner",10),List.of()).join();
        a.edit(Actor.CONSOLE,"inherit","mod","default").join();
        assertThrows(CompletionException.class, () -> a.edit(Actor.CONSOLE,"inherit","default","mod").join());
        a.set(Actor.CONSOLE,"rank","mod","test.*",true,Map.of(),Long.MAX_VALUE).join();
        var grant = a.issue(Actor.CONSOLE,id,"mod",1,Long.MAX_VALUE,"*","test").join();
        assertTrue(a.check(id,"test.node",Map.of()).toCompletableFuture().join().allowed());
        assertThrows(CompletionException.class,() -> a.issue(actor,UUID.randomUUID(),"owner",1,Long.MAX_VALUE,"*","test").join());
        assertThrows(CompletionException.class,() -> a.set(actor,"user",id.toString(),"*",true,Map.of(),Long.MAX_VALUE).join());
        a.revoke(Actor.CONSOLE,id,grant,"test").join();
        assertFalse(a.check(id,"test.node",Map.of()).toCompletableFuture().join().allowed());
    }
    @Test void moderation() {
        var a = new Access(db,List.of());
        var id = UUID.randomUUID();
        var staff = UUID.randomUUID();
        var issuer = new Actor(staff.toString(),"Sam");
        a.seed(Map.of("default",0,"mod",5,"owner",10),List.of()).join();
        a.set(Actor.CONSOLE,"rank","mod","rivecore.punishment.*",true,Map.of(),Long.MAX_VALUE).join();
        a.issue(Actor.CONSOLE,staff,"mod",1,Long.MAX_VALUE,"*","test").join();
        var service = new Moderation(db,a);
        long end=System.currentTimeMillis()+60000;
        var result=service.issue(issuer,id,"ban",end,"test",false,"spam").join();
        assertTrue(result.active(end-1,"test"));
        assertFalse(result.active(end,"test"));
        assertFalse(result.active(end-1,"other"));
        assertEquals(1,service.active(id,"").join().size());
        service.revoke(issuer,id,"ban","appeal").join();
        assertTrue(service.active(id,"").join().isEmpty());
        a.issue(Actor.CONSOLE,id,"owner",1,Long.MAX_VALUE,"*","test").join();
        assertThrows(CompletionException.class,()->service.issue(issuer,id,"ban",end,"test",false,"bad").join());
        assertEquals(1,service.history(id).join().size());
    }
    @Test void ticketsAreExclusive() {
        var tickets=new Tickets(db,5000);
        var reporter=new Actor(UUID.randomUUID().toString(),"Alex");
        var staff=new Actor(UUID.randomUUID().toString(),"Sam");
        var access=new Access(db,List.of());
        access.seed(Map.of("default",0),List.of()).join();
        for (var node:List.of("claimreport","closereport"))
            access.set(Actor.CONSOLE,"user",staff.id(),"rivecore.command."+node,true,Map.of(),Long.MAX_VALUE).join();
        var id=tickets.submit(reporter,"","help","hi",1,"").join();
        assertThrows(CompletionException.class,()->tickets.submit(reporter,"","help","hi",1,"").join());
        tickets.process(staff,id,false,"").join();
        assertThrows(CompletionException.class,()->tickets.process(reporter,id,true,"").join());
        tickets.process(staff,id,true,"fixed").join();
        assertEquals(0,tickets.open(0).join().size());
        assertEquals(1,tickets.history(reporter).join().size());
    }
    @Test void rejectBadConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new Settings("X","jdbc:sqlite:x","","",2));
        assertThrows(IllegalArgumentException.class, () -> new Settings("x","jdbc:wrong:x","","",2));
        assertThrows(IllegalArgumentException.class, () -> new Settings("x","jdbc:sqlite:x","","",0));
    }
}
