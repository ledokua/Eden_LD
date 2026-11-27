package net.ledok.eden_ld.client.hub;

import net.ledok.eden_ld.chat.LegacyText;
import net.ledok.eden_ld.hub.HubPayloads;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Player names as the hub shows them: LuckPerms prefix + name + suffix, for players online
 * on this server (the server syncs {@link HubPayloads.NameStyles}). Prefixes use the usual
 * legacy codes — {@code &c}, {@code §l}, {@code &#ff8800} — parsed into real styles. A role icon
 * ({@code chat.RoleIcons}: an emoji glyph, the role's name on hover) goes first and stands in for a role group's
 * prefix (the server sends the prefix empty then; another group's prefix stays after the icon); the name tag above
 * their head shows it too ({@code PlayerRendererMixin}).
 */
public final class PlayerNames {

    /**
     * {@code roleIcon}: the icon glyph and a space, or empty; {@code roleName}: its hover text, or ""; {@code title}:
     * the id of the title they show, or "" ({@link ClientTitles} renders it).
     */
    private record Decoration(Component prefix, Component suffix, Component guildTag, int nameColor, Component roleIcon,
                              String roleName, String title) {
    }

    private static final Map<UUID, Decoration> DECORATIONS = new ConcurrentHashMap<>();

    private PlayerNames() {
    }

    /**
     * The server's styles (sent on every join and leave, and when a prefix, role or title changes). Returns the
     * players whose look changed — added, gone or restyled — so the hub redraws only their names (report #40).
     */
    public static java.util.Set<UUID> onStyles(HubPayloads.NameStyles styles) {
        Map<UUID, Decoration> before = Map.copyOf(DECORATIONS);
        DECORATIONS.clear();
        for (HubPayloads.NameStyle style : styles.styles()) {
            Component tag = style.guildTag().isEmpty() ? Component.empty()
                    : Component.literal("[" + style.guildTag() + "] ")
                            .withStyle(s -> s.withColor(style.guildColor()));
            Component icon = style.roleIcon().isEmpty() ? Component.empty()
                    : Component.empty().append(net.ledok.eden_ld.chat.RoleIcons.glyph(style.roleIcon(),
                            Component.literal(style.roleName()))).append(" ");
            DECORATIONS.put(style.uuid(), new Decoration(parseLegacy(style.prefix()), parseLegacy(style.suffix()), tag,
                    style.nameColor(), icon, style.roleName(), style.title()));
        }
        java.util.Set<UUID> changed = new java.util.HashSet<>();
        before.forEach((uuid, decoration) -> {
            if (!decoration.equals(DECORATIONS.get(uuid))) {
                changed.add(uuid);
            }
        });
        DECORATIONS.forEach((uuid, decoration) -> {
            if (!before.containsKey(uuid)) {
                changed.add(uuid);
            }
        });
        return changed;
    }

    public static void reset() {
        DECORATIONS.clear();
    }

    /** "icon prefix name suffix"; just the name for players without a style (or offline). */
    public static Component of(UUID uuid, String name) {
        Decoration decoration = uuid == null ? null : DECORATIONS.get(uuid);
        if (decoration == null) {
            return Component.literal(name);
        }
        // The name itself resets to the label's own color, as in chat.
        return Component.empty().append(decoration.roleIcon()).append(decoration.prefix())
                .append(Component.literal(name).withStyle(Style.EMPTY))
                .append(decoration.suffix());
    }

    /**
     * A sender in party/guild chat: role icon, prefix, the name in its group color (as in chat), suffix. A
     * click on the name mentions them in the chat field ({@link ChatMentions}).
     */
    public static Component chatName(UUID uuid, String name) {
        Decoration decoration = uuid == null ? null : DECORATIONS.get(uuid);
        Style style = Style.EMPTY
                .withClickEvent(new net.minecraft.network.chat.ClickEvent(
                        net.minecraft.network.chat.ClickEvent.Action.SUGGEST_COMMAND, "@" + name + " "))
                .withHoverEvent(new net.minecraft.network.chat.HoverEvent(
                        net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT,
                        Component.translatable("gui.eden_ld.hub.chat.mention", name)));
        if (decoration != null && decoration.nameColor() >= 0) {
            style = style.withColor(TextColor.fromRgb(decoration.nameColor()));
        }
        MutableComponent shown = Component.literal(name).withStyle(style);
        if (decoration == null) {
            return shown;
        }
        return Component.empty().append(decoration.roleIcon()).append(decoration.prefix()).append(shown)
                .append(decoration.suffix());
    }

    /** The player's role icon and a space ("✦ "), or empty: for names drawn without the prefix (cards, name tags). */
    public static Component roleIcon(UUID uuid) {
        Decoration decoration = uuid == null ? null : DECORATIONS.get(uuid);
        return decoration == null ? Component.empty() : decoration.roleIcon();
    }

    /** The player's role in this player's language ("Admin"), or "" without a role icon. */
    public static String roleName(UUID uuid) {
        Decoration decoration = uuid == null ? null : DECORATIONS.get(uuid);
        return decoration == null ? "" : decoration.roleName();
    }

    /** The id of the title a player on this server shows, or "" (1.3.134). */
    public static String title(UUID uuid) {
        Decoration decoration = uuid == null ? null : DECORATIONS.get(uuid);
        return decoration == null ? "" : decoration.title();
    }

    /** The colored "[TAG] " a player chose to show, or empty. */
    public static Component guildTag(UUID uuid) {
        Decoration decoration = uuid == null ? null : DECORATIONS.get(uuid);
        return decoration == null ? Component.empty() : decoration.guildTag();
    }

    /** Legacy formatting to a component (see {@link LegacyText}). */
    static Component parseLegacy(String text) {
        return LegacyText.parse(text);
    }
}
