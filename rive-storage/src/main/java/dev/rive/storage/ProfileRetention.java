package dev.rive.storage;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Independent rolling windows. Zero always means keep all records for that table. */
public record ProfileRetention(int nameDays,int sessionDays) {
    public static final ProfileRetention KEEP_ALL=new ProfileRetention(0,0);
    public static final int MAX_DAYS=36_500;
    private static final int BATCH=100;

    public ProfileRetention {
        if (nameDays<0 || nameDays>MAX_DAYS || sessionDays<0 || sessionDays>MAX_DAYS)
            throw new IllegalArgumentException("profile-history");
    }

    public boolean enabled() {return nameDays!=0 || sessionDays!=0;}
    long nameCutoff(long now) {return cutoff(now,nameDays);}
    long sessionCutoff(long now) {return cutoff(now,sessionDays);}

    private static long cutoff(long now,int days) {
        return days==0?Long.MIN_VALUE:Math.subtractExact(now,TimeUnit.DAYS.toMillis(days));
    }

    // The shared write guard covers both key selection and deletion. Bind keys even on large backlogs.
    int purge(Sql tx,long now) throws SQLException {
        int removed=0;
        if (nameDays>0) {
            var keys=new ArrayList<Object>();
            tx.rows("SELECT player,recorded FROM username_history WHERE recorded<? "
                            +"ORDER BY recorded,player LIMIT "+BATCH,
                    r->List.of(r.getString(1),r.getLong(2)),nameCutoff(now)).forEach(keys::addAll);
            if (!keys.isEmpty()) {
                String pairs=String.join(",",Collections.nCopies(keys.size()/2,"(?,?)"));
                removed=tx.update("DELETE FROM username_history WHERE (player,recorded) IN ("+pairs+")",keys.toArray());
            }
        }
        if (sessionDays>0) {
            long cutoff=sessionCutoff(now);
            var ids=tx.rows("SELECT id FROM player_sessions WHERE ended<? ORDER BY ended,id LIMIT "+BATCH,
                    r->r.getString(1),cutoff);
            if (!ids.isEmpty()) {
                String params=String.join(",",Collections.nCopies(ids.size(),"?"));
                var keys=new ArrayList<Object>(ids);
                keys.add(cutoff);
                removed+=tx.update("DELETE FROM player_sessions WHERE id IN ("+params+") AND ended<?",keys.toArray());
            }
        }
        return removed;
    }
}
