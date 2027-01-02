package daggry.loader;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.LinkedHashSet;
import java.util.List;

final class Stacks {
    private static DynamicOps<Tag> tags() {
        return Live.server().registryAccess().createSerializationContext(NbtOps.INSTANCE);
    }

    static int version() {
        return SharedConstants.getCurrentVersion().dataVersion().version();
    }

    static String text(ItemStack stack) {
        return ItemStack.CODEC.encodeStart(tags(), stack).resultOrPartial(why -> Log.bad("couldn't save all of " + stack + ": " + why, null)).map(Tag::toString).orElseGet(() -> "{id:\"" + Bits.id(stack) + "\",count:" + stack.getCount() + "}");
    }

    static ItemStack read(int version, String text) {
        try {
            Tag tag = TagParser.parseCompoundFully(text);
            if (version < version()) tag = DataFixers.getDataFixer().update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, tag), version, version()).getValue();
            return ItemStack.CODEC.parse(tags(), tag).result().orElse(ItemStack.EMPTY);
        } catch (CommandSyntaxException broken) {
            return ItemStack.EMPTY;
        }
    }

    static boolean same(ItemStack one, ItemStack other) {
        return ItemStack.isSameItemSameComponents(one, other);
    }

    static ItemStack label(String item, List<Component> lines) {
        ItemStack stack = new ItemStack(Bits.item(item));
        if (lines.isEmpty()) stack.set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(TooltipDisplay.DEFAULT.splitLines(), true, new LinkedHashSet<>()));
        else stack.set(DataComponents.CUSTOM_NAME, lines.get(0));
        if (lines.size() > 1) stack.set(DataComponents.LORE, new ItemLore(lines.subList(1, lines.size())));
        return stack;
    }
}
