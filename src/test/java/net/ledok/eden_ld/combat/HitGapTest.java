package net.ledok.eden_ld.combat;

import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The hitbox gap that sorts a boss's direct hits into melee and ranged ({@link PlayerStats#kind}). */
class HitGapTest {

    @Test
    void overlappingBoxesHaveNoGap() {
        assertEquals(0.0, PlayerStats.gap(new AABB(0, 0, 0, 2, 2, 2), new AABB(1, 1, 1, 3, 3, 3)), 1e-9);
    }

    @Test
    void gapAlongOneAxis() {
        assertEquals(4.0, PlayerStats.gap(new AABB(0, 0, 0, 1, 2, 1), new AABB(5, 0, 0, 6, 2, 1)), 1e-9);
    }

    @Test
    void gapIsSymmetricAndDiagonal() {
        AABB a = new AABB(0, 0, 0, 1, 1, 1);
        AABB b = new AABB(4, 0, 5, 5, 1, 6);
        assertEquals(5.0, PlayerStats.gap(a, b), 1e-9);
        assertEquals(5.0, PlayerStats.gap(b, a), 1e-9);
    }
}
