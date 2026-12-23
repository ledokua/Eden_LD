package net.ledok.eden_ld.client.clientcheck;

import net.ledok.eden_ld.EdenLD;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineLabel;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * "Your game is outdated" (1.3.180): a picture, the message and two buttons, shown instead of the plain disconnect
 * screen when the server turns this game away for an old modpack. The picture is
 * {@code assets/eden_ld/textures/gui/outdated_client.png} (160×160, drawn 1:1 when it fits; a resource pack can replace it).
 */
public class OutdatedClientScreen extends Screen {

    private static final ResourceLocation PICTURE = ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "textures/gui/outdated_client.png");
    private static final int PICTURE_SIZE = 160;
    private static final int TEXT_WIDTH = 360;
    private static final int BUTTON_WIDTH = 150;
    private static final int GAP = 12;

    private MultiLineLabel message = MultiLineLabel.EMPTY;
    private int pictureSize;
    private int top;

    public OutdatedClientScreen() {
        super(Component.translatable("eden_ld.outdated.title"));
    }

    @Override
    protected void init() {
        message = MultiLineLabel.create(font, Component.translatable("eden_ld.outdated.message"), Math.min(TEXT_WIDTH, width - 40));
        int textHeight = message.getLineCount() * font.lineHeight;
        // The picture shrinks on small windows so the buttons always fit.
        pictureSize = Math.max(32, Math.min(PICTURE_SIZE, height - textHeight - 20 - 3 * GAP - 40));
        int total = pictureSize + GAP + textHeight + 2 * GAP + 20;
        top = Math.max(10, (height - total) / 2);
        int buttonsY = top + pictureSize + GAP + textHeight + 2 * GAP;
        addRenderableWidget(Button.builder(Component.translatable("eden_ld.outdated.quit"), b -> minecraft.stop())
                .bounds(width / 2 - BUTTON_WIDTH - 5, buttonsY, BUTTON_WIDTH, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("eden_ld.outdated.menu"), b -> onClose())
                .bounds(width / 2 + 5, buttonsY, BUTTON_WIDTH, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.blit(PICTURE, (width - pictureSize) / 2, top, 0, 0, pictureSize, pictureSize, pictureSize, pictureSize);
        message.renderCentered(g, width / 2, top + pictureSize + GAP, font.lineHeight, 0xFFFFFF);
    }

    @Override
    public Component getNarrationMessage() {
        return Component.translatable("eden_ld.outdated.message");
    }

    @Override
    public void onClose() {
        minecraft.setScreen(new TitleScreen());
    }
}
