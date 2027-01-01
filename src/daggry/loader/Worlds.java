package daggry.loader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

final class Worlds {
    private static final int SHOWN = 3;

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
                return;
            }
            Path next = list.resolveSibling("daggry.txt.new");
            Files.write(next, made);
            Files.move(next, list, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException error) {
            Log.bad("couldn't save which mods this world uses", error);
        }
    }

    static Map<String, int[]> missing(Path list) {
        Map<String, int[]> missing = new TreeMap<>();
        if (!Files.isRegularFile(list)) return missing;
        try {
            Set<String> gone = new TreeSet<>(Files.readAllLines(list));
            gone.removeAll(made());
            for (String line : gone) {
                int space = line.indexOf(' '), colon = line.indexOf(':');
                if (space < 0 || colon < space) continue;
                missing.computeIfAbsent(line.substring(space + 1, colon), mod -> new int[2])[line.startsWith("block ") ? 0 : 1]++;
            }
        } catch (IOException error) {
            Log.bad("couldn't read which mods this world uses", error);
        }
        return missing;
    }

    static String text(Map<String, int[]> missing) {
        return text(missing, SHOWN) + "\nIf you open it, their blocks turn into air and their items are deleted.";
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
            count(lost, mod.getValue()[0], "block");
            count(lost, mod.getValue()[1], "item");
            text.append(mod.getKey()).append(": ").append(String.join(", ", lost)).append('\n');
            String why = Mods.failed.get(mod.getKey());
            if (why != null) text.append(why).append('\n');
        }
        return text.toString();
    }

    private static void count(List<String> to, int count, String what) {
        if (count > 0) to.add(count + " " + what + (count == 1 ? "" : "s"));
    }

    static boolean refuse(Path list) {
        Map<String, int[]> missing = missing(list);
        if (missing.isEmpty() && (!Files.exists(list) || Files.isReadable(list))) return false;
        StringBuilder text = new StringBuilder("the server didn't start, because this world uses mods that are missing now:\n");
        for (String line : text(missing, Integer.MAX_VALUE).split("\n")) text.append("  ").append(line).append('\n');
        text.append("put the mods back, or fix their errors, and start again.\n");
        text.append("to start without them, copy the world folder first and then delete ").append(list).append(".\n");
        text.append("their blocks turn into air and their items are deleted, and that can't be undone.");
        Log.bad(text.toString(), null);
        return true;
    }
}
