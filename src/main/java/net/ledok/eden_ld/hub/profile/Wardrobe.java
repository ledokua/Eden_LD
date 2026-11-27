package net.ledok.eden_ld.hub.profile;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.compat.EconomyCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.LookRule;
import net.ledok.eden_ld.hub.HubPayloads.WardrobeItem;
import net.ledok.eden_ld.hub.HubServer;
import net.ledok.eden_ld.hub.HubSettings;
import net.ledok.eden_ld.hub.lang.AssetLang;
import net.ledok.eden_ld.hub.mail.MailHub;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Server side of the hub's Wardrobe tab: every profile background and hub theme the player owns,
 * wears, or can see for sale ({@link LookRules}), equipping and buying through the existing paths,
 * and gifting — the giver pays the price, the recipient (online or not) gets it unlocked and a
 * mail saying who sent it. Built to take more categories later (character cosmetics).
 */
public final class Wardrobe {

    private static final int MAX_NOTE = 120;
    /**
     * Gifts whose LC take hasn't answered yet, as "giver|recipient|kind|id" (as LookRules' purchases): two quick sends
     * of the same gift charged twice for one unlock. Server thread only; cleared when the server stops (a take that
     * answers no more at a stop then can't keep a key forever).
     */
    private static final java.util.Set<String> GIFTING = new java.util.HashSet<>();

    private Wardrobe() {
    }

