package dev.rive.paper;

import java.util.*;
import java.util.concurrent.*;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

/** Load all chunks touched by the standing player's footprint before inspecting blocks. */
final class Landing {
    private static final double RADIUS=0.31;
    private Landing() { throw new AssertionError(); }

    static int first(double position) { return (int)Math.floor(position-RADIUS)>>4; }
    static int last(double position) { return (int)Math.floor(position+RADIUS)>>4; }
    static int head(double feet) { return (int)Math.floor(Math.nextDown(feet+1.8)); }

    static CompletableFuture<Void> load(Location to,boolean generate) {
        to.checkFinite();
        World world=to.getWorld();
        if (world==null || Math.abs(to.getX())>29999980 || Math.abs(to.getZ())>29999980
                || !world.getWorldBorder().isInside(to)) throw new IllegalArgumentException("unsafe");
        var chunks=new ArrayList<CompletableFuture<Chunk>>(4);
        for (int x=first(to.getX());x<=last(to.getX());x++)
            for (int z=first(to.getZ());z<=last(to.getZ());z++)
                chunks.add(world.getChunkAtAsync(x,z,generate));
        return CompletableFuture.allOf(chunks.toArray(CompletableFuture[]::new)).orTimeout(10,TimeUnit.SECONDS)
                .thenRun(() -> {
                    if (chunks.stream().anyMatch(f -> f.getNow(null)==null)) throw new IllegalArgumentException("unsafe");
                });
    }

    static boolean loaded(Location to) {
        var world=to.getWorld();
        if (world==null || org.bukkit.Bukkit.getWorld(world.getUID())!=world) return false;
        for (int x=first(to.getX());x<=last(to.getX());x++)
            for (int z=first(to.getZ());z<=last(to.getZ());z++)
                if (!world.isChunkLoaded(x,z)) return false;
        return true;
    }

    static boolean safe(Location to,Set<String> unsafe) {
        World world=to.getWorld();
        if (!loaded(to) || to.getY()<world.getMinHeight()+1 || to.getY()+1.8>world.getMaxHeight()) return false;
        for (double dx:new double[]{-RADIUS,RADIUS}) for (double dz:new double[]{-RADIUS,RADIUS}) {
            Location corner=to.clone().add(dx,0,dz);
            if (!world.getWorldBorder().isInside(corner)) return false;
            Block feet=corner.getBlock();
            for (int dy=-1;dy<=head(to.getY())-feet.getY();dy++) {
                Block block=feet.getRelative(0,dy,0);
                if (unsafe.contains(block.getType().name()) || block.isLiquid()) return false;
                if (dy<0) {
                    if (!block.getType().isSolid() || block.isPassable() || block.getBoundingBox().getMaxY()>to.getY())
                        return false;
                } else if (!block.isPassable()) return false;
            }
        }
        return true;
    }
}
