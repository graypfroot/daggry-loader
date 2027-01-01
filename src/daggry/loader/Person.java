package daggry.loader;

import daggry.api.Data;
import daggry.api.Player;
import daggry.api.Thing;

import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

final class Person extends Being implements Player {
    private final ServerPlayer player;

    Person(LoadedMod mod, net.minecraft.world.entity.player.Player real) {
        super(mod, real);
        this.player = (ServerPlayer) real;
    }

    @Override
    public void tell(String text) {
        player.sendSystemMessage(Component.literal(text));
    }

    @Override
    public void hint(String text) {
        player.connection.send(new ClientboundSetActionBarTextPacket(Component.literal(text)));
    }

    @Override
    public void title(String big, String small) {
        player.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(small)));
        player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(big)));
    }

    @Override
    public void sound(String sound) {
        player.connection.send(new ClientboundSoundPacket(Bits.sound(sound), SoundSource.PLAYERS, player.getX(), player.getY(), player.getZ(), 1, 1, player.getRandom().nextLong()));
    }

    @Override
    public void give(String item, int count) {
        Items.each(item, count, stack -> {
            if (!player.getInventory().add(stack)) Bits.drop(player, stack);
        });
    }

    @Override
    public int count(String item) {
        Bits.item(item);
        String id = ModRecipe.full(item);
        int count = 0;
        Inventory all = player.getInventory();
        for (int i = 0; i < all.getContainerSize(); i++) {
            ItemStack stack = all.getItem(i);
            if (!stack.isEmpty() && Bits.id(stack).equals(id)) count += stack.getCount();
        }
        return count;
    }

    @Override
    public boolean take(String item, int count) {
        if (count < 1) throw new IllegalArgumentException("can't take " + count + " of " + item);
        if (count(item) < count) return false;
        String id = ModRecipe.full(item);
        Inventory all = player.getInventory();
        for (int i = 0; i < all.getContainerSize() && count > 0; i++) {
            ItemStack stack = all.getItem(i);
            if (stack.isEmpty() || !Bits.id(stack).equals(id)) continue;
            int now = Math.min(count, stack.getCount());
            stack.shrink(now);
            count -= now;
        }
        all.setChanged();
        return true;
    }

    @Override
    public Thing holding() {
        String id = Bits.id(player.getMainHandItem());
        return () -> id;
    }

    @Override
    public int food() {
        return player.getFoodData().getFoodLevel();
    }

    @Override
    public void food(int food) {
        if (food < 0 || food > 20) throw new IllegalArgumentException("food has to be 0 to 20, not " + food);
        player.getFoodData().setFoodLevel(food);
    }

    @Override
    public int levels() {
        return player.experienceLevel;
    }

    @Override
    public void giveXp(int points) {
        player.giveExperiencePoints(points);
    }

    @Override
    public String mode() {
        return player.gameMode.getGameModeForPlayer().getName();
    }

    @Override
    public void mode(String mode) {
        GameType type = GameType.byName(mode, null);
        if (type == null) throw new IllegalArgumentException("mode has to be survival, creative, adventure or spectator, not " + mode);
        player.setGameMode(type);
    }

    @Override
    public boolean sneaking() {
        return player.isShiftKeyDown();
    }

    @Override
    public boolean sprinting() {
        return player.isSprinting();
    }

    @Override
    public Data data() {
        return Saves.of(mod, player.getUUID().toString());
    }
}
