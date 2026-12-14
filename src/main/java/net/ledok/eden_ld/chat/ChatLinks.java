package net.ledok.eden_ld.chat;

import net.ledok.eden_ld.EdenLD;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;

import java.util.regex.Pattern;

/**
 * Links in chat: clickable, underlined; GIF links (Tenor, Giphy, Klipy, .gif files — what
 * Discord's GIF picker posts) show as a short "[GIF]", FakeNitro sticker links as
 * "[Sticker: name]" — both open the chat's viewer.
 */
public final class ChatLinks {

    public static final Pattern URL = Pattern.compile("(https?://[^\\s<>\"]+)");
    /** Audit M-14: only https links open in the viewer; a plain http GIF link is an ordinary link (vanilla's prompt). */
    private static final Pattern GIF = Pattern.compile(
            "https://(?:[a-z0-9-]+\\.)?(?:tenor\\.com|giphy\\.com|klipy\\.com)/.*|https://\\S+\\.gif(?:[?#]\\S*)?",
            Pattern.CASE_INSENSITIVE);
    /**
     * Audit M-14: hosts whose GIFs and stickers load on a click without asking (the GIF sites Discord's picker posts
     * and Discord's CDN), each with its subdomains where marked by a leading dot. Any other host gets a prompt first.
     */
    private static final java.util.List<String> TRUSTED_MEDIA_HOSTS = java.util.List.of(
            "tenor.com", ".tenor.com", "giphy.com", ".giphy.com", "klipy.com", ".klipy.com",
            "cdn.discordapp.com", "media.discordapp.net", "media.discordapp.com", "cdn.discordapp.net");

    /**
     * A Discord sticker posted as its image (FakeNitro style): {@code [name](https://media.discordapp.net/stickers/<id>.png?...)}
     * or the bare link. Groups: 1 the link text, 2 / 3 the link.
     */
    public static final Pattern STICKER = Pattern.compile(
            "\\[([^\\]\\n]{0,64})]\\(<?(https://(?:media|cdn)\\.discordapp\\.(?:net|com)/stickers/\\d+\\.\\w+[^)\\s]*)>?\\)"
                    + "|(https://(?:media|cdn)\\.discordapp\\.(?:net|com)/stickers/\\d+\\.\\w+\\S*)");
    private static final Pattern STICKER_LINK = Pattern.compile(
            "https://(?:media|cdn)\\.discordapp\\.(?:net|com)/stickers/\\d+\\.\\w+\\S*");

    private ChatLinks() {
    }

    public static boolean hasLink(String text) {
        return URL.matcher(text).find();
    }

    public static boolean isGif(@org.jetbrains.annotations.Nullable String url) {
        if (url == null) {
            return false;
        }
        return GIF.matcher(url).matches();
    }

    public static boolean isSticker(@org.jetbrains.annotations.Nullable String url) {
        return url != null && STICKER_LINK.matcher(url).matches();
    }

    /** The link's host in lower case, or null when it isn't a parseable link with one. */
    @org.jetbrains.annotations.Nullable
    public static String hostOf(@org.jetbrains.annotations.Nullable String url) {
        if (url == null) {
            return null;
        }
        try {
            String host = new java.net.URI(url).getHost();
            return host == null || host.isEmpty() ? null : host.toLowerCase(java.util.Locale.ROOT);
        } catch (java.net.URISyntaxException e) {
            return null;
        }
    }

    /**
     * Audit M-14: an https link on a known GIF host ({@link #TRUSTED_MEDIA_HOSTS}): the viewer opens it without a
     * prompt. The host is parsed, so {@code https://tenor.com@other.host/…} counts as {@code other.host}.
     */
    public static boolean isTrustedMedia(@org.jetbrains.annotations.Nullable String url) {
        if (url == null || !url.regionMatches(true, 0, "https://", 0, 8)) {
            return false;
        }
        String host = hostOf(url);
        if (host == null) {
            return false;
        }
        for (String trusted : TRUSTED_MEDIA_HOSTS) {
            if (trusted.startsWith(".") ? host.endsWith(trusted) : host.equals(trusted)) {
                return true;
            }
        }
        return false;
    }

    /** What the chat's viewer can show: GIFs and stickers. */
    public static boolean isViewable(@org.jetbrains.annotations.Nullable String url) {
        return isGif(url) || isSticker(url);
    }

    /**
     * A Discord sticker a player can keep: its id, the image type Eden fetches ({@code png} or
     * {@code gif}), and a name. Favorites store it as {@code s:<id>.<ext>:<name>}; it goes back
     * into chat as a FakeNitro link.
     */
    public record Sticker(String id, String ext, String name) {
        public static final String PREFIX = "s:";

        public String favoriteId() {
            return PREFIX + id + "." + ext + ":" + name;
        }

        public String url() {
            return "https://media.discordapp.net/stickers/" + id + "." + ext + "?size=160&name=" + name;
        }

        /** As typed in chat: {@code [name](link)} (Discord shows the image, Eden "[Sticker: name]"). */
        public String chatText() {
            return "[" + name + "](" + url() + ")";
        }
    }

    private static final Pattern STICKER_PARTS = Pattern.compile("/stickers/(\\d{5,25})\\.(\\w+)");
    private static final Pattern STICKER_FAVORITE = Pattern.compile("s:(\\d{5,25})\\.(png|gif):([A-Za-z0-9_\\-]{1,32})");

