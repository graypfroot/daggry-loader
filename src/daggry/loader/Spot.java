package daggry.loader;

import daggry.api.Block;
import daggry.api.Data;
import daggry.api.PlacedBlock;
import daggry.api.Slots;

import com.google.gson.JsonObject;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

final class Spot implements PlacedBlock {
    private final LoadedMod mod;
    private final ServerLevel level;
    private final BlockPos at;
    private final BlockState was;
    private final JsonObject left;
    private Box last;
    Boolean edge;

    Spot(LoadedMod mod, ServerLevel level, BlockPos at, BlockState was, JsonObject left) {
        this.mod = mod;
        this.level = level;
        this.at = at.immutable();
        this.was = was;
        this.left = left;
    }

    static Spot at(LoadedMod mod, ServerLevel level, BlockPos at) {
        return new Spot(mod, level, at, level.getBlockState(at), null);
    }

    static BlockStateParser.BlockResult read(String block) {
        StringReader from = new StringReader(ModRecipe.full(block));
        String why = "can't read what's behind ]";
        try {
            var found = BlockStateParser.parseForBlock(Bits.blocks(), from, false);
            if (!from.canRead()) return found;
        } catch (CommandSyntaxException error) {
            why = error.getRawMessage().getString();
        }
        throw new IllegalArgumentException("\"" + block + "\": " + why);
    }

    private boolean closed() {
        return level.getServer() != Live.current();
    }

    private BlockState now() {
        BlockState now = left != null || closed() ? was : level.getBlockState(at);
        return now.getBlock() == was.getBlock() ? now : was;
    }

    @Override
    public String id() {
        String id = Bits.id(was.getBlock());
        return id.equals("minecraft:cave_air") ? "minecraft:air" : id;
    }

    @Override
    public boolean is(String block) {
        int open = block.indexOf('[');
        boolean group = block.startsWith("#");
        String name = open < 0 ? block : block.substring(0, open);
        if (!(group ? Groups.in(BuiltInRegistries.BLOCK, was.getBlock(), name, "blocks") : PlacedBlock.super.is(name))) return false;
        if (open < 0) return true;
        BlockState now = now();
        try {
            return read(group ? Bits.id(was.getBlock()) + block.substring(open) : block).properties().entrySet().stream().allMatch(one -> now.getValue(one.getKey()).equals(one.getValue()));
        } catch (IllegalArgumentException wrong) {
            if (!group) throw wrong;
            Groups.tell(block, wrong.getMessage());
            return false;
        }
    }

    @Override
    public String state() {
        return Body.state(now());
    }

    @Override
    public void state(String state) {
        Body body = Body.of(was);
        if (body == null) throw new IllegalArgumentException("state() doesn't work on " + id() + ", use world.set(place, \"" + id().substring(id().startsWith("minecraft:") ? 10 : 0) + "[...]\")");
        List<String> wanted = body.block.get("states");
        if (body.states == null && wanted == null) throw new IllegalArgumentException(id() + " has no states()");
        boolean known = body.states != null && body.states.getPossibleValues().contains(state);
        if (!known && (wanted == null || !wanted.contains(state))) throw new IllegalArgumentException(id() + " has no state called " + state + ", only " + ModBlock.list(wanted == null ? body.states.getPossibleValues() : wanted));
        BlockState now = now();
        if (!known || left != null || closed() || now.getValue(body.states).equals(state) || level.getBlockState(at) != now) return;
        level.setBlock(at, now.setValue(body.states, state), 3);
    }

    @Override
    public boolean powered() {
        return edge != null ? edge : !was.isAir() && !closed() && Spots.signal(level, at, was);
    }

    @Override
    public Data data() {
        ModBlock block = Body.block(was);
        if (block == null || !block.mod.id.equals(mod.id)) throw new IllegalArgumentException("data() only works on blocks from this mod, not " + id());
        BlockPos base = Body.upper(was) ? at.below() : at;
        return new Kept() {
            @Override
            JsonObject values(boolean make) {
                JsonObject all = left != null ? left : closed() ? null : Spots.saved(level, base, was.getBlock(), make);
                if (all == null) return new JsonObject();
                if (make && !all.has("data")) all.add("data", new JsonObject());
                return all.has("data") ? all.getAsJsonObject("data") : new JsonObject();
            }

            @Override
            void changed() {
                if (left == null && !closed()) Bits.unsaved(level.getChunkAt(base));
            }
        };
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Spot spot ? spot.level == level && spot.at.equals(at) && spot.was.getBlock() == was.getBlock() : other instanceof Block block && block.is(this);
    }

    @Override
    public int hashCode() {
        return id().hashCode();
    }

    @Override
    public String toString() {
        return id();
    }

    private Box last() {
        ModMenu look = Body.block(was).inside;
        if (last == null) last = new Box(look == null ? 0 : look.slots(), look, left.getAsJsonObject("slots"), () -> {});
        return last.gone ? null : last;
    }

    void spill() {
        if (last != null || left.has("slots")) Spots.spill(level, at, id(), last());
    }

    @Override
    public Slots slots() {
        ModBlock block = Body.block(was);
        if (block == null || !block.mod.id.equals(mod.id)) throw new IllegalArgumentException("slots() only works on blocks from this mod, not " + id());
        if (block.inside == null) throw new IllegalArgumentException(id() + " has no slots()");
        BlockPos base = Body.upper(was) ? at.below() : at;
        return new Held(() -> left != null ? last() : closed() || level.getBlockState(base).getBlock() != was.getBlock() ? null : Spots.box(level, base), null);
    }
}