    public static void initialize() {
        // Features review finding 11: both are rate limited (on the server thread, where the buckets live).
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.WardrobeRequest.TYPE,
                (payload, context) -> context.server().execute(() -> {
                    if (net.ledok.eden_ld.hub.HubRateLimit.WARDROBE_REQUEST.tryAcquire(context.player())) {
                        send(context.player());
                    }
                }));
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.LookGift.TYPE,
                (payload, context) -> context.server().execute(() -> {
                    if (net.ledok.eden_ld.hub.HubRateLimit.LOOK_ACTION.allow(context.player())) {
                        gift(context.player(), payload);
                    }
                }));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(
                stopped -> GIFTING.clear());
    }

    /** The player's wardrobe (after opening the tab, equipping, buying, or being given something). */
    public static void send(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null || player.hasDisconnected()
                || !ServerPlayNetworking.canSend(player, HubPayloads.WardrobeData.TYPE)) {
            return;
        }
        UUID uuid = player.getUUID();
        ServerPlayNetworking.send(player, new HubPayloads.WardrobeData(
                items(server, LookRules.Kind.BACKGROUND, HubSettings.availableBackgrounds(server, uuid),
                        HubSettings.background(server, uuid)),
                items(server, LookRules.Kind.THEME, HubSettings.availableThemes(server, uuid),
                        HubSettings.theme(server, uuid)),
                EconomyCompat.available(), net.ledok.eden_ld.hub.title.Titles.view(player)));
    }

    private static List<WardrobeItem> items(MinecraftServer server, LookRules.Kind kind, List<String> available, String worn) {
        LookRules rules = LookRules.get(server, kind);
        List<WardrobeItem> items = new ArrayList<>();
        for (String id : available) {
            if (id.isEmpty()) {
                continue;
            }
            // Features review finding 10: an owned look carries its price only when it can be given, so the client
            // offers no Gift button the server would refuse (a hidden look bought before it was hidden).
            LookRule rule = rules.rule(id);
            items.add(new WardrobeItem(id, id.equals(worn) ? WardrobeItem.WORN : WardrobeItem.OWNED,
                    giftable(rule) ? rule.price() : 0));
        }
        for (HubPayloads.LookOffer offer : rules.offersFor(available)) {
            items.add(new WardrobeItem(offer.id(), offer.price() > 0 ? WardrobeItem.FOR_SALE : WardrobeItem.LOCKED,
                    offer.price()));
        }
        return items;
    }

    private static void gift(ServerPlayer giver, HubPayloads.LookGift gift) {
        if (net.ledok.eden_ld.hub.BusyLocks.refuse(giver)) {
            return;
        }
        MinecraftServer server = giver.server;
        LookRules.Kind kind = LookRules.Kind.of(gift.theme());
        LookRule rule = LookRules.get(server, kind).rule(gift.id());
        if (!giftable(rule) || !EconomyCompat.available()) {
            notice(giver, Component.translatable("message.eden_ld.gift.not_giftable"), false);
            return;
        }
        GameProfile recipient = net.ledok.eden_ld.util.KnownPlayers.byName(server, gift.recipient()).orElse(null);
        if (recipient == null) {
            notice(giver, Component.translatable("message.eden_ld.gift.unknown", gift.recipient()), false);
            return;
        }
        if (recipient.getId().equals(giver.getUUID())) {
            notice(giver, Component.translatable("message.eden_ld.gift.self"), false);
            return;
        }
        UUID to = recipient.getId();
        String note = gift.note().strip();
        if (note.length() > MAX_NOTE) {
            note = note.substring(0, MAX_NOTE);
        }
        // The note is the giver's words in someone's mail: chat's rules (no § or control characters, not while muted).
        if (!net.ledok.eden_ld.chat.ChatGuard.allowedText(note)) {
            notice(giver, Component.translatable("message.eden_ld.text.illegal_characters"), false);
            return;
        }
        if (!note.isEmpty() && net.ledok.eden_ld.chat.ChatGuard.mutedNow(giver.getUUID())) {
            notice(giver, Component.translatable("message.eden_ld.chat.muted"), false);
            return;
        }
        String message = note;
        String pending = giver.getUUID() + "|" + to + "|" + kind.name() + "|" + gift.id();
        if (!GIFTING.add(pending)) {
            return;
        }
        // An offline recipient's wardrobe is read from their file first (a moment), so "has it" is checked for real.
        net.ledok.eden_ld.hub.wardrobe.WardrobeStore.whenLoaded(server, to, () ->
                pay(giver, recipient, kind, gift, rule, message, pending));
    }

    /**
     * Only what's for sale can be given: free looks need no gift, and hidden ones aren't public (features review
     * finding 10: gifts skipped the hidden check that buying applies, so an owner of a since-hidden look could keep
     * handing it out).
     */
    private static boolean giftable(LookRule rule) {
        return rule.locked() && !rule.hidden() && rule.price() > 0;
    }

    /** The gift once the recipient's wardrobe is in memory: refused when they have it, else paid, unlocked and mailed. */
    private static void pay(ServerPlayer giver, GameProfile recipient, LookRules.Kind kind, HubPayloads.LookGift gift,
                            LookRule rule, String message, String pending) {
        MinecraftServer server = giver.server;
        UUID to = recipient.getId();
        List<String> theirs = kind == LookRules.Kind.THEME ? HubSettings.availableThemes(server, to)
                : HubSettings.availableBackgrounds(server, to);
        if (giver.hasDisconnected() || theirs.contains(gift.id())) {
            GIFTING.remove(pending);
            if (!giver.hasDisconnected()) {
                notice(giver, Component.translatable("message.eden_ld.gift.has_it", recipient.getName()), false);
            }
            return;
        }
        // Their wardrobe file couldn't be read (or there is no wardrobe folder): the gift would be gone at the restart.
        if (!net.ledok.eden_ld.hub.wardrobe.WardrobeStore.canSave(to)) {
            GIFTING.remove(pending);
            notice(giver, Component.translatable("message.eden_ld.gift.unsaved", recipient.getName()), false);
            return;
        }
        EconomyCompat.take(giver, rule.price(), paid -> {
            GIFTING.remove(pending);
            if (!paid) {
                notice(giver, Component.translatable("message.eden_ld.gift.cant_afford", rule.price()), false);
                return;
            }
            HubSettings.unlock(server, to, kind == LookRules.Kind.THEME, gift.id(), true,
                    outcome -> given(giver, recipient, kind, gift, rule, message, outcome));
        });
    }

    /**
     * After the giver paid: the recipient has it (mail, live refresh), or the price goes back when they had it already
     * or their wardrobe can't be saved.
     */
    private static void given(ServerPlayer giver, GameProfile recipient, LookRules.Kind kind, HubPayloads.LookGift gift,
                              LookRule rule, String message, HubSettings.Unlock outcome) {
        MinecraftServer server = giver.server;
        UUID to = recipient.getId();
        if (outcome == HubSettings.Unlock.UNSAVED) {
            EdenLD.LOGGER.warn("{}'s wardrobe can't be saved; refunding {} LC to {} for the gift",
                    recipient.getName(), rule.price(), giver.getGameProfile().getName());
            EconomyCompat.give(giver, rule.price());
            notice(giver, Component.translatable("message.eden_ld.gift.unsaved", recipient.getName()), false);
            return;
        }
        if (outcome == HubSettings.Unlock.UNCHANGED) {
            // They got it meanwhile (bought it, another gift): the price goes back and no mail is sent.
            EdenLD.LOGGER.info("{} gave the {} {} to {}, who already had it; refunding {} LC",
                    giver.getGameProfile().getName(), kind.name().toLowerCase(java.util.Locale.ROOT), gift.id(),
                    recipient.getName(), rule.price());
            EconomyCompat.give(giver, rule.price());
            notice(giver, Component.translatable("message.eden_ld.gift.has_it", recipient.getName()), false);
            send(giver);
            return;
        }
        EdenLD.LOGGER.info("{} gave the {} {} to {} for {} LC", giver.getGameProfile().getName(),
                kind.name().toLowerCase(java.util.Locale.ROOT), gift.id(), recipient.getName(), rule.price());
        MailHub.giftMail(to, giver.getGameProfile().getName(), kind == LookRules.Kind.THEME, gift.id(), message);
        notice(giver, Component.translatable("message.eden_ld.gift.sent", recipient.getName()), true);
        ServerPlayer online = server.getPlayerList().getPlayer(to);
        if (online != null) {
            online.sendSystemMessage(Component.translatable("message.eden_ld.gift.received",
                    giver.getGameProfile().getName()).withStyle(ChatFormatting.GOLD));
            if (kind == LookRules.Kind.THEME) {
                HubServer.pushSettings(server, to);
            } else {
                ProfileServer.send(online, to);
            }
            send(online);
        }
        send(giver);
    }

    /** A look's name in a language, for mail written once in every language. */
    public static String lookName(String locale, boolean theme, String id) {
        String name = AssetLang.get(locale, lookKey(theme, id));
        return name != null ? name : id;
    }

    /** A look's lang key ({@code hub_theme.eden_ld.dark}, {@code profile_background.eden_ld.aurora}). */
    public static String lookKey(boolean theme, String id) {
        int colon = id.indexOf(':');
        return (theme ? "hub_theme." : "profile_background.")
                + (colon < 0 ? "minecraft." + id : id.substring(0, colon) + "." + id.substring(colon + 1));
    }

    private static void notice(ServerPlayer player, Component message, boolean ok) {
        ServerPlayNetworking.send(player, new HubPayloads.HubNotice(message, ok));
    }
}
