package daggry.loader;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.api.device.SurfaceException;

import net.minecraft.CrashReport;
import net.minecraft.ReportType;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;
import net.minecraft.util.thread.BlockableEventLoop;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;

final class Rescue {
    private static final int MOST = 10;
    private static final long TOO_SOON = 5_000_000_000L;
    private static int count;
    private static long last;
    private static boolean busy;

    static boolean recover(Minecraft game, CrashReport report) {
        Throwable error = report.getException();
        Crash.Cause cause = Crash.find(error);
        report.getSystemReport().setDetail("Daggry mods", Mods.all.stream().map(m -> m.id + (m.off ? " (off)" : "")).collect(Collectors.joining(", ")));
        if (cause != null) report.getSystemReport().setDetail("Daggry blames", cause.place());
        if (!game.isGameLoadFinished() || busy || count >= MOST) return false;
        if (error instanceof VirtualMachineError && !(error instanceof StackOverflowError)) return false;
        if (game.gui.screen() instanceof CrashScreen && System.nanoTime() - last < TOO_SOON) return false;
        busy = true;
        try {
            count++;
            Path saved = save(game, game.fillReport(report));
            if (cause != null && cause.mod() != null) {
                cause.mod().stop();
                Errors.add(cause.mod(), cause.mod().id + " crashed minecraft, turned it off\n  " + cause.place() + "\n  " + Crash.describe(error));
            }
            Log.bad(cause == null ? "minecraft crashed, no mod in the error" : "minecraft crashed because of " + cause.place(), null);
            forget();
            finishFrame(game);
            if (game.level != null) game.disconnectWithSavingScreen();
            else if (game.getSingleplayerServer() != null) game.disconnect(new CrashScreen(cause, error, report, saved), false);
            forget();
            game.gui.setScreen(new CrashScreen(cause, error, report, saved));
            last = System.nanoTime();
        } catch (Throwable worse) {
            Log.bad("couldn't get back to the menu after the crash", worse);
            return false;
        } finally {
            busy = false;
        }
        game.run();
        return true;
    }

    private static Path save(Minecraft game, CrashReport report) {
        Path file = report.getSaveFile();
        if (file == null) file = game.gameDirectory.toPath().resolve("crash-reports").resolve("crash-" + Util.getFilenameFormattedDateTime() + "-client.txt");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, report.getFriendlyReport(ReportType.CRASH));
            return file.toAbsolutePath();
        } catch (IOException error) {
            Log.bad("couldn't save the crash report", error);
            return null;
        }
    }

    private static void finishFrame(Minecraft game) throws ReflectiveOperationException, SurfaceException {
        Field field = Minecraft.class.getDeclaredField("windowSurface");
        field.setAccessible(true);
        GpuSurface window = (GpuSurface) field.get(game);
        if (!window.isAcquired()) return;
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        window.blitFromTexture(encoder, game.gameRenderer.mainRenderTarget().getColorTextureView());
        encoder.submit();
        window.present();
        RenderSystem.getDynamicUniforms().reset();
        game.levelRenderer.endFrame();
    }

    private static void forget() throws ReflectiveOperationException {
        Field delayed = BlockableEventLoop.class.getDeclaredField("delayedCrash");
        delayed.setAccessible(true);
        delayed.set(null, null);
    }
}
