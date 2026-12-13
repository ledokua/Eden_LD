package net.ledok.eden_ld.combat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RollWeightTest {

    @Test
    void plainArmorWeights() {
        assertEquals(Stamina.DodgeType.HEAVY, Stamina.typeFor(12, 1));
        assertEquals(Stamina.DodgeType.MEDIUM, Stamina.typeFor(8, 1));
        assertEquals(Stamina.DodgeType.FAST, Stamina.typeFor(4, 1));
    }

    @Test
    void zeroMultiplierAlwaysFast() {
        assertEquals(Stamina.DodgeType.FAST, Stamina.typeFor(12, 0));
    }

    @Test
    void multiplierCanMakeHeavier() {
        assertEquals(Stamina.DodgeType.HEAVY, Stamina.typeFor(4, 2.5));
    }
}
