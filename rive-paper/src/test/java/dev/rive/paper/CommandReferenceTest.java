package dev.rive.paper;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CommandReferenceTest {
    @Test void effectiveNodesAliasesAndConflictsMatchTheRegistration() {
        var ref=new CommandReference();
        ref.add(new CommandReference.Command("profiles","profile","profile [name|uuid]",List.of("who"),"site.profile",Set.of("rivecore:profile")));
        ref.add(new CommandReference.Command("core","rivecore","rivecore\n`help",List.of(),"",Set.of("rivecore")));
        ref.permission("rivecore.test","check");
        var report=ref.render();
        assertTrue(report.contains("`/profile [name\\|uuid]` | `profiles` | `who` | No | `site.profile`"));
        assertTrue(report.contains("`/rivecore help` | `core` | — | Yes | Public"));
        assertTrue(report.contains("`site.profile.others`"));
        assertTrue(report.contains("`site.profile.names.others`"));
        assertTrue(report.contains("`site.profile.sessions.others`"));
        assertTrue(report.contains("`rivecore.test`"));
        assertTrue(report.contains("`rivecore.grant.assign.<rank>`"));
        assertFalse(report.contains("rivecore.command.profile"));
        assertEquals(report,ref.render());
    }
    @Test void socialSpyUsesOnlyTheConfiguredCommandNodeWhenEnabled() {
        var ref=new CommandReference();
        assertFalse(ref.render().contains("Receive monitored messages"));
        ref.add(new CommandReference.Command("essentials","socialspy","socialspy",List.of(),"site.monitor",Set.of("socialspy")));
        var report=ref.render();
        assertTrue(report.contains("`site.monitor` | `/socialspy, Receive monitored messages`"));
        assertFalse(report.contains("rivecore.command.socialspy"));
    }
    @Test void replacesItsOwnFileAndRejectsANonFile(@TempDir Path folder) throws IOException {
        Path file=folder.resolve("REFERENCE.md");
        CommandReference.publish(folder,"first");
        CommandReference.publish(folder,"second");
        assertEquals("second",Files.readString(file));
        Files.delete(file);
        Files.createDirectory(file);
        assertThrows(IOException.class,()->CommandReference.publish(folder,"third"));
        try(var files=Files.list(folder)) { assertEquals(List.of(file),files.toList()); }
    }
}
