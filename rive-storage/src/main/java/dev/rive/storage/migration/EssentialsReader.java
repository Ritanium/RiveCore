package dev.rive.storage.migration;

import dev.rive.storage.Ledger;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.yaml.snakeyaml.*;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.*;
import org.yaml.snakeyaml.representer.Representer;

/** Only visits whitelisted scalar fields. In particular, never deserialize Bukkit objects. */
final class EssentialsReader {
    private EssentialsReader() { throw new AssertionError(); }
    static void read(Plan plan,byte[] bytes,String file,Migrations.Format format,String server,String currency) {
        if (bytes.length > 1024*1024) throw new IllegalArgumentException("YAML exceeds 1 MiB");
        var opts = new LoaderOptions();
        opts.setAllowDuplicateKeys(false);
        opts.setAllowRecursiveKeys(false);
        opts.setMaxAliasesForCollections(0);
        opts.setNestingDepthLimit(20);
        var dump = new DumperOptions();
        var yaml = new Yaml(new SafeConstructor(opts),new Representer(dump),dump,opts);
        Map<String,Node> root;
        try (var reader = new InputStreamReader(new ByteArrayInputStream(bytes),StandardCharsets.UTF_8.newDecoder())) {
            root = map(yaml.compose(reader));
        } catch (YAMLException | IOException ex) { throw new IllegalArgumentException("invalid YAML"); }
        String stem = file.substring(0,file.length()-4);
        if (format == Migrations.Format.WARP) {
            String label = root.containsKey("name") ? scalar(root.get("name")) : stem;
            plan.location(server,"warp",label,point(root));
            return;
        }
        UUID id = Plan.uuid(stem);
        if (root.containsKey("last-account-name")) plan.player(id,scalar(root.get("last-account-name")));
        if (root.containsKey("money")) plan.balance(id,currency,Ledger.parse(scalar(root.get("money"))));
        if (root.containsKey("homes")) {
            var homes = map(root.get("homes"));
            for (var entry : homes.entrySet()) {
                plan.validate("home",() -> plan.location(server,id.toString(),entry.getKey(),point(map(entry.getValue()))));
            }
        }
        if (plan.players.isEmpty() && plan.balances.isEmpty() && plan.locations.isEmpty())
            throw new IllegalArgumentException("no supported user fields");
        if (!Set.of("last-account-name","money","homes").containsAll(root.keySet()))
            plan.warn("Other EssentialsX user fields are excluded");
    }
    private static Map<String,Node> map(Node node) {
        if (!(node instanceof MappingNode mapping) || !node.getTag().equals(Tag.MAP))
            throw new IllegalArgumentException("expected YAML mapping");
        var result = new LinkedHashMap<String,Node>();
        for (var pair : mapping.getValue()) {
            String key = scalar(pair.getKeyNode());
            if (result.putIfAbsent(key,pair.getValueNode()) != null)
                throw new IllegalArgumentException("duplicate YAML key");
        }
        return result;
    }
    private static String scalar(Node node) {
        if (!(node instanceof ScalarNode value) || !Set.of(Tag.STR,Tag.INT,Tag.FLOAT,Tag.BOOL).contains(node.getTag()))
            throw new IllegalArgumentException("expected YAML scalar");
        return value.getValue();
    }
    private static Plan.Spot point(Map<String,Node> data) {
        return new Plan.Spot(Plan.uuid(scalar(data.get("world"))),
                Double.parseDouble(scalar(data.get("x"))),Double.parseDouble(scalar(data.get("y"))),
                Double.parseDouble(scalar(data.get("z"))),data.containsKey("yaw")?Float.parseFloat(scalar(data.get("yaw"))):0,
                data.containsKey("pitch")?Float.parseFloat(scalar(data.get("pitch"))):0);
    }
}
