package daggry.loader;

import daggry.api.Data;
import daggry.api.Place;
import daggry.api.Player;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.Prediction;
import net.minecraft.world.level.Level;

import java.util.Set;

record Person(LoadedMod mod, net.minecraft.world.entity.player.Player real) implements Player {
    @Override
    public String name() {
        return real.getPlainTextName();
    }

    @Override
    public void tell(String text) {
        real.sendSystemMessage(Component.literal(text));
    }

    @Override
    public void give(String item, int count) {
        Items.each(item, count, stack -> {
            if (!real.getInventory().add(stack)) real.drop(stack, false, Prediction.SERVER_ONLY);
        });
    }

    @Override
    public Place place() {
        return new Place(real.level().dimension().identifier().toString(), real.getX(), real.getY(), real.getZ(), real.getYRot(), real.getXRot());
    }

    @Override
    public void teleport(Place to) {
        ServerPlayer player = (ServerPlayer) real;
        Identifier id = Identifier.tryParse(to.world());
        ServerLevel world = id == null ? null : player.level().getServer().getLevel(ResourceKey.create(Registries.DIMENSION, id));
        if (world == null) throw new IllegalArgumentException("no world called " + to.world());
        Saves.check(to);
        if (!Level.isInSpawnableBounds(BlockPos.containing(to.x(), to.y(), to.z()))) throw new IllegalArgumentException("can't teleport that far, " + to.x() + " " + to.y() + " " + to.z());
        player.teleportTo(world, to.x(), to.y(), to.z(), Set.of(), Mth.wrapDegrees(to.yaw()), Mth.wrapDegrees(to.pitch()), true);
        player.resetFallDistance();
    }

    @Override
    public Data data() {
        return Saves.of(mod, real.getUUID().toString());
    }
}
