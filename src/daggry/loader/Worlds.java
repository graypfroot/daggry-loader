package daggry.loader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

final class Worlds {
    private static final int SHOWN = 3;
    private static final List<String> KINDS = List.of("block", "item", "enchantment", "mob");

    private static Set<String> made() {
        Set<String> made = new TreeSet<>();
        for (LoadedMod mod : Mods.all) {
            for (ModBlock block : mod.blocks) if (Bits.exists("block", block.id())) made.add("block " + block.id());
            for (ModItem item : mod.items) if (Bits.exists("item", item.id())) made.add("item " + item.id());
        }
        return made;
    }

    static void remember(Path list) {
        Set<String> made = made();
        try {
            if (made.isEmpty()) {
                Files.deleteIfExists(list);
                Files.deleteIfExists(Disk.next(list));
                return;
            }
            Disk.save(list, (String.join("\n", made) + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException error) {
            Log.bad("couldn't save which mods this world uses", error);
        }
    }

    static Map<String, int[]> missing(Path list) {
        Map<String, int[]> missing = new TreeMap<>();
        try {
            if (!Files.exists(list) && Files.exists(Disk.next(list))) Disk.move(Disk.next(list), list);
            if (!Files.isRegularFile(list)) return missing;
            Set<String> gone = new TreeSet<>(Disk.read(list).lines().toList());
            gone.removeAll(made());
            for (String line : gone) {
                int space = line.indexOf(' '), colon = line.indexOf(':');
                int kind = KINDS.indexOf(line.substring(0, Math.max(0, space)));
                if (kind < 0 || colon < space) continue;
                missing.computeIfAbsent(line.substring(space + 1, colon), mod -> new int[KINDS.size()])[kind]++;
            }
        } catch (IOException error) {
            Log.bad("couldn't read which mods this world uses", error);
        }
        return missing;
    }

    static String text(Map<String, int[]> missing) {
        return text(missing, SHOWN) + "\nIf you open it, " + lost(missing) + ".";
    }

    static boolean safe(Map<String, int[]> missing) {
        return missing.values().stream().allMatch(counts -> counts[0] + counts[1] + counts[2] == 0);
    }

    private static String lost(Map<String, int[]> missing) {
        List<String> what = List.of("their blocks turn into air", "their items are deleted", "their enchantments come off", "their mobs wait until the mod is back"), lost = new ArrayList<>();
        for (int i = 0; i < KINDS.size(); i++) {
            int kind = i;
            if (missing.values().stream().anyMatch(counts -> counts[kind] > 0)) lost.add(what.get(i));
        }
        return ModBlock.list(lost);
    }

    private static String text(Map<String, int[]> missing, int most) {
        StringBuilder text = new StringBuilder();
        int left = missing.size();
        for (var mod : missing.entrySet()) {
            if (missing.size() - left == most) {
                text.append("and ").append(left).append(" more\n");
                break;
            }
            left--;
            List<String> lost = new ArrayList<>();
            for (int i = 0; i < KINDS.size(); i++) count(lost, mod.getValue()[i], KINDS.get(i));
            text.append(mod.getKey()).append(": ").append(String.join(", ", lost)).append('\n');
            String why = Mods.failed.get(mod.getKey());
            if (why != null) text.append(why).append('\n');
            else if (Mods.byId(mod.getKey()) != null && !Choices.early(Mods.byId(mod.getKey())).isEmpty()) text.append("maybe they're turned off in ").append(mod.getKey()).append(".txt\n");
        }
        return text.toString();
    }

    private static void count(List<String> to, int count, String what) {
        if (count > 0) to.add(count + " " + what + (count == 1 ? "" : "s"));
    }

    static boolean refuse(Path list) {
        Map<String, int[]> missing = missing(list);
        if (safe(missing) && (!Files.exists(list) || Files.isReadable(list))) return false;
        StringBuilder text = new StringBuilder("the server didn't start, because this world uses mods that are missing now:\n");
        for (String line : text(missing, Integer.MAX_VALUE).split("\n")) text.append("  ").append(line).append('\n');
        text.append("put the mods back, or fix their errors, and start again.\n");
        text.append("to start without them, copy the world folder first and then delete ").append(list).append(".\n");
        text.append("" + lost(missing) + ". that can't be undone.");
        Log.bad(text.toString(), null);
        return true;
    }
}
