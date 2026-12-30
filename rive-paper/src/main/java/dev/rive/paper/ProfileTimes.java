package dev.rive.paper;

import dev.rive.api.ProfileService.Profile;
import java.time.Duration;
import java.util.Locale;

/** Completed sessions are credited by Profiles.leave. Only add the current local session once. */
record ProfileTimes(String total,String session) {
    static ProfileTimes of(Profile profile,Long started,long now) {
        // A new connection may have replaced the original during the asynchronous lookup.
        if (started!=null && started>profile.lastSeen()) throw new IllegalArgumentException("unavailable");
        long elapsed=started==null?0:Math.max(0,now-started);
        return new ProfileTimes(format(Math.addExact(profile.playedMillis(),elapsed)),format(elapsed));
    }

    private static String format(long millis) {
        var duration=Duration.ofMillis(millis);
        return String.format(Locale.ROOT,"%dd %02dh %02dm %02ds",duration.toDays(),
                duration.toHoursPart(),duration.toMinutesPart(),duration.toSecondsPart());
    }
}
