package dev.rive.paper;

import dev.rive.api.ProfileService.Profile;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;

/** History stays bound to the selected UUID. A general profile lookup never grants history access. */
final class ProfileHistory {
    private final RiveCore app;
    private final Routes.Call call;
    private final Profile account;
    private final Identity.Named identity;
    private final boolean self;
    private final Runnable back;

    ProfileHistory(RiveCore app,Routes.Call call,Profile account,Identity.Named identity,Runnable back) {
        this.app=app;
        this.call=call;
        this.account=account;
        this.identity=identity;
        this.back=back;
        self=call.player().getUniqueId().equals(account.id());
    }

    private boolean allowed(String section) {
        String node=call.entry.node();
        return app.cfg.root.getBoolean("profile-history."+section,true)
                && (self || call.can(node+".others") && call.can(node+"."+section+".others"));
    }

    private void guard(String section) {
        if (!allowed(section)) throw new IllegalArgumentException("denied");
        var online=Bukkit.getPlayer(account.id());
        if (online!=null && !call.visible(online)) throw new IllegalArgumentException("unknown");
    }

    Menus.ProfileActions actions(Runnable browse) {
        return new Menus.ProfileActions(back,browse,allowed("names")?this::names:null,
                allowed("sessions")?this::sessions:null);
    }

    private <T> void show(String section,Supplier<? extends CompletionStage<List<T>>> load,
                          Predicate<T> retained,Function<T,String> search,Function<T,Menus.Card> render) {
        guard(section);
        String key="profile-"+section;
        var rows=load.get();
        if (!self) rows=app.audit.read(call.actor(),account.id(),key,rows);
        app.menus.load(call,key,rows,entries->app.menus.cards(call,key,entries,search,retained,
                ()->guard(section),render,back));
    }

    private static String time(long value) {return Instant.ofEpochMilli(value).toString();}

    private void names() {
        show("names",()->app.profiles.names(account.id()),app.profiles::retained,
                row->row.name()+" "+time(row.recorded()),
                row->new Menus.Card("profile-log.name","offline",TagResolver.resolver(
                        Placeholder.component("account",identity.display(app.identity)),
                        Placeholder.component("name",Identity.formatted(identity.rank(),row.name())),
                        Placeholder.unparsed("recorded",time(row.recorded()))),null));
    }

    private void sessions() {
        show("sessions",()->app.profiles.completedSessions(account.id()),app.profiles::retained,
                row->row.server()+" "+time(row.started())+" "+time(row.ended()),
                row->new Menus.Card("profile-log.session","dates",TagResolver.resolver(
                        Placeholder.component("account",identity.display(app.identity)),
                        Placeholder.unparsed("server",row.server()),
                        Placeholder.unparsed("start",time(row.started())),
                        Placeholder.unparsed("end",time(row.ended())),
                        Placeholder.unparsed("duration",ProfileTimes.format(Math.max(0,row.ended()-row.started())))),null));
    }
}
