package dev.rive.storage.migration;

import com.google.gson.*;
import dev.rive.common.Inputs;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** A reviewed projection of AdvancedBan's active Punishments table. Never infer active bans from history. */
final class AdvancedBanReader {
    private static final Set<String> FIELDS=Set.of("id","uuid","reason","operator","punishmentType","start","end","name","calculation");
    private final Set<Long> ids=new HashSet<>();
    private final Map<String,String> issuers=new HashMap<>();
    private final Plan plan;
    private final long now;
    AdvancedBanReader(Plan plan,long now) {this.plan=plan;this.now=now;}

    void read(JsonObject root,String server) {
        if (!root.keySet().equals(Set.of("format","source","scope","timeDiffHours","operators","Punishments"))
                || !"advancedban-active-v1".equals(SourceJson.string(root.get("format"))))
            throw new IllegalArgumentException("expected an advancedban-active-v1 export");
        String source=SourceJson.string(root.get("source"));
        if (!source.equals(Inputs.name(source))) throw new IllegalArgumentException("invalid source name");
        String scope=SourceJson.string(root.get("scope"));
        if (!scope.equals("*") && !scope.equals(server)) throw new IllegalArgumentException("scope must be this server or *");
        long hours=number(root,"timeDiffHours");
        if (hours< -24 || hours>24) throw new IllegalArgumentException("invalid time offset");
        SourceJson.object(root.get("operators")).entrySet().forEach(entry->{
            String issuer=SourceJson.string(entry.getValue());
            issuers.put(Inputs.text(entry.getKey()),issuer.equals("console")?issuer:Inputs.accountId(issuer));
        });
        var items=root.get("Punishments");
        if (!items.isJsonArray() || items.getAsJsonArray().size()>20000) throw new IllegalArgumentException("expected up to 20000 rows");
        int index=0;
        for (var item:items.getAsJsonArray()) {
            plan.validate("Punishments["+(index++)+"]",()->row(SourceJson.object(item),source,scope,hours*3600000));
        }
        if (plan.rows.isEmpty()) throw new IllegalArgumentException("no active account bans or mutes");
        plan.warn("Active sanctions only. Confirm source, operator identities and scope "+scope+" before applying.");
    }
    private static long number(JsonObject row,String field) {
        var value=row.get(field);
        if (value==null || !value.isJsonPrimitive() || value.getAsJsonPrimitive().isBoolean()
                || !value.getAsString().matches("-?[0-9]{1,19}")) throw new IllegalArgumentException("invalid "+field);
        return Long.parseLong(value.getAsString());
    }
    private void row(JsonObject row,String source,String scope,long offset) {
        if (!FIELDS.containsAll(row.keySet())) throw new IllegalArgumentException("unknown column");
        long id=number(row,"id");
        if (id<=0 || id>Integer.MAX_VALUE || !ids.add(id)) throw new IllegalArgumentException("invalid or duplicate source ID");
        String type=SourceJson.string(row.get("punishmentType"));
        String kind=switch (type) {
            case "BAN","TEMP_BAN" -> "ban";
            case "MUTE","TEMP_MUTE" -> "mute";
            default -> throw new IllegalArgumentException("unsupported punishment type");
        };
        String raw=SourceJson.string(row.get("uuid"));
        if (raw.matches("[a-fA-F0-9]{32}"))
            raw=raw.substring(0,8)+"-"+raw.substring(8,12)+"-"+raw.substring(12,16)+"-"+raw.substring(16,20)+"-"+raw.substring(20);
        UUID player=Plan.uuid(raw);
        String issuer=issuers.get(SourceJson.string(row.get("operator")));
        if (issuer==null) throw new IllegalArgumentException("unknown operator");
        String reason=Inputs.text(SourceJson.string(row.get("reason")));
        long start=Math.subtractExact(number(row,"start"),offset);
        long end=number(row,"end");
        if (start<1000000000000L || start>now) throw new IllegalArgumentException("expected past epoch milliseconds");
        if (type.startsWith("TEMP_")) {
            end=Math.subtractExact(end,offset);
            if (end<=start || end>253402300799999L) throw new IllegalArgumentException("invalid temporary window");
            if (end<=now) {plan.expired++;return;}
        } else {
            if (end!=-1) throw new IllegalArgumentException("permanent end must be -1");
            end=Long.MAX_VALUE;
        }
        if (!plan.activeSanctions.add(new Plan.Sanction(player,kind,scope)))
            throw new IllegalArgumentException("duplicate active sanction");
        UUID caseId=UUID.nameUUIDFromBytes(("advancedban:"+source+":"+id).getBytes(StandardCharsets.UTF_8));
        plan.rows.add(new Interchange.Row(Interchange.Table.PUNISHMENTS,
                List.of(caseId,player,kind,issuer,reason,start,end,scope,0,"",0L,"")));
    }
}
