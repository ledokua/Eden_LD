package net.ledok.eden_ld.hub.mail;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.busylib.BusyState;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.compat.PlaceholdersCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.minestar.MinestarHook;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The server side of the hub's Mail tab: mail lives in Economy_LD (storage, claiming, expiry);
 * this sends each player their mailbox — on join, and whenever Economy_LD reports it changed — and
 * carries out what they do in the tab. Written mail gets its placeholders filled for the reader
 * ({@code {player}}, and Placeholder API's {@code %…%} when installed). Pending website purchases
 * (Minestar) show as one extra entry; claiming it runs the usual delivery. Mail can carry wardrobe unlocks
 * (1.3.135, {@link WardrobeMailExtra}), claimed with the items and coins.
 */
public final class MailHub {

    /** Economy_LD is installed: the Mail tab exists. */
    public static final boolean LOADED = FabricLoader.getInstance().isModLoaded("economy_ld");

    private MailHub() {
    }

    public static void initialize() {
        if (LOADED) {
            Economy.initialize();
        }
    }

    /**
     * What Economy_LD says of some of {@code player}'s mail (1.3.139, a report's linked staff mail): {@code done} gets,
     * on the server thread, each mail still in their mailbox by id with {@code {read, claimed}}; a mail missing from
     * the map is gone (recalled, expired or deleted). Read off the server thread (Economy_LD's database); nothing
     * happens without Economy_LD or when the read fails.
     */
    public static void mailStates(MinecraftServer server, java.util.UUID player,
                                  java.util.function.Consumer<Map<Long, boolean[]>> done) {
        if (LOADED) {
            Economy.mailStates(server, player, done);
        }
    }

    /** Sends the player's mailbox now (nothing without Economy_LD). */
    public static void push(ServerPlayer player) {
        if (LOADED) {
            Economy.push(player);
        }
    }

    /**
     * "You have N unread letters [Open mail]" when the player has unread mail (asked of Economy_LD off-thread; the
     * line goes out on the server thread). Nothing without Economy_LD or unread mail. The caller decides whether
     * the player wants it ({@code JoinNotices}).
     */
    /**
     * The mail lines a player gets on joining: unread letters from the administration always (with the newest one's
     * title), the other unread letters only when {@code otherUnread} (the Unread mail notification is on).
     */
    public static void joinLines(ServerPlayer player, boolean otherUnread) {
        if (LOADED) {
            Economy.joinLines(player, otherUnread);
        }
    }

    /**
     * Staff mail just sent ({@code MailStaff}): every online recipient — everyone when {@code all} — is told in chat,
     * with the title in their language ({@code titles}: language → title; else {@code defaultLanguage}'s).
     */
    public static void announceStaffMail(MinecraftServer server, boolean all, java.util.Set<java.util.UUID> players,
                                         java.util.Map<String, String> titles, String defaultLanguage) {
        java.util.Collection<ServerPlayer> online = all ? server.getPlayerList().getPlayers()
                : players.stream().map(uuid -> server.getPlayerList().getPlayer(uuid))
                        .filter(java.util.Objects::nonNull).toList();
        // As the letter was stored: the default language when it has a title, else the first language that has one.
        String fallback = titles.getOrDefault(defaultLanguage,
                titles.isEmpty() ? "" : titles.values().iterator().next());
        for (ServerPlayer player : online) {
            if (net.ledok.eden_ld.tutorial.Tutorial.isActive(player)) {
                continue; // they hear about it on their next join, once out of the tutorial
            }
            String title = titles.getOrDefault(net.ledok.eden_ld.hub.lang.ServerLang.locale(player), fallback);
            player.sendSystemMessage(staffLine(Component.translatable("message.eden_ld.mail.admin_new",
                    titleOf(PlaceholdersCompat.fill(title, player)))));
        }
    }

    /** "«Title»" for a chat line; empty titles read "(no title)". */
    private static Component titleOf(String title) {
        return title.isBlank() ? Component.translatable("message.eden_ld.mail.admin_untitled")
                : Component.literal("«" + title + "»").withStyle(net.minecraft.ChatFormatting.WHITE);
    }

    /** A staff-mail line: ✉ in the theme's gold, then the text, then [Open mail]. */
    private static Component staffLine(Component text) {
        return Component.literal("✉ ").withStyle(net.minecraft.ChatFormatting.GOLD)
                .append(text.copy().withStyle(net.minecraft.ChatFormatting.GOLD))
                .append(" ")
                .append(Component.translatable("message.eden_ld.mail.open_button")
                        .withStyle(net.minecraft.ChatFormatting.AQUA, net.minecraft.ChatFormatting.UNDERLINE)
                        .withStyle(style -> style.withClickEvent(new net.minecraft.network.chat.ClickEvent(
                                net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, "/hub mail"))));
    }

    /**
     * A gift's mail to {@code to}: who gave which look, and their note — written in every language
     * Eden ships (the recipient may be offline), the Mail tab picks theirs. Nothing without Economy_LD.
     */
    public static void giftMail(java.util.UUID to, String giver, boolean theme, String id, String note) {
        if (LOADED) {
            Economy.giftMail(to, giver, theme, id, note);
        }
    }

    /**
     * A report's answer to its reporter (status changed, or staff replied): «Ваше звернення #N: Прийнято» and the
     * reply, in every language Eden ships (the Mail tab picks theirs). Nothing without Economy_LD.
     */
    public static void reportMail(java.util.UUID to, long id, int status, String excerpt, String reply) {
        if (LOADED) {
            Economy.reportMail(to, id, status, excerpt, reply);
        }
    }

    /** A staff reply in a report's conversation: «Нова відповідь у зверненні #N» and the reply. */
    public static void reportReplyMail(java.util.UUID to, long id, String excerpt, String reply) {
        if (LOADED) {
            Economy.reportMail(to, id, "mail.eden_ld.report.reply_title", "mail.eden_ld.report.body_reply", excerpt, reply);
        }
    }

    /**
     * A report merged into another one (1.3.141): «handled together with another submission», neutral — never the
     * other report's number or reporter.
     */
    public static void reportMergedMail(java.util.UUID to, long id, String excerpt) {
        if (LOADED) {
            Economy.reportMail(to, id, "mail.eden_ld.report.merged_title", "mail.eden_ld.report.body_merged", excerpt, "");
        }
    }
    /** Whether mail can be sent now (Economy_LD loaded, its database running): {@code EdenMailApi.available}. */
    public static boolean mailRunning() {
        return LOADED && Economy.running();
    }

    /** {@code EdenMailApi.sendReward}: -1 when it can't be sent. */
    public static java.util.concurrent.CompletableFuture<Long> sendReward(
            net.ledok.eden_ld.api.hub.EdenMailApi.Reward reward) {
        if (!mailRunning()) {
            return java.util.concurrent.CompletableFuture.completedFuture(-1L);
        }
        return Economy.sendReward(reward);
    }

    /** The only class touching Economy_LD types (besides {@link WardrobeMailExtra}, the extra handler). */
    /** The only class touching Economy_LD types. */
    static final class Economy {
        static void reportMail(java.util.UUID to, long id, int status, String excerpt, String reply) {
            reportMail(to, id, "mail.eden_ld.report.title." + status,
                    reply.isEmpty() ? "mail.eden_ld.report.body" : "mail.eden_ld.report.body_reply", excerpt, reply);
        }

        static void reportMail(java.util.UUID to, long id, String titleKey, String bodyKey, String excerpt, String reply) {
            var content = net.ledok.economy_ld.mail.MailContent.translated(titleKey, bodyKey,
                    java.util.List.of(String.valueOf(id), excerpt, reply));
            var draft = net.ledok.economy_ld.mail.MailDraft.builder(net.ledok.economy_ld.mail.MailKind.SYSTEM, content)
                    .expiresInDays(30)
                    .to(to)
                    .audienceNote("report:" + id)
                    .build();
            net.ledok.economy_ld.mail.EconomyMail.send(draft).exceptionally(error -> {
                EdenLD.LOGGER.error("[Reports] Couldn't mail report #{}'s answer.", id, error);
                return null;
            });
        }

        static boolean running() {
            return net.ledok.economy_ld.manager.EconomyManager.getInstance().isRunning();
        }

        /**
         * Audit M-8: the parts go one after another and the chain stops at the first that fails, so nothing is ever sent
         * twice. The result is the first part's id when every part arrived, -1 when nothing did (the first part failed,
         * or building the mail threw), and {@link net.ledok.eden_ld.api.hub.EdenMailApi#PARTIAL} when some parts arrived
         * and a later one failed (logged with what is missing; the caller must not resend the whole reward).
         */
        static java.util.concurrent.CompletableFuture<Long> sendReward(
                net.ledok.eden_ld.api.hub.EdenMailApi.Reward reward) {
            List<net.ledok.economy_ld.mail.MailDraft> drafts = new ArrayList<>();
            try {
                var content = net.ledok.economy_ld.mail.MailContent.translated(reward.titleKey(), reward.bodyKey(),
                        reward.args());
                List<net.ledok.economy_ld.mail.MailAttachment> items = new ArrayList<>();
                for (ItemStack stack : reward.items()) {
                    items.add(net.ledok.economy_ld.mail.MailAttachment.of(stack));
                }
                // More items than one mail holds: as many mails as needed, the coins in the first.
                int per = Math.max(1, net.ledok.economy_ld.mail.EconomyMail.maxItems());
                int days = reward.expiryDays() > 0 ? reward.expiryDays()
                        : net.ledok.economy_ld.mail.EconomyMail.systemExpiryDays();
                int parts = Math.max(1, (items.size() + per - 1) / per);
                for (int part = 0; part < parts; part++) {
                    List<net.ledok.economy_ld.mail.MailAttachment> slice =
                            items.subList(Math.min(items.size(), part * per), Math.min(items.size(), (part + 1) * per));
                    var builder = net.ledok.economy_ld.mail.MailDraft.builder(net.ledok.economy_ld.mail.MailKind.REWARD,
                                    content)
                            .items(List.copyOf(slice))
                            .expiresInDays(days)
                            .to(reward.to())
                            .audienceNote(reward.note());
                    if (!reward.sender().isEmpty()) {
                        builder.sender(reward.sender(), null);
                    }
                    if (part == 0 && reward.coins() > 0) {
                        builder.coins(reward.coins());
                    }
                    drafts.add(builder.build());
                }
            } catch (RuntimeException e) {
                // Audit M-8: a bad key or item used to escape as an exception instead of the documented -1.
                EdenLD.LOGGER.error("[Mail] Couldn't build reward mail to {} ({}).", reward.to(), reward.note(), e);
                return java.util.concurrent.CompletableFuture.completedFuture(-1L);
            }
            return sendParts(reward, drafts, 0, -1L);
        }

        /** Sends {@code drafts[index]} and, when it arrived, the rest; see {@link #sendReward}. */
        private static java.util.concurrent.CompletableFuture<Long> sendParts(
                net.ledok.eden_ld.api.hub.EdenMailApi.Reward reward, List<net.ledok.economy_ld.mail.MailDraft> drafts,
                int index, long firstId) {
            java.util.concurrent.CompletableFuture<Long> sent;
            try {
                sent = net.ledok.economy_ld.mail.EconomyMail.send(drafts.get(index));
            } catch (RuntimeException e) {
                sent = java.util.concurrent.CompletableFuture.failedFuture(e);
            }
            return sent.handle((id, error) -> {
                if (error != null || id == null || id < 0) {
                    if (index == 0) {
                        EdenLD.LOGGER.error("[Mail] Couldn't send reward mail to {} ({}).", reward.to(), reward.note(),
                                error);
                        return java.util.concurrent.CompletableFuture.completedFuture(-1L);
                    }
                    EdenLD.LOGGER.error("[Mail] Reward mail to {} ({}) arrived only in part: parts 1–{} of {} sent "
                                    + "(first mail #{}), the rest not; staff, send the missing items by hand.",
                            reward.to(), reward.note(), index, drafts.size(), firstId, error);
                    return java.util.concurrent.CompletableFuture.completedFuture(
                            net.ledok.eden_ld.api.hub.EdenMailApi.PARTIAL);
                }
                long first = index == 0 ? id : firstId;
                if (index + 1 >= drafts.size()) {
                    return java.util.concurrent.CompletableFuture.completedFuture(first);
                }
                return sendParts(reward, drafts, index + 1, first);
            }).thenCompose(next -> next);
        }

        private static MinecraftServer server;

        static void initialize() {
            WardrobeMailExtra.register();
            ServerLifecycleEvents.SERVER_STARTED.register(started -> server = started);
            ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> server = null);
            ServerPlayNetworking.registerGlobalReceiver(HubPayloads.MailAction.TYPE, (payload, context) -> {
                // Audit M-2: each action queues Economy_LD database jobs (CLAIM_SHOP a website push).
                if (net.ledok.eden_ld.hub.HubRateLimit.MAIL_ACTION.allow(context.player())) {
                    context.server().execute(() -> handle(context.player(), payload));
                }
            });
            ServerPlayConnectionEvents.JOIN.register((handler, sender, joined) ->
                    net.ledok.eden_ld.util.OnServerThread.run(joined, () -> push(handler.player)));
            // The wallet bar's balance: a deposit or withdrawal (from the bar, a right-click or a command) resends it.
            net.ledok.economy_ld.api.EconomyEvents.COINS_MOVED.add(player -> {
                if (server == null) {
                    return;
                }
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                if (online != null) {
                    push(online);
                    // The other tabs showing the balance (Home, Wardrobe, Settings).
                    net.ledok.eden_ld.hub.HubServer.sendBalance(online);
                }
            });
            net.ledok.economy_ld.api.EconomyEvents.MAIL_CHANGED.add(player -> {
                if (server == null) {
                    return;
                }
                if (player == null) {
                    server.getPlayerList().getPlayers().forEach(Economy::push);
                } else {
                    ServerPlayer online = server.getPlayerList().getPlayer(player);
                    if (online != null) {
                        push(online);
                    }
                }
            });
        }

        static void giftMail(java.util.UUID to, String giver, boolean theme, String id, String note) {
            Map<String, net.ledok.economy_ld.mail.MailContent.Text> texts = new java.util.LinkedHashMap<>();
            for (String locale : net.ledok.eden_ld.hub.lang.AssetLang.LOCALES) {
                String look = net.ledok.eden_ld.hub.profile.Wardrobe.lookName(locale, theme, id);
                String kind = theme ? "theme" : "background";
                String body = net.ledok.eden_ld.hub.lang.AssetLang.format(locale, "mail.eden_ld.gift." + kind + ".body", giver, look);
                if (!note.isBlank()) {
                    // The giver's own words: shown as typed, not as Markdown.
                    body += "\n\n" + net.ledok.eden_ld.hub.lang.AssetLang.format(locale, "mail.eden_ld.gift.note",
                            net.ledok.vectorlib.text.MarkdownText.escape(note));
                }
                texts.put(locale, new net.ledok.economy_ld.mail.MailContent.Text(
                        net.ledok.eden_ld.hub.lang.AssetLang.format(locale, "mail.eden_ld.gift.title", giver), body));
            }
            var draft = net.ledok.economy_ld.mail.MailDraft.builder(net.ledok.economy_ld.mail.MailKind.SYSTEM,
                            net.ledok.economy_ld.mail.MailContent.written(net.ledok.eden_ld.hub.lang.AssetLang.LOCALES[0], texts))
                    .sender(giver, null)
                    .to(to)
                    .audienceNote("gift")
                    .build();
            net.ledok.economy_ld.mail.EconomyMail.send(draft).exceptionally(error -> {
                net.ledok.eden_ld.EdenLD.LOGGER.error("[Wardrobe] Couldn't mail a gift to {}.", to, error);
                return null;
            });
        }

        static void joinLines(ServerPlayer player, boolean otherUnread) {
            if (!net.ledok.economy_ld.manager.EconomyManager.getInstance().isRunning()) {
                return;
            }
            // A cheap count first: the whole mailbox is loaded only when something is unread.
            net.ledok.economy_ld.mail.EconomyMail.unread(player.getUUID())
                    .thenCompose(unread -> unread == null || unread <= 0
                            ? java.util.concurrent.CompletableFuture.completedFuture(List.<net.ledok.economy_ld.mail.Mail>of())
                            : net.ledok.economy_ld.mail.EconomyMail.list(player.getUUID()))
                    .whenComplete((mails, error) ->
                    // Not execute (review finding 33): once the server stops, that ran this on the database thread.
                    net.ledok.eden_ld.util.OnServerThread.run(player.server, () -> {
                        if (error != null) {
                            EdenLD.LOGGER.warn("[Mail] Can't load the mail of {}", player.getGameProfile().getName(), error);
                            return;
                        }
                        if (player.hasDisconnected() || mails == null) {
                            return;
                        }
                        // Newest first: the first unread staff letter is the newest.
                        net.ledok.economy_ld.mail.Mail newestStaff = null;
                        int staff = 0;
                        int count = 0;
                        for (net.ledok.economy_ld.mail.Mail mail : mails) {
                            if (mail.read()) {
                                continue;
                            }
                            if (mail.kind() == net.ledok.economy_ld.mail.MailKind.ADMIN) {
                                staff++;
                                if (newestStaff == null) {
                                    newestStaff = mail;
                                }
                            } else {
                                count++;
                            }
                        }
                        if (newestStaff != null) {
                            Component title = titleOf(staffTitle(newestStaff, player));
                            player.sendSystemMessage(staffLine(staff == 1
                                    ? Component.translatable("message.eden_ld.mail.admin_unread_one", title)
                                    : Component.translatable("message.eden_ld.mail.admin_unread_many", staff, title)));
                        }
                        if (!otherUnread || count <= 0) {
                            return;
                        }
                        player.sendSystemMessage(Component.translatable(count == 1 ? "message.eden_ld.mail.unread_one"
                                        : "message.eden_ld.mail.unread_many", count)
                                .withStyle(net.minecraft.ChatFormatting.GOLD)
                                .append(" ")
                                .append(Component.translatable("message.eden_ld.mail.open_button")
                                        .withStyle(net.minecraft.ChatFormatting.AQUA, net.minecraft.ChatFormatting.UNDERLINE)
                                        .withStyle(style -> style.withClickEvent(new net.minecraft.network.chat.ClickEvent(
                                                net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, "/hub mail")))));
                    }));
        }

        /** A staff letter's title in the reader's language (else its default), placeholders filled. */
        private static String staffTitle(net.ledok.economy_ld.mail.Mail mail, ServerPlayer reader) {
            net.ledok.economy_ld.mail.MailContent.Text text = mail.content()
                    .forLanguage(net.ledok.eden_ld.hub.lang.ServerLang.locale(reader));
            return text == null ? "" : PlaceholdersCompat.fill(text.title(), reader);
        }

        static void push(ServerPlayer player) {
            if (!net.ledok.economy_ld.manager.EconomyManager.getInstance().isRunning()) {
                return;
            }
            var balanceFuture = net.ledok.economy_ld.manager.EconomyManager.getInstance()
                    .getBalance(player.getUUID(), player.getGameProfile().getName())
                    .exceptionally(error -> -1L);
            net.ledok.economy_ld.mail.EconomyMail.list(player.getUUID()).thenCombine(balanceFuture, MailAndBalance::new)
                    // 1.3.102: a hanging database gives a warning (below) instead of a hub without its Mail tab.
                    .orTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .whenComplete((both, error) ->
                    net.ledok.eden_ld.util.OnServerThread.run(player.server, () -> {
                        if (error != null) {
                            EdenLD.LOGGER.warn("[Mail] Can't load the mail of {}", player.getGameProfile().getName(), error);
                            return;
                        }
                        if (player.hasDisconnected()) {
                            return;
                        }
                        List<net.ledok.economy_ld.mail.Mail> mails = both.mails();
                        MinestarHook.fetchPendingPurchases(player, purchases -> {
                            if (player.hasDisconnected()) {
                                return;
                            }
                            List<HubPayloads.MailView> views = new ArrayList<>(mails.size());
                            for (net.ledok.economy_ld.mail.Mail mail : mails) {
                                views.add(view(mail, player));
                            }
                            ServerPlayNetworking.send(player, new HubPayloads.MailData(views, purchases, both.balance()));
                        });
                    }));
        }

        private record MailAndBalance(List<net.ledok.economy_ld.mail.Mail> mails, Long balance) {
        }

        private static HubPayloads.MailView view(net.ledok.economy_ld.mail.Mail mail, ServerPlayer reader) {
            net.ledok.economy_ld.mail.MailContent content = mail.content();
            List<HubPayloads.MailText> texts = new ArrayList<>();
            for (Map.Entry<String, net.ledok.economy_ld.mail.MailContent.Text> text : content.texts().entrySet()) {
                texts.add(new HubPayloads.MailText(text.getKey(), PlaceholdersCompat.fill(text.getValue().title(), reader),
                        PlaceholdersCompat.fill(text.getValue().body(), reader)));
            }
            List<ItemStack> items = new ArrayList<>();
            List<Integer> counts = new ArrayList<>();
            for (net.ledok.economy_ld.mail.MailAttachment item : mail.items()) {
                items.add(item.stack().copyWithCount(1));
                counts.add(item.count());
            }
            String sender = mail.senderName();
            return new HubPayloads.MailView(mail.id(), mail.kind().ordinal(), sender, senderIsKey(sender),
                    content.defaultLanguage() == null ? "" : content.defaultLanguage(), texts,
                    content.titleKey() == null ? "" : content.titleKey(),
                    content.bodyKey() == null ? "" : content.bodyKey(), content.args(), items, counts, mail.coins(),
                    mail.createdAt(), mail.expiresAt(), mail.read(), mail.claimed(), extras(mail.extras()));
        }

        /** A mail's extras for the hub packets, each with its handler's words. */
        static List<HubPayloads.MailExtraView> extras(List<net.ledok.economy_ld.mail.MailExtra> extras) {
            List<HubPayloads.MailExtraView> views = new ArrayList<>(extras.size());
            for (net.ledok.economy_ld.mail.MailExtra extra : extras) {
                views.add(new HubPayloads.MailExtraView(extra.type(), extra.data(),
                        net.ledok.economy_ld.mail.EconomyMail.describe(extra),
                        net.ledok.economy_ld.mail.EconomyMail.permanentlyRefused(extra)));
            }
            return views;
        }

        /**
         * A sender name that is a lang key (the reader's client translates it): Economy_LD's own senders, and Duels_LD's
         * ({@code duels_ld.mail.sender}, the key ships in Duels' jar). An explicit list — other names show as written.
         */
        private static boolean senderIsKey(String sender) {
            return sender.startsWith("economy_ld.") || sender.startsWith("duels_ld.");
        }

        static void mailStates(MinecraftServer server, java.util.UUID player,
                               java.util.function.Consumer<Map<Long, boolean[]>> done) {
            if (!net.ledok.economy_ld.manager.EconomyManager.getInstance().isRunning()) {
                return;
            }
            net.ledok.economy_ld.mail.EconomyMail.list(player).whenComplete((mails, error) ->
                    net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
                        if (error != null || mails == null) {
                            EdenLD.LOGGER.warn("[Mail] Can't read the mailbox of {} for linked report mail", player, error);
                            return;
                        }
                        Map<Long, boolean[]> states = new java.util.HashMap<>();
                        for (net.ledok.economy_ld.mail.Mail mail : mails) {
                            states.put(mail.id(), new boolean[]{mail.read(), mail.claimed()});
                        }
                        done.accept(states);
                    }));
        }

        private static void handle(ServerPlayer player, HubPayloads.MailAction action) {
            if (!net.ledok.economy_ld.manager.EconomyManager.getInstance().isRunning()) {
                return;
            }
            java.util.UUID uuid = player.getUUID();
            switch (action.action()) {
                // A report's linked staff mail (1.3.139) shows staff it was read.
                case OPEN -> net.ledok.economy_ld.mail.EconomyMail.markRead(uuid, action.mailId())
                        .thenRun(() -> net.ledok.eden_ld.util.OnServerThread.run(player.server, () ->
                                net.ledok.eden_ld.hub.moderation.ReportDesk.mailTouched(player.server, uuid)));
                case DELETE -> net.ledok.economy_ld.mail.EconomyMail.delete(uuid, action.mailId())
                        .thenAccept(deleted -> net.ledok.eden_ld.util.OnServerThread.run(player.server, () -> {
                            if (!deleted) {
                                notice(player, Component.translatable("message.eden_ld.mail.claim_first"));
                            }
                        }));
                case DELETE_READ -> net.ledok.economy_ld.mail.EconomyMail.deleteRead(uuid);
                case CLAIM, CLAIM_ALL -> {
                    // No looting the mailbox mid-fight (a duel, a dungeon run).
                    if (BusyState.isBusy(player)) {
                        notice(player, BusyState.getReasons(player.getUUID()).contains(net.ledok.eden_ld.hub.BusyLocks.TUTORIAL)
                                ? net.ledok.eden_ld.hub.BusyLocks.reason(player)
                                : Component.translatable("message.eden_ld.mail.busy"));
                        return;
                    }
                    var claim = action.action() == HubPayloads.MailAction.Action.CLAIM
                            ? net.ledok.economy_ld.mail.EconomyMail.claim(player, action.mailId())
                            : net.ledok.economy_ld.mail.EconomyMail.claimAll(player);
                    claim.whenComplete((result, error) -> net.ledok.eden_ld.util.OnServerThread.run(player.server, () -> {
                        report(player, result, error);
                        // A claimed reward keeps the report's promise (1.3.139): ClaimResult names no mail ids, so
                        // the report side asks the mailbox which of its linked mails are claimed now.
                        if (error == null && result != null
                                && result.status() == net.ledok.economy_ld.mail.EconomyMail.ClaimStatus.CLAIMED) {
                            net.ledok.eden_ld.hub.moderation.ReportDesk.mailClaimed(player.server, uuid);
                        }
                    }));
                }
                // The wallet bar: Economy_LD moves the coins and toasts the outcome; COINS_MOVED resends the balance.
                case WITHDRAW -> net.ledok.economy_ld.network.CoinNetworking.withdraw(player, action.mailId());
                case DEPOSIT_COINS -> net.ledok.economy_ld.network.CoinNetworking.depositAll(player);
                case CLAIM_SHOP -> {
                    MinestarHook.claimPurchase(player, action.mailId());
                    // The delivery runs on its own; show the new count once it's had time to finish.
                    player.server.tell(new TickTask(player.server.getTickCount() + 40, () -> {
                        if (!player.hasDisconnected()) {
                            push(player);
                        }
                    }));
                }
            }
        }

        private static void report(ServerPlayer player, net.ledok.economy_ld.mail.EconomyMail.ClaimResult result,
                                   Throwable error) {
            if (error != null || result == null) {
                EdenLD.LOGGER.warn("[Mail] A claim failed for {}", player.getGameProfile().getName(), error);
                notice(player, Component.translatable("message.eden_ld.mail.failed"));
                return;
            }
            switch (result.status()) {
                case NO_SPACE -> {
                    notice(player, Component.translatable("message.eden_ld.mail.no_space"));
                    blocked(player, result);
                }
                case GONE -> notice(player, Component.translatable("message.eden_ld.mail.gone"));
                case NOTHING -> {
                }
                // One mail: why; Claim all: how many wait, and why the first does.
                case BLOCKED -> {
                    if (result.blocked() > 1) {
                        blocked(player, result);
                    } else {
                        notice(player, result.message() != null ? result.message()
                                : Component.translatable("message.eden_ld.mail.failed"));
                    }
                }
                case CLAIMED -> {
                    if (result.dropped() > 0) {
                        notice(player, Component.translatable("message.eden_ld.mail.dropped", result.dropped()));
                    }
                    if (result.leftOver() > 0) {
                        notice(player, Component.translatable("message.eden_ld.mail.left_over", result.leftOver()));
                    }
                    blocked(player, result);
                }
            }
        }

        /** "N mail wait: <why the first one does>" after Claim all left mails whose extras can't be claimed now. */
        private static void blocked(ServerPlayer player, net.ledok.economy_ld.mail.EconomyMail.ClaimResult result) {
            if (result.blocked() > 0) {
                notice(player, Component.translatable("message.eden_ld.mail.blocked_left", result.blocked(),
                        result.message() != null ? result.message() : Component.empty()));
            }
        }

        private static void notice(ServerPlayer player, Component message) {
            ServerPlayNetworking.send(player, new HubPayloads.HubNotice(message));
        }
    }
}
