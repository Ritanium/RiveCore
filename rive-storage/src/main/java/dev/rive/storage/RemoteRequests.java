package dev.rive.storage;

import dev.rive.common.*;
import dev.rive.storage.Database.Delta;
import java.sql.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Redis carries a destination and an opaque request ID. All authority and state live in SQL. */
public final class RemoteRequests {
    public enum Action {
        TPS, MSPT, SERVERINFO, CLEARCHAT;
        public String label() {return name().toLowerCase(Locale.ROOT);}
        public String permission() {return "rivecore.network.remote."+label();}
        public static Action parse(String label) {
            return Arrays.stream(values()).filter(a->a.label().equals(label)).findFirst()
                    .orElseThrow(()->new IllegalArgumentException("invalid"));
        }
    }
    public record Request(UUID id,Actor actor,UUID session,String origin,String destination,Action action,
                          String entryNode,String actionNode,long expires) {}
    public static final long LIFETIME=15000;
    private final Database db;
    private final Clock clock;
    private final Map<String,String> overrides;
    public RemoteRequests(Database db,Clock clock,Map<String,String> overrides) {
        this.db=db;
        this.clock=clock;
        this.overrides=Map.copyOf(overrides);
    }
    private String node(String label) {return overrides.getOrDefault(label,"rivecore.command."+label);}
    private static void require(Policy policy,Action action,String entry,String operation) {
        if (!policy.check(entry).allowed() || !policy.check(operation).allowed() || !policy.check(action.permission()).allowed())
            throw new IllegalArgumentException("denied");
    }
    private void authorize(Sql tx,Request request,boolean destination,long now) throws SQLException {
        if (request.expires()<=now || request.expires()>now+LIFETIME+5000 || request.actor().console()
                || tx.first("SELECT p.id FROM presence p JOIN servers s ON p.server_name=s.id "
                +"WHERE p.id=? AND p.session_id=? AND p.server_name=? AND s.valid_until>?",r->r.getString(1),
                request.actor().id(),request.session(),request.origin(),now).isEmpty())
            throw new IllegalArgumentException("denied");
        var account=Access.load(tx,UUID.fromString(request.actor().id()),Access.graph(tx));
        require(account.at(Map.of("server",request.origin()),now),request.action(),request.entryNode(),request.actionNode());
        if (destination) require(account.at(Map.of("server",db.server()),now),request.action(),node("remote"),node(request.action().label()));
    }
    public CompletableFuture<Request> issue(Actor actor,UUID session,String destination,Action action) {
        String target=Inputs.name(destination);
        if (target.equals(db.server()) || actor.console()) throw new IllegalArgumentException("denied");
        var id=UUID.randomUUID();
        return db.change(actor,id.toString(),"network.request",target+" "+action.label(),tx->{
            long now=clock.millis();
            var request=new Request(id,actor,session,db.server(),target,action,node("remote"),node(action.label()),now+LIFETIME);
            authorize(tx,request,false,now);
            if (tx.first("SELECT id FROM servers WHERE id=? AND valid_until>?",r->r.getString(1),target,now).isEmpty())
                throw new IllegalArgumentException("server-unavailable");
            tx.update("DELETE FROM network_requests WHERE expires<?",now-60000);
            if (tx.first("SELECT id FROM network_requests WHERE actor=? AND expires>? AND state IN ('pending','claimed')",
                    r->r.getString(1),actor.id(),now).isPresent()) throw new IllegalArgumentException("limit");
            tx.update("INSERT INTO network_requests VALUES (?,?,?,?,?,?,?,?,?,?,'pending','')",id,actor.id(),actor.name(),
                    session,db.server(),target,action.label(),request.entryNode(),request.actionNode(),request.expires());
            return new Delta<>(request,"","pending","requested");
        });
    }
    private static Request row(ResultSet r) throws SQLException {
        return new Request(UUID.fromString(r.getString(1)),new Actor(r.getString(2),r.getString(3)),UUID.fromString(r.getString(4)),
                r.getString(5),r.getString(6),Action.parse(r.getString(7)),r.getString(8),r.getString(9),r.getLong(10));
    }
    private Optional<Request> pending(Sql tx,UUID id,String origin) throws SQLException {
        return tx.first("SELECT * FROM network_requests WHERE id=? AND origin=? AND destination=? AND state='pending' AND expires>?",
                RemoteRequests::row,id,origin,db.server(),clock.millis());
    }
    public CompletableFuture<Request> claim(String origin,UUID id,Set<Action> enabled) {
        var allowed=Set.copyOf(enabled);
        return db.read(tx->pending(tx,id,origin).orElseThrow(()->new IllegalArgumentException("conflict")))
                .thenCompose(request->db.change(request.actor(),id.toString(),"network.claim",request.action().label(),tx->{
                    if (!allowed.contains(request.action())) throw new IllegalArgumentException("denied");
                    if (pending(tx,id,origin).filter(request::equals).isEmpty()) throw new IllegalArgumentException("conflict");
                    authorize(tx,request,true,clock.millis());
                    if (tx.update("UPDATE network_requests SET state='claimed' WHERE id=? AND state='pending'",id)!=1)
                        throw new IllegalArgumentException("conflict");
                    return new Delta<>(request,"pending","claimed","requested");
                }));
    }
    public CompletableFuture<Void> finish(Request request,String result,boolean success) {
        String text=Inputs.text(result);
        String state=success?"done":"failed";
        return db.change(request.actor(),request.id().toString(),"network.finish",request.action().label(),tx->{
            if (tx.update("UPDATE network_requests SET state=?,result_text=? WHERE id=? AND actor=? AND session_id=? "
                    +"AND destination=? AND state='claimed'",state,text,request.id(),request.actor().id(),request.session(),db.server())!=1)
                throw new IllegalArgumentException("conflict");
            return new Delta<>(null,"claimed",state,success?"ok":"failed");
        });
    }
    public CompletableFuture<Optional<String>> result(Request request) {
        return db.read(tx->tx.first("SELECT result_text FROM network_requests WHERE id=? AND actor=? AND session_id=? "
                +"AND origin=? AND destination=? AND state='done'",r->r.getString(1),request.id(),request.actor().id(),
                request.session(),db.server(),request.destination()));
    }
}
