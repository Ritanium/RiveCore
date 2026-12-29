package dev.rive.paper;

import dev.rive.common.Escalation;
import dev.rive.common.Inputs;
import java.util.*;
import org.bukkit.configuration.ConfigurationSection;

final class EscalationRules {
    private EscalationRules() { throw new AssertionError(); }

    static Map<String,Escalation> load(ConfigurationSection config) {
        if (!config.contains("escalation")) return Map.of();
        var section=config.getConfigurationSection("escalation");
        if (section==null || section.getKeys(false).size()>100) throw new IllegalArgumentException("escalation");
        var rules=new TreeMap<String,Escalation>();
        for (String name:section.getKeys(false)) {
            try {
                var rule=section.getConfigurationSection(name);
                if (rule==null || !rule.getKeys(false).equals(Set.of("window","steps"))
                        || !config.isString("templates."+name) || !rule.isString("window"))
                    throw new IllegalArgumentException("invalid");
                var steps=rule.getList("steps");
                if (steps==null || steps.stream().anyMatch(v -> !(v instanceof String)))
                    throw new IllegalArgumentException("invalid");
                var actions=rule.getStringList("steps").stream().map(Escalation.Step::parse).toList();
                rules.put(name,new Escalation(name,config.getString("templates."+name,""),
                        Inputs.until(rule.getString("window",""),0),actions));
            } catch (RuntimeException failure) {
                throw new IllegalArgumentException("Invalid escalation."+name+" in punishments.yml",failure);
            }
        }
        return Collections.unmodifiableMap(rules);
    }
}
