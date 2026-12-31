package dev.rive.paper;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Only immutable command metadata crosses onto the file worker. */
final class CommandReference {
    record Command(String module,String label,String usage,List<String> aliases,String node,Set<String> registered) {
        Command {
            aliases=List.copyOf(aliases);
            registered=Set.copyOf(registered);
        }
    }
    private final SortedMap<String,Command> entries=new TreeMap<>();
    private final SortedMap<String,SortedSet<String>> permissions=new TreeMap<>();
    void add(Command command) {
        if (entries.putIfAbsent(command.label,command)!=null) throw new IllegalArgumentException("duplicate");
        if (!command.node.isEmpty()) permission(command.node,"/"+command.label);
        if (Set.of("profile","seen","whois","playtime","transactions","balance").contains(command.label))
            permission(command.node+".others","/"+command.label+" for another account");
        if (command.label.equals("socialspy")) permission(command.node,"Receive monitored messages");
        if (command.label.equals("profile")) {
            permission(command.node+".names.others","View another account's username history with /profile --menu");
            permission(command.node+".sessions.others","View another account's completed sessions with /profile --menu");
        }
    }
    void permission(String key,String purpose) {
        permissions.computeIfAbsent(key,k->new TreeSet<>()).add(purpose);
    }
    CommandReference() {
        for (String node:dev.rive.common.ProxyPermissions.NODES)
            permission(node,"Velocity bridge "+dev.rive.common.ProxyPermissions.command(node));
        permission("rivecore.admin.status","/rivecore status, diagnostics, debug");
        permission("rivecore.admin.reload","/rivecore reload");
        permission("rivecore.admin.editor","Open a configured web editor");
        permission("rivecore.policy.root","Edit ranks and rules or write through the panel");
        permission("rivecore.immunity","Protect an account against guarded staff actions");
        permission("rivecore.rank.manage","Manage ranks through the panel");
        permission("rivecore.grant.manage","Issue and revoke grants");
        permission("rivecore.grant.assign.<rank>","Delegate a lower rank on this server");
        permission("rivecore.economy.admin","Adjust another account");
        permission("rivecore.home.limit.<number>","Home tier defined in teleportation.yml");
        permission("rivecore.bypass.teleport","Skip teleport wait, cooldown and combat lock");
        permission("rivecore.bypass.chatfilter","Skip configured chat filtering");
        permission("rivecore.kit.<kit>","List or claim a kit");
        permission("rivecore.tag.<tag>","Select and display a tag");
        permission("rivecore.cosmetic.<effect>","Select and display a cosmetic");
        permission("rivecore.punishment.silent","Issue a silent sanction");
        for (var kind:List.of("ban","ipban","blacklist","mute","shadowmute","warn","kick","restrict",
                "unban","unmute","unrestrict","unblacklist","evidence"))
            permission("rivecore.punishment."+kind,"Moderation authority");
        permission("rivecore.command.reports","Receive report alerts");
        permission("rivecore.command.claimreport","Claim through the panel");
        permission("rivecore.command.assignreport","Assign through the panel");
        permission("rivecore.command.closereport","Resolve through the panel");
        permission("rivecore.staff.mode","Start and retain staff duty");
        permission("rivecore.staff.vanish","Retain vanish");
        permission("rivecore.staff.vanish.see","See vanished players");
        for (var channel:List.of("chat","adminchat","managementchat","builderchat"))
            permission("rivecore.staff."+channel,"Receive channel messages");
        permission("rivecore.command.namecolor","Display name colour");
        permission("rivecore.command.chatcolor","Display chat colour");
        permission("rivecore.command.discord","Confirm Discord requests");
        permission("rivecore.discord.moderate","Confirm Discord moderation");
    }
    private static String code(String value) {
        if (value.isEmpty()) return "—";
        return "`"+value.replaceAll("[\\p{Cntrl}`]+"," ").replace("|","\\|")+"`";
    }
    String render() {
        var output=new StringBuilder("# RiveCore command and permission reference\n\n")
                .append("Generated at Paper registration. Changes to this file are overwritten. ")
                .append("The ").append(entries.size()).append(" entries below reflect enabled features and configured overrides. ")
                .append("Use the registered namespaced label if another plugin owns a short label. ")
                .append("A public entry may still require a player or permission for specific actions.\n\n")
                .append("| Usage | Module | Configured aliases | Short label registered | Entry permission |\n")
                .append("|---|---|---|---|---|\n");
        for (var c:entries.values()) {
            output.append("| ").append(code("/"+c.usage)).append(" | ").append(code(c.module)).append(" | ")
                    .append(code(String.join(", ",c.aliases))).append(" | ").append(c.registered.contains(c.label)?"Yes":"No")
                    .append(" | ").append(c.node.isEmpty()?"Public":code(c.node)).append(" |\n");
        }
        output.append("\n## Permission index\n\n")
                .append("Includes additional checks and feature-dependent permissions. Replace angle-bracket parameters with actual IDs. ")
                .append("A node alone does not bypass scope, rank, immunity or console restrictions. ")
                .append("The console alone can import, export, preview migrations and run the restricted sudo command. ")
                .append("Only a direct permanent unscoped user assignment enables root authority.\n\n")
                .append("| Permission | Use |\n|---|---|\n");
        permissions.forEach((node,purposes)->output.append("| ").append(code(node)).append(" | ")
                .append(code(String.join(", ",purposes))).append(" |\n"));
        return output.toString();
    }
    static void publish(Path folder,String contents) throws IOException {
        Path destination=folder.resolve("REFERENCE.md");
        if (Files.exists(destination,LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(destination,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Unsafe reference destination");
        Path draft=Files.createTempFile(folder,".reference-",".tmp");
        try {
            Files.writeString(draft,contents);
            try {
                Files.move(draft,destination,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(draft,destination,StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(draft);
        }
    }
}
