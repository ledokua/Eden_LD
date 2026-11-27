package net.ledok.eden_ld.hub.title;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Title definition files: the three formats, effects, bad entries, length cuts, merging. */
class TitleDefinitionsTest {

    @Test
    void defaultsParseCleanly() {
        TitleDefinitions.Parsed parsed = TitleDefinitions.parse(TitleDefinitions.DEFAULTS);
        assertEquals(List.of(), parsed.warnings());
        assertEquals(List.of("base_contest_autumn_2026_1", "base_contest_autumn_2026_2", "base_contest_autumn_2026_3",
                "base_contest_autumn_2026_entrant", "beta_autumn_2026"), List.copyOf(parsed.titles().keySet()));

        TitleDefinition first = parsed.titles().get("base_contest_autumn_2026_1");
        assertEquals("Архітектор Едему · Осінь 2026", first.name("uk_ua"));
        assertEquals("Architect of Eden · Autumn 2026", first.name("en_us"));
        assertEquals(TitleDefinition.Kind.COLOR, first.format().kind());
        assertEquals(0xf0c040, first.format().color());
        assertEquals(List.of(new TitleDefinition.Effect("minecraft:player.block_interaction_range", 3.0,
                TitleDefinition.Operation.ADD_VALUE)), first.active());
        assertEquals(1.0, first.passive().get(0).amount());

        TitleDefinition beta = parsed.titles().get("beta_autumn_2026");
        assertEquals(TitleDefinition.Kind.GRADIENT, beta.format().kind());
        assertEquals(List.of(0x5fd068, 0xff9a3c), beta.format().stops());
        assertEquals("minecraft:generic.luck", beta.active().get(0).attribute());
        assertEquals(0.33, beta.active().get(0).amount());
        assertTrue(beta.passive().isEmpty());
        assertEquals("+0.33 Luck (~5% more loot)", beta.description("en_us"));
        // Never touch melee reach.
        assertFalse(TitleDefinitions.DEFAULTS.contains("entity_interaction_range"));
    }

    @Test
    void unknownLanguageFallsBackToEnglish() {
        TitleDefinition title = TitleDefinitions.parse(TitleDefinitions.DEFAULTS).titles().get("beta_autumn_2026");
        assertEquals("Eden Autumn beta 2026", title.name("de_de"));
        assertEquals("Eden Autumn beta 2026", title.name(null));
    }

    @Test
    void legacyFormatAppliesItsCodes() {
        Map<String, TitleDefinition> titles = TitleDefinitions.parse("""
                {
                  "prefix": { "name": "Hero", "format": { "legacy": "&6&l" } },
                  "template": { "name": { "en_us": "Hero", "uk_ua": "Герой" }, "format": { "legacy": "&#f0c040✦ &e{name}" } }
                }
                """).titles();
        assertEquals(TitleDefinition.Kind.LEGACY, titles.get("prefix").format().kind());
        assertEquals("&6&lHero", titles.get("prefix").name("en_us"));
        assertEquals("&#f0c040✦ &eГерой", titles.get("template").name("uk_ua"));
        assertEquals(7, TitleDefinitions.visibleLength("&#f0c040✦ &eГерой"));
        assertEquals("✦ Герой", TitleDefinitions.stripCodes("&#f0c040✦ &eГерой"));
    }

    @Test
    void colorFlagsAndPlainDefault() {
        Map<String, TitleDefinition> titles = TitleDefinitions.parse("""
                {
                  "styled": { "name": "A", "format": { "color": "f0c040", "bold": true, "italic": true, "underlined": true } },
                  "plain": { "name": "B" }
                }
                """).titles();
        TitleDefinition.Format styled = titles.get("styled").format();
        assertEquals(0xf0c040, styled.color());
        assertTrue(styled.bold() && styled.italic() && styled.underlined());
        assertEquals(TitleDefinition.Format.PLAIN, titles.get("plain").format());
    }

