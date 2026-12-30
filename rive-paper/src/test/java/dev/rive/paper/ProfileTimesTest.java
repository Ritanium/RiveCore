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
    @Test void rejectsProfileThatPredatesTheLatestConnection() {
        assertThrows(IllegalArgumentException.class,()->ProfileTimes.of(profile,10001L,20000));
    }
}
