package daggry.loader;

import daggry.api.Data;
import daggry.api.Living;
import daggry.api.Place;
import daggry.api.Player;
import daggry.api.Thing;

import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import java.util.List;

final class Person extends Being implements Player {
    private static final List<EquipmentSlot> WORN = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);
    private ServerPlayer player;

    Person(LoadedMod mod, net.minecraft.world.entity.player.Player real) {
        super(mod, real);
        this.player = (ServerPlayer) real;
    }

    private ServerPlayer player() {
        MinecraftServer server = Live.current();
        ServerPlayer now = server == null ? null : server.getPlayerList().getPlayer(player.getUUID());
        if (now != null) player = now;
        return player;
    }

    @Override
    Entity real() {
        return player();
    }

    @Override
    boolean gone() {
        MinecraftServer server = Live.current();
        return server == null || server.getPlayerList().getPlayer(player.getUUID()) == null;
    }

    @Override
    public String uuid() {
        return player.getUUID().toString();
    }

    @Override
    public boolean online() {
        return !gone() && Events.here(player);
    }

    @Override
    public boolean canCheat() {
        return Bits.op(player());
    }

    @Override
    public void kick(String why) {
        if (gone()) return;
        if (Bits.host(player())) throw new IllegalStateException("can't kick " + name() + ", it's their world");
        player().connection.disconnect(Component.literal(why));
    }

    @Override
    public boolean canSend() {
        return !gone() && Hello.has(player.getUUID(), mod.id);
    }

    @Override
    public void send(String message, Object... values) {
        String packed = mod.pack(mod.screen.letters, message, values, "client.onReceive");
        if (packed != null && canSend()) player().connection.send(Wire.down("msg/" + mod.id + "/" + message + "/" + packed));
    }

    @Override
    public int ping() {
        return Track.ping(player());
    }

    @Override
    public Place saw(Living other) {
        Entity seen = ((Being) other).real();
        var box = Track.seen(player(), seen);
        return new Place(Bits.name(seen.level()), (box.minX + box.maxX) / 2, box.minY, (box.minZ + box.maxZ) / 2, seen.getYRot(), seen.getXRot());
    }

    @Override
    public void tell(String text) {
        if (gone()) return;
        player().sendSystemMessage(Component.literal(text));
    }

    @Override
    public void hint(String text) {
        if (gone()) return;
        player().connection.send(new ClientboundSetActionBarTextPacket(Component.literal(text)));
    }

    @Override
    public void title(String big, String small) {
        if (gone()) return;
        player().connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(small)));
        player().connection.send(new ClientboundSetTitleTextPacket(Component.literal(big)));
    }

    @Override
    public void bar(String text, double part, String color) {
        double full = Drawing.part(part);
        Colors.bar(color);
        ModItem.text("the text of a bar", text);
        if (!gone()) Shown.bar(mod, player(), text, full, color);
    }

    @Override
    public void hideBar() {
        if (!gone()) Shown.hideBar(mod, player());
    }

    @Override
    public void draw(String where, String text) {
        draw(where, Drawing.text(text));
    }

    @Override
    public void draw(String where, double part, String color) {
        draw(where, Drawing.bar(part, color));
    }

    private void draw(String where, Drawing what) {
        String place = Drawing.place(where);
        if (!gone()) Shown.draw(mod, player(), place, what);
    }

    @Override
    public void stopSound(String sound) {
        if (gone()) return;
        player().connection.send(new ClientboundStopSoundPacket(Bits.key(Noises.id(mod, sound)), null));
    }

    @Override
    public void music(String sound) {
        if (!gone()) tune(Noises.id(mod, sound));
    }

    @Override
    public void stopMusic() {
        if (!gone()) tune(null);
    }

    private void tune(String id) {
        Noises.music(mod, player.getUUID(), id);
        if (Hello.friend(player.getUUID())) player().connection.send(Wire.down(id == null ? "music" : "music/" + id.replace(':', '/')));
    }

    @Override
    public void open(daggry.api.Menu menu) {
        if (!gone()) Opened.open(player(), (ModMenu) menu, null);
    }

    @Override
    public void open(daggry.api.Menu menu, daggry.api.Slots slots) {
        if (!gone()) Opened.open(player(), (ModMenu) menu, ((Held) slots).all());
    }

    @Override
    public void open(String title, daggry.api.Slots slots) {
        if (slots.size() > 0) open(ModMenu.chest(mod, title, slots.size()), slots);
    }

    @Override
    public boolean open(daggry.api.Window window) {
        return !gone() && Windows.show(player(), (ModWindow) window);
    }

    @Override
    public boolean ask(String question, java.util.function.Consumer<String> answer) {
        ModWindow window = new ModWindow(mod, ModItem.text("the question", question));
        window.asks = true;
        return open(window.input("answer", "").button("OK", e -> answer.accept(e.text("answer"))));
    }

    @Override
    public void close() {
        if (gone()) return;
        Windows.close(player());
        if (player().containerMenu != player().inventoryMenu) player().closeContainer();
    }

    @Override
    public daggry.api.Slots slots(String name, int size) {
        return new Held(Saves.box(mod, player.getUUID().toString(), ModItem.given(name, ModMenu.NAMELESS), size), null);
    }

    @Override
    public void sound(String sound, double volume, double pitch) {
        if (gone()) return;
        var event = Noises.of(mod, sound);
        float loud = Noises.volume(volume), high = Noises.pitch(pitch);
        long seed = player().getRandom().nextLong();
        player().connection.send(Noises.follows(mod, sound) ? new ClientboundSoundEntityPacket(event, SoundSource.PLAYERS, player(), loud, high, seed) : new ClientboundSoundPacket(event, SoundSource.PLAYERS, player().getX(), player().getY(), player().getZ(), loud, high, seed));
    }

    @Override
    public void give(String item, int count) {
        Bits.item(item);
        if (gone()) return;
        Items.each(item, count, stack -> {
            if (!player().getInventory().add(stack)) Bits.drop(player(), stack);
        });
    }

    @Override
    public int count(String item) {
        Bits.item(item);
        String id = ModRecipe.full(item);
        int count = 0;
        Inventory all = player().getInventory();
        for (int i = 0; i < all.getContainerSize(); i++) {
            ItemStack stack = all.getItem(i);
            if (!stack.isEmpty() && Bits.id(stack).equals(id)) count += stack.getCount();
        }
        return count;
    }

    @Override
    public boolean take(String item, int count) {
        if (count < 1) throw new IllegalArgumentException("can't take " + count + " of " + item);
        if (gone() || count(item) < count) return false;
        String id = ModRecipe.full(item);
        Inventory all = player().getInventory();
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
        String id = Bits.id(player().getMainHandItem());
        return () -> id;
    }

    @Override
    public boolean wearing(String item) {
        Bits.item(item);
        String id = ModRecipe.full(item);
        return WORN.stream().anyMatch(slot -> Bits.id(player().getItemBySlot(slot)).equals(id));
    }

    @Override
    public boolean mine(Place place) {
        var at = Live.spot(place);
        return !gone() && place.world().equals(Bits.name(player().level())) && Events.mine(mod, player(), at);
    }

    @Override
    public int food() {
        return player().getFoodData().getFoodLevel();
    }

    @Override
    public void food(int food) {
        if (food < 0 || food > 20) throw new IllegalArgumentException("food has to be 0 to 20, not " + food);
        if (gone()) return;
        player().getFoodData().setFoodLevel(food);
    }

    @Override
    public int levels() {
        return player().experienceLevel;
    }

    @Override
    public void giveXp(int points) {
        if (gone()) return;
        player().giveExperiencePoints(points);
    }

    @Override
    public String mode() {
        return player().gameMode.getGameModeForPlayer().getName();
    }

    @Override
    public void mode(String mode) {
        GameType type = GameType.byName(mode, null);
        if (type == null) throw new IllegalArgumentException("mode has to be survival, creative, adventure or spectator, not " + mode);
        if (gone()) return;
        player().setGameMode(type);
    }

    @Override
    public boolean sneaking() {
        return player().isShiftKeyDown();
    }

    @Override
    public boolean sprinting() {
        return player().isSprinting();
    }

    @Override
    public Data data() {
        return Saves.of(mod, player().getUUID().toString());
    }
}
