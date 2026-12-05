package net.ledok.eden_ld.compat.arenas;

import net.ledok.arenas_ld.api.ArenasApi;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * Arenas_LD's click prompts (4.58.0+, e.g. a dungeon room's START): Eden draws them with {@link EdenClickPrompts} and
 * hands presses of {@code arenas_ld:} ids back to {@code ArenasApi.promptPressed}. A straight mapping of the mirrored
 * types. The only class touching the 4.58.0 prompt types.
 */
final class ArenasPrompts {

    private ArenasPrompts() {
    }

    static void register() {
        ArenasApi.setPromptProvider(new ArenasApi.PromptProvider() {
            @Override
            public boolean isSupported(ServerPlayer player) {
                return EdenClickPrompts.isSupported(player);
            }

            @Override
            public boolean show(ServerPlayer player, ArenasApi.Prompt prompt) {
                return EdenClickPrompts.show(player, map(prompt));
            }

            @Override
            public void hide(ServerPlayer player, ResourceLocation id) {
                EdenClickPrompts.hide(player, id);
            }
        });
        EdenClickPrompts.onPressed("arenas_ld", ArenasApi::promptPressed);
    }

    private static EdenClickPrompts.Prompt map(ArenasApi.Prompt prompt) {
        ArenasApi.PromptAnchor anchor = prompt.anchor();
        EdenClickPrompts.Anchor edenAnchor = anchor == null || anchor.kind() != ArenasApi.PromptAnchor.Kind.WORLD
                || anchor.pos() == null
                ? EdenClickPrompts.Anchor.HUD_CENTER_LOW
                : EdenClickPrompts.Anchor.world(anchor.pos(), anchor.maxDistance());
        EdenClickPrompts.Style style = switch (prompt.style() == null ? ArenasApi.PromptStyle.PRIMARY : prompt.style()) {
            case PRIMARY -> EdenClickPrompts.Style.PRIMARY;
            case DANGER -> EdenClickPrompts.Style.DANGER;
            case NEUTRAL -> EdenClickPrompts.Style.NEUTRAL;
        };
        return new EdenClickPrompts.Prompt(prompt.id(), prompt.title(), prompt.subtitle(), style, edenAnchor,
                prompt.enabled(), prompt.disabledReason());
    }
}
