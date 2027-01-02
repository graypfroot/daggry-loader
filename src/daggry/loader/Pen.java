package daggry.loader;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.scores.DisplaySlot;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

final class Pen {
    private static final Field BARS;
    private final Minecraft game = Minecraft.getInstance();
    private final GuiGraphicsExtractor to;

    static {
        try {
            BARS = BossHealthOverlay.class.getDeclaredField("events");
            BARS.setAccessible(true);
        } catch (NoSuchFieldException error) {
            throw new ExceptionInInitializerError(error);
        }
    }

    Pen(GuiGraphicsExtractor to) {
        this.to = to;
    }

    int width() {
        return to.guiWidth();
    }

    int height() {
        return to.guiHeight();
    }

    List<FormattedCharSequence> lines(String text, int wide) {
        return game.font.split(Component.literal(text), wide);
    }

    int width(FormattedCharSequence line) {
        return game.font.width(line);
    }

    void text(FormattedCharSequence line, int x, int y) {
        to.text(game.font, line, x, y, -1);
    }

    void fill(int x, int y, int toX, int toY, int color) {
        to.fill(x, y, toX, toY, color);
    }

    boolean debug() {
        return game.debugEntries.isOverlayVisible();
    }

    int pinned() {
        return debug() ? 0 : game.debugEntries.getCurrentlyEnabled().size();
    }

    int sidebar() {
        var board = game.level.getScoreboard();
        var shown = board.getDisplayObjective(DisplaySlot.SIDEBAR);
        return shown == null ? 0 : (int) board.listPlayerScores(shown).stream().filter(one -> !one.isHidden()).count();
    }

    boolean chatting() {
        return game.gui.screen() instanceof ChatScreen;
    }

    int bosses() {
        try {
            return ((Map<?, ?>) BARS.get(game.gui.hud.getBossOverlay())).size();
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
    }

    int effects(boolean good) {
        return (int) game.player.getActiveEffects().stream().filter(one -> one.showIcon() && one.getEffect().value().isBeneficial() == good).count();
    }

    int hotbar() {
        var player = game.player;
        boolean alive = game.gameMode.canHurtPlayer();
        int top = height() - 39;
        if (player.getVehicle() instanceof LivingEntity ridden && ridden.showVehicleHealth()) top -= ((int) (Math.min(60, ridden.getMaxHealth()) + 0.5) / 2 - 1) / 10 * 10;
        else if (!alive) return height() - (player.jumpableVehicle() == null && !player.connection.getWaypointManager().hasWaypoints() ? 22 : 32);
        return alive && (player.isEyeInFluid(FluidTags.WATER) || player.getAirSupply() < player.getMaxAirSupply()) ? top - 10 : top;
    }
}
