package daggry.loader;

import daggry.api.ItemUse;
import daggry.api.Player;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.concurrent.atomic.AtomicBoolean;

record Using(ModItem item, Player player, ItemStack stack, Item real, net.minecraft.world.entity.player.Player by, InteractionHand hand, AtomicBoolean cooled) implements ItemUse {
    static boolean used(ModItem item, Item real, Level level, net.minecraft.world.entity.player.Player by, InteractionHand hand) {
        if (item.use.isEmpty() || item.mod.off(level)) return false;
        if (level.isClientSide()) return true;
        ItemUse event = new Using(item, new Person(item.mod, by), by.getItemInHand(hand), real, by, hand, new AtomicBoolean());
        for (var run : item.use) item.mod.run("when " + item.id() + " was used", () -> run.accept(event));
        return true;
    }

    static void eaten(ModItem item, Item real, ItemStack stack, Level level, LivingEntity by) {
        if (level.isClientSide() || item.eat.isEmpty() || !(by instanceof ServerPlayer player)) return;
        AtomicBoolean cooled = new AtomicBoolean();
        ItemUse event = new Using(item, new Person(item.mod, player), stack, real, player, player.getUsedItemHand(), cooled);
        Events.later(() -> {
            for (var run : item.eat) item.mod.run("when " + item.id() + " was eaten", () -> run.accept(event));
            if (cooled.get() && player.isUsingItem() && player.getUseItem().getItem() == real && Bits.cooling(player, real)) player.stopUsingItem();
        });
    }

    @Override
    public void useUp(int count) {
        if (count == 0 || stack.getItem() != real) return;
        boolean wears = item.has("durability") || !item.kind().isEmpty() && Items.behind(real) != real;
        if (wears && count < 0) throw new IllegalArgumentException("can't use up " + count);
        if (wears) Bits.wear(stack, Math.min(count, ModItem.MOST_USES), by, hand);
        else Bits.consume(stack, count, by);
    }

    @Override
    public void cooldown(double seconds) {
        cooled.set(true);
        Bits.cool(by, real, (int) Math.round(ModItem.within("cooldown", seconds, 0, 100_000) * 20));
    }
}
