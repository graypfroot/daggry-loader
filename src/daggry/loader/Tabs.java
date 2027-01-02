package daggry.loader;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

final class Tabs {
    private static final String LAST = "minecraft:ingredients";

    static void fill(CreativeModeTab tab, List<Collection<ItemStack>> lists) {
        if (tab.getType() != CreativeModeTab.Type.CATEGORY) return;
        String name = String.valueOf(BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab));
        for (Item item : Items.blocks) {
            if (!(item instanceof BlockItem one) || !name.equals(Kinds.tab(Body.of(one.getBlock()).shape)) || !Side.now.offers(Bits.id(item))) continue;
            for (var shown : lists) shown.add(new ItemStack(item));
        }
        for (Item item : Items.made) {
            if (!Side.now.offers(Bits.id(item))) continue;
            Item like = Items.behind(item);
            for (var shown : lists) {
                if (like != item && after(shown, item, like)) continue;
                if (name.equals(like != item ? nowhere(like) ? LAST : null : home(Items.of(item)))) shown.add(new ItemStack(item));
            }
        }
    }

    private static String home(ModItem item) {
        if (item.has("food") || item.has("drink")) return "minecraft:food_and_drinks";
        if (item.hits()) return "minecraft:combat";
        return item.has("durability") ? "minecraft:tools_and_utilities" : LAST;
    }

    private static boolean nowhere(Item like) {
        return BuiltInRegistries.CREATIVE_MODE_TAB.stream().noneMatch(tab -> tab.getType() == CreativeModeTab.Type.CATEGORY && tab.getDisplayItems().stream().anyMatch(stack -> stack.getItem() == like));
    }

    private static String family(Item item) {
        String id = Bits.id(Items.behind(item));
        return id.split("_")[0];
    }

    private static boolean after(Collection<ItemStack> shown, Item item, Item like) {
        List<ItemStack> all = new ArrayList<>(shown);
        int at = 0;
        while (at < all.size() && all.get(at).getItem() != like) at++;
        if (at == all.size()) return false;
        do at++; while (at < all.size() && family(all.get(at).getItem()).equals(family(like)));
        all.add(at, new ItemStack(item));
        shown.clear();
        shown.addAll(all);
        return true;
    }
}
