package net.ledok.eden_ld.client.prompt;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.ledok.eden_ld.api.client.ClickLayer;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts.Anchor;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts.Prompt;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts.Style;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.client.freecursor.FreeCursorController;
import net.ledok.eden_ld.client.freecursor.FreeCursorSettings;
import net.ledok.eden_ld.prompt.ClickPromptPayloads.ClickPromptPressed;
import net.ledok.eden_ld.prompt.ClickPromptPayloads.HideClickPrompt;
import net.ledok.eden_ld.prompt.ClickPromptPayloads.ShowClickPrompt;
import net.ledok.vectorlib.client.canvas.BorderAlign;
import net.ledok.vectorlib.client.canvas.RoundedBox;
import net.ledok.vectorlib.client.canvas.VectorCanvas;
import net.ledok.vectorlib.client.canvas.widget.UiSounds;
import net.ledok.vectorlib.client.canvas.widget.WidgetStyle;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Click prompts on the client (1.3.148, {@link net.ledok.eden_ld.api.prompt.EdenClickPrompts}): big themed buttons the
 * server shows, centered low on the screen (above the hotbar, its bars and the action bar text), stacked when there are
 * several. PRIMARY uses the hub theme's accent, DANGER red, NEUTRAL the plain button; a disabled one is dimmed with its
 * reason under it. Pressed with the free cursor (a {@link ClickLayer} target) or the «Press prompt» key (unbound by
 * default: the top enabled prompt, without freeing the cursor). While the cursor isn't free a hint line names the keys.
 * <p>
 * An id shown again is updated in place (no re-animation); a new one fades in. Hidden with F1, while any screen is open
 * and in Eden's tutorial; all go on disconnect.
 */
public final class ClickPromptHud implements ClickLayer.Target {

    private static final float MIN_WIDTH = 120;
    private static final float PAD_X = 14;
    private static final float PAD_Y = 5;
    private static final float TITLE_SCALE = 1.5f;
    private static final float SUB_SCALE = 0.75f;
    private static final float GAP = 4;
    /** Above the action bar text (vanilla draws it 68 px over the bottom) and everything below it. */
    private static final float BOTTOM_CLEARANCE = 78;
    private static final long FADE_MS = 180;
    /** The key and a click send at most this often (the server limits presses to one per 500 ms). */
    private static final long PRESS_GAP_MS = 250;
    private static final int DANGER = 0xFFC0392B;
    private static final int SHADOWED_TEXT = 0xFFE8E8E8;
    private static final int REASON_TEXT = 0xFFFFB0A0;
    private static final ClickPromptHud INSTANCE = new ClickPromptHud();

    public static KeyMapping pressKey;

    /** One shown prompt, and when it first showed (for the fade). */
    private static final class Entry {
        Prompt prompt;
        final long shownAt;

        Entry(Prompt prompt, long shownAt) {
            this.prompt = prompt;
            this.shownAt = shownAt;
        }
    }

    /** A drawn button: its prompt and box (GUI pixels), and the reason line under it. */
    private record Placed(Prompt prompt, float x, float y, float w, float h, float alpha) {
        boolean contains(double px, double py) {
            return px >= x && py >= y && px < x + w && py < y + h;
        }
    }

    private final Map<ResourceLocation, Entry> prompts = new LinkedHashMap<>();
    private List<Placed> placed = List.of();
    private boolean shown;
    @Nullable
    private ResourceLocation pressedId;
    private long lastPress;

    private final VectorCanvas canvas = VectorCanvas.create(MIN_WIDTH, 20);
    private List<Object> signature = List.of();
    private float canvasX;
    private float canvasY;

    private ClickPromptHud() {
    }

