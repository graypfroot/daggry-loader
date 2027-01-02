package daggry.loader;

import daggry.api.Window;
import daggry.api.WindowUse;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class ModWindow implements Window {
    record Button(String text, Consumer<WindowUse> run) {}

    record Field(String type, Object now, List<?> more) {}

    record Line(String item, String text) {}

    static final int LONGEST = 256;
    static final int MOST_FIELDS = 50;

    final LoadedMod mod;
    final String title;
    final List<Line> body = new ArrayList<>();
    final List<Button> buttons = new ArrayList<>();
    final Map<String, Field> fields = new LinkedHashMap<>();
    boolean asks;
    private final boolean early;
    private final StackTraceElement[] line = new Throwable().getStackTrace();

    ModWindow(LoadedMod mod, String title) {
        this.mod = mod;
        this.title = ModItem.text("the title of a window", title);
        this.early = !mod.loaded;
    }

    static String label(String name) {
        String text = name.replace('_', ' ').strip();
        return text.isEmpty() ? name : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private IllegalArgumentException wrong(String why) {
        return new IllegalArgumentException("window \"" + title + "\" " + why);
    }

    private Window field(String name, String type, Object now, List<?> more) {
        if (name == null || name.isBlank()) throw wrong("has something to fill in without a name");
        if (fields.put(name, new Field(type, now, more)) != null) throw wrong("has " + name + " twice");
        if (fields.size() > MOST_FIELDS) throw wrong("has more than " + MOST_FIELDS + " things to fill in, use two windows");
        return this;
    }

    void check() {
        if (fields.isEmpty() || !buttons.isEmpty()) return;
        IllegalArgumentException error = wrong("has something to fill in, so it needs a button()");
        if (early) error.setStackTrace(line);
        throw error;
    }

    @Override
    public Window text(String text) {
        body.add(new Line(null, ModItem.text("a text in a window", text)));
        return this;
    }

    @Override
    public Window item(String item, String text) {
        body.add(new Line(ModRecipe.full(item), ModItem.text("the text next to " + item, text)));
        return this;
    }

    @Override
    public Window input(String name, String now) {
        if (ModItem.text("what " + name + " starts with", now).length() > LONGEST) throw wrong("starts " + name + " with " + now.length() + " letters, " + LONGEST + " is the most");
        if (now.contains("\n") || now.contains("\r")) throw wrong("can only start " + name + " with one line");
        return field(name, "text", now, null);
    }

    @Override
    public Window number(String name, int least, int most, int now) {
        if (least > most) throw wrong("has " + name + " from " + least + " to " + most + ", the second number can't be smaller");
        return field(name, "number", Math.max(least, Math.min(most, now)), List.of(least, most));
    }

    @Override
    public Window yes(String name, boolean now) {
        return field(name, "yes", now, null);
    }

    @Override
    public Window choice(String name, String... choices) {
        for (String one : choices) ModItem.given(one, "window \"" + title + "\" has null as a choice for " + name + ", take it out");
        List<String> all = new ArrayList<>(List.of(choices));
        if (all.size() > 1 && all.indexOf(all.get(0)) != all.lastIndexOf(all.get(0))) all.remove(0);
        if (new LinkedHashSet<>(all).size() < all.size()) throw wrong("has the same choice twice for " + name);
        if (all.isEmpty()) throw wrong("needs at least one choice for " + name + ", check first if your list is empty");
        if (all.stream().anyMatch(String::isBlank)) throw wrong("has an empty choice for " + name);
        return field(name, "choice", choices[0], all);
    }

    @Override
    public Window button(String text, Consumer<WindowUse> run) {
        buttons.add(new Button(ModItem.text("the text of a button", text), run));
        return this;
    }

    @Override
    public String toString() {
        return "\"" + title + "\" " + body + " " + fields + " " + buttons.stream().map(Button::text).toList();
    }
}
