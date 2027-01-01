package daggry.loader;

import com.mojang.blaze3d.Blaze3D;

import net.minecraft.CrashReport;
import net.minecraft.ReportType;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;

final class CrashScreen extends Screen {
    private static final int WIDE = 100;
    private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this);
    private final Component text;
    private final CrashReport report;
    private final Path saved;
    private MultiLineTextWidget shown;

    CrashScreen(Crash.Cause cause, Throwable error, CrashReport report, Path saved) {
        super(Component.literal("Minecraft crashed"));
        this.report = report;
        this.saved = saved;
        String who = cause == null ? "No mod shows up in the error."
            : cause.mod() == null ? cause.place()
            : cause.mod().id + " caused it, so it's turned off now.\n" + cause.place();
        this.text = Component.literal(who + "\n\n" + Crash.describe(error));
    }

    @Override
    protected void init() {
        layout.addTitleHeader(title, font);
        shown = layout.addToContents(new MultiLineTextWidget(text, font).setCentered(true).setMaxRows(12));
        LinearLayout buttons = layout.addToFooter(LinearLayout.horizontal().spacing(8));
        if (saved != null) buttons.addChild(Button.builder(Component.literal("Open Report"), b -> Blaze3D.openPath(saved)).width(WIDE).build());
        buttons.addChild(Button.builder(Component.literal("Copy Report"), b -> {
            minecraft.keyboardHandler.setClipboard(report.getFriendlyReport(ReportType.CRASH));
            b.setMessage(Component.literal("Copied"));
        }).width(WIDE).build());
        buttons.addChild(Button.builder(Component.literal("Title Screen"), b -> onClose()).width(WIDE).build());
        layout.visitWidgets(this::addRenderableWidget);
        repositionElements();
    }

    @Override
    protected void repositionElements() {
        shown.setMaxWidth(width - 50);
        layout.arrangeElements();
    }

    @Override
    public Component getNarrationMessage() {
        return CommonComponents.joinForNarration(title, text);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(new TitleScreen());
    }
}
