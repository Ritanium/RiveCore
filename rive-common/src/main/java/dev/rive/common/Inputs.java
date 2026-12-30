package dev.rive.common;

import java.math.*;
import java.util.*;
import java.util.regex.Pattern;

public final class Inputs {
    private Inputs() { throw new AssertionError(); }
    private static final Pattern NODE = Pattern.compile("(?:[a-zA-Z0-9_:-]+\\.)*(?:[a-zA-Z0-9_:-]+|\\*)");
    private static final Pattern DURATION = Pattern.compile("([1-9][0-9]{0,8})([smhdwy])");
    public static long until(String value, long from) {
        if (value.equals("permanent")) return Long.MAX_VALUE;
        var m = DURATION.matcher(value);
        if (!m.matches()) throw new IllegalArgumentException("duration");
        long unit = switch (m.group(2)) {
            case "s" -> 1;
            case "m" -> 60;
            case "h" -> 3600;
            case "d" -> 86400;
            case "w" -> 604800;
            default -> 31536000;
        };
        return Math.addExact(from, Math.multiplyExact(Long.parseLong(m.group(1)), unit * 1000));
    }
    public static String name(String s) {
        if (!s.matches("[a-zA-Z0-9_-]{1,48}")) throw new IllegalArgumentException("invalid");
        return s.toLowerCase(Locale.ROOT);
    }
    public static String accountId(String value) {
        String id = UUID.fromString(value).toString();
        if (!id.equalsIgnoreCase(value)) throw new IllegalArgumentException("invalid");
        return id;
    }
    public static Set<String> protectedIds(Collection<?> values) {
        var ids = new TreeSet<String>();
        for (Object raw : values) {
            if (!(raw instanceof String value)) throw new IllegalArgumentException("invalid");
            ids.add(accountId(value));
        }
        return Collections.unmodifiableSet(ids);
    }
    public static String commandNode(Object raw) {
        if (!(raw instanceof String value) || value.contains("*")) throw new IllegalArgumentException("invalid");
        return node(value);
    }
    static boolean validNode(String s) {
        return s.length()<=160 && NODE.matcher(s).matches();
    }
    public static String node(String s) {
        if (!validNode(s)) throw new IllegalArgumentException("invalid");
        return s.toLowerCase(Locale.ROOT);
    }
    public static String text(String s) {
        if (s.isBlank() || s.length()>500 || s.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("invalid");
        return s;
    }
    public static boolean bool(String s) {
        return switch (s) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("usage");
        };
    }
    public static SortedMap<String,String> contexts(String... parts) {
        var result = new TreeMap<String,String>();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            String[] kv = part.split("=", -1);
            if (kv.length != 2 || result.put(name(kv[0]),name(kv[1])) != null)
                throw new IllegalArgumentException("invalid");
        }
        if (encode(result).length()>220) throw new IllegalArgumentException("invalid");
        return Collections.unmodifiableSortedMap(result);
    }
    public static String encode(Map<String,String> map) {
        return String.join(",", new TreeMap<>(map).entrySet().stream().map(Object::toString).toList());
    }
}
