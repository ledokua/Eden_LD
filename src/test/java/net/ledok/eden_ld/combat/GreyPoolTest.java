package net.ledok.eden_ld.combat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Grey Health's rules ({@link GreyPool}): LeDok's numbers (50%, 2 hits, 1%/s from 5 s) and Remnant 2's tick rules. */
class GreyPoolTest {

    private static final int HITS = 2;
    private static final double SHARE = 0.5;
    private static final int MERGE = 2;
    private static final int DELAY = 100;

    private static void hit(GreyPool pool, float lost, long tick) {
        pool.damage(lost, tick, GreyPool.Kind.HIT, HITS, SHARE, MERGE);
    }

    @Test
    void fortyDamageAtHundredHealth() {
        GreyPool pool = new GreyPool();
        hit(pool, 40, 0);
        assertEquals(20, pool.total(), 1e-6);
        // 1% of 100 per second = 0.05 per tick, nothing before 5 s.
        assertEquals(0, pool.regen(99, DELAY, 1), 1e-6);
        assertEquals(0.05, pool.regen(100, DELAY, 1), 1e-6);
        float healed = 0;
        for (long t = 100; t < 100 + 400; t++) {
            float h = pool.regen(t, DELAY, 1);
            pool.heal(h);
            healed += h;
        }
        assertEquals(20, healed, 1e-3); // back to 80 after 5 s + 20 s
        assertEquals(0, pool.regen(600, DELAY, 1), 1e-6);
    }

    @Test
    void threeHitsKeepTheLastTwo() {
        GreyPool pool = new GreyPool();
        hit(pool, 40, 0);
        hit(pool, 20, 10);
        hit(pool, 10, 20);
        assertEquals(2, pool.size());
        assertEquals(15, pool.total(), 1e-6);
    }

    @Test
    void hitsLessThanTwoTicksApartJoin() {
        GreyPool pool = new GreyPool();
        hit(pool, 40, 0);
        hit(pool, 20, 1);
        hit(pool, 10, 20);
        assertEquals(2, pool.size());
        assertEquals(35, pool.total(), 1e-6);
    }

    @Test
    void mergingTickIsAllGreyAndKeepsOldHits() {
        GreyPool pool = new GreyPool();
        hit(pool, 40, 0);
        hit(pool, 20, 10);
        pool.damage(2, 30, GreyPool.Kind.MERGING_TICK, HITS, SHARE, MERGE);
        assertEquals(2, pool.size());
        assertEquals(32, pool.total(), 1e-6);
        // ...and restarts the delay.
        assertEquals(0, pool.regen(30 + DELAY - 1, DELAY, 1), 1e-6);
    }

    @Test
    void splittingTickIsAHitOfItsOwn() {
        GreyPool pool = new GreyPool();
        hit(pool, 40, 0);
        hit(pool, 20, 10);
        pool.damage(2, 30, GreyPool.Kind.SPLITTING_TICK, HITS, SHARE, MERGE);
        // Two hits fill the pool: the tick's grey is the one that goes, the hits stay.
        assertEquals(2, pool.size());
        assertEquals(30, pool.total(), 1e-6);
    }

    @Test
    void ticksNeverPushAHitOut() {
        // The 1.3.186 dev check: a hit of 21 (10.5 grey), then two poison ticks of 0.95.
        GreyPool pool = new GreyPool();
        hit(pool, 21, 0);
        pool.damage(0.95f, 25, GreyPool.Kind.SPLITTING_TICK, HITS, SHARE, MERGE);
        pool.damage(0.95f, 50, GreyPool.Kind.SPLITTING_TICK, HITS, SHARE, MERGE);
        assertEquals(2, pool.size());
        assertEquals(10.5 + 0.475, pool.total(), 1e-5);
        // A new hit pushes the tick out, then the older hit.
        hit(pool, 10, 80);
        assertEquals(15.5, pool.total(), 1e-5);
        hit(pool, 4, 120);
        assertEquals(7, pool.total(), 1e-5);
    }

    @Test
    void healsUseGreyFirstOldestFirst() {
        GreyPool pool = new GreyPool();
        hit(pool, 40, 0);   // 20
        hit(pool, 20, 10);  // 10
        pool.heal(25);
        assertEquals(1, pool.size());
        assertEquals(5, pool.total(), 1e-6);
        pool.heal(0.01f);
        assertEquals(4.99, pool.total(), 1e-4); // small relic heals aren't rounded
    }

    @Test
    void capAndScale() {
        GreyPool pool = new GreyPool();
        hit(pool, 40, 0);
        pool.cap(12);
        assertEquals(12, pool.total(), 1e-6);
        pool.scale(5);
        assertEquals(60, pool.total(), 1e-6);
    }

    @Test
    void perfectDodgeWindow() {
        assertEquals(1, PerfectDodge.windowTick(100, 8, 6, 100));
        assertEquals(6, PerfectDodge.windowTick(100, 8, 6, 105));
        assertEquals(0, PerfectDodge.windowTick(100, 8, 6, 106));
        // Never past the roll's own protection: Rogue 8 ticks in heavy armor (7).
        assertEquals(7, PerfectDodge.windowTick(100, 7, 8, 106));
        assertEquals(0, PerfectDodge.windowTick(100, 7, 8, 107));
    }

    @Test
    void baseHealthKeepsShare() {
        assertEquals(50, BaseHealth.keepShare(10, 20, 100), 1e-6);
        assertEquals(10, BaseHealth.keepShare(50, 100, 20), 1e-6);
    }
}
