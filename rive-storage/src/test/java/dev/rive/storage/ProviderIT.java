package dev.rive.storage;

import dev.rive.common.*;
import dev.rive.storage.migration.Migrations;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static dev.rive.storage.migration.Migrations.Format.ADVANCEDBAN;
import static org.junit.jupiter.api.Assertions.*;

/** Run only on a dedicated local database. Does not drop tables or erase preexisting records. */
class ProviderIT {
    private Database open(String name) {
        String jdbc=System.getenv("RIVE_TEST_JDBC_URL");
        if (jdbc==null || !jdbc.matches("jdbc:(postgresql|mysql|mariadb)://127[.]0[.]0[.]1:[0-9]{2,5}/rive_test(\\?[^#]*)?"))
            throw new IllegalStateException("Use an isolated loopback database named rive_test");
        var db=new Database(new Settings(name,jdbc,Objects.requireNonNull(System.getenv("RIVE_TEST_USER")),
                Objects.requireNonNull(System.getenv("RIVE_TEST_PASSWORD")),4),Logger.getAnonymousLogger());
        try {db.open().join();return db;}
        catch (RuntimeException ex) {db.close();throw ex;}
    }
    private static String sanctions(String source,String scope,UUID player,UUID operator) {
        return """
                {"format":"advancedban-active-v1","source":"%s","scope":"%s","timeDiffHours":1,
                 "operators":{"Staff":"%s","Console":"console"},"Punishments":[
                  {"id":1,"uuid":"%s","operator":"Staff","reason":"fixture","punishmentType":"BAN","start":1700003600000,"end":-1},
                  {"id":2,"uuid":"%s","operator":"Console","reason":"temporary","punishmentType":"TEMP_MUTE","start":1700003600000,"end":4102448400000},
                  {"id":3,"uuid":"%s","operator":"Console","reason":"expired","punishmentType":"TEMP_BAN","start":1700003600000,"end":1700003700000}]}
                """.formatted(source,scope,operator,player.toString().replace("-",""),player,player);
    }
    @Test void reviewedSanctionsAcrossPools(@TempDir Path dir) throws Exception {
        try (var hub=open("hub");var game=open("game");
             var imports=new Migrations(hub,dir);var second=new Migrations(game,dir)) {
            var access=new Access(hub,List.of());
            access.seed(Map.of("default",0,"mod",100),List.of()).join();
            var local=new Moderation(hub,access);
            var remote=new Moderation(game,new Access(game,List.of()));
            var target=UUID.randomUUID();
            var issuer=UUID.randomUUID();
            var file=dir.resolve("active.json");
            String name=file.getFileName().toString();
            String original=sanctions(UUID.randomUUID().toString(),"hub",target,issuer);
            Files.writeString(file,original);
            var review=imports.preview(ADVANCEDBAN,name).join();
            assertTrue(review.valid(),review.errors().toString());
            assertEquals(Map.of("ban",1,"mute",1,"expired",1,"punishments",2),review.counts());
            assertTrue(remote.history(target).join().isEmpty());
            assertTrue(game.read(tx->tx.first("SELECT 1 FROM imports WHERE id=?",r->true,review.digest())).join().isEmpty());
            imports.apply(ADVANCEDBAN,name,review.digest()).join();
            assertEquals(original,Files.readString(file));
            assertEquals(2,local.active(target,"").join().size());
            assertTrue(remote.active(target,"").join().isEmpty());
            var cases=remote.history(target).join();
            assertEquals(2,cases.size());
            assertTrue(cases.stream().allMatch(c->c.scope().equals("hub") && c.created()==1700000000000L));
            assertTrue(cases.stream().anyMatch(c->c.disconnect() && c.issuer().equals(issuer.toString()) && c.expires()==Long.MAX_VALUE));
            assertTrue(cases.stream().anyMatch(c->c.mute() && c.issuer().equals("console") && c.expires()==4102444800000L));
            assertFalse(imports.preview(ADVANCEDBAN,name).join().valid());

            Files.writeString(file,sanctions(UUID.randomUUID().toString(),"game",target,issuer));
            assertTrue(second.preview(ADVANCEDBAN,name).join().valid());
            Files.writeString(file,sanctions(UUID.randomUUID().toString(),"*",target,issuer));
            var overlap=second.preview(ADVANCEDBAN,name).join();
            assertTrue(overlap.errors().stream().anyMatch(s->s.contains("overlapping scope")));
            assertEquals(2,remote.history(target).join().size());

            // A new global case between review and commit must also block the local import.
            var late=UUID.randomUUID();
            Files.writeString(file,sanctions(UUID.randomUUID().toString(),"game",late,issuer));
            var pending=second.preview(ADVANCEDBAN,name).join();
            assertTrue(pending.valid(),pending.errors().toString());
            var existing=local.issue(Actor.CONSOLE,late,"mute",Long.MAX_VALUE,"*",true,"concurrent").join();
            var error=assertThrows(CompletionException.class,()->second.apply(ADVANCEDBAN,name,pending.digest()).join());
            assertTrue(error.getCause().getMessage().contains("overlapping scope"));
            assertEquals(List.of(existing.id()),remote.history(late).join().stream().map(c->c.id()).toList());
            assertTrue(hub.read(tx->tx.first("SELECT 1 FROM imports WHERE id=?",r->true,pending.digest())).join().isEmpty());
        }
    }
    @Test void onlyOneConcurrentEvidenceConfirmationCommitsAcrossPools() {
        try (var primary=open("hub");var other=open("game")) {
            var left=new Moderation(primary,new Access(primary,List.of()));
            var right=new Moderation(other,new Access(other,List.of()));
            var item=left.issue(Actor.CONSOLE,UUID.randomUUID(),"warn",0,"*",false,"fixture").join();
            var a=left.reviewEvidence(item.id()).join();
            var b=right.reviewEvidence(item.id()).join();
            assertEquals(a,b);
            var first=left.confirmEvidence(Actor.CONSOLE,a,"https://example.invalid/left");
            var second=right.confirmEvidence(Actor.CONSOLE,b,"https://example.invalid/right");
            var committed=new ArrayList<String>();
            for (var request:List.of(first,second)) {
                try {committed.add(request.join());}
                catch (CompletionException denied) {assertEquals("conflict",denied.getCause().getMessage());}
            }
            assertEquals(1,committed.size());
            assertEquals(committed,right.evidence(item.id()).join());
            assertEquals(1,primary.read(tx->tx.first(
                    "SELECT COUNT(*) FROM audit_logs WHERE action_name='punish.evidence' AND subject_id=?",
                    r->r.getInt(1),item.id()).orElseThrow()).join());
        }
    }
    @Test void portalPrivilegesDoNotTransferToOldCredentialsAcrossPools() {
        try (var paper=open("hub");var panel=open("panel")) {
            var access=new Access(paper,List.of());
            access.seed(Map.of("default",0,"mod",100),List.of()).join();
            var actor=new Actor(UUID.randomUUID().toString(),"Editor");
            var issuer=new Editor(paper);
            var web=new Editor(panel);
            access.set(Actor.CONSOLE,"user",actor.id(),"rivecore.admin.editor",true,Map.of(),Long.MAX_VALUE).join();
            var viewer=web.redeem(issuer.issue(actor,List.of()).join()).join();
            assertFalse(web.authorize(viewer).join().write());
            access.set(Actor.CONSOLE,"user",actor.id(),"rivecore.policy.root",true,Map.of(),Long.MAX_VALUE).join();
            assertThrows(CompletionException.class,()->web.authorize(viewer).join());

            var token=web.redeem(issuer.issue(actor,List.of()).join()).join();
            var session=web.authorize(token).join();
            assertTrue(session.write());
            assertEquals("hub",session.server());
            access.set(Actor.CONSOLE,"user",actor.id(),"rivecore.admin.editor",null,Map.of(),Long.MAX_VALUE).join();
            access.set(Actor.CONSOLE,"user",actor.id(),"rivecore.admin.editor",true,Map.of(),Long.MAX_VALUE).join();
            // Use the latest revision to isolate authorization from optimistic conflict checks.
            var before=web.preview("rank","default").join();
            var edit=new Editor.Edit("rank","default","example.stale","allow","","1h");
            var denied=assertThrows(CompletionException.class,
                    ()->web.apply(token,session,before.revision(),List.of(edit)).join());
            assertInstanceOf(SecurityException.class,denied.getCause());
            assertEquals(before,issuer.preview("rank","default").join());
            assertTrue(paper.read(tx->tx.first("SELECT 1 FROM web_sessions WHERE actor=?",r->true,actor.id())).join().isEmpty());
        }
    }
    @Test void historyCleanupRespectsBothBoundariesAndNeverRemovesOpenSessions() {
        try (var db=open("hub")) {
            var player=UUID.randomUUID();
            var open=UUID.randomUUID();
            // Roll back the entire fixture including the sweep, even when the same test DB is reused.
            db.preview(tx->{
                tx.update("INSERT INTO players VALUES (?,?,?,?,?,?)",player,"Current","current",1,2,3);
                for (long time=1;time<=4;time++) {
                    tx.update("INSERT INTO username_history VALUES (?,?,?)",player,"Test",time);
                    tx.update("INSERT INTO player_sessions VALUES (?,?,?,?,?)",UUID.randomUUID(),player,"game",0,time+86_400_000L);
                }
                tx.update("INSERT INTO player_sessions VALUES (?,?,?,?,NULL)",open,player,"hub",0);
                var retention=new ProfileRetention(2,1);
                retention.purge(tx,172_800_003L);
                assertEquals(List.of(3L,4L),tx.rows("SELECT recorded FROM username_history WHERE player=? ORDER BY recorded",
                        r->r.getLong(1),player));
                assertEquals(List.of(86_400_003L,86_400_004L),tx.rows(
                        "SELECT ended FROM player_sessions WHERE player=? AND ended IS NOT NULL ORDER BY ended",
                        r->r.getLong(1),player));
                assertTrue(tx.first("SELECT id FROM player_sessions WHERE id=? AND ended IS NULL",r->true,open).isPresent());
                return null;
            }).join();
            assertTrue(new Profiles(db).find(player).join().isEmpty());
        }
    }

