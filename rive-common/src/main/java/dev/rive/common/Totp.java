package dev.rive.common;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** RFC 6238, SHA-1, six digits, thirty-second intervals. Secret material never appears in toString. */
public final class Totp {
    private final SecretKeySpec key;
    private final Set<String> recoveryHashes;
    public Totp(byte[] secret,Collection<String> recoveryHashes) {
        if (secret.length<20 || recoveryHashes.stream().anyMatch(h->!h.matches("[a-f0-9]{64}")))
            throw new IllegalArgumentException("security");
        key=new SecretKeySpec(secret,"HmacSHA1");
        this.recoveryHashes=Set.copyOf(recoveryHashes);
    }
    public OptionalLong verify(String input,long now,long lastUsed) {
        if (!input.matches("[0-9]{6}")) return OptionalLong.empty();
        try {
            var mac=Mac.getInstance(key.getAlgorithm());
            mac.init(key);
            long step=now/30000;
            long matched=-1;
            for (long n=step-1;n<=step+1;n++) {
                byte[] digest=mac.doFinal(ByteBuffer.allocate(8).putLong(n).array());
                int offset=digest[digest.length-1]&15;
                int code=(ByteBuffer.wrap(digest).getInt(offset)&Integer.MAX_VALUE)%1_000_000;
                byte[] expected=String.format(Locale.ROOT,"%06d",code).getBytes(StandardCharsets.US_ASCII);
                if (MessageDigest.isEqual(expected,input.getBytes(StandardCharsets.US_ASCII)) && n>lastUsed) matched=n;
            }
            return matched<0?OptionalLong.empty():OptionalLong.of(matched);
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
    /** Recovery values are independently generated, uniformly random 128-bit hex strings. */
    public Optional<String> recovery(String input) {
        if (!input.matches("[0-9a-f]{32}")) return Optional.empty();
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.US_ASCII));
            String hash=HexFormat.of().formatHex(digest);
            return recoveryHashes.contains(hash)?Optional.of(hash):Optional.empty();
        } catch (NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
    }
}