    public static void register() {
        pressKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.eden_ld.press_prompt",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, "category.eden_ld.main"));
        ClickLayer.register(INSTANCE);
        HudRenderCallback.EVENT.register((graphics, delta) -> INSTANCE.render(graphics));
        ClientTickEvents.END_CLIENT_TICK.register(INSTANCE::tick);
        ClientPlayNetworking.registerGlobalReceiver(ShowClickPrompt.TYPE, (payload, context) -> INSTANCE.show(payload.prompt()));
        ClientPlayNetworking.registerGlobalReceiver(HideClickPrompt.TYPE, (payload, context) -> {
            if (payload.id().isPresent()) {
                INSTANCE.prompts.remove(payload.id().get());
            } else {
                INSTANCE.prompts.clear();
            }
        });
        // Directly, not via client.execute: JOIN runs inside the login packet's task, so execute would queue the clear
        // behind packets already waiting, and wipe a ShowClickPrompt the server sent right on join (START button gone
        // after a rejoin; Arenas_LD 2026-12-23). The server forgets its prompt state on disconnect, so it resends.
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> INSTANCE.clear());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(INSTANCE::clear));
    }

    private void clear() {
        prompts.clear();
        placed = List.of();
        pressedId = null;
    }

    private void show(Prompt prompt) {
        Entry entry = prompts.get(prompt.id());
        if (entry != null) {
            entry.prompt = prompt;
        } else {
            prompts.put(prompt.id(), new Entry(prompt, System.currentTimeMillis()));
        }
    }

    // ---------------------------------------------------------------- state

    /** Whether prompts draw now (F1, any screen, the tutorial hide them). */
    private boolean visible(Minecraft minecraft) {
        return minecraft.player != null && !minecraft.options.hideGui && minecraft.screen == null
                && !FreeCursorController.inTutorial() && !prompts.isEmpty();
    }

    /** The prompts to draw: a WORLD anchor only within its distance (it has no world drawing yet). */
    private List<Entry> drawn(Minecraft minecraft) {
        List<Entry> out = new ArrayList<>(prompts.size());
        for (Entry entry : prompts.values()) {
            Anchor anchor = entry.prompt.anchor();
            if (anchor.kind() == Anchor.Kind.WORLD && anchor.maxDistance() > 0 && anchor.pos() != null
                    && minecraft.player != null
                    && minecraft.player.position().distanceToSqr(anchor.pos()) > anchor.maxDistance() * anchor.maxDistance()) {
                continue;
            }
            out.add(entry);
        }
        return out;
    }

    private void tick(Minecraft minecraft) {
        if (pressKey == null) {
            return;
        }
        while (pressKey.consumeClick()) {
            if (shown && minecraft.player != null && minecraft.player.isAlive()) {
                for (Placed p : placed) {
                    if (p.prompt().enabled()) {
                        press(p.prompt().id());
                        break;
                    }
                }
            }
        }
    }

    private void press(ResourceLocation id) {
        long now = System.currentTimeMillis();
        if (now - lastPress < PRESS_GAP_MS || !ClientPlayNetworking.canSend(ClickPromptPressed.TYPE)) {
            return;
        }
        lastPress = now;
        UiSounds.click();
        ClientPlayNetworking.send(new ClickPromptPressed(id));
    }

    // ---------------------------------------------------------------- ClickLayer.Target

    @Override
    @Nullable
    public ClickLayer.Box box() {
        if (!shown || !FreeCursorController.active() || placed.isEmpty()) {
            return null;
        }
        float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
        for (Placed p : placed) {
            x0 = Math.min(x0, p.x());
            y0 = Math.min(y0, p.y());
            x1 = Math.max(x1, p.x() + p.w());
            y1 = Math.max(y1, p.y() + p.h());
        }
        return new ClickLayer.Box(x0, y0, x1 - x0, y1 - y0);
    }

    @Nullable
    private Placed at(double px, double py) {
        for (Placed p : placed) {
            if (p.contains(px, py)) {
                return p;
            }
        }
        return null;
    }

    @Override
    public boolean click(double px, double py, int button) {
        Placed p = at(px, py);
        // A click on a disabled prompt (or between two) is swallowed: the layer keeps it from the game.
        if (button != 0 || p == null || !p.prompt().enabled()) {
            return false;
        }
        pressedId = p.prompt().id();
        return true;
    }

    @Override
    public void release(double px, double py, int button) {
        ResourceLocation id = pressedId;
        pressedId = null;
        Placed p = at(px, py);
        if (id != null && p != null && p.prompt().id().equals(id) && p.prompt().enabled()) {
            press(id);
        }
    }

    @Override
    public int priority() {
        return 10;
    }

    // ---------------------------------------------------------------- drawing

    private void render(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        shown = visible(minecraft);
        if (!shown) {
            placed = List.of();
            return;
        }
        List<Entry> entries = drawn(minecraft);
        if (entries.isEmpty()) {
            placed = List.of();
            return;
        }
        Font font = minecraft.font;
        boolean free = FreeCursorController.active();
        Component hint = free ? null : hint(entries);

        // Sizes, then the stack's height: the buttons with their reason lines, then the hint, bottom-anchored.
        long now = System.currentTimeMillis();
        List<float[]> sizes = new ArrayList<>(entries.size());
        float total = 0;
        for (Entry entry : entries) {
            Prompt prompt = entry.prompt;
            float w = Math.max(MIN_WIDTH, font.width(prompt.title()) * TITLE_SCALE + PAD_X * 2);
            float h = PAD_Y * 2 + font.lineHeight * TITLE_SCALE;
            if (prompt.subtitle() != null) {
                w = Math.max(w, font.width(prompt.subtitle()) * SUB_SCALE + PAD_X * 2);
                h += 2 + font.lineHeight * SUB_SCALE;
            }
            w = Math.min(w, graphics.guiWidth() - 8);
            sizes.add(new float[]{Mth.ceil(w), Mth.ceil(h)});
            total += h + (reasonShown(prompt) ? font.lineHeight + 2 : 0) + GAP;
        }
        total -= GAP;
        if (hint != null) {
            total += font.lineHeight + 3;
        }
        int guiWidth = graphics.guiWidth();
        int guiHeight = graphics.guiHeight();
        // Low on the screen, but never over the crosshair.
        float top = Math.max(guiHeight / 2f + 14, guiHeight - BOTTOM_CLEARANCE - total);

        List<Placed> next = new ArrayList<>(entries.size());
        float y = top;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            float w = sizes.get(i)[0];
            float h = sizes.get(i)[1];
            float alpha = Mth.clamp((now - entry.shownAt) / (float) FADE_MS, 0, 1);
            next.add(new Placed(entry.prompt, Mth.floor((guiWidth - w) / 2), Mth.floor(y), w, h, alpha));
            y += h + (reasonShown(entry.prompt) ? font.lineHeight + 2 : 0) + GAP;
        }
        placed = next;

        Placed hovered = free ? at(FreeCursorController.mouseX(), FreeCursorController.mouseY()) : null;
        drawSkins(graphics, hovered);
        for (Placed p : placed) {
            drawTexts(graphics, font, p, p == hovered);
        }
        if (hint != null) {
            float hy = y - GAP + 3;
            int color = withAlpha(SHADOWED_TEXT, 0.85f);
            graphics.drawCenteredString(font, hint, guiWidth / 2, (int) hy, color);
        }
    }

    private static boolean reasonShown(Prompt prompt) {
        return !prompt.enabled() && prompt.disabledReason() != null;
    }

    /** The buttons' skins on one canvas, rebuilt only when a prompt, the hover or the theme changes (or a fade runs). */
    private void drawSkins(GuiGraphics graphics, @Nullable Placed hovered) {
        float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
        for (Placed p : placed) {
            x0 = Math.min(x0, p.x());
            y0 = Math.min(y0, p.y());
            x1 = Math.max(x1, p.x() + p.w());
            y1 = Math.max(y1, p.y() + p.h());
        }
        List<Object> next = new ArrayList<>();
        next.add(EdenParchment.WIDGETS);
        next.add(EdenParchment.ACCENT);
        for (Placed p : placed) {
            next.add(p.x() - x0);
            next.add(p.y() - y0);
            next.add(p.w());
            next.add(p.h());
            next.add(p.prompt().style());
            next.add(p.prompt().enabled());
            next.add(p == hovered);
            next.add(Math.round(p.alpha() * 20));
        }
        if (!next.equals(signature)) {
            signature = next;
            canvas.clear();
            canvas.size(x1 - x0, y1 - y0);
            WidgetStyle style = EdenParchment.WIDGETS;
            for (Placed p : placed) {
                float bx = p.x() - x0;
                float by = p.y() - y0;
                boolean enabled = p.prompt().enabled();
                WidgetStyle.Skin skin = !enabled ? style.buttonDisabled() : p == hovered ? style.buttonHover() : style.button();
                var node = skin.create(bx, by, p.w(), p.h());
                node.opacity(p.alpha());
                canvas.add(node);
                int color = color(p.prompt().style());
                if (color != 0) {
                    int tint = enabled ? (p == hovered ? 0x40 : 0x2C) : 0x14;
                    int border = enabled ? 0xFF : 0x80;
                    RoundedBox box = RoundedBox.of(bx, by, p.w(), p.h()).radius(2)
                            .fill((tint << 24) | (color & 0xFFFFFF))
                            .border((border << 24) | (color & 0xFFFFFF), enabled ? 1.5f : 1f, BorderAlign.INSIDE);
                    box.opacity(p.alpha());
                    canvas.add(box);
                }
            }
        }
        canvasX = x0;
        canvasY = y0;
        canvas.renderHud(graphics, canvasX, canvasY);
    }

    /** The style's color: the theme's accent, red, or none (plain button). */
    private static int color(Style style) {
        return switch (style) {
            case PRIMARY -> EdenParchment.ACCENT;
            case DANGER -> DANGER;
            case NEUTRAL -> 0;
        };
    }

    private void drawTexts(GuiGraphics graphics, Font font, Placed p, boolean hovered) {
        Prompt prompt = p.prompt();
        int textColor = !prompt.enabled() ? EdenParchment.BUTTON_TEXT_DISABLED
                : hovered ? EdenParchment.BUTTON_TEXT_HOVER : EdenParchment.BUTTON_TEXT;
        textColor = withAlpha(textColor, p.alpha());
        boolean shadow = EdenParchment.TEXT_SHADOW;
        float cx = p.x() + p.w() / 2;
        float ty = p.y() + PAD_Y;
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 50);
        drawScaled(graphics, font, prompt.title(), cx, ty, TITLE_SCALE, textColor, shadow);
        if (prompt.subtitle() != null) {
            drawScaled(graphics, font, prompt.subtitle(), cx, ty + font.lineHeight * TITLE_SCALE + 2, SUB_SCALE,
                    textColor, shadow);
        }
        if (reasonShown(prompt)) {
            graphics.drawCenteredString(font, prompt.disabledReason(), (int) cx, (int) (p.y() + p.h() + 2),
                    withAlpha(REASON_TEXT, p.alpha()));
        }
        graphics.pose().popPose();
    }

    private static void drawScaled(GuiGraphics graphics, Font font, Component text, float cx, float y, float scale,
                                   int color, boolean shadow) {
        graphics.pose().pushPose();
        graphics.pose().translate(cx - font.width(text) * scale / 2, y, 0);
        graphics.pose().scale(scale, scale, 1);
        graphics.drawString(font, text, 0, 0, color, shadow);
        graphics.pose().popPose();
    }

    private static int withAlpha(int argb, float alpha) {
        int a = Math.round(((argb >>> 24) & 0xFF) * Mth.clamp(alpha, 0.05f, 1f));
        return (a << 24) | (argb & 0xFFFFFF);
    }

    /** How to press while the cursor isn't free: the free-cursor key and/or the «Press prompt» key; null with nothing enabled. */
    @Nullable
    private static Component hint(List<Entry> entries) {
        boolean anyEnabled = false;
        for (Entry entry : entries) {
            anyEnabled |= entry.prompt.enabled();
        }
        if (!anyEnabled) {
            return null;
        }
        KeyMapping cursorKey = FreeCursorController.key;
        boolean cursor = FreeCursorSettings.enabled() && cursorKey != null && !cursorKey.isUnbound();
        boolean press = pressKey != null && !pressKey.isUnbound();
        boolean toggle = FreeCursorSettings.mode() == FreeCursorSettings.Mode.TOGGLE;
        String mode = toggle ? "toggle" : "hold";
        if (cursor && press) {
            return Component.translatable("hud.eden_ld.prompt.hint." + mode + "_or_key",
                    cursorKey.getTranslatedKeyMessage(), pressKey.getTranslatedKeyMessage());
        }
        if (cursor) {
            return Component.translatable("hud.eden_ld.prompt.hint." + mode, cursorKey.getTranslatedKeyMessage());
        }
        if (press) {
            return Component.translatable("hud.eden_ld.prompt.hint.key", pressKey.getTranslatedKeyMessage());
        }
        return Component.translatable("hud.eden_ld.prompt.hint.none");
    }
}
