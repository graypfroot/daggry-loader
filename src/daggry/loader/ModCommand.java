package daggry.loader;

import daggry.api.Command;
import daggry.api.CommandUse;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ModCommand implements Command {
    enum Kind { FIXED, WORD, TEXT, NUMBER, DECIMAL, PLAYER, ITEM, YES, PLACE }

    record Part(String name, Kind kind, int min, int max, boolean optional) {}

    static final class Node {
        final Part part;
        final Map<String, Node> next = new LinkedHashMap<>();
        ModCommand end;

        Node(Part part) {
            this.part = part;
        }

        boolean free() {
            return end != null && !end.cheats || next.values().stream().anyMatch(Node::free);
        }
    }

    private static final Pattern VALUE = Pattern.compile("([<\\[])([A-Za-z0-9_]+)(?::([a-z]+|\\d+-\\d+))?([>\\]])");

    final LoadedMod mod;
    final String words;
    final Consumer<CommandUse> run;
    final List<Part> parts = new ArrayList<>();
    volatile boolean cheats;

    ModCommand(LoadedMod mod, String words, Consumer<CommandUse> run) {
        this.mod = mod;
        this.words = words.strip().replaceFirst("^/", "");
        this.run = run;
        Set<String> names = new HashSet<>();
        for (String word : this.words.split("\\s+")) {
            Part part = part(word, false, this::wrong);
            Part last = parts.isEmpty() ? null : parts.get(parts.size() - 1);
            if (last == null && part.kind != Kind.FIXED) throw wrong("has to start with a word");
            if (last != null && last.kind == Kind.TEXT) throw wrong("can't have anything after " + last.name + ", text takes the rest of the line");
            if (last != null && last.optional && !part.optional) throw wrong("can only have [optional] values at the end");
            if (part.kind != Kind.FIXED && !names.add(part.name)) throw wrong("uses " + part.name + " twice");
            parts.add(part);
        }
    }

    static Part part(String word, boolean message, Function<String, IllegalArgumentException> wrong) {
        if (word.matches("[a-z0-9_-]+")) return new Part(word, Kind.FIXED, 0, 0, false);
        Matcher value = VALUE.matcher(word);
        if (!value.matches() || value.group(1).equals("<") != value.group(4).equals(">")) throw wrong.apply("has \"" + word + "\", which isn't a lowercase word, <value> or [value]");
        String name = value.group(2), type = value.group(3);
        boolean optional = value.group(1).equals("[");
        if (type == null) type = "word";
        if (Character.isDigit(type.charAt(0))) {
            String[] range = type.split("-");
            int min, max;
            try {
                min = Integer.parseInt(range[0]);
                max = Integer.parseInt(range[1]);
            } catch (NumberFormatException error) {
                throw wrong.apply("has a number that's too big in " + word);
            }
            if (min > max) throw wrong.apply("has the numbers the wrong way round in " + word);
            return new Part(name, Kind.NUMBER, min, max, optional);
        }
        Kind kind = switch (type) {
            case "word" -> Kind.WORD;
            case "text" -> Kind.TEXT;
            case "number" -> Kind.NUMBER;
            case "decimal" -> Kind.DECIMAL;
            case "player" -> Kind.PLAYER;
            case "item" -> Kind.ITEM;
            case "yes" -> message ? Kind.YES : null;
            case "place" -> message ? Kind.PLACE : null;
            default -> null;
        };
        if (kind == null) throw wrong.apply("has \"" + type + "\", use word, text, number, decimal, player, item" + (message ? ", yes, place" : "") + " or a range like 1-64");
        return new Part(name, kind, Integer.MIN_VALUE, Integer.MAX_VALUE, optional);
    }

    private IllegalArgumentException wrong(String why) {
        return new IllegalArgumentException("command \"" + words + "\" " + why);
    }

    void addTo(Node root) {
        Node at = root;
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            if (part.optional) end(at);
            Node next = at.next.get(part.kind == Kind.FIXED ? part.name : "<>");
            if (next == null) {
                next = new Node(part);
                at.next.put(part.kind == Kind.FIXED ? part.name : "<>", next);
            } else if (part.kind != Kind.FIXED && !same(part, next.part)) {
                throw wrong("doesn't fit with another command, " + part.name + " and " + next.part.name + " are in the same place");
            }
            at = next;
        }
        end(at);
    }

    private static boolean same(Part a, Part b) {
        return a.name.equals(b.name) && a.kind == b.kind && a.min == b.min && a.max == b.max;
    }

    private void end(Node at) {
        if (at.end == this) return;
        if (at.end != null) throw wrong("clashes with \"" + at.end.words + "\"");
        at.end = this;
    }

    @Override
    public Command cheats() {
        mod.onlyWhileLoading("change commands");
        cheats = true;
        return this;
    }
}
