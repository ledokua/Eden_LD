package net.ledok.eden_ld.api.prompt;

import net.ledok.eden_ld.prompt.ClickPrompts;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Click prompts (1.3.148, source-stable): a big themed button the server shows on a player's screen — Arenas_LD's START
 * for a dungeon room, later raids. Eden owns the look and the transport; the calling mod decides when, to whom and what
 * a press does. Server thread.
 *
 * <ul>
 *   <li>{@link #show} sends a prompt; showing an id that is already shown updates it in place (no flicker, no
 *       re-animation), so a countdown ("Starting in 3…") may call it once a second. An unchanged prompt isn't resent.</li>
 *   <li>The player presses it with the free cursor (hold Left Alt, then click) or with the «Press prompt» key. Eden
 *       checks that the prompt is shown to them, is enabled and the press rate limit (one per 500 ms per player), then
 *       calls the {@link #onPressed} handler of the id's namespace. Handlers re-check their own rules.</li>
 *   <li>Eden takes all of a player's prompts away on logout, dimension change, death and respawn (and the client on
 *       disconnect). Show them again afterwards if they still apply.</li>
 *   <li>A client without Eden 1.3.148+ can't show them: {@link #show} returns false and does nothing. Check
 *       {@link #isSupported} first and fall back (Arenas: a clickable chat line).</li>
 * </ul>
 */
public final class EdenClickPrompts {

    private EdenClickPrompts() {
    }

    /** The button's color: the theme's accent, red, or the theme's plain button. */
    public enum Style { PRIMARY, DANGER, NEUTRAL }

    /**
     * Where the prompt shows.
     * <ul>
     *   <li>{@link Kind#HUD_CENTER_LOW}: centered horizontally, low on the screen (above the hotbar and the action bar
     *       text). Several prompts stack.</li>
     *   <li>{@link Kind#WORLD} (reserved): a spot in the world. 1.3.148 clients don't draw it there yet: they show it like
     *       HUD_CENTER_LOW while the player is within {@code maxDistance} blocks of {@code pos} (0 = any distance), and
     *       the server takes presses only from within {@code maxDistance} + 2 blocks.</li>
     * </ul>
     */
    public record Anchor(Kind kind, @Nullable Vec3 pos, double maxDistance) {

        public enum Kind { HUD_CENTER_LOW, WORLD }

        public static final Anchor HUD_CENTER_LOW = new Anchor(Kind.HUD_CENTER_LOW, null, 0);

        public Anchor {
            Objects.requireNonNull(kind, "kind");
            if (kind == Kind.WORLD) {
                Objects.requireNonNull(pos, "a WORLD anchor needs a pos");
            } else {
                pos = null;
                maxDistance = 0;
            }
            maxDistance = Math.max(0, maxDistance);
        }

        /** A spot in the world (see {@link Kind#WORLD}: shown on the HUD within {@code maxDistance} for now). */
        public static Anchor world(Vec3 pos, double maxDistance) {
            return new Anchor(Kind.WORLD, pos, maxDistance);
        }
    }

    /**
     * One prompt.
     *
     * @param id             its id: showing it again updates it; presses go to the handler of its namespace
     * @param title          the button's big text ("START")
     * @param subtitle       a small line on the button ("Waiting for 2 players…"), or null
     * @param style          its color
     * @param anchor         where it shows ({@link Anchor#HUD_CENTER_LOW})
     * @param enabled        false: dimmed, not pressable
     * @param disabledReason shown under a disabled button, or null
     */
    public record Prompt(ResourceLocation id, Component title, @Nullable Component subtitle, Style style, Anchor anchor,
                         boolean enabled, @Nullable Component disabledReason) {

        public Prompt {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(title, "title");
            style = style == null ? Style.PRIMARY : style;
            anchor = anchor == null ? Anchor.HUD_CENTER_LOW : anchor;
        }

        /** An enabled PRIMARY prompt with no subtitle, low in the middle of the screen. */
        public static Prompt of(ResourceLocation id, Component title) {
            return new Prompt(id, title, null, Style.PRIMARY, Anchor.HUD_CENTER_LOW, true, null);
        }

        public Prompt withTitle(Component title) {
            return new Prompt(id, title, subtitle, style, anchor, enabled, disabledReason);
        }

        public Prompt withSubtitle(@Nullable Component subtitle) {
            return new Prompt(id, title, subtitle, style, anchor, enabled, disabledReason);
        }

        public Prompt withStyle(Style style) {
            return new Prompt(id, title, subtitle, style, anchor, enabled, disabledReason);
        }

        public Prompt withAnchor(Anchor anchor) {
            return new Prompt(id, title, subtitle, style, anchor, enabled, disabledReason);
        }

        /** Enabled, without a reason. */
        public Prompt asEnabled() {
            return new Prompt(id, title, subtitle, style, anchor, true, null);
        }

        /** Disabled, with the reason shown under it (or null for none). */
        public Prompt asDisabled(@Nullable Component reason) {
            return new Prompt(id, title, subtitle, style, anchor, false, reason);
        }
    }

    /** Whether the player's client can show prompts (it has Eden 1.3.148+). */
    public static boolean isSupported(ServerPlayer player) {
        return ClickPrompts.isSupported(player);
    }

    /**
     * Shows the prompt, or updates it in place when its id is already shown. False (and nothing sent) when the client
     * can't show prompts ({@link #isSupported}).
     */
    public static boolean show(ServerPlayer player, Prompt prompt) {
        return ClickPrompts.show(player, prompt);
    }

    /** Takes the prompt away (nothing when it isn't shown). */
    public static void hide(ServerPlayer player, ResourceLocation id) {
        ClickPrompts.hide(player, id);
    }

    /** Takes all of the player's prompts away (every mod's). */
    public static void hideAll(ServerPlayer player) {
        ClickPrompts.hideAll(player);
    }

    /** Whether that prompt is shown to the player now. */
    public static boolean isShown(ServerPlayer player, ResourceLocation id) {
        return ClickPrompts.shown(player, id) != null;
    }

    /** The prompt as last shown to the player under that id, or null. */
    @Nullable
    public static Prompt shown(ServerPlayer player, ResourceLocation id) {
        return ClickPrompts.shown(player, id);
    }

    /**
     * The press handler for prompt ids of {@code namespace} (one per namespace; a second call replaces it). Called on
     * the server thread with the player and the prompt id, after Eden's checks (shown, enabled, rate limit). The prompt
     * stays shown: hide or update it yourself.
     */
    public static void onPressed(String namespace, BiConsumer<ServerPlayer, ResourceLocation> handler) {
        ClickPrompts.onPressed(namespace, handler);
    }
}
