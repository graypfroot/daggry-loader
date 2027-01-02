package daggry.loader;

import daggry.api.Place;
import daggry.api.Task;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

final class Live {
    private static volatile MinecraftServer server;
    static volatile boolean shared;

    static final class Clock implements Task {
        private final Runnable run;
        private final int ticks;
        private final boolean again;
        final boolean untilClosed;
        private int left;
        private boolean done;

        Clock(double seconds, boolean again, boolean untilClosed, Runnable run) {
            if (!(seconds >= 0) || seconds > 100_000_000) throw new IllegalArgumentException("can't wait " + seconds + " seconds");
            this.run = run;
            this.ticks = Math.max(1, (int) Math.round(seconds * 20));
            this.left = ticks;
            this.again = again;
            this.untilClosed = untilClosed;
        }

        @Override
        public void stop() {
            done = true;
        }
    }

    static void open(MinecraftServer opened) {
        server = opened;
        shared = false;
        Growing.plan(opened);
    }

    static void close() {
        server = null;
        shared = false;
        Events.close();
        Growing.changed();
        for (LoadedMod mod : Mods.all) mod.clocks.removeIf(clock -> clock.untilClosed);
    }

    static MinecraftServer current() {
        return server;
    }

    static MinecraftServer server() {
        MinecraftServer now = server;
        if (now == null) throw new IllegalStateException("that only works while a world is open");
        return now;
    }

    static void tick() {
        for (LoadedMod mod : Mods.all) {
            if (mod.off) continue;
            for (Runnable run : mod.ticks) mod.run("in onTick", run);
            clocks(mod);
        }
    }

    static void clocks(LoadedMod mod) {
        for (Clock clock : mod.clocks) {
            if (!clock.done && --clock.left <= 0) {
                clock.left = clock.ticks;
                if (!clock.again) clock.done = true;
                mod.run("in a timer", clock.run);
            }
            if (clock.done) mod.clocks.remove(clock);
        }
    }

    static ServerLevel level(String world) {
        ServerLevel level = Bits.level(server(), world);
        if (level == null) throw new IllegalArgumentException("no world called " + world);
        return level;
    }

    static BlockPos spot(Place place) {
        Saves.check(place);
        BlockPos at = BlockPos.containing(place.x(), place.y(), place.z());
        if (!Level.isInSpawnableBounds(at)) throw new IllegalArgumentException("that's too far away, " + place.x() + " " + place.y() + " " + place.z());
        return at;
    }

    static Place place(Level level, BlockPos at) {
        return new Place(Bits.name(level), at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
    }

    static void command(String command) {
        MinecraftServer server = server();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }
}
