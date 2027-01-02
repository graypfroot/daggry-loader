package daggry.loader;

import java.util.List;

record Drawing(String text, int part, String color) {
    static final List<String> PLACES = List.of("top left", "top right", "bottom left", "bottom right", "hotbar");
    static final int LONG = 79;
    static final int MOST = 256;

    static String place(String where) {
        if (!PLACES.contains(where)) throw new IllegalArgumentException("can't draw at \"" + where + "\", only " + ModBlock.list(PLACES));
        return where.replace(' ', '_');
    }

    static double part(double part) {
        if (Double.isNaN(part)) throw new IllegalArgumentException("a bar needs a number from 0 to 1");
        return Math.max(0, Math.min(1, part));
    }

    static Drawing text(String text) {
        if (ModItem.text("the text to draw", text).length() > MOST) throw new IllegalArgumentException("can only draw " + MOST + " letters, not " + text.length());
        return new Drawing(text, 0, "");
    }

    static Drawing bar(double part, String color) {
        double full = part(part) * LONG;
        return new Drawing("", full > 0 && full < 1 ? 1 : (int) Math.round(full), Colors.bar(color));
    }

    boolean empty() {
        return text.isEmpty() && color.isEmpty();
    }
}
