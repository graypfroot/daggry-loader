package daggry.loader;

import daggry.api.Setting;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ModSetting implements Setting {
    enum Kind { YES, NUMBER, DECIMAL, TEXT }

    static final class Unfit extends Exception {
        Unfit(String why) {
            super(why, null, false, false);
        }
    }

    private static final Pattern NOTE = Pattern.compile("(\\s+(#|//).*|\\s*[,;]\\s*)$");
    private static final Pattern WHOLE = Pattern.compile("[+-]?[0-9]+([.,]0{1,2})?");
    private static final Pattern DECIMAL = Pattern.compile("[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)([eE][+-]?[0-9]{1,3})?");
    private static final Pattern WRITTEN = Pattern.compile("[^\\s,]+, can be (on or off|a (whole )?number(, -?[0-9.]+ to -?[0-9.]+)?|(\\w+, )*\\w+ or \\w+)");
    private static final int LONGEST = 1000;

    final LoadedMod mod;
    final String name;
    final Kind kind;
    final boolean theirs;
    final Object normal;
    final List<String> about = new ArrayList<>();
    List<String> choices;
    Double least, most;
    boolean early;
    volatile Object now;

    ModSetting(LoadedMod mod, String name, Kind kind, Object normal, boolean theirs) {
        if (!name.matches("[a-z0-9_]+")) throw new IllegalArgumentException("setting name \"" + name + "\" can only use a-z, 0-9 and _");
        this.mod = mod;
        this.name = name;
        this.kind = kind;
        this.normal = normal;
        this.theirs = theirs;
        if (normal instanceof Double number && !Double.isFinite(number)) throw new IllegalArgumentException(name + " can't be " + number);
        if (kind == Kind.TEXT) line(ModItem.text("what " + name + " is normally", (String) normal));
    }

    private static void line(String text) {
        if (text.contains("\n") || text.contains("\r")) throw new IllegalArgumentException("the text of a setting has to fit in one line");
        if (text.length() > LONGEST) throw new IllegalArgumentException("the text of a setting can have " + LONGEST + " letters, not " + text.length());
    }

    String title() {
        return LoadedMod.title(name);
    }

    @Override
    public Setting about(String text) {
        mod.onlyWhileLoading("describe settings");
        about.clear();
        for (String line : ModItem.text("about() of " + name, text).split("\\R")) if (!line.isBlank()) about.add(line.strip());
        return this;
    }

    @Override
    public Setting between(double least, double most) {
        mod.onlyWhileLoading("change settings");
        if (kind != Kind.NUMBER && kind != Kind.DECIMAL) throw new IllegalArgumentException(name + " isn't a number, between() is only for those");
        if (!(least <= most) || !Double.isFinite(least) || !Double.isFinite(most)) throw new IllegalArgumentException(name + " can't be between " + show(least) + " and " + show(most));
        double value = ((Number) normal).doubleValue();
        if (value < least || value > most) throw new IllegalArgumentException(name + " is normally " + show(normal) + ", that's not between " + show(least) + " and " + show(most));
        this.least = least;
        this.most = most;
        return this;
    }

    @Override
    public Setting choices(String... choices) {
        mod.onlyWhileLoading("change settings");
        if (kind != Kind.TEXT) throw new IllegalArgumentException(name + " isn't text, choices() is only for that");
        for (String one : choices) ModItem.given(one, name + " has null as a choice, take it out");
        List<String> all = List.of(choices);
        if (all.size() < 2) throw new IllegalArgumentException(name + " needs at least two choices");
        for (String one : all) {
            if (!SettingsFile.trim(one).equals(one) || one.isEmpty() || NOTE.matcher(one).find()) throw new IllegalArgumentException("\"" + one + "\" can't be a choice of " + name);
            if (all.stream().filter(one::equalsIgnoreCase).count() > 1) throw new IllegalArgumentException(name + " has the choice " + one + " twice");
        }
        if (!all.contains((String) normal)) throw new IllegalArgumentException(name + " is normally " + normal + ", that has to be one of the choices");
        this.choices = all;
        return this;
    }

    Object read(String written) throws Unfit {
        if (kind == Kind.TEXT && choices == null) {
            String text = written.length() > 1 && written.startsWith("\"") && written.endsWith("\"") ? written.substring(1, written.length() - 1) : written;
            if (text.length() > LONGEST) throw new Unfit(name + " can have " + LONGEST + " letters, not " + text.length());
            return text;
        }
        String text = SettingsFile.trim(NOTE.matcher(written).replaceFirst(""));
        if (text.length() > 1 && text.startsWith("\"") && text.endsWith("\"")) text = SettingsFile.trim(text.substring(1, text.length() - 1));
        if (text.isEmpty()) return normal;
        if (choices != null) {
            for (String one : choices) if (one.equalsIgnoreCase(text)) return one;
            throw wrong(written);
        }
        if (kind == Kind.YES) {
            switch (text.toLowerCase(Locale.ROOT)) {
                case "on", "yes", "true", "1":
                    return true;
                case "off", "no", "false", "0":
                    return false;
                default:
                    throw wrong(written);
            }
        }
        text = text.replaceAll("(?<=[0-9])[ _](?=[0-9]{3}(?![0-9]))", "");
        if (kind == Kind.NUMBER && !WHOLE.matcher(text).matches()) throw wrong(written);
        if (kind == Kind.DECIMAL && !text.contains(".") && text.matches("[+-]?[0-9]+,([0-9]{1,2}|[0-9]{4,})")) text = text.replace(',', '.');
        if (kind == Kind.DECIMAL && !DECIMAL.matcher(text).matches()) throw wrong(written);
        double value = Double.parseDouble(kind == Kind.NUMBER ? text.replaceFirst("[.,].*", "") : text);
        if (!Double.isFinite(value) || least != null && (value < least || value > most) || kind == Kind.NUMBER && value != (int) value) throw wrong(written);
        if (kind == Kind.NUMBER) return (int) value;
        return value;
    }

    private Unfit wrong(String written) {
        return new Unfit(name + " has to be " + can() + ", not " + SettingsFile.cut(written));
    }

    String can() {
        if (choices != null) return String.join(", ", choices.subList(0, choices.size() - 1)) + " or " + choices.get(choices.size() - 1);
        String range = least == null ? "" : show(least) + " to " + show(most);
        return switch (kind) {
            case YES -> "on or off";
            case NUMBER -> "a whole number" + (least == null ? "" : ", " + range);
            case DECIMAL -> "a number" + (least == null ? "" : ", " + range);
            case TEXT -> "text";
        };
    }

    static String show(Object value) {
        if (value instanceof Boolean yes) return yes ? "on" : "off";
        if (value instanceof Double number) return number == 0 ? "0" : new BigDecimal(number.toString()).stripTrailingZeros().toPlainString();
        return String.valueOf(value);
    }

    String write(Object value) {
        String text = show(value);
        return value instanceof String && choices == null && (!SettingsFile.trim(text).equals(text) || text.length() > 1 && text.startsWith("\"") && text.endsWith("\"")) ? "\"" + text + "\"" : text;
    }

    String normally(Object normal) {
        String more = kind == Kind.TEXT && choices == null ? "" : ", can be " + can();
        return (normal.equals("") ? "\"\"" : write(normal)) + more;
    }

    boolean free() {
        return kind == Kind.TEXT && choices == null;
    }

    boolean untouched(String written, String normally) {
        if (normally == null) return false;
        String text = written.isEmpty() ? "\"\"" : written;
        return normally.equals(text) || normally.startsWith(text + ", can be ") && (!free() || WRITTEN.matcher(normally).matches());
    }

    boolean ours(String written, String normally) {
        return WRITTEN.matcher(normally).matches() || free() && untouched(written, normally);
    }

    String behind(String written) {
        Matcher note = NOTE.matcher(written);
        if (free() || fits(written) && !note.find(0)) return "";
        return note.find(0) ? note.group() : written.startsWith("#") || written.startsWith("//") ? " " + written : "";
    }

    private boolean fits(String written) {
        try {
            read(written);
            return true;
        } catch (Unfit wrong) {
            return false;
        }
    }

    private Object get() {
        if (!mod.loaded) {
            early = true;
            return Choices.value(this);
        }
        if (theirs && !mod.client) throw new IllegalStateException(name + " belongs to the player's game, it only works in client code");
        if (!theirs && mod.client) throw new IllegalStateException(name + " belongs to the server, it doesn't work in client code. use client.setting, or send it in a message");
        return now;
    }

    private IllegalStateException isnt(String what) {
        return new IllegalStateException(name + " isn't " + what + ", it's " + switch (kind) {
            case YES -> "on or off, use yes()";
            case NUMBER -> "a whole number, use number()";
            case DECIMAL -> "a number, use decimal()";
            case TEXT -> "text, use text()";
        });
    }

    @Override
    public boolean yes() {
        if (kind != Kind.YES) throw isnt("on or off");
        return (Boolean) get();
    }

    @Override
    public int number() {
        if (!(normal instanceof Number)) throw isnt("a number");
        return (int) ((Number) get()).doubleValue();
    }

    @Override
    public double decimal() {
        if (!(normal instanceof Number)) throw isnt("a number");
        return ((Number) get()).doubleValue();
    }

    @Override
    public String text() {
        return show(get());
    }

    @Override
    public List<String> list() {
        if (kind != Kind.TEXT) throw isnt("text");
        List<String> all = new ArrayList<>();
        for (String one : text().split(",")) if (!SettingsFile.trim(one).isEmpty()) all.add(SettingsFile.trim(one));
        return List.copyOf(all);
    }
}
