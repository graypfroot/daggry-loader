package daggry.loader;

import java.util.List;

final class Colors {
    static final List<String> BARS = List.of("blue", "green", "pink", "purple", "red", "white", "yellow");

    static String bar(String color) {
        if (!BARS.contains(color)) throw new IllegalArgumentException("a bar can be " + ModBlock.list(BARS) + ", not " + color);
        return color;
    }

    static int paint(String color) {
        if (!color.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("a colour looks like \"#ff8800\", not \"" + color + "\"");
        return Integer.parseInt(color.substring(1), 16);
    }
}
