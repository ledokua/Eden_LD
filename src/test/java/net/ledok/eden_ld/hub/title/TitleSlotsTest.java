package net.ledok.eden_ld.hub.title;

import net.ledok.eden_ld.hub.wardrobe.PlayerWardrobe;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One shown title, passive slots up to the limit, never both, owned and defined only. */
class TitleSlotsTest {

    private static final Predicate<String> DEFINED = Set.of("a", "b", "c", "d")::contains;

    private static PlayerWardrobe.Titles owning(String... ids) {
        PlayerWardrobe.Titles titles = new PlayerWardrobe().titles();
        for (String id : ids) {
            titles.setOwned(id, true);
        }
        return titles;
    }

    @Test
    void limitFromMeta() {
        assertEquals(TitleSlots.DEFAULT_PASSIVE_SLOTS, TitleSlots.limit(OptionalInt.empty()));
        assertEquals(10, TitleSlots.limit(OptionalInt.of(10)));
        assertEquals(0, TitleSlots.limit(OptionalInt.of(-3)));
        assertEquals(TitleSlots.MAX_PASSIVE_SLOTS, TitleSlots.limit(OptionalInt.of(1000)));
    }

    @Test
    void showOnlyOwnedAndDefined() {
        PlayerWardrobe.Titles titles = owning("a", "gone");
        assertEquals(TitleSlots.Result.NOT_OWNED, TitleSlots.setActive(titles, "b", DEFINED));
        assertEquals(TitleSlots.Result.UNKNOWN, TitleSlots.setActive(titles, "gone", DEFINED));
        assertEquals(TitleSlots.Result.CHANGED, TitleSlots.setActive(titles, "a", DEFINED));
        assertEquals(TitleSlots.Result.UNCHANGED, TitleSlots.setActive(titles, "a", DEFINED));
        assertEquals("a", TitleSlots.shown(titles, DEFINED));
        assertEquals(TitleSlots.Result.CHANGED, TitleSlots.setActive(titles, "", DEFINED));
        assertEquals("", TitleSlots.shown(titles, DEFINED));
    }

    @Test
    void passiveSlotsRespectTheLimit() {
        PlayerWardrobe.Titles titles = owning("a", "b", "c");
        assertEquals(TitleSlots.Result.CHANGED, TitleSlots.setPassive(titles, "a", true, 2, DEFINED));
        assertEquals(TitleSlots.Result.UNCHANGED, TitleSlots.setPassive(titles, "a", true, 2, DEFINED));
        assertEquals(TitleSlots.Result.CHANGED, TitleSlots.setPassive(titles, "b", true, 2, DEFINED));
        assertEquals(TitleSlots.Result.NO_SLOT, TitleSlots.setPassive(titles, "c", true, 2, DEFINED));
        assertEquals(TitleSlots.Result.NOT_OWNED, TitleSlots.setPassive(titles, "d", true, 9, DEFINED));
        assertEquals(TitleSlots.Result.CHANGED, TitleSlots.setPassive(titles, "a", false, 2, DEFINED));
        assertEquals(TitleSlots.Result.CHANGED, TitleSlots.setPassive(titles, "c", true, 2, DEFINED));
        assertEquals(List.of("b", "c"), TitleSlots.effectivePassive(titles, 2, DEFINED));
    }

    @Test
    void neverShownAndPassiveAtOnce() {
        PlayerWardrobe.Titles titles = owning("a", "b");
        TitleSlots.setPassive(titles, "a", true, 5, DEFINED);
        // Showing a slotted title takes it out of its slot.
        assertEquals(TitleSlots.Result.CHANGED, TitleSlots.setActive(titles, "a", DEFINED));
        assertFalse(titles.passive().contains("a"));
        assertEquals(TitleSlots.Result.IS_ACTIVE, TitleSlots.setPassive(titles, "a", true, 5, DEFINED));
    }

    @Test
    void lostLimitKeepsTheListButOnlyTheFirstWork() {
        PlayerWardrobe.Titles titles = owning("a", "b", "c", "gone");
        titles.passive().addAll(List.of("gone", "a", "b", "c"));
        // A missing definition neither counts nor works.
        assertEquals(3, TitleSlots.used(titles, DEFINED));
        assertEquals(List.of("a", "b"), TitleSlots.effectivePassive(titles, 2, DEFINED));
        assertEquals(List.of("a", "b", "c"), TitleSlots.effectivePassive(titles, 10, DEFINED));
        assertEquals(4, titles.passive().size());
    }

    @Test
    void takeClearsEverywhere() {
        PlayerWardrobe.Titles titles = owning("a", "b");
        TitleSlots.setActive(titles, "a", DEFINED);
        TitleSlots.setPassive(titles, "b", true, 5, DEFINED);
        titles.unseen().add("b");
        assertTrue(TitleSlots.take(titles, "a"));
        assertEquals("", titles.active());
        assertTrue(TitleSlots.take(titles, "b"));
        assertTrue(titles.passive().isEmpty());
        assertTrue(titles.unseen().isEmpty());
        assertFalse(TitleSlots.take(titles, "b"));
    }

    @Test
    void unseenSurvivesTheFile() {
        PlayerWardrobe wardrobe = new PlayerWardrobe();
        wardrobe.titles().setOwned("a", true);
        wardrobe.titles().unseen().add("a");
        assertEquals(List.of("a"), List.copyOf(PlayerWardrobe.parse(wardrobe.toJson()).titles().unseen()));
        wardrobe.titles().unseen().clear();
        assertFalse(wardrobe.toJson().contains("unseen"));
    }
}
