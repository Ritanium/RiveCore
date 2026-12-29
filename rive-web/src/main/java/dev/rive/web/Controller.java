package dev.rive.web;

import dev.rive.storage.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
final class Controller {
    private final Database db;
    private final Editor editor;
    private static final Map<String,String> PAGES=Map.ofEntries(
        Map.entry("players","SELECT username,id,first_join,last_seen,played FROM players ORDER BY last_seen DESC"),
        Map.entry("online","SELECT p.username,p.server_name FROM presence p JOIN servers s ON s.id=p.server_name WHERE s.valid_until>? AND p.username<>'' ORDER BY p.username,p.id"),
        Map.entry("ranks","SELECT id,weight,prefix,suffix,color FROM ranks ORDER BY weight DESC"),
        Map.entry("grants","SELECT player,rank_id,scope,ends,revoked_at,id FROM rank_grants ORDER BY created DESC"),
        Map.entry("punishments","SELECT player,kind,scope,issuer,expires,revoked_at,id FROM punishments ORDER BY created DESC"),
        Map.entry("reports","SELECT category,priority,creator,target,reason,assignee,created,resolved,resolution,server_name,id FROM reports ORDER BY created DESC,id"),
        Map.entry("staff","SELECT player,server_name,started,ended,return_pending FROM staff_sessions ORDER BY started DESC"),
        Map.entry("servers","SELECT id,online_count,capacity,tps,heartbeat FROM servers WHERE valid_until>? ORDER BY id"),
        Map.entry("economy","SELECT currency,COUNT(*) AS accounts,SUM(amount) AS minor_units FROM balances GROUP BY currency"),
        Map.entry("audit","SELECT recorded,actor_name,subject_id,action_name,server_name,outcome FROM audit_logs ORDER BY recorded DESC"));
    Controller(Database db,Editor editor) {this.db=db;this.editor=editor;}
    @PostMapping("/redeem") Map<String,String> redeem(@RequestAttribute("key") String key) {
        return Map.of("token",editor.redeem(key).join());
    }
    @PostMapping("/logout") void logout(@RequestAttribute("key") String key) {editor.logout(key).join();}
    @GetMapping("/me") Map<String,Object> me(@RequestAttribute("session") Editor.Session session) {
        return Map.of("name",session.actor().name(),"write",session.write(),"expires",session.expiry(),"server",session.server());
    }
    @GetMapping("/summary") Map<String,Long> summary() {
        return db.read(tx->{
            var counts=new LinkedHashMap<String,Long>();
            for (String table:List.of("players","ranks","reports","punishments"))
                counts.put(table,tx.first("SELECT COUNT(*) FROM "+table+(table.equals("reports")?" WHERE resolved=0":""),
                        r->r.getLong(1)).orElse(0L));
            return counts;
        }).join();
    }
    @GetMapping("/data/{page}") List<Map<String,String>> rows(@PathVariable("page") String page,
            @RequestParam(name="offset",defaultValue="0") int offset) {
        if (!PAGES.containsKey(page) || offset<0 || offset>1000000) throw new IllegalArgumentException();
        Object[] args=page.equals("online") || page.equals("servers")
                ? new Object[]{System.currentTimeMillis(),offset} : new Object[]{offset};
        return db.read(tx->tx.rows(PAGES.get(page)+" LIMIT 50 OFFSET ?",r->{
            Map<String,String> row=new LinkedHashMap<>();
            for(int i=1;i<=r.getMetaData().getColumnCount();i++)
                row.put(r.getMetaData().getColumnLabel(i),Objects.toString(r.getObject(i),""));
            return row;
        },args)).join();
    }
    @GetMapping("/policy") Editor.Preview policy(@RequestParam("kind") String kind,@RequestParam("owner") String owner) {
        return editor.preview(kind,owner).join();
    }
    @PostMapping("/manage") Map<String,String> manage(@RequestAttribute("session") Editor.Session session,
            @RequestAttribute("key") String key,@RequestBody Editor.Management request) {
        return Map.of("result",editor.manage(key,session,request).join());
    }
    record Batch(long revision,List<Editor.Edit> edits) {}
    @PostMapping("/policy") Map<String,Integer> update(@RequestAttribute("session") Editor.Session session,
            @RequestAttribute("key") String key,@RequestBody Batch batch) {
        return Map.of("applied",editor.apply(key,session,batch.revision,batch.edits).join());
    }
    @ExceptionHandler(RuntimeException.class) ResponseEntity<Void> error(RuntimeException ex) {
        Throwable t=ex;
        while (t instanceof CompletionException && t.getCause()!=null) t=t.getCause();
        int status=t instanceof SecurityException || "denied".equals(t.getMessage())?403:
                t instanceof ConcurrentModificationException || "conflict".equals(t.getMessage())?409:
                t instanceof NoSuchElementException?404:t instanceof ArithmeticException?400:
                t instanceof IllegalArgumentException?400:500;
        return ResponseEntity.status(status).build();
    }
}
