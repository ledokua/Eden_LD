package net.ledok.eden_ld.chat.announce;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.KeybindContents;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A tip's keys and links (Markdown and tags are ChatFormat's, which needs the game's loader: checked on a dev server). */
class AnnouncementTextTest {

    @org.junit.jupiter.api.BeforeAll
    static void bootstrap() {
        // Hover events reach item classes, which need the registries.
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static final AnnouncementText.Translator TR = (key, args) -> Component.literal(key);

    /** Every leaf component with the style it ends up with (parents' styles applied). */
    private static List<Object[]> leaves(Component component, Style parent, List<Object[]> out) {
        Style style = component.getStyle().applyTo(parent);
        out.add(new Object[]{component, style});
        component.getSiblings().forEach(sibling -> leaves(sibling, style, out));
        return out;
    }

    private static Object[] leaf(Component root, String text) {
        for (Object[] leaf : leaves(root, Style.EMPTY, new ArrayList<>())) {
            Component component = (Component) leaf[0];
            if (component.getContents() instanceof KeybindContents keybind && keybind.getName().equals(text)) {
                return leaf;
            }
            if (component.getContents().toString().contains("'" + text + "'")
                    || component.getContents() instanceof net.minecraft.network.chat.contents.PlainTextContents plain
                    && plain.text().equals(text)) {
                return leaf;
            }
        }
        return null;
    }

    @Test
    void keyPlaceholderBecomesAKeybind() {
        Component text = AnnouncementText.formatTokens("press {key:key.eden_ld.hub} now", TR);
        Object[] key = leaf(text, "key.eden_ld.hub");
        assertNotNull(key, "keybind part");
        assertTrue(((Component) key[0]).getContents() instanceof KeybindContents);
        assertNotNull(((Style) key[1]).getColor());
    }

    @Test
    void hubLinkRunsTheCommand() {
        Component text = AnnouncementText.formatTokens("open [«Звернення»](hub:reports) → done", TR);
        assertEquals("open «Звернення» → done", text.getString());
        Style style = (Style) leaf(text, "«Звернення»")[1];
        assertEquals(ClickEvent.Action.RUN_COMMAND, style.getClickEvent().getAction());
        assertEquals("/report", style.getClickEvent().getValue());
        assertTrue(style.isUnderlined());
    }

    @Test
    void hubTabsMapToCommands() {
        assertEquals("/hub", AnnouncementText.hubCommand(""));
        assertEquals("/report", AnnouncementText.hubCommand("reports"));
        assertEquals("/hub mail", AnnouncementText.hubCommand("mail"));
        assertEquals("/hub open dailies", AnnouncementText.hubCommand("dailies"));
        assertNull(AnnouncementText.hubCommand("moderation:reports"));
        assertNull(AnnouncementText.hubCommand("x y"));
    }

    @Test
    void commandAndUrlLinks() {
        Component text = AnnouncementText.formatTokens("see [the rules](/rules all) or https://example.org/a.", TR);
        assertEquals("see the rules or https://example.org/a.", text.getString());
        assertEquals("/rules all", ((Style) leaf(text, "the rules")[1]).getClickEvent().getValue());
        Style url = (Style) leaf(text, "https://example.org/a")[1];
        assertEquals(ClickEvent.Action.OPEN_URL, url.getClickEvent().getAction());
        assertEquals("https://example.org/a", url.getClickEvent().getValue());
    }

    @Test
    void unknownLinkTargetsStayPlain() {
        Component text = AnnouncementText.formatTokens("a [label](nowhere) b", TR);
        assertEquals("a label b", text.getString());
        assertNull(((Style) leaf(text, "label")[1]).getClickEvent());
    }

    @Test
    void theDefaultTipFormats() {
        AnnouncementsConfig.Message tip = AnnouncementsConfig.defaultMessages().get(0);
        Component uk = AnnouncementText.formatTokens(tip.texts.get("uk_ua"), TR);
        assertTrue(uk.getString().contains("натисніть key.eden_ld.hub → відкрийте розділ «Звернення» → натисніть"),
                uk.getString());
        Component en = AnnouncementText.formatTokens(tip.texts.get("en_us"), TR);
        assertTrue(en.getString().contains("don't like something"), en.getString());
        assertEquals("/report", ((Style) leaf(en, "Reports")[1]).getClickEvent().getValue());
    }
}
