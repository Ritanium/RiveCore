package dev.rive.storage.migration;

import com.google.gson.*;
import dev.rive.common.Inputs;
import dev.rive.storage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;

/** RiveCore v1 interchange. Only fixed projections are eligible for export and insert. */
final class Interchange {
    private Interchange() { throw new AssertionError(); }
    private static final String VERSION = "rivecore-v1";
    private static final int ROW_LIMIT = 20000;

    enum Table {
        PLAYERS(1,"id username lookup_name first_join last_seen played"),
        RANKS(1,"id weight prefix suffix color"),
        RANK_INHERITANCE(2,"child parent"),
        PERMISSION_RULES(4,"owner_id kind node context_key allowed expires"),
        RANK_GRANTS(1,"id player rank_id issuer reason created starts ends scope revoked_by revoked_at"),
        BALANCES(2,"player currency amount"),
        LOCATIONS(3,"server_name owner_id label world_id pos_x pos_y pos_z yaw pitch"),
        KITS(1,"id contents cooldown"),
        KIT_COOLDOWNS(2,"player kit expires"),
        PUNISHMENTS(1,"id player kind issuer reason created expires scope silent_flag revoked_by revoked_at revoke_reason"),
        PUNISHMENT_EVIDENCE(1,"id punishment actor url recorded");

        final int keys;
        final List<String> columns;
        final String table, select, insert, lookup;
        Table(int keys,String fields) {
            this.keys=keys;
            columns=List.of(fields.split(" "));
            table=name().toLowerCase(Locale.ROOT);
            var projection=String.join(",",columns);
            var ids=columns.subList(0,keys);
            String base="SELECT "+projection+" FROM "+table;
            String filter=switch(table) {
                case "permission_rules" -> " WHERE node<>'rivecore.policy.root'";
                case "punishments" -> " WHERE kind<>'ipban'";
                case "punishment_evidence" -> " WHERE punishment IN (SELECT id FROM punishments WHERE kind<>'ipban')";
                default -> "";
            };
            select=base+filter+" ORDER BY "+String.join(",",ids)+" LIMIT "+(ROW_LIMIT+1);
            lookup=base+" WHERE "+String.join("=? AND ",ids)+"=?";
            String params=String.join(",",Collections.nCopies(columns.size(),"?"));
            insert="INSERT INTO "+table+" ("+projection+(table.equals("punishments")?",address_key":"")
                    +") VALUES ("+params+(table.equals("punishments")?",''":"")+")";
        }
    }
    record Row(Table table,List<Object> values) {}

    private static void check(boolean ok,String reason) {
        if (!ok) throw new IllegalArgumentException(reason);
    }
    static byte[] snapshot(Sql tx) throws SQLException {
        var root=new JsonObject();
        root.addProperty("format",VERSION);
        int[] rows={0}, size={0};
        for (var table:Table.values()) {
            var array=new JsonArray();
            tx.rows(table.select,rs->{
                check(++rows[0]<=ROW_LIMIT,"snapshot row limit exceeded");
                var row=new JsonObject();
                for (int i=0;i<table.columns.size();i++) row.addProperty(table.columns.get(i),rs.getString(i+1));
                size[0]+=row.toString().getBytes(StandardCharsets.UTF_8).length;
                check(size[0]<=SourceJson.LIMIT,"snapshot exceeds 16 MiB");
                array.add(row);
                return true;
            });
            root.add(table.table,array);
        }
        byte[] output=root.toString().getBytes(StandardCharsets.UTF_8);
        check(output.length<=SourceJson.LIMIT,"snapshot exceeds 16 MiB");
        return output;
    }