    /** The sticker a link shows, or null (not a sticker, or a Lottie one nothing here can draw). */
    @org.jetbrains.annotations.Nullable
    public static Sticker stickerOf(@org.jetbrains.annotations.Nullable String url) {
        if (!isSticker(url)) {
            return null;
        }
        java.util.regex.Matcher parts = STICKER_PARTS.matcher(url);
        if (!parts.find() || parts.group(2).equalsIgnoreCase("json")) {
            return null;
        }
        // Discord's media proxy converts on request: PNG for stills (WebP/APNG don't decode here), GIF stays.
        String ext = parts.group(2).equalsIgnoreCase("gif") ? "gif" : "png";
        return new Sticker(parts.group(1), ext, stickerSafeName(stickerName(url)));
    }

    /** A sticker favorite's id back to the sticker, or null when it isn't one. */
    @org.jetbrains.annotations.Nullable
    public static Sticker stickerFavorite(String favoriteId) {
        java.util.regex.Matcher matcher = STICKER_FAVORITE.matcher(favoriteId);
        return matcher.matches() ? new Sticker(matcher.group(1), matcher.group(2), matcher.group(3)) : null;
    }

    private static String stickerSafeName(String name) {
        String clean = name.replaceAll("[^A-Za-z0-9_\\-]", "_");
        return clean.isEmpty() ? "sticker" : clean.length() > 32 ? clean.substring(0, 32) : clean;
    }

    /**
     * A sticker as chat text: "[Sticker: name]", clicked opens it in the viewer. The link carries
     * the name ({@code &name=}), so a right-click can save the sticker with it.
     */
    public static MutableComponent sticker(String name, String url) {
        TextColor color = LegacyText.color(EdenLD.CONFIG.chat.link_color);
        String shown = name == null || name.isBlank() ? stickerName(url) : name;
        String link = url.contains("name=") ? url
                : url + (url.contains("?") ? "&" : "?") + "name=" + stickerSafeName(shown);
        return Component.translatable("chat.eden_ld.sticker", shown).withStyle(style -> style
                .withColor(color)
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, link))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.translatable("chat.eden_ld.sticker.open", shown))));
    }

    private static String stickerName(String url) {
        java.util.regex.Matcher matcher = Pattern.compile("[?&]name=([^&\\s]+)").matcher(url);
        return matcher.find() ? matcher.group(1) : "sticker";
    }

    /**
     * A masked link as Discord writes it, {@code [text](link)} (or {@code [text](<link>)}). Groups: 1 the text, 2 the
     * link. Stickers and emoji images in that form are matched by their own patterns first.
     */
    public static final Pattern MASKED = Pattern.compile("\\[([^\\]\\n]{1,80})]\\(<?(https?://[^\\s<>()]+)>?\\)");

    /**
     * The link as chat text, clickable, with the whole address on hover: "[GIF]" for GIFs, "#name" for a channel of
     * our Discord server, else the address shortened ({@link #shortLabel}).
     */
    public static MutableComponent link(String url) {
        boolean gif = isGif(url);
        Component label = gif ? Component.translatable("chat.eden_ld.gif") : Component.literal(label(url));
        return clickable(label, url, gif);
    }

    /** A masked link: its text, clickable, the address on hover. */
    public static MutableComponent masked(String text, String url) {
        return clickable(Component.literal(text), url, false);
    }

    private static MutableComponent clickable(Component label, String url, boolean gif) {
        TextColor color = LegacyText.color(EdenLD.CONFIG.chat.link_color);
        return Component.empty().append(label).withStyle(style -> style.withUnderlined(true)
                .withColor(color)
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, gif
                        ? Component.translatable("chat.eden_ld.gif.open", url)
                        : Component.literal(url).withStyle(net.minecraft.ChatFormatting.GRAY))));
    }

    /** What a (non-GIF) link reads as: "#name" for our Discord's channels, else the shortened address. */
    private static String label(String url) {
        java.util.regex.Matcher channel = DiscordNames.CHANNEL_LINK.matcher(url);
        if (channel.matches() && DiscordNames.ownGuild(channel.group(1))) {
            String name = DiscordNames.channel(channel.group(2));
            return "#" + (name != null ? name : "channel");
        }
        return EdenLD.CONFIG.chat.short_links ? shortLabel(url, EdenLD.CONFIG.chat.link_label_max) : url;
    }

    /**
     * The address without its scheme, "www.", query and fragment; when still longer than {@code max}, the host and the
     * path's last part ("example.com/…/page"), cut with "…". The full link stays on hover and on click.
     */
    public static String shortLabel(String url, int max) {
        String rest = url.replaceFirst("(?i)^https?://", "").replaceFirst("(?i)^www\\.", "");
        int cut = indexOfAny(rest, '?', '#');
        if (cut >= 0) {
            rest = rest.substring(0, cut);
        }
        while (rest.endsWith("/")) {
            rest = rest.substring(0, rest.length() - 1);
        }
        if (max <= 0 || rest.length() <= max) {
            return rest;
        }
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        if (slash >= 0) {
            String last = rest.substring(rest.lastIndexOf('/') + 1);
            String joined = host + (rest.indexOf('/') == rest.lastIndexOf('/') ? "/" : "/…/") + last;
            if (joined.length() <= max) {
                return joined;
            }
            if (host.length() + 3 <= max) {
                return (host + "/" + last).substring(0, max - 1) + "…";
            }
        }
        return host.length() <= max ? host : host.substring(0, max - 1) + "…";
    }

    private static int indexOfAny(String text, char a, char b) {
        int i = text.indexOf(a);
        int j = text.indexOf(b);
        return i < 0 ? j : j < 0 ? i : Math.min(i, j);
    }
}
