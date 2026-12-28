package dev.rive.api;

import java.util.*;
import java.util.concurrent.CompletionStage;

/** Bounded, read-only audit metadata. Sensitive change payloads stay in storage. */
public interface AuditService {
    enum Field { ALL, SUBJECT, ACTOR, ACTION, SERVER }
    record Query(Field field,String value,long fromInclusive,long toExclusive,int limit) {
        public Query {
            Objects.requireNonNull(field);
            if (value==null || value.length()>100 || (field==Field.ALL ? !value.isEmpty() : value.isBlank())
                    || fromInclusive<0 || toExclusive<=fromInclusive || limit<1 || limit>100)
                throw new IllegalArgumentException("invalid");
        }
    }
    record Entry(UUID correlation,String actor,String actorName,String target,String action,String server,
                 long timestamp,String outcome) {}
    CompletionStage<List<Entry>> search(Query query);
}
