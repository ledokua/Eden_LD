package net.ledok.eden_ld.client.hub;

import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.hub.HubSettings;
import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.ledok.vectorlib.client.canvas.Icons;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.Stroke;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.UiSounds;
import net.ledok.vectorlib.client.canvas.widget.Widget;
import net.ledok.vectorlib.client.canvas.widget.WidgetStyle;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A hub destination with a theme icon and a tooltip. News shows as a badge in the top right
 * corner — a count, or a dot for a tab never opened — or as a glow around the bookmark, in the
 * player's notification color (Settings → Visual, Notifications). Live: it redraws itself when
 * a count changes while the hub is open.
 */
final class TabBookmark extends Widget {

    /** Placeholder shapes; drawn icons are bigger. */
    private static final float ICON = 8;
    private static final float ART = 13;
    private static final float COMPACT_ART = 16;
    private static final float COMPACT_WIDTH = 24;
    private static final float LABEL_X = 21;
    private static final float LABEL_INSET = 8;
    private static final int OUTLINE = 0xC0000000;

    private final HubTab tab;
    private final boolean active;
    private final boolean compact;
    private final Runnable onClick;
    private boolean pressed;

    TabBookmark(HubTab tab, boolean active, boolean compact, float height, Runnable onClick, WidgetStyle activeStyle) {
        super(compact ? COMPACT_WIDTH : labeledWidth(tab), height);
        this.tab = tab;
        this.active = active;
        this.compact = compact;
        this.onClick = onClick;
        sizing(Sizing.fixed(width), Sizing.fixed(height));
        if (active) {
            style(activeStyle);
        }
        tooltip(this::newsTooltip);
        bind(() -> List.of(HubNotifications.count(tab), HubNotifications.isNew(tab), HubNotifications.style(),
                HubNotifications.color(), tab == HubTab.DAILIES && HubIcons.dailiesDone(),
                tab == HubTab.MAIL && HubIcons.mailUnread()));
    }

    /** The label width at the current font and language, with space for the icon and text insets. */
    private static float labeledWidth(HubTab tab) {
        return Math.min(128, LABEL_X + LABEL_INSET + Minecraft.getInstance().font.width(tab.displayName()));
    }

    private List<Component> newsTooltip() {
        List<Component> lines = new ArrayList<>();
        lines.add(tab.displayName());
        int count = HubNotifications.count(tab);
        String newsKey = "gui.eden_ld.hub.tab.news." + tab.name().toLowerCase(Locale.ROOT);
        if (count > 0) {
            // A tab whose news line has no translation shows no line rather than the raw key (review finding 80).
            if (net.minecraft.client.resources.language.I18n.exists(newsKey)) {
                lines.add(Component.translatable(newsKey, count));
            }
        } else if (HubNotifications.isNew(tab)) {
            lines.add(Component.translatable("gui.eden_ld.hub.tab.new"));
        }
        return lines.isEmpty() ? null : lines;
    }

    @Override
    protected void rebuild() {
        boolean lit = hovered || focused;
        if (compact || active || lit || pressed) {
            WidgetStyle.Skin skin = pressed ? style.buttonPressed() : lit ? style.buttonHover() : style.button();
            add(skin.create(0, 0, width, height));
        } else {
            add(Shapes.rect(0, 0, width, height).fill(EdenParchment.ROW_BG));
        }
        if (lit && !pressed && (!active || focused)) {
            add(Shapes.rect(0.5f, 0.5f, width - 1, height - 1).stroke(Stroke.of(style.accent(), 1)));
        }
        int text = lit ? style.textHover() : style.text();
        HubIcons.Icon art = HubIcons.tab(tab);
        float size = art == null ? ICON : compact ? COMPACT_ART : ART;
        float x = compact ? (width - size) / 2 : 5 + (ART - size) / 2;
        add(icon(art, size, text).at(x, (height - size) / 2));
        if (!compact) {
            add(TextNode.of(tab.displayName()).at(LABEL_X, textY(height))
                    .maxWidth((int) (width - LABEL_X - LABEL_INSET))
                    .ellipsis(true).color(text).shadow(style.textShadow()));
            if (active) {
                add(Shapes.rect(5, height - 2, width - 10, 1).fill(style.accent()));
            }
        }
        news();
    }

    /** The tab's drawn icon; until one exists a colored square or circle; the settings bookmark keeps its gear. */
    private CanvasNode icon(HubIcons.Icon art, float size, int textColor) {
        if (art != null) {
            return art.node(size);
        }
        if (tab == HubTab.SETTINGS) {
            return Icons.gear(ICON, textColor);
        }
        return tab.round
                ? Shapes.circle(ICON / 2, ICON / 2, ICON / 2).fill(tab.iconColor).stroke(OUTLINE, 1)
                : Shapes.rect(0, 0, ICON, ICON).fill(tab.iconColor).stroke(OUTLINE, 1);
    }

    private void news() {
        int count = HubNotifications.count(tab);
        boolean fresh = count == 0 && HubNotifications.isNew(tab);
        if (count == 0 && !fresh) {
            return;
        }
        int color = HubNotifications.color();
        HubSettings.NotifyStyle style = HubNotifications.style();
        if (style != HubSettings.NotifyStyle.BADGE) {
            // Keep the glow inside the tile, clear of adjacent labels.
            add(Shapes.rect(1.5f, 1.5f, width - 3, height - 3).stroke(Stroke.of(color, 1)));
            add(Shapes.rect(2.5f, 2.5f, width - 5, height - 5).stroke(Stroke.of((color & 0x00FFFFFF) | 0x60000000, 1)));
        }
        if (style == HubSettings.NotifyStyle.GLOW) {
            return;
        }
        if (fresh) {
            add(Shapes.circle(width - 3, compact ? 3 : 1, compact ? 3 : 2.5f).fill(color).stroke(OUTLINE, 1));
            return;
        }
        String number = count > 9 ? "9+" : String.valueOf(count);
        float scale = 0.75f;
        float textWidth = Minecraft.getInstance().font.width(number) * scale;
        float badgeHeight = 9;
        float badgeWidth = Math.max(badgeHeight, textWidth + 5);
        float x = width - badgeWidth + (compact ? 2 : 1);
        float y = compact ? -3 : -4;
        add(Shapes.roundRect(x, y, badgeWidth, badgeHeight, badgeHeight / 2).fill(color).stroke(OUTLINE, 1));
        add(TextNode.of(number).scale(scale).align(TextNode.Align.CENTER)
                .at(x + badgeWidth / 2 + 0.5f, y + 2).color(0xFFFFFFFF).shadow(false));
    }

    @Override
    public boolean onMouseDown(float x, float y, int button) {
        if (button != 0) {
            return false;
        }
        pressed = true;
        refresh();
        return true;
    }

    @Override
    public void onMouseUp(float x, float y, int button) {
        boolean inside = pressed && bounds().contains(x, y);
        pressed = false;
        refresh();
        if (inside) {
            UiSounds.click();
            onClick.run();
        }
    }

    @Override
    public boolean focusable() {
        return true;
    }

    @Override
    public boolean onKeyPressed(int key, int scanCode, int modifiers) {
        if (key == 257 || key == 335 || key == 32) {
            UiSounds.click();
            onClick.run();
            return true;
        }
        return false;
    }

    @Override
    public Cursor cursor() {
        return Cursor.HAND;
    }
}
