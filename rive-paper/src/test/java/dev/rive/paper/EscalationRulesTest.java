package dev.rive.paper;

import dev.rive.common.Escalation;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EscalationRulesTest {
    private static Map<String,Escalation> parse(String rules) throws Exception {
        var config=new YamlConfiguration();
        config.loadFromString("templates: {spam: Spam}\n"+rules);
        return EscalationRules.load(config);
    }

    @Test void oldConfigsStayOptInAndNewStepsAreTyped() throws Exception {
        assertTrue(parse("").isEmpty());
        assertTrue(parse("escalation: {}").isEmpty());
        var rule=parse("escalation: {spam: {window: 7d, steps: [warn, 'mute 10m', 'ban permanent']}}").get("spam");
        assertEquals(604800000,rule.window());
        assertEquals(new Escalation.Step("mute","10m"),rule.steps().get(1));
        assertEquals("rivecore.punishment.escalate.spam",rule.permission());
    }

    @Test void malformedRulesFailAtStartup() {
        for (String bad : new String[]{"[]","{missing: {window: 1d, steps: [warn]}}","{spam: {window: 1d, steps: []}}",
                "{spam: {window: permanent, steps: [warn]}}","{spam: {window: 1d, steps: [1]}}",
                "{spam: {window: 1d, steps: [mute]}}","{spam: {window: 1d, steps: ['kick 5s']}}",
                "{spam: {window: 1d, steps: ['ipban permanent']}}","{spam: {window: 1d, steps: [warn], extra: true}}"})
            assertThrows(IllegalArgumentException.class,() -> parse("escalation: "+bad),bad);
    }
}