    @Test void migrationsAndCrossPoolConsistency() throws Exception {
        try (var primary=open("hub");var other=open("game")) {
            assertEquals(Database.SCHEMA_VERSION,primary.read(tx->tx.first("SELECT MAX(version_no) FROM schema_versions",r->r.getInt(1)).orElseThrow()).join());
            var access=new Access(primary,List.of());
            access.seed(Map.of("default",0,"mod",100),List.of()).join();
            UUID alice=UUID.randomUUID(),bob=UUID.randomUUID();
            var session=UUID.randomUUID();
            new Profiles(primary).join(alice,"Player",session,System.currentTimeMillis()).join();
            assertTrue(new Profiles(other).find(alice).join().isPresent());
            access.set(Actor.CONSOLE,"user",alice.toString(),"example.view",false,Map.of("server","game"),Long.MAX_VALUE).join();
            var rules=new Access(other,List.of()).directRules("user",alice.toString()).join();
            assertEquals(1,rules.size());
            assertEquals("example.view",rules.getFirst().pattern());
            assertFalse(rules.getFirst().allow());
            assertEquals(Map.of("server","game"),rules.getFirst().context());
            var viewer=new Profiles(other);
            assertEquals("Player",viewer.names(alice).join().getFirst().name());
            assertTrue(viewer.completedSessions(alice).join().isEmpty());
            assertEquals(1,viewer.leave(alice,session,System.currentTimeMillis()+1).join());
            assertEquals("hub",viewer.completedSessions(alice).join().getFirst().server());
            primary.preview(tx->tx.update("UPDATE players SET username=? WHERE id=?","Rollback",alice)).join();
            assertEquals("Player",new Profiles(other).find(alice).join().orElseThrow().name());
            new DisguiseHistory(primary).request(new Actor(alice.toString(),"Player"),"disguise","River","default",null).join();
            assertEquals("default",new DisguiseHistory(other).recent(alice).join().getFirst().rank());
            var version=LiveChanges.after(other,0).join().revision();
            try (var cache=new RankCache(other,other.read(Access::graph).join(),30,10000)) {
                var context=new Profiles(primary).serverContext();
                var service=cache.service();
                assertEquals("default",service.primary(alice,context).toCompletableFuture().join().id());
                access.issue(Actor.CONSOLE,alice,"mod",0,Long.MAX_VALUE,"hub","Unicode \u2713").join();
                var remote=LiveChanges.after(other,version).join();
                assertEquals(Set.of(alice),remote.accounts());
                remote.refreshPolicy(cache::invalidate,cache::invalidateGraph);
                assertTrue(service.cachedPrimary(alice,context).isEmpty());
                var batch=service.presentations(List.of(alice,bob),context).toCompletableFuture().join();
                assertEquals("mod",batch.get(alice).id());
                assertEquals("default",batch.get(bob).id());
                assertEquals("default",service.cachedPrimary(alice,viewer.serverContext()).orElseThrow().id());
            }
            assertEquals(1,new Access(other,List.of()).grants(alice,false).join().size());
            other.read(tx->{
                var graph=Access.graph(tx);
                var accounts=Access.loadBatch(tx,List.of(alice,bob),graph);
                assertEquals(Access.load(tx,alice,graph),accounts.get(alice));
                assertEquals(Access.load(tx,bob,graph),accounts.get(bob));
                return true;
            }).join();

            var metrics=new PlaceholderMetrics(other).read(List.of(alice,bob),"coins",1000,true,true).join();
            assertEquals(Set.of(alice),metrics.players().keySet());
            assertEquals(1000,metrics.players().get(alice).balance());
            assertEquals("grant.create",new AuditTrail(other).search(new dev.rive.api.AuditService.Query(
                    dev.rive.api.AuditService.Field.SUBJECT,alice.toString(),0,Long.MAX_VALUE,1)).join().getFirst().action());

            access.edit(Actor.CONSOLE,"setdisplay","mod","Moderation Team").join();
            access.edit(Actor.CONSOLE,"sethidden","mod","true").join();
            var policy=new Access(other,List.of()).account(alice).join().at(Map.of("server","hub"),1);
            assertEquals("Moderation Team",policy.primary().displayName());
            assertEquals("default",policy.presentation().id());
            assertEquals(100,policy.authority());

            var expiryTime=new java.util.concurrent.atomic.AtomicLong(10);
            var feed=new Observations(other,expiryTime::get);
            var observed=new CopyOnWriteArrayList<dev.rive.api.RiveAPI.Change>();
            try (var observer=feed.subscribe(observed::add)) {
                var temporary=access.issue(Actor.CONSOLE,bob,"mod",1,20,"game","timed").join();
                expiryTime.set(21);
                feed.poll(true,true).join();
                assertEquals(List.of(temporary),observed.stream().map(dev.rive.api.RiveAPI.Change::correlation).toList());
            }
            var duty=new DutySessions(primary);
            var helper=new Actor(alice.toString(),"Player");
            var dutySession=duty.enter(helper,new DutySessions.Origin(UUID.randomUUID(),1,64,1,0,0)).join();
            var otherDuty=new DutySessions(other);
            assertTrue(otherDuty.pending(alice).join().isEmpty());
            var activeDuty=duty.statistics(alice,dutySession.id()).join();
            assertTrue(activeDuty.localStart()>0);
            assertEquals(2000,activeDuty.dutyMillis(activeDuty.localStart()+2000));
            assertEquals(0,otherDuty.statistics(alice,dutySession.id()).join().localStart());
            assertTrue(duty.end(helper,dutySession.id()).join());
            var closedDuty=duty.statistics(alice,dutySession.id()).join();
            assertEquals(0,closedDuty.localStart());
            assertEquals(closedDuty,otherDuty.statistics(alice,null).join());
            assertEquals(dutySession,duty.pending(alice).join().orElseThrow());
            assertTrue(duty.returned(helper,dutySession.id()).join());

            var moderation=new Moderation(primary,access);
            var sanction=moderation.issue(Actor.CONSOLE,bob,"mute",Long.MAX_VALUE,"*",false,"sample").join();
            var edited=moderation.edit(Actor.CONSOLE,sanction,"1d","edited").join();
            var applicant=new Actor(bob.toString(),"Bob");
            var appeals=new Appeals(primary,access);
            var secondDesk=new Appeals(other,new Access(other,List.of()));
            appeals.submit(applicant,edited.id(),"review").join();
            var review=secondDesk.pending(Actor.CONSOLE,1).join().stream()
                    .filter(entry->entry.item().id().equals(edited.id())).findFirst().orElseThrow();
            var approve=appeals.decide(Actor.CONSOLE,review,true,"accepted");
            var deny=secondDesk.decide(Actor.CONSOLE,review,false,"declined");
            int successes=0;
            for (var result:List.of(approve,deny)) {
                try { result.join(); successes++; }
                catch (CompletionException error) { assertEquals("conflict",error.getCause().getMessage()); }
            }
            assertEquals(1,successes);
            boolean accepted=secondDesk.status(applicant,edited.id()).join().state()==Appeals.State.APPROVED;
            assertEquals(accepted,moderation.details(edited.id()).join().orElseThrow().revokedAt()!=0);
            assertTrue(moderation.statistics(null).join().stream().anyMatch(row->row.kind().equals("mute") && row.total()>0));

            var rule=new Escalation("spam","spam",60000,List.of(Escalation.Step.parse("warn"),Escalation.Step.parse("mute 1h")));
            var remoteModeration=new Moderation(other,new Access(other,List.of()));
            var leftCase=moderation.escalate(Actor.CONSOLE,alice,rule,false,null);
            var rightCase=remoteModeration.escalate(Actor.CONSOLE,alice,rule,false,null);
            assertEquals(Set.of("warn","mute"),Set.of(leftCase.join().kind(),rightCase.join().kind()));

            var hubPresence=new NetworkPresence(primary,java.time.Clock.systemUTC(),5);
            var gamePresence=new NetworkPresence(other,java.time.Clock.systemUTC(),15);
            hubPresence.heartbeat(100,20,Set.of()).join();
            gamePresence.heartbeat(100,20,Set.of()).join();
            var arriving=new Profiles(other,true);
            var departing=new Profiles(primary,true);
            var visitor=UUID.randomUUID();
            var original=UUID.randomUUID();
            var transfer=UUID.randomUUID();
            long login=System.currentTimeMillis();
            departing.join(visitor,"Visitor",original,login).join();
            arriving.join(visitor,"Visitor",transfer,login+2).join();
            departing.leave(visitor,original,login+1).join();
            assertEquals(List.of(new NetworkPresence.Online(visitor,"Visitor","game")),hubPresence.online("VISITOR",0).join());
            assertTrue(gamePresence.visibility(visitor,transfer,"Visitor",true).join());
            assertTrue(hubPresence.online("Visitor",0).join().isEmpty());
            for (String node:List.of("rivecore.command.remote","rivecore.network.remote.tps","rivecore.command.tps"))
                access.set(Actor.CONSOLE,"user",visitor.toString(),node,true,Map.of(),Long.MAX_VALUE).join();
            var issuer=new RemoteRequests(other,java.time.Clock.systemUTC(),Map.of());
            var receiver=new RemoteRequests(primary,java.time.Clock.systemUTC(),Map.of());
            var task=issuer.issue(new Actor(visitor.toString(),"Visitor"),transfer,"hub",RemoteRequests.Action.TPS).join();
            var actions=Set.of(RemoteRequests.Action.TPS);
            var claimOne=receiver.claim("game",task.id(),actions);
            var claimTwo=receiver.claim("game",task.id(),actions);
            int handled=0;
            for (var stage:List.of(claimOne,claimTwo)) {
                try {assertEquals(task,stage.join());handled++;}
                catch (CompletionException error) {assertEquals("conflict",error.getCause().getMessage());}
            }
            assertEquals(1,handled);
            receiver.finish(task,"ok",true).join();
            assertEquals("ok",issuer.result(task).join().orElseThrow());
            arriving.leave(visitor,transfer,login+3).join();
            gamePresence.reset().join();
            hubPresence.reset().join();

            var firstQueue=new Tickets(primary,0);
            var secondQueue=new Tickets(other,0);
            var reviewer=new Actor(UUID.randomUUID().toString(),"Reviewer");
            for (var actor:List.of(helper,reviewer))
                access.set(Actor.CONSOLE,"user",actor.id(),"rivecore.command.claimreport",true,Map.of(),Long.MAX_VALUE).join();
            var ticket=firstQueue.submit(applicant,"","help","question",1,"").join();
            var firstClaim=firstQueue.process(helper,ticket,false,"");
            var secondClaim=secondQueue.process(reviewer,ticket,false,"");
            int claims=0;
            for (var claim:List.of(firstClaim,secondClaim)) {
                try {claim.join();claims++;}
                catch (CompletionException error) {assertEquals("conflict",error.getCause().getMessage());}
            }
            assertEquals(1,claims);
            var claimed=secondQueue.report(ticket).join().orElseThrow();
            assertEquals(firstClaim.isCompletedExceptionally()?reviewer.id():helper.id(),claimed.assignee());
            firstQueue.process(Actor.CONSOLE,ticket,true,"answered").join();
            assertEquals(ticket,secondQueue.closed(0).join().getFirst().id());

            var source=new KitClaims(primary,java.time.Clock.systemUTC());
            var remote=new KitClaims(other,java.time.Clock.systemUTC());
            String kit="kit-"+UUID.randomUUID();
            primary.write(tx->tx.update("INSERT INTO kits VALUES (?,?,?)",kit,"AQAAAAEAAAABKg==",60000)).join();
            var snapshot=remote.load(alice,kit).join();
            var reservation=source.reserve(alice,snapshot).join();
            assertThrows(CompletionException.class,()->remote.reserve(alice,snapshot).join());
            assertTrue(source.settle(reservation,false).join());
            var retry=remote.reserve(alice,snapshot).join();
            assertFalse(source.settle(reservation,false).join());
            assertTrue(remote.settle(retry,true).join());
            assertThrows(CompletionException.class,()->source.load(alice,kit).join());

            var currency=Map.of("coins",new Ledger.Currency(1000,1000));
            var left=new Ledger(primary,currency);
            var right=new Ledger(other,currency);
            var useRule=new CommandUses.Rule(125,"coins",60000);
            var use=new CommandUses(primary,access,left,java.time.Clock.systemUTC());
            var otherUse=new CommandUses(other,new Access(other,List.of()),right,java.time.Clock.systemUTC());
            var currentUse=use.reserve(helper,alice,"heal","rivecore.command.heal",useRule,false).join();
            assertEquals(875,right.balance(alice,"coins").join());
            assertThrows(CompletionException.class,()->otherUse.reserve(helper,alice,"heal","rivecore.command.heal",useRule,true).join());
            assertThrows(CompletionException.class,()->otherUse.settle(currentUse,false).join());
            use.settle(currentUse,false).join();
            assertEquals(1000,right.balance(alice,"coins").join());

            var jobs=new ArrayList<CompletableFuture<?>>();
            for (int i=0;i<40;i++) {
                var id=UUID.randomUUID();
                jobs.add(left.pay(id,alice,bob,25,"coins"));
                jobs.add(right.pay(id,alice,bob,25,"coins"));
            }
            CompletableFuture.allOf(jobs.toArray(CompletableFuture[]::new)).orTimeout(60,TimeUnit.SECONDS).join();
            assertEquals(0,left.balance(alice,"coins").join());
            assertEquals(2000,right.balance(bob,"coins").join());
            assertEquals(40,other.read(tx->tx.first("SELECT COUNT(*) FROM transactions WHERE sender=? AND operation='pay'",r->r.getInt(1),alice).orElseThrow()).join());
            assertThrows(CompletionException.class,()->right.pay(UUID.randomUUID(),alice,bob,1,"coins").join());
            assertEquals(2000,left.balance(bob,"coins").join());
        }
    }
}
