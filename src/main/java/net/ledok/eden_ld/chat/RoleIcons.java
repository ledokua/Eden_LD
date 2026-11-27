package net.ledok.eden_ld.chat;

import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.chat.emoji.EmojiRegistry;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.config.EdenConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Role icons (1.3.134, plan 2026-11-27 option 2): staff and Prime show a small Discord emoji instead of their wordy
 * LuckPerms prefix, which leaves room for titles. The icons are {@code chat.json → role_icons} (LuckPerms group → emoji
 * id + the role's name per language), first match wins. The icon replaces the prefix only when that prefix comes from a
 * role group (one listed in {@code role_icons}); a prefix from any other group (e.g. "[YT]") stays, after the icon.
 * <p>
 * The icon is a glyph of Eden's emoji font ({@link EmojiRegistry}): emojis listed in emoji.json reach every client
 * anyway, and an icon that isn't listed is kept as a guest the registry never evicts and sends with every emoji list.
 * Until its image is ready the player keeps their text prefix, so nobody shows an empty box. Only members of an icon's
 * groups may use its emoji in their own text ({@link #mayUse}, {@link #stripForeign}), so nobody can pose as staff:
 * Eden's chat and names, and since features review finding 3 vanilla's own text paths too — sign lines, anvil names,
 * book pages and titles (stripped by a packet-handler mixin) and {@code /me}, {@code /say} (refused, {@link ChatGuard}).
 * An icon's glyph carries no insertion, so Shift+click doesn't hand its character out. {@code /teammsg} (no server
 * event), other mods' text and old signs or books are covered on the client: the emoji list names the icons, and Eden
 * clients draw their characters only in Eden's emoji font ({@code EmojiFont.borrowingFrom}), which is the font every
 * name Eden builds uses ({@link #glyph}, {@link #prefix}).
 * <p>
 * Its hover names the role. Names are built once for everyone, so the hover is a translate component under
 * {@link #HOVER_KEY} (a key no language file has, so clients show its fallback, English); {@link #localize} swaps in
 * each reader's language where Eden delivers the text itself: its chat channels, the replayed recent chat, deaths,
 * advancements, joins and leaves, Discord lines. Text other mods or vanilla send (/msg, /say, /me, command feedback)
 * keeps the English hover. The console gets the role's name as text instead of the glyph ({@link #plain}).
 */
public final class RoleIcons {

    /** The hover's translate key prefix (+ the group): never put these keys in a language file. */
    public static final String HOVER_KEY = "eden_ld.role_icon.";
    private static final String FALLBACK = "en_us";

    /** The role icon a player shows: its config entry and the emoji drawn for it. */
    public record Icon(EdenConfig.Chat.RoleIcon entry, EmojiRegistry.Emoji emoji) {
    }

    /** How a name is decorated: the icon (or null) and the LuckPerms prefix still shown ("" when the icon replaces it). */
    public record Look(@Nullable Icon icon, String prefix) {
    }

    /** The icons' codepoints as last applied, so a finished emoji load re-styles names only when they changed. */
    private static volatile List<Integer> applied = List.of();
    /** Each online player's role-name language as last seen ({@link #checkLocales}); server thread. */
    private static final Map<UUID, String> LOCALES = new HashMap<>();

    private RoleIcons() {
    }

    private static List<EdenConfig.Chat.RoleIcon> entries() {
        return EdenLD.CONFIG.chat.role_icons;
    }

    /**
     * The player's icon: the first {@code role_icons} entry whose group they are in (inherited groups count) whose
     * emoji is ready to draw; null for everyone else, and while the emoji isn't ready (they keep their text prefix).
     */
    @Nullable
    public static Icon of(ServerPlayer player) {
        for (EdenConfig.Chat.RoleIcon entry : entries()) {
            if (!valid(entry) || !LuckPermsCompat.inGroup(player.getUUID(), entry.group)) {
                continue;
            }
            EmojiRegistry.Emoji emoji = emoji(entry);
            return emoji == null ? null : new Icon(entry, emoji);
        }
        return null;
    }

    /**
     * Icon and prefix for {@code prefix} (the player's LuckPerms prefix): with an icon, the prefix goes only when it
     * comes from a role group (LuckPerms' inheritance origin); a prefix from another group, the player's own, or one
     * that can't be traced (meta stacking) stays after the icon.
     */
    public static Look look(ServerPlayer player, String prefix) {
        Icon icon = of(player);
        if (icon == null || prefix.isEmpty()) {
            return new Look(icon, prefix);
        }
        String origin = LuckPermsCompat.prefixGroup(player, prefix);
        return new Look(icon, origin != null && isRoleGroup(origin) ? "" : prefix);
    }

    private static boolean valid(@Nullable EdenConfig.Chat.RoleIcon entry) {
        return entry != null && entry.group != null && !entry.group.isBlank();
    }

    private static boolean isRoleGroup(String group) {
        for (EdenConfig.Chat.RoleIcon entry : entries()) {
            if (valid(entry) && entry.group.equalsIgnoreCase(group)) {
                return true;
            }
        }
        return false;
    }

    /** The entry's emoji when its image is loaded on the server (and so can reach clients), else null. */
    @Nullable
    private static EmojiRegistry.Emoji emoji(EdenConfig.Chat.RoleIcon entry) {
        if (entry.emoji == null || entry.emoji.isBlank()) {
            return null;
        }
        EmojiRegistry.Emoji emoji = EmojiRegistry.byId(entry.emoji.trim());
        return emoji != null && EmojiRegistry.hasImage(emoji.id()) ? emoji : null;
    }

    /** Every icon's Discord emoji id (the emoji registry keeps and sends these). */
    public static Set<String> emojiIds() {
        Set<String> ids = new LinkedHashSet<>();
        for (EdenConfig.Chat.RoleIcon entry : entries()) {
            if (entry != null && entry.emoji != null && !entry.emoji.isBlank()) {
                ids.add(entry.emoji.trim());
            }
        }
        return ids;
    }

    /** Whether {@code emojiId} is some role's icon (allocates nothing: asked for every emoji drawn in chat). */
    public static boolean isIconEmoji(String emojiId) {
        for (EdenConfig.Chat.RoleIcon entry : entries()) {
            if (entry != null && entry.emoji != null && emojiId.equals(entry.emoji.trim())) {
                return true;
            }
        }
        return false;
    }

    /** Icon ids that are neither listed in emoji.json nor known guests: fetched as guests, named after their group. */
    public static Map<String, String> missingEmojis() {
        Map<String, String> missing = new java.util.LinkedHashMap<>();
        for (EdenConfig.Chat.RoleIcon entry : entries()) {
            if (entry != null && entry.emoji != null && !entry.emoji.isBlank()
                    && EmojiRegistry.byId(entry.emoji.trim()) == null) {
                missing.putIfAbsent(entry.emoji.trim(), valid(entry) ? entry.group : "role");
            }
        }
        return missing;
    }

    // ---------------------------------------------------------------- who may use the icons

    /**
     * Whether {@code user} may put this emoji in their own text (chat, DMs, names): any emoji that isn't a role icon;
     * a role icon's only for members of a group it is the icon of. Null (the Discord bridge, unknown author): never a
     * role icon — a Discord line must not show the staff icon either.
     */
    public static boolean mayUse(@Nullable ServerPlayer user, String emojiId) {
        boolean role = false;
        for (EdenConfig.Chat.RoleIcon entry : entries()) {
            if (entry == null || entry.emoji == null || !emojiId.equals(entry.emoji.trim())) {
                continue;
            }
            role = true;
            if (user != null && valid(entry) && LuckPermsCompat.inGroup(user.getUUID(), entry.group)) {
                return true;
            }
        }
        return !role;
    }

    /**
     * {@code text} without the role-icon characters {@code author} may not use. Eden's emoji characters draw in any
     * text on Eden clients (signs, names), so player-chosen names that show to others (guild, party and group chat
     * names) go through this. Unchanged (same instance) when there's nothing to remove.
     */
    public static String stripForeign(String text, @Nullable ServerPlayer author) {
        if (text.codePoints().noneMatch(EmojiRegistry::isServerCharacter)) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(codepoint -> {
            if (keeps(codepoint, author)) {
                out.appendCodePoint(codepoint);
            }
        });
        return out.length() == text.length() ? text : out.toString();
    }

    /** Whether {@link #stripForeign} keeps this character: anything but a role icon {@code author} may not use. */
    private static boolean keeps(int codepoint, @Nullable ServerPlayer author) {
        EmojiRegistry.Emoji emoji = EmojiRegistry.isServerCharacter(codepoint) ? EmojiRegistry.byCodepoint(codepoint)
                : null;
        return emoji == null || mayUse(author, emoji.id());
    }

    /**
     * {@link #stripForeign(String, ServerPlayer)} for a sign line or book text as the server got it (features review
     * finding 3: signs and books are plain vanilla text, which Eden clients draw role icons in too). The filter mask
     * follows the kept characters, so a filtered word stays filtered. Unchanged (same instance) when there's nothing
     * to remove.
     */
    public static net.minecraft.server.network.FilteredText stripForeign(net.minecraft.server.network.FilteredText text,
                                                                          @Nullable ServerPlayer author) {
        String raw = text.raw();
        String kept = stripForeign(raw, author);
        if (kept == raw) {
            return text;
        }
        net.minecraft.network.chat.FilterMask mask = text.mask();
        if (mask.isEmpty() || mask.isFullyFiltered()) {
            // Pass-through or fully filtered: the mask doesn't index characters.
            return new net.minecraft.server.network.FilteredText(kept, mask);
        }
        // Partly filtered: the mask is per character (UTF-16 index); its bits move with the characters kept.
        String filtered = mask.apply(raw);
        net.minecraft.network.chat.FilterMask moved = new net.minecraft.network.chat.FilterMask(kept.length());
        int to = 0;
        for (int from = 0; from < raw.length(); ) {
            int codepoint = raw.codePointAt(from);
            int width = Character.charCount(codepoint);
            if (keeps(codepoint, author)) {
                for (int i = 0; i < width; i++) {
                    if (filtered != null && filtered.charAt(from + i) == '#' && raw.charAt(from + i) != '#') {
                        moved.setFiltered(to + i);
                    }
                }
                to += width;
            }
            from += width;
        }
        return new net.minecraft.server.network.FilteredText(kept, moved);
    }

    /** {@link #stripForeign(net.minecraft.server.network.FilteredText, ServerPlayer)} for each line; the same list when none changed. */
    public static List<net.minecraft.server.network.FilteredText> stripForeign(
            List<net.minecraft.server.network.FilteredText> lines, @Nullable ServerPlayer author) {
        List<net.minecraft.server.network.FilteredText> out = null;
        for (int i = 0; i < lines.size(); i++) {
            net.minecraft.server.network.FilteredText line = lines.get(i);
            net.minecraft.server.network.FilteredText kept = stripForeign(line, author);
            if (kept != line && out == null) {
                out = new java.util.ArrayList<>(lines);
            }
            if (out != null) {
                out.set(i, kept);
            }
        }
        return out == null ? lines : out;
    }

    // ---------------------------------------------------------------- names and glyphs

    /** The language role names are picked in for this reader: their hub language, else their client's. */
    public static String locale(ServerPlayer reader) {
        return net.ledok.eden_ld.hub.lang.ServerLang.locale(reader);
    }

    /** The role's name in {@code locale}, else in English, else any, else the group. */
    public static String name(EdenConfig.Chat.RoleIcon entry, String locale) {
        Map<String, String> names = entry.name;
        if (names == null || names.isEmpty()) {
            return entry.group;
        }
        String name = names.get(locale.toLowerCase(Locale.ROOT));
        if (name == null) {
            name = names.get(FALLBACK);
        }
        return name != null ? name : names.values().iterator().next();
    }

    /** {@link #name} cut to the {@code NameStyle} payload's limit (64 characters). */
    public static String shortName(EdenConfig.Chat.RoleIcon entry, String locale) {
        String name = name(entry, locale);
        return name == null ? "" : name.length() > 64 ? name.substring(0, 64) : name;
    }

    /** The icon as chat text (hover in English until {@link #localize}d), then a plain space before the name. */
    public static MutableComponent prefix(Icon icon) {
        return Component.empty().append(glyph(Character.toString(icon.emoji().codepoint()), hover(icon.entry(), FALLBACK)))
                .append(" ");
    }

    /**
     * One emoji glyph in Eden's emoji font with a hover; for the server's names and the hub's ({@code PlayerNames}).
     * One text line tall, like every emoji.
     */
    public static MutableComponent glyph(String character, Component hover) {
        return Component.literal(character).withStyle(style -> style
                .withFont(EmojiRegistry.FONT)
                .withColor(ChatFormatting.WHITE)
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover)));
    }

    private static Component hover(EdenConfig.Chat.RoleIcon entry, String locale) {
        return Component.translatableWithFallback(HOVER_KEY + entry.group, name(entry, locale));
    }

    // ---------------------------------------------------------------- per-reader hovers, console text

    /**
     * {@code text} with every role icon's hover in {@code locale}; {@code text} itself when it holds none (most
     * lines). Translate arguments are localized too (a death message's name). Only for text Eden delivers itself
     * (see the class comment).
     */
    public static Component localize(Component text, String locale) {
        return holdsIcon(text) ? rebuild(text, locale, false) : text;
    }

    /**
     * {@code text} for the console and other plain-text readers (Discord bridges): each role icon as "[Role]" in
     * English instead of a private-use character. {@code text} itself when it holds none.
     */
    public static Component plain(Component text) {
        return holdsIcon(text) ? rebuild(text, FALLBACK, true) : text;
    }

    /** Whether {@code text} holds a role icon (one with its hover): only then do {@link #localize}/{@link #plain} work. */
    public static boolean holdsIcon(Component text) {
        Optional<Boolean> found = text.<Boolean>visit((style, part) -> group(style) != null ? Optional.of(true)
                : Optional.empty(), Style.EMPTY);
        return found.isPresent();
    }

    /** The hover's group when it is a role icon's hover, else null. */
    @Nullable
    private static String group(Style style) {
        HoverEvent hover = style.getHoverEvent();
        if (hover == null || hover.getAction() != HoverEvent.Action.SHOW_TEXT) {
            return null;
        }
        Component value = hover.getValue(HoverEvent.Action.SHOW_TEXT);
        return value != null && value.getContents() instanceof TranslatableContents translatable
                && translatable.getKey().startsWith(HOVER_KEY) ? translatable.getKey().substring(HOVER_KEY.length()) : null;
    }

    @Nullable
    private static EdenConfig.Chat.RoleIcon entry(String group) {
        for (EdenConfig.Chat.RoleIcon entry : entries()) {
            if (valid(entry) && group.equals(entry.group)) {
                return entry;
            }
        }
        return null;
    }

    private static MutableComponent rebuild(Component text, String locale, boolean asText) {
        String group = group(text.getStyle());
        EdenConfig.Chat.RoleIcon entry = group == null ? null : entry(group);
        MutableComponent copy;
        if (entry != null && asText && text.getContents() instanceof PlainTextContents) {
            // The glyph itself: its role's name, with no emoji font or hover.
            copy = Component.literal("[" + name(entry, locale) + "]");
            copy.setStyle(text.getStyle().withFont(Style.DEFAULT_FONT).withHoverEvent(null));
        } else {
            if (text.getContents() instanceof TranslatableContents translatable && translatable.getArgs().length > 0) {
                Object[] args = translatable.getArgs().clone();
                for (int i = 0; i < args.length; i++) {
                    if (args[i] instanceof Component component && holdsIcon(component)) {
                        args[i] = rebuild(component, locale, asText);
                    }
                }
                copy = Component.translatableWithFallback(translatable.getKey(), translatable.getFallback(), args);
            } else {
                copy = text.plainCopy();
            }
            copy.setStyle(entry != null
                    ? text.getStyle().withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover(entry, locale)))
                    : text.getStyle());
        }
        for (Component sibling : text.getSiblings()) {
            copy.append(rebuild(sibling, locale, asText));
        }
        return copy;
    }

    // ---------------------------------------------------------------- keeping names current

    /**
     * After the emoji registry loaded or fetched images: when any icon became drawable (or stopped being), names are
     * styled again at once (chat names, the hub's name styles; the tab list follows within its refresh). Server
     * thread.
     */
    public static void emojisChanged(MinecraftServer server) {
        List<Integer> now = entries().stream().map(entry -> {
            EmojiRegistry.Emoji emoji = entry == null ? null : emoji(entry);
            return emoji == null ? -1 : emoji.codepoint();
        }).toList();
        if (now.equals(applied)) {
            return;
        }
        applied = now;
        ChatStyle.forgetNames();
        net.ledok.eden_ld.hub.HubServer.syncNameStyles(server);
    }

    /**
     * Every few seconds (ChatStyle's tick): a player whose language changed — Minecraft's language menu sends the new
     * one with the client options — gets the hub's name styles again, so role hovers there follow it. Server thread.
     */
    public static void checkLocales(MinecraftServer server) {
        boolean changed = false;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            String locale = locale(player);
            String before = LOCALES.put(player.getUUID(), locale);
            changed |= before != null && !before.equals(locale);
        }
        if (changed) {
            net.ledok.eden_ld.hub.HubServer.syncNameStyles(server);
        }
    }

    /** A player left: their language is forgotten. */
    public static void forget(UUID player) {
        LOCALES.remove(player);
    }
}