    @Test
    void badEntriesAreSkippedWithWarnings() {
        TitleDefinitions.Parsed parsed = TitleDefinitions.parse("""
                {
                  "Bad Id": { "name": "x" },
                  "no_name": { "format": { "color": "#ffffff" } },
                  "not_object": 5,
                  "bad_color": { "name": "x", "format": { "color": "gold" } },
                  "bad_gradient": { "name": "x", "format": { "gradient": ["#ff0000", "nope", "#00ff00", "#0000ff", "#ffffff", "#000000"] } },
                  "one_stop": { "name": "x", "format": { "gradient": ["#ff0000"] } },
                  "two_kinds": { "name": "x", "format": { "color": "#ff0000", "gradient": ["#ff0000", "#00ff00"] } },
                  "bad_effects": { "name": "x", "active": [
                      { "amount": 1 },
                      { "attribute": "generic.luck" },
                      { "attribute": "generic.luck", "amount": 1, "operation": "times" },
                      { "attribute": "Generic.Luck", "amount": 2, "operation": "ADD_MULTIPLIED_TOTAL" }
                  ] },
                  "bad_sort": { "name": "x", "sort": "first" }
                }
                """);
        Map<String, TitleDefinition> titles = parsed.titles();
        assertFalse(titles.containsKey("Bad Id"));
        assertFalse(titles.containsKey("no_name"));
        assertFalse(titles.containsKey("not_object"));
        assertEquals(TitleDefinition.Format.PLAIN.color(), titles.get("bad_color").format().color());
        assertEquals(List.of(0xff0000, 0x00ff00, 0x0000ff, 0xffffff), titles.get("bad_gradient").format().stops());
        assertEquals(TitleDefinition.Kind.COLOR, titles.get("one_stop").format().kind());
        assertEquals(0xff0000, titles.get("one_stop").format().color());
        assertEquals(TitleDefinition.Kind.GRADIENT, titles.get("two_kinds").format().kind());
        // Only the last effect is whole; a missing namespace means minecraft.
        assertEquals(List.of(new TitleDefinition.Effect("minecraft:generic.luck", 2,
                TitleDefinition.Operation.ADD_MULTIPLIED_TOTAL)), titles.get("bad_effects").active());
        assertEquals(0, titles.get("bad_sort").sort());
        // One warning per problem at least: ids, names, objects, colors, stops, kinds, three effects, sort.
        assertTrue(parsed.warnings().size() >= 12, parsed.warnings().toString());
    }

    @Test
    void notAnObjectThrows() {
        assertThrows(RuntimeException.class, () -> TitleDefinitions.parse("[]"));
        assertThrows(RuntimeException.class, () -> TitleDefinitions.parse("{ broken"));
    }

    @Test
    void longNamesAreCut() {
        String longName = "A".repeat(TitleDefinitions.MAX_VISIBLE + 8);
        TitleDefinitions.Parsed parsed = TitleDefinitions.parse("""
                { "long": { "name": "%s" }, "long_legacy": { "name": "%s", "format": { "legacy": "&6&l" } } }
                """.formatted(longName, longName));
        assertEquals(TitleDefinitions.MAX_VISIBLE, parsed.titles().get("long").name("en_us").length());
        String legacy = parsed.titles().get("long_legacy").name("en_us");
        assertEquals("&6&l" + "A".repeat(TitleDefinitions.MAX_VISIBLE), legacy);
        assertEquals(2, parsed.warnings().size());
    }

    @Test
    void cutVisibleKeepsCodesAndTags() {
        assertEquals("&aab", TitleDefinitions.cutVisible("&aabc", 2));
        assertEquals("<#ff0000>ab", TitleDefinitions.cutVisible("<#ff0000>abc</#ff0000>", 2));
        assertEquals(3, TitleDefinitions.visibleLength("<bold>abc</>"));
        // Not a code: stays text.
        assertEquals(3, TitleDefinitions.visibleLength("a&z"));
        assertEquals(2, TitleDefinitions.visibleLength("<3"));
    }

    @Test
    void mergeLaterFileWinsAndSorts() {
        TitleDefinitions.Parsed main = TitleDefinitions.parse("""
                { "b": { "name": "B", "sort": 2 }, "a": { "name": "A1", "sort": 5 } }
                """);
        TitleDefinitions.Parsed extra = TitleDefinitions.parse("""
                { "a": { "name": "A2", "sort": 1 }, "c": { "name": "C" } }
                """);
        List<String> warnings = new java.util.ArrayList<>();
        Map<String, TitleDefinition> merged = TitleDefinitions.merge(
                List.of(Map.entry("definitions.json", main), Map.entry("extra.json", extra)), warnings);
        assertEquals(List.of("c", "a", "b"), List.copyOf(merged.keySet()));
        assertEquals("A2", merged.get("a").name("en_us"));
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).startsWith("extra.json"));
    }

    @Test
    void gradientColorsSpreadOverTheStops() {
        List<Integer> stops = List.of(0x000000, 0xff0000, 0xffffff);
        assertEquals(0x000000, TitleText.at(stops, 0));
        assertEquals(0xff0000, TitleText.at(stops, 0.5f));
        assertEquals(0xffffff, TitleText.at(stops, 1));
        assertEquals(0x800000, TitleText.at(stops, 0.25f));
        assertEquals(0xff8080, TitleText.at(stops, 0.75f));
    }

    @Test
    void attributeIdLengthCountsTheAddedNamespace() {
        String almost = "a".repeat(TitleDefinitions.MAX_ATTRIBUTE - 3);
        TitleDefinitions.Parsed parsed = TitleDefinitions.parse("""
                { "t": { "name": "T", "active": [ { "attribute": "%s", "amount": 1 } ] } }
                """.formatted(almost));
        assertTrue(parsed.titles().get("t").active().isEmpty());
        assertEquals(1, parsed.warnings().size());
    }
}
