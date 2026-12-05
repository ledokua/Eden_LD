package net.ledok.eden_ld.chat.announce;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The tip timer's pure rules: weighted pick, no repeats, the wait between tips. */
class AnnouncementPickerTest {

    private static AnnouncementsConfig.Message message(String id, double weight, boolean enabled) {
        AnnouncementsConfig.Message message = new AnnouncementsConfig.Message(id, Map.of("en_us", "text " + id));
        message.weight = weight;
        message.enabled = enabled;
        return message;
    }

    @Test
    void neverTheSameTwiceInARowWhileAnotherCanBePicked() {
        List<AnnouncementsConfig.Message> list = List.of(message("a", 100, true), message("b", 1, true));
        Random random = new Random(1);
        String last = null;
        for (int i = 0; i < 200; i++) {
            AnnouncementsConfig.Message picked = AnnouncementPicker.pick(list, last, random::nextDouble);
            assertNotEquals(last, picked.id);
            last = picked.id;
        }
    }

    @Test
    void aSingleTipRepeats() {
        List<AnnouncementsConfig.Message> list = List.of(message("a", 1, true), message("b", 1, false));
        assertEquals("a", AnnouncementPicker.pick(list, "a", () -> 0.5).id);
    }

    @Test
    void disabledZeroWeightAndTextlessTipsAreNotPicked() {
        AnnouncementsConfig.Message empty = message("c", 1, true);
        empty.texts = new HashMap<>(Map.of("en_us", "  "));
        List<AnnouncementsConfig.Message> list = List.of(message("a", 0, true), message("b", 5, false), empty);
        assertNull(AnnouncementPicker.pick(list, null, () -> 0.3));
        assertNull(AnnouncementPicker.pick(new ArrayList<>(), null, () -> 0.3));
    }

    @Test
    void weightsDecideTheShare() {
        List<AnnouncementsConfig.Message> list = List.of(message("a", 3, true), message("b", 1, true));
        // Rolls are cut at 3/4 of the total: [0, 0.75) is a, [0.75, 1) is b.
        assertEquals("a", AnnouncementPicker.pick(list, null, () -> 0.0).id);
        assertEquals("a", AnnouncementPicker.pick(list, null, () -> 0.74).id);
        assertEquals("b", AnnouncementPicker.pick(list, null, () -> 0.76).id);
        assertEquals("b", AnnouncementPicker.pick(list, null, () -> 0.999999).id);
        Random random = new Random(7);
        int a = 0;
        for (int i = 0; i < 40_000; i++) {
            if (AnnouncementPicker.pick(list, null, random::nextDouble).id.equals("a")) {
                a++;
            }
        }
        assertTrue(Math.abs(a / 40_000.0 - 0.75) < 0.02, "share of a: " + a / 40_000.0);
    }

    @Test
    void delayStaysInTheInterval() {
        assertEquals(15 * 60, AnnouncementPicker.nextDelaySeconds(15, 30, () -> 0.0));
        assertEquals(30 * 60, AnnouncementPicker.nextDelaySeconds(15, 30, () -> 0.9999999));
        Random random = new Random(3);
        for (int i = 0; i < 10_000; i++) {
            int delay = AnnouncementPicker.nextDelaySeconds(15, 30, random::nextDouble);
            assertTrue(delay >= 900 && delay <= 1800, "delay " + delay);
        }
        // A max below the min, or nonsense, still gives a usable wait.
        assertEquals(20 * 60, AnnouncementPicker.nextDelaySeconds(20, 5, () -> 0.7));
        assertEquals(60, AnnouncementPicker.nextDelaySeconds(0, 0, () -> 0.5));
    }

    @Test
    void clock() {
        assertEquals("12:05", AnnouncementPicker.clock(725));
        assertEquals("0:00", AnnouncementPicker.clock(-4));
        assertEquals("1:02:03", AnnouncementPicker.clock(3723));
    }

    @Test
    void textFallsBackToTheDefaultLanguageThenAny() {
        AnnouncementsConfig.Message message = new AnnouncementsConfig.Message("x",
                Map.of("uk_ua", "привіт", "en_us", "hello"));
        assertEquals("hello", message.text("en_us", "uk_ua"));
        assertEquals("hello", message.text("EN_US", "uk_ua"));
        assertEquals("привіт", message.text("de_de", "uk_ua"));
        assertEquals("привіт", new AnnouncementsConfig.Message("y", Map.of("uk_ua", "привіт")).text("en_us", "fr_fr"));
    }

    @Test
    void configDefaultsAndRepair() {
        AnnouncementsConfig defaults = AnnouncementsConfig.parse("{}");
        assertEquals(15, defaults.interval_min_minutes);
        assertEquals(30, defaults.interval_max_minutes);
        assertEquals("suggestions", defaults.messages.get(0).id);
        assertTrue(defaults.messages.get(0).texts.get("uk_ua").contains("{key:key.eden_ld.hub}"));
        AnnouncementsConfig broken = AnnouncementsConfig.parse("{\"interval_min_minutes\": 0, \"interval_max_minutes\": -3,"
                + " \"min_players\": -1, \"default_language\": null, \"messages\": [null, {\"id\": \"a\", \"texts\": null}]}");
        assertEquals(1, broken.interval_min_minutes);
        assertEquals(1, broken.interval_max_minutes);
        assertEquals(0, broken.min_players);
        assertEquals("uk_ua", broken.default_language);
        assertEquals(1, broken.messages.size());
        assertTrue(broken.messages.get(0).texts.isEmpty());
        // Apostrophes and tags stay readable in the written file.
        String json = defaults.toJson();
        assertTrue(json.contains("don't") && json.contains("«Звернення»"), json);
        assertEquals(json, AnnouncementsConfig.parse(json).toJson());
    }
}
