package dev.rive.paper;

import java.util.*;
import java.util.concurrent.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatRulesTest {
    private YamlConfiguration config() {
        var cfg=new YamlConfiguration();
        cfg.set("max-length",240);
        cfg.set("max-uppercase-percent",80);
        cfg.set("duplicates-ms",15000);
        cfg.set("burst-limit",3);
        cfg.set("blocked-words",List.of("block."));
        cfg.set("filters",List.of("https?://"));
        return cfg;
    }
    @Test void duplicateCheckSpansOtherMessagesAndNormalizesOnlyTheComparison() {
        var window=new ChatRules(config()).new Window();
        assertTrue(window.accept("Hello world",100,0));
        assertTrue(window.accept("second",200,0));
        assertFalse(window.accept("  hELLo     world  ",300,0));
        assertFalse(window.accept("he\u200Bllo world",400,0));
        assertFalse(window.accept("Ｈello world",500,0));
        assertTrue(window.accept("hello world",15100,0));
    }
    @Test void rateAndFilterRejectionsDoNotConsumeAdditionalQuota() {
        var window=new ChatRules(config()).new Window();
        assertFalse(window.accept("https://example.invalid",1,100));
        assertFalse(window.accept("BLOCK.",2,100));
        assertFalse(window.accept("THIS IS A TEST",3,100));
        assertTrue(new ChatRules(config()).new Window().accept("FPS 120 ...",3,100));
        assertFalse(window.accept("x".repeat(241),4,100));
        assertTrue(window.accept("block!",5,100));
        assertFalse(window.accept("again",104,100));
        assertTrue(window.accept("again",105,100));
        assertTrue(window.accept("third",205,100));
        assertFalse(window.accept("fourth",305,100));
        assertTrue(window.accept("fourth",5005,100));
    }
    @Test void concurrentMessagesShareAnAtomicPerPlayerWindow() {
        var rules=new ChatRules(config());
        var window=rules.new Window();
        try (var tasks=Executors.newFixedThreadPool(4)) {
            var attempts=new ArrayList<CompletableFuture<Boolean>>();
            for (int i=0;i<12;i++) attempts.add(CompletableFuture.supplyAsync(()->window.accept("same",5,0),tasks));
            assertEquals(1,attempts.stream().filter(CompletableFuture::join).count());
        }
        assertTrue(rules.new Window().accept("same",5,0));
    }
    @Test void mentionsUseWholeNamesAndIgnoreEmailAndCase() {
        var names=ChatRules.mentions("ask @RiveTest or @another_name, a@b.example @thisIsWayTooLongName");
        assertEquals(2,names.size());
        assertTrue(names.contains("rivetest"));
        assertFalse(names.contains("rive"));
    }
    @Test void spyShowsOnlyTheConfiguredCommandLabel() {
        var labels=Set.of("spawn","home");
        assertEquals("home",CommandSpy.label("/rivecore:HOME private place",labels));
        assertEquals("spawn",CommandSpy.label("/spawn",labels));
        for (String text:List.of("/msg name private","/other:home secret","/home-other arg","/ home value","/login code"))
            assertEquals("",CommandSpy.label(text,labels));
    }
}
