package daggry.loader;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

final class Names extends Language {
    private final Language rest;

    Names(Language rest) {
        this.rest = rest;
    }

    private static String find(String key) {
        String[] part = key.split("\\.");
        if (part.length != 3) return null;
        LoadedMod mod = Mods.byId(part[1]);
        if (mod == null) return null;
        if (part[0].equals("item")) for (ModItem item : mod.items) if (item.path.equals(part[2])) return item.name;
        if (part[0].equals("block")) for (ModBlock block : mod.blocks) if (block.path.equals(part[2])) return block.name;
        return null;
    }

    @Override
    public String getOrDefault(String key, String otherwise) {
        String name = find(key);
        return name == null ? rest.getOrDefault(key, otherwise) : name;
    }

    @Override
    public boolean has(String key) {
        return find(key) != null || rest.has(key);
    }

    @Override
    public boolean isDefaultRightToLeft() {
        return rest.isDefaultRightToLeft();
    }

    @Override
    public FormattedCharSequence getVisualOrder(FormattedText text) {
        return rest.getVisualOrder(text);
    }
}
