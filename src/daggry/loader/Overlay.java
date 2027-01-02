package daggry.loader;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.util.FormattedCharSequence;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class Overlay {
    private record Drawn(Drawing what, LoadedMod half) {}

    private record Box(List<FormattedCharSequence> lines, int wide, int high) {}

    private static final Map<String, Integer> COLORS = Map.of("blue", 0xff3ab3ff, "green", 0xff1dec00, "pink", 0xffec00b8, "purple", 0xff7b00ec, "red", 0xffec3500, "white", 0xffececec, "yellow", 0xffe9ec00);
    private static final int MOST = 200;
    private static final int EDGE = 2, GAP = 2, PAD = 2, LINE = 9, BAR = 5, LONG = Drawing.LONG + 2;
    private static final int HOTBAR = 91, HAND = 29, BESIDE = 30, SMALL = 40, NARROW = 100;
    private static final int CHAT = 40, TYPING = 16, NAME = 12, HINT = 74, UNDER_HINT = 62, BOSS = 19, EFFECT = 25, EFFECTS = 26, MOST_LINES = 15;
    private static final Map<String, Drawn> all = new TreeMap<>();
    private static boolean told;

    static void clear() {
        told = false;
        all.clear();
    }

    static void put(String mod, String place, Drawing what, LoadedMod half) {
        String key = place + "/" + mod;
        if (what.empty()) all.remove(key);
        else if (all.size() < MOST || all.containsKey(key)) all.put(key, new Drawn(what, half));
    }

    static void arrived(String path) {
        String[] part = path.split("/", 5);
        try {
            Drawing what = part.length == 5 ? Drawing.bar(Integer.parseInt(part[3]) / (double) Drawing.LONG, part[4]) : Drawing.text(new String(HexFormat.of().parseHex(part[3]), StandardCharsets.UTF_8));
            put(part[1], Drawing.place(part[2].replace('_', ' ')), what, null);
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException broken) {
            if (!told) Log.say("the server sent something to draw that doesn't fit, maybe it has another version");
            told = true;
        }
    }

    static void draw(Pen pen) {
        all.values().removeIf(one -> one.half != null && one.half.off);
        if (!all.isEmpty() && Minecraft.getInstance().player != null) new Overlay(pen).draw();
    }

    private final Pen pen;
    private final int wide, high, half, chatWide, chatTop, roof;
    private final int[] from, to;

    private Overlay(Pen pen) {
        this.pen = pen;
        wide = pen.width();
        high = pen.height();
        half = wide / 2 - EDGE - GAP / 2;
        Options options = Minecraft.getInstance().options;
        chatWide = ChatComponent.getWidth(options.chatWidth().get()) + 12;
        chatTop = high - CHAT - ChatComponent.getHeight(options.chatHeightFocused().get());
        roof = Math.max(high * 2 / 5, high - CHAT - ChatComponent.getHeight(options.chatHeightUnfocused().get()) - GAP);
        int lines = Math.min(MOST_LINES, pen.sidebar()), pinned = EDGE + LINE * pen.pinned();
        from = new int[] {pinned, pinned};
        to = new int[] {roof, lines == 0 ? roof : Math.min(roof, high / 2 + lines * LINE / 3 - (lines + 1) * LINE - 1 - GAP)};
    }

    private List<Drawing> at(String place) {
        return all.entrySet().stream().filter(one -> one.getKey().startsWith(place + "/")).map(one -> one.getValue().what).toList();
    }

    private Box box(Drawing what, int most, int room) {
        if (what.text().isEmpty()) return room < BAR ? null : new Box(null, Math.min(LONG, most), BAR);
        List<FormattedCharSequence> lines = pen.lines(what.text(), most - 2 * PAD);
        int fit = Math.min(lines.size(), (room - 1) / LINE);
        if (fit < 1) return null;
        lines = lines.subList(0, fit);
        return new Box(lines, lines.stream().mapToInt(pen::width).max().orElse(0) + 2 * PAD, fit * LINE + 1);
    }

    private void draw() {
        if (!pen.debug()) {
            top(0, "top_left");
            top(1, "top_right");
            bottom(0, "bottom_left");
            bottom(1, "bottom_right");
        }
        int food = pen.hotbar(), y = food;
        for (Drawing what : at("hotbar")) {
            Box box = box(what, LONG, high);
            if (y > high - HINT && y - 1 - box.high < Math.max(food - NAME, high - UNDER_HINT)) y = high - HINT;
            if (y <= high - HINT) box = box(what, LONG, y - 1 - roof - GAP);
            if (box == null) return;
            y -= box.high + 1;
            paint(what, box, wide / 2 + HOTBAR - box.wide, y, true);
        }
    }

    private void top(int side, String place) {
        int most = half, bosses = pen.bosses(), beside = wide / 2 - HOTBAR - GAP - EDGE, good = pen.effects(true), bad = pen.effects(false);
        if (bosses > 0 && beside >= NARROW) most = beside;
        else if (bosses > 0) from[side] = Math.max(from[side], Math.min(bosses, (high / 3 + 6) / BOSS) * BOSS + GAP);
        if (good + bad > 0 && (side == 1 || wide - Math.max(good, bad) * EFFECT < half)) from[side] = Math.max(from[side], (bad > 0 ? 2 : 1) * EFFECTS + GAP);
        for (Drawing what : at(place)) {
            Box box = box(what, most, to[side] - from[side]);
            if (box == null) return;
            paint(what, box, side == 0 ? EDGE : wide - EDGE - box.wide, from[side], side == 1);
            from[side] += box.high + GAP;
        }
    }

    private void bottom(int side, String place) {
        int beside = wide / 2 - HOTBAR - HAND - GAP - EDGE, y = high - EDGE;
        for (Drawing what : at(place)) {
            Box box = beside < SMALL ? null : box(what, beside, high);
            boolean low = box != null && y - box.high >= high - BESIDE;
            if (!low) box = box(what, half, to[side] - from[side]);
            if (box == null) return;
            int top = (low ? y : to[side]) - box.high;
            paint(what, box, side == 0 ? EDGE : wide - EDGE - box.wide, top, side == 1);
            if (low) y = top - GAP;
            else to[side] = top - GAP;
        }
    }

    private void paint(Drawing what, Box box, int x, int y, boolean right) {
        int under = y + box.high;
        if (pen.chatting() && (under > high - TYPING || x < chatWide && under > chatTop)) return;
        if (box.lines == null) {
            int color = COLORS.get(what.color());
            pen.fill(x, y, x + box.wide, under, 0xff000000);
            pen.fill(x + 1, y + 1, x + box.wide - 1, under - 1, color >> 2 & 0x3f3f3f | 0xff000000);
            pen.fill(x + 1, y + 1, x + 1 + what.part() * (box.wide - 2) / Drawing.LONG, under - 1, color);
            return;
        }
        pen.fill(x, y, x + box.wide, under, Minecraft.getInstance().options.getBackgroundColor(0.5f));
        for (FormattedCharSequence line : box.lines) {
            pen.text(line, right ? x + box.wide - PAD - pen.width(line) : x + PAD, y + 1);
            y += LINE;
        }
    }
}
