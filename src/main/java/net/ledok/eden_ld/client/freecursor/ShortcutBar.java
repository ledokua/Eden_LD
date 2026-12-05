package net.ledok.eden_ld.client.freecursor;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.ledok.eden_ld.api.client.ClickLayer;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.client.hub.HubIcons;
import net.ledok.eden_ld.client.hub.HubNotifications;
import net.ledok.eden_ld.client.hub.HubState;
import net.ledok.eden_ld.client.hub.HubTab;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.ledok.vectorlib.client.canvas.RoundedBox;
import net.ledok.vectorlib.client.canvas.BoxStyle;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.Stroke;
import net.ledok.vectorlib.client.canvas.VectorCanvas;
import net.ledok.vectorlib.client.canvas.widget.UiSounds;
import net.ledok.vectorlib.client.canvas.widget.WidgetStyle;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The shortcut bar (1.3.147): a column of square buttons on the left edge, vertically centered, for hub tabs and other
 * mods' windows ({@link Shortcuts}). Clicked with the free cursor ({@link FreeCursorController}); a click opens the hub
 * on that tab, presses the mod's key mapping or sends its command. Labels show on hover only.
 * <p>
 * Shown while the cursor is free (the default), or always but dimmed and not clickable until it's free (⚙ Settings →
 * Shortcuts). Hidden with F1, while any screen is open, in Eden's tutorial and with the free cursor off. Hub tab
 * buttons use the hub's own icon and the theme's button skin, and carry the hub's badges (unread mail, dailies to claim,
 * kits ready, invites, reports; a dot for a tab never opened). Too many buttons for the height wrap into a second
 * column; the bar keeps clear of the chat at the bottom left.
 */
public final class ShortcutBar implements ClickLayer.Target {

    private static final float SIZE = 20;
    private static final float GAP = 2;
    private static final float STEP = SIZE + GAP;
    private static final float LEFT = 4;
    /** Below the top edge (Xaero's and other mods' HUD texts start there on the left). */
    private static final float TOP = 24;
    private static final float ICON = 16;
    private static final int OUTLINE = 0xC0000000;
    private static final ShortcutBar INSTANCE = new ShortcutBar();

    private List<Shortcuts.Shortcut> buttons = List.of();
    private int listRevision = -1;
    private int ticksToRefresh;
    private boolean homeRequested;

    /** The last layout (GUI pixels): where the bar sits and its grid. */
    private float x;
    private float y;
    private int rows = 1;
    private int columns = 1;
    private boolean shown;
    private int pressedIndex = -1;

    private final VectorCanvas canvas = VectorCanvas.create(SIZE, SIZE);
    private List<Object> signature = List.of();
    private final java.util.Map<Integer, BoxStyle> badgeStyles = new java.util.HashMap<>();

    private ShortcutBar() {
    }

