package dev.rive.common;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class EnvelopeTest {
    @Test void rejectTamperingReplayAndStaleMessages() {
        var codec=new Envelope(UUID.randomUUID().toString());
        var message=new Envelope.Message(UUID.randomUUID(),10000,"hub","transfer","data");
        String frame=codec.sign(message);
        assertTrue(codec.verify(frame.replace("hub","world"),10000).isEmpty());
        assertTrue(codec.verify(frame,50000).isEmpty());
        assertEquals(message,codec.verify(frame,10000).orElseThrow());
        assertTrue(codec.verify(frame,10001).isEmpty());
        assertTrue(codec.verify("invalid",10000).isEmpty());
    }
}
