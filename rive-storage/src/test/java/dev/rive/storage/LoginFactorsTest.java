package dev.rive.storage;

import dev.rive.common.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.logging.Logger;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static dev.rive.storage.LoginFactors.Status.*;

class LoginFactorsTest {
    private final Actor actor=new Actor(UUID.randomUUID().toString(),"Moderator");
    private final byte[] reference="12345678901234567890".getBytes(StandardCharsets.US_ASCII);
    private final Clock time=Clock.fixed(Instant.ofEpochSecond(59),ZoneOffset.UTC);
    private Database db;
    @BeforeEach void start() {
        db=new Database(new Settings("test","jdbc:sqlite::memory:","","",1),Logger.getAnonymousLogger());
        db.open().join();
    }
    @AfterEach void close() {db.close();}
    @Test void rfc6238AndConcurrentReplay() {
        var factor=new Totp(reference,List.of());
        var attempts=new LoginFactors(db,time,5,30000);
        // Last six digits of the RFC SHA-1 test at Unix time 59.
        var first=attempts.check(actor,factor,"287082");
        var second=attempts.check(actor,factor,"287082");
        assertEquals(VERIFIED,first.join());
        assertEquals(REJECTED,second.join());
        assertEquals(REJECTED,attempts.check(actor,factor,"123").join());
        assertTrue(factor.verify("081804",1_111_111_109_000L,0).isPresent());
    }
    @Test void durableLockAndSingleUseRecovery() throws Exception {
        byte[] bytes=new byte[16];new SecureRandom().nextBytes(bytes);
        String recovery=HexFormat.of().formatHex(bytes);
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(recovery.getBytes(StandardCharsets.US_ASCII)));
        var factor=new Totp(reference,List.of(hash));
        var attempts=new LoginFactors(db,time,2,30000);
        assertEquals(REJECTED,attempts.check(actor,factor,"bad").join());
        assertEquals(LOCKED,attempts.check(actor,factor,"bad").join());
        assertEquals(LOCKED,new LoginFactors(db,time,2,30000).check(actor,factor,recovery).join());
        var later=new LoginFactors(db,Clock.offset(time,Duration.ofSeconds(31)),2,30000);
        assertEquals(VERIFIED,later.check(actor,factor,recovery).join());
        assertEquals(REJECTED,later.check(actor,factor,recovery).join());
        var audit=db.read(tx->tx.rows("SELECT reason,new_value FROM audit_logs",r->r.getString(1)+r.getString(2))).join();
        assertEquals(5,audit.size());
        assertFalse(audit.toString().contains(recovery));
        assertFalse(audit.toString().contains(hash));
    }
}
