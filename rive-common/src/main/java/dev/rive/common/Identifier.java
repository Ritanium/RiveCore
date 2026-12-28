package dev.rive.common;

import java.security.*;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

public final class Identifier {
    private Identifier() { throw new AssertionError(); }
    public static String sign(String key,byte[] bytes) {
        if (key==null || key.length()<32) throw new IllegalArgumentException("key");
        try {
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(bytes));
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
}
