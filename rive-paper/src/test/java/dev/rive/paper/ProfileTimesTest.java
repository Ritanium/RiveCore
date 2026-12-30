package dev.rive.paper;

import dev.rive.api.ProfileService.Profile;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProfileTimesTest {
    private final Profile profile=new Profile(UUID.randomUUID(),"Ada",0,10000,90061000);

    @Test void includesOnlyTheActiveSessionAndPreservesElapsedDays() {
        var times=ProfileTimes.of(profile,10000L,69500);
        assertEquals("1d 01h 02m 00s",times.total());
        assertEquals("0d 00h 00m 59s",times.session());
    }
    @Test void offlineAndClockRegressionCannotAddOrSubtractTime() {
        var offline=ProfileTimes.of(profile,null,900000);
        assertEquals("1d 01h 01m 01s",offline.total());
        assertEquals(offline,ProfileTimes.of(profile,10000L,8000));
    }
    @Test void reconnectUsesTheCreditedTotalAndPreservesMillisecondsForText() {
        var live=ProfileTimes.of(profile,10000L,11987L);
        assertEquals(90062987L,live.totalMillis());
        assertEquals(1987L,live.sessionMillis());
        assertEquals("1d 01h 01m 02s",live.total());
        var loggedOut=new Profile(profile.id(),profile.name(),profile.firstJoin(),11987L,live.totalMillis());
        assertEquals(live.totalMillis(),ProfileTimes.of(loggedOut,null,19000L).totalMillis());
        var rejoined=new Profile(profile.id(),profile.name(),profile.firstJoin(),20000L,loggedOut.playedMillis());
        var second=ProfileTimes.of(rejoined,20000L,20013L);
        assertEquals(90063000L,second.totalMillis());
        assertEquals(13L,second.sessionMillis());
        assertEquals("1d 01h 01m 03s",second.total());
    }
    @Test void rejectsProfileThatPredatesTheLatestConnection() {
        assertThrows(IllegalArgumentException.class,()->ProfileTimes.of(profile,10001L,20000));
    }
}