    public static void register() {
        ClickLayer.register(INSTANCE);
        HudRenderCallback.EVENT.register((graphics, delta) -> INSTANCE.render(graphics));
        ClientTickEvents.END_CLIENT_TICK.register(client -> INSTANCE.tick(client));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            INSTANCE.homeRequested = false;
            INSTANCE.ticksToRefresh = 0;
        });
    }

    // ---------------------------------------------------------------- state

    private void tick(Minecraft minecraft) {
        if (minecraft.player == null) {
            buttons = List.of();
            return;
        }
        // Availability follows the server's data (a tab appears, staff status): look again twice a second.
        if (--ticksToRefresh <= 0 || listRevision != FreeCursorSettings.revision()) {
            ticksToRefresh = 10;
            listRevision = FreeCursorSettings.revision();
            buttons = Shortcuts.shown();
        }
        // Hub tabs that depend on the Home data (Friends, Waystones, Moderation) and their badges need it once; the hub
        // asks for it when it opens, the bar when it first shows.
        if (shown && !homeRequested && HubState.homeData == null
                && ClientPlayNetworking.canSend(HubPayloads.HomeDataRequest.TYPE)) {
            homeRequested = true;
            ClientPlayNetworking.send(HubPayloads.HomeDataRequest.INSTANCE);
        }
    }

    /** Whether the bar draws now, and whether it takes clicks. */
    private boolean visible(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.options.hideGui || minecraft.screen != null
                || FreeCursorController.inTutorial() || !FreeCursorSettings.enabled() || buttons.isEmpty()) {
            return false;
        }
        if (FreeCursorController.active()) {
            return true;
        }
        return FreeCursorSettings.bar() == FreeCursorSettings.Bar.ALWAYS_DIMMED && !minecraft.getDebugOverlay().showDebugScreen();
    }

    // ---------------------------------------------------------------- layout

    private void layout(Minecraft minecraft, int guiWidth, int guiHeight) {
        var chat = minecraft.gui.getChat();
        // The chat's lines sit above the bottom 40 px; keep the bar above them.
        float bottom = guiHeight - 40 - (float) (chat.getHeight() * chat.getScale()) - GAP;
        float space = Math.max(STEP, bottom - TOP + GAP);
        rows = Math.max(1, Math.min(buttons.size(), (int) (space / STEP)));
        columns = (buttons.size() + rows - 1) / rows;
        float height = rows * STEP - GAP;
        y = Math.max(TOP, Math.min(guiHeight / 2f - height / 2, bottom - height));
        if (y + height > guiHeight) {
            y = Math.max(0, guiHeight - height);
        }
        x = LEFT;
    }

    private float cellX(int index) {
        return x + (index / rows) * STEP;
    }

    private float cellY(int index) {
        return y + (index % rows) * STEP;
    }

    private int indexAt(double px, double py) {
        for (int i = 0; i < buttons.size(); i++) {
            float cx = cellX(i);
            float cy = cellY(i);
            if (px >= cx && py >= cy && px < cx + SIZE && py < cy + SIZE) {
                return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- ClickLayer.Target

    @Override
    @Nullable
    public ClickLayer.Box box() {
        if (!shown || !FreeCursorController.active() || buttons.isEmpty()) {
            return null;
        }
        return new ClickLayer.Box(x, y, columns * STEP - GAP, rows * STEP - GAP);
    }

    @Override
    public boolean click(double px, double py, int button) {
        if (button != 0) {
            return false;
        }
        pressedIndex = indexAt(px, py);
        return pressedIndex >= 0;
    }

    @Override
    public void release(double px, double py, int button) {
        int index = pressedIndex;
        pressedIndex = -1;
        if (index >= 0 && index == indexAt(px, py) && index < buttons.size()) {
            UiSounds.click();
            buttons.get(index).run();
        }
    }

    @Override
    @Nullable
    public List<Component> tooltip(double px, double py) {
        int index = indexAt(px, py);
        if (index < 0 || index >= buttons.size()) {
            return null;
        }
        Shortcuts.Shortcut shortcut = buttons.get(index);
        List<Component> lines = new ArrayList<>();
        lines.add(shortcut.label());
        HubTab tab = shortcut.hubTab();
        if (tab != null) {
            int count = HubNotifications.count(tab);
            String newsKey = "gui.eden_ld.hub.tab.news." + tab.name().toLowerCase(Locale.ROOT);
            if (count > 0 && net.minecraft.client.resources.language.I18n.exists(newsKey)) {
                lines.add(Component.translatable(newsKey, count));
            } else if (count == 0 && HubNotifications.isNew(tab)) {
                lines.add(Component.translatable("gui.eden_ld.hub.tab.new"));
            }
        }
        return lines;
    }

    // ---------------------------------------------------------------- drawing

    private void render(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        shown = visible(minecraft);
        if (shown) {
            layout(minecraft, graphics.guiWidth(), graphics.guiHeight());
            draw(minecraft, graphics);
        }
        // Any target's tooltip (the bar's or another mod's), over the HUD, while the cursor is free.
        if (FreeCursorController.active() && minecraft.screen == null && !minecraft.options.hideGui) {
            double mx = FreeCursorController.mouseX();
            double my = FreeCursorController.mouseY();
            ClickLayer.Target target = ClickLayer.at(mx, my);
            List<Component> lines = target == null ? null : target.tooltip(mx, my);
            if (lines != null && !lines.isEmpty()) {
                graphics.pose().pushPose();
                graphics.pose().translate(0, 0, 400);
                graphics.renderComponentTooltip(minecraft.font, lines, (int) mx, (int) my);
                graphics.pose().popPose();
            }
        }
    }

    private void draw(Minecraft minecraft, GuiGraphics graphics) {
        boolean active = FreeCursorController.active();
        int hovered = active ? indexAt(FreeCursorController.mouseX(), FreeCursorController.mouseY()) : -1;
        List<Object> next = new ArrayList<>();
        next.add(rows);
        next.add(columns);
        next.add(hovered);
        next.add(EdenParchment.WIDGETS);
        next.add(net.ledok.eden_ld.client.theme.HubThemes.selected());
        next.add(HubIcons.dailiesDone());
        next.add(HubIcons.mailUnread());
        next.add(HubState.settingsData == null || HubState.settingsData.themeIconsOff());
        for (Shortcuts.Shortcut shortcut : buttons) {
            next.add(shortcut.id());
        }
        if (!next.equals(signature)) {
            signature = next;
            rebuild(hovered);
        }
        canvas.renderHud(graphics, x, y);

        // Item icons (shortcuts without hub art), then badges over them, then the dimming.
        for (int i = 0; i < buttons.size(); i++) {
            Shortcuts.Shortcut shortcut = buttons.get(i);
            HubTab tab = shortcut.hubTab();
            if (tab == null || HubIcons.tabNode(tab, ICON) == null) {
                ItemStack stack = shortcut.iconStack();
                graphics.renderItem(stack, (int) (cellX(i) + (SIZE - 16) / 2), (int) (cellY(i) + (SIZE - 16) / 2));
            }
        }
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 300);
        for (int i = 0; i < buttons.size(); i++) {
            HubTab tab = buttons.get(i).hubTab();
            if (tab != null) {
                badge(graphics, minecraft.font, tab, cellX(i), cellY(i));
            }
        }
        if (!active) {
            int veil = (EdenParchment.PANEL & 0x00FFFFFF) | 0x99000000;
            for (int i = 0; i < buttons.size(); i++) {
                graphics.fill((int) cellX(i), (int) cellY(i), (int) (cellX(i) + SIZE), (int) (cellY(i) + SIZE), veil);
            }
        }
        graphics.pose().popPose();
        graphics.flush();
    }

    /** The buttons' skins and hub art (the canvas is redrawn only when something of it changed). */
    private void rebuild(int hovered) {
        canvas.clear();
        canvas.size(columns * STEP - GAP, rows * STEP - GAP);
        WidgetStyle style = EdenParchment.WIDGETS;
        for (int i = 0; i < buttons.size(); i++) {
            float cx = (i / rows) * STEP;
            float cy = (i % rows) * STEP;
            boolean lit = i == hovered;
            canvas.add(styleSkin(style, lit).create(cx, cy, SIZE, SIZE));
            if (lit) {
                canvas.add(Shapes.rect(cx + 0.5f, cy + 0.5f, SIZE - 1, SIZE - 1).stroke(Stroke.of(style.accent(), 1)));
            }
            HubTab tab = buttons.get(i).hubTab();
            CanvasNode art = tab == null ? null : HubIcons.tabNode(tab, ICON);
            if (art != null) {
                canvas.add(art.at(cx + (SIZE - ICON) / 2, cy + (SIZE - ICON) / 2));
            }
        }
    }

    private static WidgetStyle.Skin styleSkin(WidgetStyle style, boolean lit) {
        return lit ? style.buttonHover() : style.button();
    }

    /** The hub's news on a tab: a count badge in the top-right corner, or a dot for a tab never opened. */
    private void badge(GuiGraphics graphics, Font font, HubTab tab, float cx, float cy) {
        int count = HubNotifications.count(tab);
        boolean fresh = count == 0 && HubNotifications.isNew(tab);
        if (count == 0 && !fresh) {
            return;
        }
        int color = HubNotifications.color();
        BoxStyle style = badgeStyles.computeIfAbsent(color,
                c -> BoxStyle.fill(c).withRadius(BoxStyle.PILL).withBorder(OUTLINE, 1));
        if (fresh) {
            RoundedBox.draw(graphics, cx + SIZE - 5, cy - 1, 6, 6, style, true);
            return;
        }
        String number = count > 9 ? "9+" : String.valueOf(count);
        float scale = 0.75f;
        float textWidth = font.width(number) * scale;
        float height = 9;
        float width = Math.max(height, textWidth + 5);
        float bx = cx + SIZE - width + 2;
        float by = cy - 3;
        RoundedBox.draw(graphics, bx, by, width, height, style, true);
        graphics.pose().pushPose();
        graphics.pose().translate(bx + width / 2 - textWidth / 2 + 0.5f, by + 2, 1);
        graphics.pose().scale(scale, scale, 1);
        graphics.drawString(font, number, 0, 0, 0xFFFFFFFF, false);
        graphics.pose().popPose();
    }
}
