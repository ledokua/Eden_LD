package net.ledok.eden_ld.hub.mail;

import net.ledok.economy_ld.mail.EconomyMail;
import net.ledok.economy_ld.mail.MailExtraHandler;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.hub.HubServer;
import net.ledok.eden_ld.hub.HubSettings;
import net.ledok.eden_ld.hub.profile.ProfileServer;
import net.ledok.eden_ld.hub.profile.Wardrobe;
import net.ledok.eden_ld.hub.title.TitleDefinition;
import net.ledok.eden_ld.hub.title.TitleText;
import net.ledok.eden_ld.hub.title.Titles;
import net.ledok.eden_ld.hub.wardrobe.WardrobeStore;
import net.ledok.eden_ld.hub.wardrobe.WardrobeUnlock;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Wardrobe unlocks sent by mail (1.3.135): Economy_LD's mail extra {@code eden_ld:wardrobe} with the data
 * {@code theme:<id>}, {@code background:<id>} or {@code title:<id>} ({@link WardrobeUnlock}). Claiming goes through the
 * same code as buying and staff grants — {@link HubSettings#unlock} and {@link Titles#give} — so it is refused while the
 * player's wardrobe can't be saved ({@link WardrobeStore#canSave}): the mail then waits instead of the unlock lasting
 * only until the restart. A look or title the player already owns counts as claimed; a look only open to them through
 * a group or free rule is still recorded as theirs. Data that can't be read and titles no longer defined can never be
 * claimed ({@link #permanentlyRefused}): they don't hold up the rest of the mail. Loaded only with Economy_LD.
 */
final class WardrobeMailExtra implements MailExtraHandler {

    private WardrobeMailExtra() {
    }

    static void register() {
        EconomyMail.registerExtra(WardrobeUnlock.MAIL_TYPE, new WardrobeMailExtra());
    }

    @Override
    @Nullable
    public Component canClaim(ServerPlayer player, String data) {
        WardrobeUnlock unlock = WardrobeUnlock.parse(data);
        if (unlock == null) {
            return Component.translatable("message.eden_ld.mail.extra.invalid");
        }
        if (unlock.kind() == WardrobeUnlock.Kind.TITLE && !Titles.defined(unlock.id())) {
            return Component.translatable("message.eden_ld.mail.extra.no_title");
        }
        UUID uuid = player.getUUID();
        if (!WardrobeStore.isLoaded(uuid)) {
            // Read at the join; asking starts it if it somehow isn't (claim runs synchronously only once it's in).
            WardrobeStore.peek(player.server, uuid);
            return Component.translatable("message.eden_ld.mail.extra.loading");
        }
        return WardrobeStore.canSave(uuid) ? null : Component.translatable("message.eden_ld.mail.extra.unsaved");
    }

    /**
     * Applies the unlock. The wardrobe is in memory ({@link #canClaim} made sure), so the store runs the change and its
     * callback at once and the outcome is known here; anything else (unloaded meanwhile, a title removed by a reload)
     * reports {@link Outcome#FAILED} and Economy_LD mails it back.
     */
    @Override
    public Outcome claim(ServerPlayer player, String data) {
        WardrobeUnlock unlock = WardrobeUnlock.parse(data);
        UUID uuid = player.getUUID();
        if (unlock == null || !WardrobeStore.isLoaded(uuid)) {
            return Outcome.FAILED;
        }
        MinecraftServer server = player.server;
        Outcome[] outcome = {Outcome.FAILED};
        if (unlock.kind() == WardrobeUnlock.Kind.TITLE) {
            if (!Titles.defined(unlock.id())) {
                return Outcome.FAILED;
            }
            // Titles.give tells the player (chat line, toast) and refreshes their Wardrobe.
            Titles.give(server, uuid, unlock.id(), player.getGameProfile().getName(), grant -> outcome[0] = switch (grant) {
                case GIVEN -> Outcome.GIVEN;
                case HAD_IT -> Outcome.ALREADY_HAD;
                case UNSAVED -> Outcome.FAILED;
            });
            return outcome[0];
        }
        boolean theme = unlock.kind() == WardrobeUnlock.Kind.THEME;
        // Always recorded as theirs, even when a group or free rule opens it to them now: the rule may change later,
        // and the mail is used up. Only one they own already (UNCHANGED) counts as had.
        HubSettings.unlock(server, uuid, theme, unlock.id(), true, result -> {
            outcome[0] = switch (result) {
                case CHANGED -> Outcome.GIVEN;
                case UNCHANGED -> Outcome.ALREADY_HAD;
                case UNSAVED -> Outcome.FAILED;
            };
            if (result == HubSettings.Unlock.CHANGED) {
                unlocked(player, theme, unlock.id());
            }
        });
        return outcome[0];
    }

    /** The usual refresh after an unlock (as a gift does), and a line saying what it was. */
    private static void unlocked(ServerPlayer player, boolean theme, String id) {
        EdenLD.LOGGER.info("[Mail] {} unlocked the {} {} from a mail", player.getGameProfile().getName(),
                theme ? "theme" : "background", id);
        if (theme) {
            HubServer.pushSettings(player.server, player.getUUID());
        } else {
            ProfileServer.send(player, player.getUUID());
        }
        Wardrobe.send(player);
        player.sendSystemMessage(Component.translatable(theme ? "message.eden_ld.mail.extra.theme_unlocked"
                : "message.eden_ld.mail.extra.background_unlocked", lookName(theme, id)).withStyle(ChatFormatting.GOLD));
    }

    /** Unreadable data, or a title that isn't defined (any more). Any thread: the definitions map is swapped whole. */
    @Override
    public boolean permanentlyRefused(String data) {
        WardrobeUnlock unlock = WardrobeUnlock.parse(data);
        return unlock == null || unlock.kind() == WardrobeUnlock.Kind.TITLE && !Titles.defined(unlock.id());
    }

    @Override
    public Component describe(String data) {
        WardrobeUnlock unlock = WardrobeUnlock.parse(data);
        if (unlock == null) {
            return Component.literal(data);
        }
        return switch (unlock.kind()) {
            case THEME -> Component.translatable("gui.eden_ld.mail.extra.theme", lookName(true, unlock.id()));
            case BACKGROUND -> Component.translatable("gui.eden_ld.mail.extra.background", lookName(false, unlock.id()));
            case TITLE -> {
                TitleDefinition title = Titles.definition(unlock.id());
                yield Component.translatable("gui.eden_ld.mail.extra.title", title == null ? Component.literal(unlock.id())
                        : TitleText.render(title, TitleDefinition.FALLBACK_LANGUAGE));
            }
        };
    }

    /** The look's name, translated by the reader's client (its id when the client has no name for it). */
    private static Component lookName(boolean theme, String id) {
        return Component.translatableWithFallback(Wardrobe.lookKey(theme, id), id);
    }
}
