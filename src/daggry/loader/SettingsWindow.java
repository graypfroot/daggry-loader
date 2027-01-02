package daggry.loader;

import daggry.api.WindowUse;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class SettingsWindow {
    private static final int MOST_STEPS = 192;

    static boolean open(ServerPlayer player, LoadedMod mod) {
        return !mod.off && !Choices.shown(mod).isEmpty() && open(player, mod, Map.of(), List.of());
    }

    private static boolean open(ServerPlayer player, LoadedMod mod, Map<String, String> typed, List<String> wrong) {
        ModWindow window = new ModWindow(mod, LoadedMod.title(mod.id));
        wrong.forEach(window::text);
        Map<ModSetting, String> shown = new LinkedHashMap<>();
        for (ModSetting setting : Choices.shown(mod)) {
            String now = setting.write(Choices.value(setting));
            if (window.fields.size() == ModWindow.MOST_FIELDS || now.length() > ModWindow.LONGEST) {
                window.text(ModWindow.label(setting.name) + " doesn't fit in here, change it in mods/" + mod.id + ".txt");
                continue;
            }
            shown.put(setting, now);
            add(window, setting, typed.getOrDefault(setting.name, now));
        }
        window.button("Save", e -> save(player, mod, shown, e));
        return Windows.show(player, window);
    }

    private static void add(ModWindow window, ModSetting setting, String now) {
        double least = setting.least == null ? 0 : Math.ceil(setting.least), most = setting.most == null ? 0 : Math.floor(setting.most);
        boolean slide = setting.kind == ModSetting.Kind.NUMBER && most > least && most - least <= MOST_STEPS;
        List<String> about = new ArrayList<>(setting.about);
        if (!slide && setting.least != null) about.add(setting.can());
        if (!about.isEmpty()) window.text(ModWindow.label(setting.name) + ": " + String.join(", ", about));
        if (slide) {
            window.number(setting.name, (int) least, (int) most, Integer.parseInt(now));
        } else if (setting.kind == ModSetting.Kind.YES) {
            window.yes(setting.name, now.equals("on"));
        } else if (setting.choices != null) {
            List<String> all = new ArrayList<>(setting.choices);
            all.add(0, now);
            window.choice(setting.name, all.toArray(String[]::new));
        } else {
            window.input(setting.name, now);
        }
    }

    private static void save(ServerPlayer player, LoadedMod mod, Map<ModSetting, String> shown, WindowUse e) {
        if (!(Mods.server() ? Bits.op(player) : Bits.host(player))) {
            player.sendSystemMessage(Component.literal("you can't change settings here anymore"));
            return;
        }
        Map<String, String> typed = new LinkedHashMap<>();
        Map<ModSetting, String> wanted = new LinkedHashMap<>();
        List<String> wrong = new ArrayList<>();
        Map<String, Object> values = ((Filled) e).values();
        shown.forEach((setting, before) -> {
            String written = ModSetting.show(values.get(setting.name));
            if (written.equals(before)) return;
            typed.put(setting.name, written);
            wanted.put(setting, written);
            try {
                setting.read(written);
            } catch (ModSetting.Unfit error) {
                wrong.add(error.getMessage());
            }
        });
        String problem = wrong.isEmpty() && !wanted.isEmpty() ? Choices.change(mod, wanted) : null;
        if (problem != null) wrong.add(problem);
        if (!wrong.isEmpty()) open(player, mod, typed, wrong);
    }
}
