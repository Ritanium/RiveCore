package dev.rive.check;

import dev.rive.api.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Private staging fixture. Requires all modules, a fresh database and the bootstrap described in DeveloperAPI.md. */
public final class ServiceCheck extends JavaPlugin implements Listener {
    private AutoCloseable subscription;
    private volatile boolean grantObserved;
    private volatile boolean profileObserved;
    private <T> T require(Class<T> type) {
        return Objects.requireNonNull(Bukkit.getServicesManager().load(type),type.getName());
    }
    // Test-only observer. Measure the complete set of effective Paper permissions without issuing
    // commands every tick or changing the server's command rate limits.
    private void observePermissions() {
        Set<String> previous=new HashSet<>();
        Bukkit.getScheduler().runTaskTimer(this,()->{
            var allowed=new TreeSet<String>();
            for (var player:Bukkit.getOnlinePlayers())
                if (player.hasPermission("rivecore.admin.status")) allowed.add(player.getName());
            if (!allowed.equals(previous)) {
                previous.clear();
                previous.addAll(allowed);
                getLogger().info("Status allowed ["+String.join(",",allowed)+"]");
            }
        },1,1);
    }
    @Override public void onEnable() {
        if ("permission-load".equals(System.getenv("RIVE_TEST_SCENARIO"))) {
            observePermissions();
            return;
        }
        Bukkit.getPluginManager().registerEvents(this,this);
        Bukkit.getScheduler().runTaskTimer(this,task->{
            var api=Bukkit.getServicesManager().load(RiveAPI.class);
            if (api==null) return;
            task.cancel();
            for(var type:List.of(ProfileService.class,PermissionService.class,RankService.class,GrantService.class,
                    PunishmentService.class,EconomyService.class,StaffService.class,ReportService.class,NetworkService.class,
                    ChatService.class,TagService.class,AuditService.class)) require(type);
            subscription=api.subscribe(change->{
                if (change.action().equals("grant.create")) grantObserved=!Bukkit.isPrimaryThread();
                if (change.action().equals("profile.load")) profileObserved=!Bukkit.isPrimaryThread();
                if (change.action().endsWith(".expire") || change.action().startsWith("network.") ||
                        change.action().startsWith("vanish.")) getLogger().info("Observed "+change.action());
            });
            getLogger().info("Discovered all 13 services");
        },1,10);
    }
    private static void check(boolean state) {
        if (!state) throw new IllegalStateException("Unexpected service result");
    }
    private static String attachmentState(org.bukkit.entity.Player player) {
        return (player.hasPermission("rivecheck.case.visible")?"1":"0")+
                (player.hasPermission("rivecheck.case.blocked")?"1":"0");
    }
    private void verifyRanks(UUID player,boolean online) {
        var api=require(RiveAPI.class);
        var ranks=require(RankService.class);
        var context=api.serverContext();
        check(context.equals(Map.of("server","local")));
        var offline=UUID.fromString("fa445202-7ae6-3f25-bde7-f95b62a28cb8");
        check(Bukkit.getPlayer(offline)==null);
        check(ranks.cachedPrimary(player,context).orElseThrow().id().equals("moderator"));
        check(ranks.cachedPresentation(player,context).orElseThrow().id().equals("vip"));
        var logger=getLogger();
        Bukkit.getScheduler().runTaskAsynchronously(this,()->{
            check(!Bukkit.isPrimaryThread());
            var inputs=List.of(player,offline,player);
            CompletableFuture.allOf(
                ranks.primary(player,context).thenAccept(rank->check(rank.hidden())).toCompletableFuture(),
                ranks.presentation(player,context).thenAccept(rank->check(rank.id().equals("vip"))).toCompletableFuture(),
                ranks.presentation(offline,context).thenAccept(rank->check(rank.id().equals("vip"))).toCompletableFuture(),
                ranks.presentations(inputs,context).thenAccept(rows->{
                    check(rows.size()==2);
                    for (var id:inputs) {
                        var rank=rows.get(id);
                        check(!rank.hidden() && rank.displayName().equals("Founding Member"));
                        check(ranks.cachedPresentation(id,context).orElseThrow().equals(rank));
                        check(ranks.cachedPrimary(id,Map.of("server","other")).orElseThrow().prefix().isEmpty());
                    }
                }).toCompletableFuture()
            ).whenComplete((done,error)->{
                if (error==null) logger.info(online?"Rank API online and offline passed":"Rank API after disconnect passed");
                else logger.log(Level.SEVERE,"Rank API verification failed",error);
            });
        });
    }
    @EventHandler public void joined(PlayerJoinEvent event) {
        if (!event.getPlayer().getName().equals("RiveTest")) return;
        var id=event.getPlayer().getUniqueId();
        if ("attachments".equals(System.getenv("RIVE_TEST_SCENARIO"))) {
            var player=event.getPlayer();
            var seen=new ArrayList<String>();
            String[] peerState={"offline"};
            Bukkit.getScheduler().runTaskTimer(this,task->{
                if (!player.isOnline()) {
                    task.cancel();
                    if (!seen.equals(List.of("00","10","11","10","00")))
                        getLogger().severe("Unexpected permission transitions "+seen);
                    else getLogger().info("Attachment transitions passed");
                    verifyRanks(id,false);
                    return;
                }
                var peer=Bukkit.getPlayerExact("SecondTest");
                String current=peer==null?"offline":attachmentState(peer);
                if (!current.equals(peerState[0])) {
                    peerState[0]=current;
                    getLogger().info("Peer state "+current);
                }
                String state=attachmentState(player);
                if (seen.isEmpty() || !seen.getLast().equals(state)) {
                    seen.add(state);
                    getLogger().info("Attachment state "+state);
                }
            },2L,4L);
            if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                Bukkit.getScheduler().runTaskLater(this,()->{
                    verifyRanks(id,true);
                    PlaceholderCheck.hiddenRank();
                    getLogger().info("Hidden rank presentation passed");
                },280L);
            }
            return;
        }
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI"))
            Bukkit.getScheduler().runTaskLater(this,()->{
                PlaceholderCheck.run();
                getLogger().info("Placeholder visibility passed");
            },260);
        Bukkit.getScheduler().runTaskLater(this,()->{
            check(grantObserved && profileObserved);
            check(require(ChatService.class).appearance(id).orElseThrow().displayName().equals("RiveTest"));
            check(require(TagService.class).tag(id).isEmpty());
            check(!require(StaffService.class).vanished(id));
            var context=require(RiveAPI.class).serverContext();
            var query=new AuditService.Query(AuditService.Field.SUBJECT,id.toString(),0,Long.MAX_VALUE,20);
            var logger=getLogger();
            CompletableFuture.allOf(
                require(RiveAPI.class).profiles().find(id).thenAccept(p->check(p.orElseThrow().id().equals(id))).toCompletableFuture(),
                require(RankService.class).primary(id,context).thenAccept(r->check(r.id().equals("vip"))).toCompletableFuture(),
                require(GrantService.class).historyOfGrants(id).thenAccept(rows->check(rows.getFirst().rank().equals("vip"))).toCompletableFuture(),
                require(AuditService.class).search(query).thenAccept(rows->check(rows.stream().anyMatch(r->r.action().equals("grant.create")))).toCompletableFuture()
            ).whenComplete((ok,err)->{
                if(err==null) logger.info("Service reads and callback passed");
                else logger.log(Level.SEVERE,"Service reads failed",err);
            });
        },40);
    }
    @Override public void onDisable() {
        if(subscription!=null) try {subscription.close();}
        catch(Exception error) {getLogger().log(Level.WARNING,"Cannot unsubscribe",error);}
    }
}