    static void read(Plan plan,JsonObject root) {
        check(VERSION.equals(SourceJson.string(root.get("format"))),"invalid interchange version");
        var unknown=new HashSet<>(root.keySet());
        unknown.remove("format");
        for (Table table:Table.values()) {
            if (!unknown.remove(table.table)) continue;
            var input=root.get(table.table);
            check(input.isJsonArray(),"expected table array");
            int pos=0;
            var keys=new HashSet<List<Object>>();
            for (var item:input.getAsJsonArray()) {
                check(plan.rows.size()<ROW_LIMIT,"too many rows");
                plan.validate(table.table+"["+(pos++)+"]",()->{
                    var row=SourceJson.object(item);
                    check(row.size()==table.columns.size() && row.keySet().containsAll(table.columns),"incorrect columns");
                    var values=new ArrayList<Object>();
                    for (String column:table.columns) values.add(SourceJson.string(row.get(column)));
                    validate(table,values);
                    check(keys.add(List.copyOf(values.subList(0,table.keys))),"duplicate row");
                    plan.rows.add(new Row(table,List.copyOf(values)));
                });
            }
        }
        check(unknown.isEmpty(),"unsupported table");
        check(!plan.rows.isEmpty(),"empty interchange");
    }

    private static void validate(Table table,List<Object> values) {
        for (int i=0;i<values.size();i++) {
            String key=table.columns.get(i);
            String v=(String)values.get(i);
            switch (key) {
                case "id" -> {
                    if (table==Table.RANKS || table==Table.KITS) canonical(v);
                    else values.set(i,Plan.uuid(v));
                }
                case "player","world_id","punishment" -> values.set(i,Plan.uuid(v));
                case "actor","issuer","revoked_by" -> {
                    if (v.isEmpty() && key.equals("revoked_by")) continue;
                    if (!v.equals("console")) values.set(i,Plan.uuid(v));
                }
                case "owner_id" -> {
                    if (table==Table.LOCATIONS && Set.of("warp","spawn").contains(v)) continue;
                    if (table==Table.PERMISSION_RULES && values.get(1).equals("rank")) canonical(v);
                    else values.set(i,Plan.uuid(v));
                }
                case "kind" -> {
                    if (table==Table.PERMISSION_RULES) check(Set.of("user","rank").contains(v),"unknown owner kind");
                    else check(Set.of("ban","blacklist","mute","shadowmute","kick","warn","restrict").contains(v),"unknown sanction");
                }
                case "scope" -> {if (!v.equals("*")) canonical(v);}
                case "server_name","label","child","parent","rank_id","currency","kit" -> canonical(v);
                case "node" -> check(Inputs.node(v).equals(v) && !v.equals("rivecore.policy.root"),"invalid or protected node");
                case "context_key" -> check(Inputs.encode(Inputs.contexts(v.split(","))).equals(v),"noncanonical context");
                case "allowed","silent_flag" -> {
                    check(v.equals("1") || v.equals("0"),"invalid flag");
                    values.set(i,Integer.parseInt(v));
                }
                case "username" -> check(v.matches("[a-zA-Z0-9_]{1,16}"),"invalid username");
                case "lookup_name" -> check(v.equals(values.get(1).toString().toLowerCase(Locale.ROOT)),"incorrect lookup name");
                case "color" -> check(v.matches("#[a-fA-F0-9]{6}|[a-z_]{3,30}"),"invalid color");
                case "prefix","suffix" -> {
                    if (!v.isEmpty()) Inputs.text(v);
                    check(!v.toLowerCase(Locale.ROOT).contains("<click"),"interactive rank formatting is excluded");
                }
                case "url" -> {
                    java.net.URI uri;
                    try { uri=java.net.URI.create(Inputs.text(v)); }
                    catch (IllegalArgumentException ex) { throw new IllegalArgumentException("invalid evidence URL"); }
                    check("https".equals(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null,"invalid evidence URL");
                }
                case "reason" -> Inputs.text(v);
                case "revoke_reason" -> {if(!v.isEmpty()) Inputs.text(v);}
                case "contents" -> validateKit(v);
                case "weight" -> values.set(i,Integer.parseInt(v));
                case "pos_x","pos_y","pos_z" -> values.set(i,Double.parseDouble(v));
                case "yaw","pitch" -> values.set(i,Float.parseFloat(v));
                case "created","starts","expires","ends","first_join","last_seen","played","amount","cooldown","revoked_at","recorded" -> {
                    long number=Long.parseLong(v);
                    check(number>=0,"negative "+key);
                    values.set(i,number);
                }
                default -> throw new IllegalStateException("unmapped column");
            }
        }
        if (table==Table.LOCATIONS) new Plan.Spot((UUID)values.get(3),(Double)values.get(4),(Double)values.get(5),
                (Double)values.get(6),(Float)values.get(7),(Float)values.get(8));
        if (table==Table.RANK_GRANTS || table==Table.PUNISHMENTS) {
            check(values.get(9).toString().isEmpty()==((Long)values.get(10)==0L),"inconsistent revocation");
            if (table==Table.RANK_GRANTS) check((Long)values.get(7)>(Long)values.get(6),"invalid grant window");
            else check((Long)values.get(6)>=(Long)values.get(5),"invalid punishment window");
        }
    }
    private static void canonical(String value) { check(value.equals(Inputs.name(value)),"noncanonical name"); }

    private static void validateKit(String value) {
        check(value.length()<=65535,"kit too large");
        try (var data=new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(value)))) {
            check(data.readUnsignedByte()==1,"unknown Paper item array version");
            int n=data.readInt();
            check(n>=1 && n<=36,"invalid kit slot count");
            for (int i=0;i<n;i++) {
                int length=data.readInt();
                check(length>0 && length<=data.available(),"invalid item length");
                data.skipNBytes(length);
            }
            check(data.available()==0,"trailing kit data");
        } catch (IOException | IllegalArgumentException ex) {throw new IllegalArgumentException("invalid kit encoding");}
    }

    static void stage(Sql tx,Plan plan,long now) throws SQLException {
        if (plan.rows.isEmpty()) return;
        for (var row:plan.rows) {
            Table t=row.table;
            Object[] args=row.values.toArray();
            var existing=tx.first(t.lookup,rs->{
                for (int i=0;i<args.length;i++) if (!args[i].toString().equals(rs.getString(i+1))) return false;
                return true;
            },Arrays.copyOf(args,t.keys));
            if (existing.isPresent()) {
                check(existing.get() && (t==Table.RANKS || t==Table.PERMISSION_RULES || t==Table.RANK_INHERITANCE),
                        "destination conflict in "+t.table);
                plan.warn("Identical existing policy rows retained");
                continue;
            }
            if (t==Table.PLAYERS)
                check(tx.first("SELECT id FROM players WHERE lookup_name=?",r->true,args[2]).isEmpty(),"username collision");
            if (t==Table.RANK_INHERITANCE) {
                requireRank(tx,args[0]);
                requireRank(tx,args[1]);
            }
            if (t==Table.PERMISSION_RULES && args[1].equals("rank")) requireRank(tx,args[0]);
            if (t==Table.RANK_GRANTS && (Long)args[10]==0 && (Long)args[7]>now) {
                requireRank(tx,args[2]);
                check(tx.first("SELECT id FROM rank_grants WHERE player=? AND rank_id=? AND scope=? AND revoked_at=0 AND ends>?",
                        r->true,args[1],args[2],args[8],now).isEmpty(),"duplicate active grant");
            }
            if (t==Table.PUNISHMENT_EVIDENCE)
                check(tx.first("SELECT id FROM punishments WHERE id=?",r->true,args[1]).isPresent(),"unknown evidence case");
            tx.update(t.insert,args);
            if (t==Table.PLAYERS) tx.update("INSERT INTO username_history VALUES (?,?,?)",args[0],args[1],args[3]);
            if (t==Table.BALANCES) tx.update("INSERT INTO transactions VALUES (?,?,?,?,?,?,?)",UUID.randomUUID(),new UUID(0,0),
                    args[0],args[2],args[1],"import",now);
        }
        Access.graph(tx);
    }
    private static void requireRank(Sql tx,Object id) throws SQLException {
        check(tx.first("SELECT id FROM ranks WHERE id=?",r->true,id).isPresent(),"missing rank "+id);
    }
}
