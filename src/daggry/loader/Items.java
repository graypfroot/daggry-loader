package daggry.loader;

import daggry.api.ItemUse;
import daggry.api.Player;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class Items {
    static final List<Item> made = new ArrayList<>();
    static final List<Item> blocks = new ArrayList<>();

    private static final Map<String, Real> byId = new HashMap<>();

    static void swap(ModItem item) {
        byId.get(item.id()).item = item;
    }

    static void register() {
        for (LoadedMod mod : Mods.all) {
            for (ModItem item : mod.items) {
                ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(mod.id, item.path));
                item.fixed = item.settings();
                Real real = new Real(item, new Item.Properties().setId(key).stacksTo(item.stackSize));
                byId.put(item.id(), real);
                made.add(Registry.register(BuiltInRegistries.ITEM, key, real));
            }
        }
        for (Block block : Blocks.made) {
            ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, BuiltInRegistries.BLOCK.getKey(block));
            BlockItem item = new BlockItem(block, new Item.Properties().setId(key).useBlockDescriptionPrefix());
            item.registerBlocks(Item.BY_BLOCK, item);
            blocks.add(Registry.register(BuiltInRegistries.ITEM, key, item));
        }
    }

    static boolean exists(String id) {
        Identifier name = Identifier.tryParse(id);
        return name != null && !id.equals("minecraft:air") && BuiltInRegistries.ITEM.containsKey(name);
    }

    static void each(String id, int count, Consumer<ItemStack> stacks) {
        if (count < 1) throw new IllegalArgumentException("can't make " + count + " of " + id);
        Identifier name = Identifier.tryParse(id);
        Item found = name == null ? null : BuiltInRegistries.ITEM.getOptional(name).orElse(null);
        if (found == null) throw new IllegalArgumentException("no item called " + id);
        int max = new ItemStack(found).getMaxStackSize();
        for (int left = count; left > 0; left -= max) stacks.accept(new ItemStack(found, Math.min(left, max)));
    }

    private static final class Real extends Item {
        private volatile ModItem item;

        Real(ModItem item, Properties properties) {
            super(properties);
            this.item = item;
        }

        @Override
        public InteractionResult use(Level level, net.minecraft.world.entity.player.Player player, InteractionHand hand) {
            ModItem item = this.item;
            if (item.use.isEmpty() || item.mod.off(level)) return super.use(level, player, hand);
            if (!level.isClientSide()) {
                ItemUse event = new Use(new Person(item.mod, player), player.getItemInHand(hand), player);
                for (var run : item.use) item.mod.run("when " + item.id() + " was used", () -> run.accept(event));
            }
            return InteractionResult.SUCCESS;
        }
    }

    private record Use(Player player, ItemStack stack, net.minecraft.world.entity.player.Player real) implements ItemUse {
        @Override
        public void useUp(int count) {
            stack.consume(count, real);
        }
    }
}
