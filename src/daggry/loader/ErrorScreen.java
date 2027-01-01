package daggry.loader;

import com.mojang.blaze3d.Blaze3D;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

final class ErrorScreen extends Screen {
    private static final int WIDE = 100;
    private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this);
    private final String text = Errors.text();
    private FittingMultiLineTextWidget shown;

    ErrorScreen() {
        super(Component.literal(Errors.title()));
    }

    @Override
    protected void init() {
        layout.addTitleHeader(title, font);
        shown = layout.addToContents(new FittingMultiLineTextWidget(0, 0, width - 40, layout.getContentHeight() - 16, Component.literal(text), font));
        LinearLayout buttons = layout.addToFooter(LinearLayout.horizontal().spacing(8));
        buttons.addChild(Button.builder(Component.literal("Open Mods Folder"), b -> Blaze3D.openPath(Mods.dir)).width(WIDE).build());
        buttons.addChild(Button.builder(Component.literal("Copy"), b -> {
            minecraft.keyboardHandler.setClipboard(text);
            b.setMessage(Component.literal("Copied"));
        }).width(WIDE).build());
        buttons.addChild(Button.builder(CommonComponents.GUI_BACK, b -> onClose()).width(WIDE).build());
        layout.visitWidgets(this::addRenderableWidget);
        repositionElements();
    }

    @Override
    protected void repositionElements() {
        shown.setWidth(width - 40);
        shown.setHeight(layout.getContentHeight() - 16);
        layout.arrangeElements();
    }

    @Override
    public Component getNarrationMessage() {
        return CommonComponents.joinForNarration(title, Component.literal(text));
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(new TitleScreen());
    }
}
