package dev.rive.paper;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LandingTest {
    @Test void footprintIncludesBothChunksOnEitherSideOfASeam() {
        assertEquals(-1,Landing.first(0));
        assertEquals(0,Landing.last(0));
        assertEquals(0,Landing.first(15.99));
        assertEquals(1,Landing.last(15.99));
        assertEquals(-2,Landing.first(-16));
        assertEquals(-1,Landing.last(-16));
        assertEquals(1,Landing.first(16.5));
        assertEquals(1,Landing.last(16.5));
    }
    @Test void fractionalAndNegativeCoordinatesIncludeThePlayersHead() {
        assertEquals(65,Landing.head(64));
        assertEquals(65,Landing.head(64.2));
        assertEquals(66,Landing.head(64.5));
        assertEquals(-59,Landing.head(-60));
        assertEquals(-58,Landing.head(-59.5));
    }
}
