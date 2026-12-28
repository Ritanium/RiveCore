package dev.rive.storage.migration;

import dev.rive.common.*;
import dev.rive.storage.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LuckPermsTest {
    @TempDir Path directory;
    Database db;
    Migrations migrations;
    String fixture;
    @BeforeEach void start() throws IOException {
        db = new Database(new Settings("hub","jdbc:sqlite::memory:","","",2),Logger.getAnonymousLogger());
        db.open().join();
        var access = new Access(db,List.of());
        access.seed(Map.of("default",0),List.of("spawn.read")).join();
        access.edit(Actor.CONSOLE,"create","baseline","").join();
        migrations = new Migrations(db,directory);
        try (var stream = getClass().getResourceAsStream("/migration/luckperms.json")) {
            fixture = new String(Objects.requireNonNull(stream).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
        Files.writeString(directory.resolve("test.json"),fixture);
    }
    @AfterEach void stop() { migrations.close(); db.close(); }

    private Map<String,List<List<String>>> snapshot() {
        return db.read(tx -> {
            var data = new HashMap<String,List<List<String>>>();
            for (String table : List.of("players","username_history","ranks","rank_inheritance","permission_rules",
                    "rank_grants","imports","rive_lock","policy_revision","audit_logs"))
                data.put(table,tx.rows("SELECT * FROM "+table+" ORDER BY 1",row -> {
                    var values = new ArrayList<String>();
                    for (int i=1;i<=row.getMetaData().getColumnCount();i++) values.add(row.getString(i));
                    return values;
                }));
            return data;
        }).join();
    }
    @Test void jsonAndGzipLeaveAllStateUntouched() throws IOException {
        byte[] bytes = Files.readAllBytes(directory.resolve("test.json"));
        try (var out = new GZIPOutputStream(Files.newOutputStream(directory.resolve("compressed.json.gz")))) { out.write(bytes); }
        byte[] compressed = Files.readAllBytes(directory.resolve("compressed.json.gz"));
        var before = snapshot();
        var events = new ArrayList<Object>();
        db.subscribe(events::add);
        var report = migrations.preview("test.json").join();
        assertTrue(report.valid(),report.toString());
        assertEquals(Map.of("groups",2,"profiles",1,"permissions",2,"inheritance",1,"grants",1,"expired",1),report.counts());
        assertEquals(report,migrations.preview("compressed.json.gz").join());
        assertTrue(events.isEmpty());
        assertEquals(before,snapshot());
        assertArrayEquals(bytes,Files.readAllBytes(directory.resolve("test.json")));
        assertArrayEquals(compressed,Files.readAllBytes(directory.resolve("compressed.json.gz")));
    }
    @Test void confirmedCommitIsAuditedAndCannotBeReplayed() {
        var result = migrations.preview("test.json").join();
        var events = new ArrayList<dev.rive.api.RiveAPI.Change>();
        db.subscribe(events::add);
        assertEquals(result,migrations.apply("test.json",result.digest()).join());
        var user = UUID.fromString("229272dd-3f29-487a-9ea2-90a9865e4acd");
        var account = new Access(db,List.of()).account(user).join();
        long now = System.currentTimeMillis();
        assertTrue(account.at(Map.of("server","hub"),now).check("example.place").allowed());
        assertFalse(account.at(Map.of("server","hub","world","spawn"),now).check("example.place").allowed());
        assertFalse(account.at(Map.of("server","other"),now).check("example.place").allowed());
        assertEquals(1,events.size());
        var after = snapshot();
        assertEquals(2,after.get("audit_logs").size());
        assertEquals(1,after.get("imports").size());
        assertThrows(java.util.concurrent.CompletionException.class,()->migrations.apply("test.json",result.digest()).join());
        assertFalse(migrations.preview("test.json").join().valid());
        assertEquals(after,snapshot());
    }
    @Test void changedSourceOrPolicyForcesFreshReview() throws IOException {
        var result=migrations.preview("test.json").join();
        var before=snapshot();
        Files.writeString(directory.resolve("test.json"),fixture.replace("example.place","example.other"));
        assertThrows(java.util.concurrent.CompletionException.class,()->migrations.apply("test.json",result.digest()).join());
        assertEquals(before,snapshot());
        var changed=migrations.preview("test.json").join();
        new Access(db,List.of()).edit(Actor.CONSOLE,"create","later","").join();
        var next=snapshot();
        assertThrows(java.util.concurrent.CompletionException.class,()->migrations.apply("test.json",changed.digest()).join());
        assertEquals(next,snapshot());
    }
    @Test void preservesScopesAndExpiry() throws IOException {
        var plan = new Plan();
        new LuckPermsReader(plan,2000000).read(SourceJson.parse(fixture.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertTrue(plan.errors.isEmpty());
        var key = new Plan.Rule("user",plan.players.keySet().iterator().next().toString(),"example.place","server=hub,world=spawn");
        assertEquals(new Plan.Entry(false,4102444800000L),plan.rules.get(key));
        assertEquals("hub",plan.grants.keySet().iterator().next().scope());
        assertEquals(4102444800000L,plan.grants.values().iterator().next());
        assertEquals(120,plan.ranks.get("guide").weight());
        assertEquals("[Guide] ",plan.ranks.get("guide").prefix());
    }
    private void invalid(String json,String expected) throws IOException {
        Files.writeString(directory.resolve("bad.json"),json);
        var result=migrations.preview("bad.json").join();
        assertFalse(result.valid());
        assertTrue(result.errors().toString().contains(expected),result.toString());
    }
    @Test void duplicateAndScopedNodesFailClosed() throws IOException {
        var before = snapshot();
        invalid("{\"users\":{},\"users\":{}}","duplicate JSON key");
        invalid(fixture.replace("\"world\":\"spawn\"","\"world\":[\"spawn\",\"nether\"]"),"multi-valued context");
        invalid(fixture.replace("\"world\":\"spawn\"","\"region\":\"spawn\""),"unsupported context");
        invalid(fixture.replace("group.default","group.guide"),"cycle");
        invalid(fixture.replace("group.default","group.unknown"),"missing parent");
        invalid(fixture.replace("4102444800","9223372036854775807"),"overflowing");
        invalid(fixture.replace("example.place","rivecore.policy.root"),"console-only");
        invalid(fixture.replace("\"nodes\":[]","\"nodes\":[{\"key\":\"spawn.read\",\"value\":true}]"),"existing permission");
        invalid(fixture.replace("\"nodes\":[]","\"nodes\":[{\"key\":\"a\",\"value\":true},{\"key\":\"A\",\"value\":false}]"),"duplicate permission");
        assertEquals(before,snapshot());
    }
    @Test void rejectsUnreadableOrUnsafeInput() throws IOException {
        invalid("[]","one JSON object");
        invalid("{","invalid JSON");
        invalid(fixture+"{}","invalid JSON");
        assertFalse(migrations.preview("../test.json").join().valid());
        Files.write(directory.resolve("bad.json.gz"),new byte[]{31,-117,0});
        assertFalse(migrations.preview("bad.json.gz").join().valid());
    }
}
