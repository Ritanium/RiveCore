package dev.rive.storage.migration;

import com.google.gson.*;
import com.google.gson.stream.*;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

/** A bounded, strict UTF-8 reader. Reject duplicate keys before constructing a tree. */
final class SourceJson {
    static final int LIMIT = 16 * 1024 * 1024;
    private int tokens;
    private final JsonReader reader;

    private SourceJson(JsonReader reader) { this.reader = reader; }

    static byte[] bytes(InputStream input) throws IOException {
        var buffer = new BufferedInputStream(input);
        buffer.mark(2);
        boolean gzip = buffer.read() == 0x1f && buffer.read() == 0x8b;
        buffer.reset();
        try (var decoded = gzip ? new GZIPInputStream(buffer) : buffer) {
            byte[] bytes = decoded.readNBytes(LIMIT + 1);
            if (bytes.length > LIMIT) throw new IllegalArgumentException("input exceeds 16 MiB");
            return bytes;
        }
    }

    static JsonObject parse(byte[] bytes) throws IOException {
        try (var input = new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8.newDecoder());
             var reader = new JsonReader(input)) {
            reader.setStrictness(Strictness.STRICT);
            reader.setNestingLimit(24);
            var root = new SourceJson(reader).value();
            if (reader.peek() != JsonToken.END_DOCUMENT || !root.isJsonObject())
                throw new IllegalArgumentException("expected one JSON object");
            return root.getAsJsonObject();
        }
    }

    private JsonElement value() throws IOException {
        if (++tokens > 400_000) throw new IllegalArgumentException("too many JSON values");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (key.length() > 512) throw new IllegalArgumentException("oversized JSON key");
                    if (object.has(key)) throw new IllegalArgumentException("duplicate JSON key");
                    object.add(key, value());
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                var array = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) array.add(value());
                reader.endArray();
                yield array;
            }
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NUMBER -> {
                String number = reader.nextString();
                if (number.length() > 64) throw new IllegalArgumentException("invalid number");
                yield new JsonPrimitive(new BigDecimal(number));
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NULL -> { reader.nextNull(); yield JsonNull.INSTANCE; }
            default -> throw new IllegalArgumentException("missing JSON value");
        };
    }

    static JsonObject object(JsonElement element) {
        if (element == null || !element.isJsonObject()) throw new IllegalArgumentException("expected object");
        return element.getAsJsonObject();
    }
    static String string(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("expected string");
        return element.getAsString();
    }
    static boolean bool(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException("expected boolean");
        return element.getAsBoolean();
    }
    static long integer(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("expected integer");
        return element.getAsBigDecimal().longValueExact();
    }
}
