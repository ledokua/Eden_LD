package net.ledok.eden_ld.client.hub;

import net.minecraft.network.chat.Component;

import java.util.Locale;

/** Hub destinations with stable notification bits, independent of their navigation order. */
public enum HubTab {
    HOME(true, 0, 0xFFE8A93A, false),
    MAIL(true, 9, 0xFFE8E0C8, false),
    PROFILE(true, 1, 0xFF9B6BE0, true),
    /** Looks to wear, buy and gift (backgrounds, themes; cosmetics later). */
    WARDROBE(true, 12, 0xFFC0883A, false),
    FRIENDS(true, 2, 0xFF45B85F, true),
    PARTY(true, 3, 0xFF3A8FE0, false),
    GUILD(true, 4, 0xFFD2463C, false),
    WAYSTONES(true, 5, 0xFF2FB8B8, true),
    ACTIVITIES(true, 6, 0xFF8C8C96, false),
    DAILIES(true, 7, 0xFFF0C23C, true),
    /** Kits_LD's kits to claim (only where the server runs Kits_LD). */
    KITS(true, 13, 0xFF9C6B30, false),
    /** «Звернення»: bug reports, complaints, ideas and suggestions to staff, with their status (1.3.83). */
    REPORTS(true, 14, 0xFFB08A5A, false),
    /** Staff only: opens the Moderation window instead of a page. */
    MODERATION(true, 10, 0xFF6A6F78, false),
    SETTINGS(true, 8, 0, false);

    public final boolean implemented;
    /**
     * The tab's bit in the player's "opened tabs" setting — fixed per tab, so reordering or adding
     * tabs never shifts what players have already opened.
     */
    public final int bit; // 11 was the Duels tab (now a filter in Activities): don't reuse it; next free: 15
    /** Placeholder icon: its color and whether it's a circle (else a square). */
    public final int iconColor;
    public final boolean round;

    HubTab(boolean implemented, int bit, int iconColor, boolean round) {
        this.implemented = implemented;
        this.bit = bit;
        this.iconColor = iconColor;
        this.round = round;
    }

    /** The short tab label, including the settings glyph. */
    public Component label() {
        return Component.translatable("gui.eden_ld.hub.tab." + name().toLowerCase(Locale.ROOT));
    }

    /** The tab's name in words: the open bookmark, tooltips, the help window's title. */
    public Component displayName() {
        return this == SETTINGS ? Component.translatable("gui.eden_ld.hub.settings.title") : label();
    }
}
