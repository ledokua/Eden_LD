package net.ledok.eden_ld.rental;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RentalBansTest {

    private static final List<String> KITS = List.of("r/25/warrior_a", "r/25/mage_b", "r/25/paladin_c", "r/25/rogue_d");

    @Test
    void allowedNullOrEmptyKeepsAll() {
        assertEquals(KITS, RentalBans.filterAllowed(KITS, null));
        assertEquals(KITS, RentalBans.filterAllowed(KITS, List.of()));
        assertEquals(KITS, RentalBans.filterAllowed(KITS, Arrays.asList("", " ", null)));
    }

    @Test
    void allowedKeepsPresetOrderAndDropsUnknown() {
        assertEquals(List.of("r/25/mage_b", "r/25/rogue_d"),
                RentalBans.filterAllowed(KITS, List.of("r/25/rogue_d", "nope", "r/25/mage_b")));
        assertEquals(List.of(), RentalBans.filterAllowed(KITS, List.of("nope")));
    }

    @Test
    void bansCappedAtMax() {
        assertEquals(List.of("r/25/warrior_a", "r/25/mage_b"),
                RentalBans.validate(KITS, List.of("r/25/warrior_a", "r/25/mage_b", "r/25/rogue_d"), 2));
    }

    @Test
    void duplicatesCountOnce() {
        assertEquals(List.of("r/25/mage_b", "r/25/rogue_d"),
                RentalBans.validate(KITS, List.of("r/25/mage_b", "r/25/mage_b", "r/25/rogue_d"), 2));
    }

    @Test
    void unknownIdsDropped() {
        assertEquals(List.of("r/25/paladin_c"),
                RentalBans.validate(KITS, Arrays.asList("r/30/paladin_c", null, "r/25/paladin_c"), 2));
    }

    @Test
    void noneOrZeroMeansNoBans() {
        assertEquals(List.of(), RentalBans.validate(KITS, List.of(), 2));
        assertEquals(List.of(), RentalBans.validate(KITS, null, 2));
        assertEquals(List.of(), RentalBans.validate(KITS, List.of("r/25/mage_b"), 0));
    }

    @Test
    void validateAgainstFilteredList() {
        List<String> shown = RentalBans.filterAllowed(KITS, List.of("r/25/mage_b", "r/25/rogue_d"));
        assertEquals(List.of("r/25/rogue_d"), RentalBans.validate(shown, List.of("r/25/warrior_a", "r/25/rogue_d"), 2));
    }

    @Test
    void clampBans() {
        assertEquals(0, RentalBans.clampBans(-1, 4));
        assertEquals(3, RentalBans.clampBans(3, 4));
        assertEquals(4, RentalBans.clampBans(9, 4));
        assertEquals(RentalBans.MAX_BANS, RentalBans.clampBans(99, 64));
    }
}
