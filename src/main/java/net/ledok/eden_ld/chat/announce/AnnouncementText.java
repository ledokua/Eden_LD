package net.ledok.eden_ld.chat.announce;

import net.ledok.eden_ld.chat.ChatFormat;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A tip's text (placeholders already filled) as a chat component: Eden's chat formatting ({@link ChatFormat}: Markdown
 * and color tags, as players type them) plus
 * <ul>
 *   <li>{@code {key:<key mapping id>}} — the reader's own key for it ({@code {key:key.eden_ld.hub}} shows F4, or
 *   whatever they bound);</li>
 *   <li>{@code [label](hub)}, {@code [label](hub:<tab>)} — clicking opens the hub on that tab ({@code hub:reports}:
 *   the «Звернення» tab, through {@code /report});</li>
 *   <li>{@code [label](/command args)} — clicking runs the command as the reader;</li>
 *   <li>{@code [label](https://…)} and bare {@code https://…} links — clicking opens the page.</li>
 * </ul>
 * Formatting goes around a link or key, not inside its brackets.
 */
public final class AnnouncementText {

    /** Hover texts in the reader's language (a translation key and its arguments). */
    @FunctionalInterface
    public interface Translator {
        Component tr(String key, Object... args);
    }

    private static final Pattern TOKEN = Pattern.compile("\\{key:([A-Za-z0-9_.\\-]{1,128})}"
            + "|\\[([^\\]\\n]{1,128})]\\(([^)\\n]{1,256})\\)"
            + "|(https?://[^\\s<>\"]+)");
    private static final Pattern TAB = Pattern.compile("[a-z_]{1,32}");
    /** What a bare link leaves off its end: the sentence's punctuation. */
    private static final String TRAILING = ".,!?;:)»\"'";

    private AnnouncementText() {
    }

    /** The text as a component; its base look is the caller's (each run's formatting on top). */
    public static MutableComponent format(String text, Translator translator) {
        MutableComponent out = Component.empty();
        ChatFormat.build(out, ChatFormat.parse(text, ChatFormat.Options.ALL),
                (part, run) -> appendTokens(part, run, translator));
        return out;
    }

    /**
     * The text's keys and links only, no Markdown or tags (the unit tests: {@link ChatFormat} needs the game's loader
     * for its emoji patterns).
     */
    static MutableComponent formatTokens(String text, Translator translator) {
        MutableComponent out = Component.empty();
        appendTokens(out, text, translator);
        return out;
    }

    private static void appendTokens(MutableComponent part, String run, Translator translator) {
        Matcher matcher = TOKEN.matcher(run);
        int at = 0;
        while (matcher.find()) {
            String url = matcher.group(4);
            int end = matcher.end();
            if (url != null) {
                while (!url.isEmpty() && TRAILING.indexOf(url.charAt(url.length() - 1)) >= 0) {
                    url = url.substring(0, url.length() - 1);
                    end--;
                }
            }
            if (matcher.start() > at) {
                part.append(run.substring(at, matcher.start()));
            }
            if (matcher.group(1) != null) {
                part.append(Component.keybind(matcher.group(1)).withStyle(style -> style.getColor() == null
                        ? style.withColor(ChatFormatting.YELLOW) : style));
            } else if (url != null) {
                part.append(link(url, url, translator));
            } else {
                part.append(link(matcher.group(2), matcher.group(3).trim(), translator));
            }
            at = end;
        }
        if (at < run.length()) {
            part.append(run.substring(at));
        }
    }

    /** {@code label} clickable to {@code target}; plain text when the target is none of the known kinds. */
    private static MutableComponent link(String label, String target, Translator translator) {
        ClickEvent click;
        Component hover;
        String lower = target.toLowerCase(Locale.ROOT);
        if (lower.equals("hub") || lower.startsWith("hub:")) {
            String command = hubCommand(lower.equals("hub") ? "" : lower.substring("hub:".length()));
            if (command == null) {
                return Component.literal(label);
            }
            click = new ClickEvent(ClickEvent.Action.RUN_COMMAND, command);
            hover = translator.tr("chat.eden_ld.tip.link.hub");
        } else if (target.startsWith("/")) {
            click = new ClickEvent(ClickEvent.Action.RUN_COMMAND, target);
            hover = translator.tr("chat.eden_ld.tip.link.command", target);
        } else if (lower.startsWith("https://") || lower.startsWith("http://")) {
            click = new ClickEvent(ClickEvent.Action.OPEN_URL, target);
            hover = translator.tr("chat.eden_ld.tip.link.url", target);
        } else {
            return Component.literal(label);
        }
        return Component.literal(label).withStyle(style -> {
            Style linked = style.withUnderlined(true).withClickEvent(click)
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover));
            return style.getColor() == null ? linked.withColor(ChatFormatting.AQUA) : linked;
        });
    }

    /**
     * The command a {@code hub:<tab>} link runs, using the commands Eden already has where one fits ({@code /hub},
     * {@code /hub profile}, {@code /hub mail}, {@code /report}) and {@code /hub open <tab>} for the rest; null for a
     * name that isn't a plain tab name.
     */
    @org.jetbrains.annotations.Nullable
    public static String hubCommand(String tab) {
        if (tab.isEmpty()) {
            return "/hub";
        }
        if (!TAB.matcher(tab).matches()) {
            return null;
        }
        return switch (tab) {
            case "reports" -> "/report";
            case "profile", "mail" -> "/hub " + tab;
            default -> "/hub open " + tab;
        };
    }
}
