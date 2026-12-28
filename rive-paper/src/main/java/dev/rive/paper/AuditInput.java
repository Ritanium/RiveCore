package dev.rive.paper;

import dev.rive.api.AuditService.*;
import java.time.*;
import java.util.*;

record AuditInput(Field field,String value,long from,long until) {
    static AuditInput parse(String... args) {
        int i=0;
        Field field=Field.ALL;
        String value="";
        if (args.length>0 && !args[0].contains("=")) {
            field=switch(args[0]) {
                case "action" -> Field.ACTION;
                case "server" -> Field.SERVER;
                case "staff" -> Field.ACTOR;
                default -> Field.SUBJECT;
            };
            if (field!=Field.SUBJECT || args[0].equals("player")) i++;
            if (i==args.length || args[i].contains("=") || args[i].isBlank()) throw new IllegalArgumentException("usage");
            value=args[i++];
        }
        var times=new HashMap<String,Long>();
        for (;i<args.length;i++) {
            var pair=args[i].split("=",-1);
            if (pair.length!=2 || !Set.of("from","until").contains(pair[0]) || times.containsKey(pair[0]))
                throw new IllegalArgumentException("usage");
            try {
                times.put(pair[0],Instant.parse(pair[1]).toEpochMilli());
            } catch (DateTimeException | ArithmeticException invalid) { throw new IllegalArgumentException("usage",invalid); }
        }
        return new AuditInput(field,value,times.getOrDefault("from",0L),times.getOrDefault("until",Long.MAX_VALUE));
    }
    boolean resolvePlayer() { return field==Field.SUBJECT || field==Field.ACTOR && !value.equals("console"); }
    Query query(String resolved) { return new Query(field,resolved,from,until,20); }
}
