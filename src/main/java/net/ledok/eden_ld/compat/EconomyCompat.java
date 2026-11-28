package net.ledok.eden_ld.compat;

import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.hub.HubServer;
import net.ledok.eden_ld.util.OnServerThread;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Optional Economy_LD access via reflection (same approach as Arenas_LD's compat):
 * no compile-time dependency, everything degrades to "no economy" when the mod or
 * a method is missing. Callbacks are delivered on the server thread. Every LC it gives or takes resends the
 * player's balance to the hub ({@link HubServer#sendBalance}).
 */
public final class EconomyCompat {

    public static final boolean LOADED = FabricLoader.getInstance().isModLoaded("economy_ld");
    /** How long a balance lookup may take before callers go on without it. */
    public static final int ANSWER_TIMEOUT_SECONDS = 3;

    private static Method getInstance;
    private static Method getBalance;
    private static Method give;
    private static Method take;
    private static boolean resolved;
    private static boolean available;

    private EconomyCompat() {
    }

    /** {@code onResult(hasEconomy, balance)} — always called exactly once, on the server thread. */
    public interface BalanceConsumer {
        void onResult(boolean hasEconomy, long balance);
    }

    public static void fetchBalance(ServerPlayer player, BalanceConsumer onResult) {
        fetchBalance(player.getServer(), player.getUUID(), player.getGameProfile().getName(), onResult);
    }

    /**
     * As {@link #fetchBalance(ServerPlayer, BalanceConsumer)} for any player, online or not (1.3.138: the Moderation
     * player page shows an offline player's LC). {@code name} must be the player's real name: Economy_LD stores it with
     * the wallet (and creates an empty wallet for a uuid it has never seen, as a balance lookup always did).
     */
    public static void fetchBalance(@org.jetbrains.annotations.Nullable MinecraftServer server, UUID uuid, String name,
                                    BalanceConsumer onResult) {
        if (!LOADED || server == null || !resolve()) {
            onResult.onResult(false, 0L);
            return;
        }
        try {
            Object manager = getInstance.invoke(null);
            @SuppressWarnings("unchecked")
            CompletableFuture<Long> future = (CompletableFuture<Long>) getBalance.invoke(manager, uuid, name);
            // Answered once: by the lookup, or (1.3.102) after ANSWER_TIMEOUT_SECONDS without one, so a hanging
            // database never keeps the hub's Home and Mail from coming (both wait on the balance).
            java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean();
            // Hops through OnServerThread (review finding 33): once the server stops, execute ran this on the DB thread.
            future.whenComplete((balance, cause) -> OnServerThread.run(server, () -> {
                if (!answered.compareAndSet(false, true)) {
                    return;
                }
                if (cause != null || balance == null) {
                    if (cause != null) {
                        EdenLD.LOGGER.warn("[Economy] Balance lookup failed for {}.", name, cause);
                    }
                    onResult.onResult(false, 0L);
                } else {
                    onResult.onResult(true, balance);
                }
            }));
            CompletableFuture.delayedExecutor(ANSWER_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
                    .execute(() -> OnServerThread.run(server, () -> {
                        if (answered.compareAndSet(false, true)) {
                            EdenLD.LOGGER.warn("[Economy] Balance lookup for {} gave no answer in {} s; going on without "
                                    + "the balance.", name, ANSWER_TIMEOUT_SECONDS);
                            onResult.onResult(false, 0L);
                        }
                    }));
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[Economy] Balance lookup threw; disabling economy compat.", e);
            available = false;
            onResult.onResult(false, 0L);
        }
    }

    /** True when Economy_LD is installed and its API resolved (LC rewards and costs work). */
    public static boolean available() {
        return LOADED && resolve();
    }

    /** Adds LC to the player's balance; fire-and-forget (failures are logged). */
    public static void give(ServerPlayer player, long amount) {
        give(player, amount, given -> {
        });
    }

    /**
     * Adds LC to the player's balance; {@code onResult(true)} once they are on it, {@code false} when the give failed
     * (review finding 15: a guild bank withdrawal debited the bank before a fire-and-forget give, and a failed give
     * lost the LC). Server thread, exactly once, while the server runs; when it stops first (also for an answer queued
     * in the last tick and never run), a failure is only logged (with the player and the amount, for staff) and
     * {@code onResult} isn't called. Nothing to give counts as given.
     */
    public static void give(ServerPlayer player, long amount, java.util.function.Consumer<Boolean> onResult) {
        MinecraftServer server = player.getServer();
        if (amount <= 0) {
            onResult.accept(true);
            return;
        }
        if (server == null || !available()) {
            onResult.accept(false);
            return;
        }
        String name = player.getGameProfile().getName();
        CompletableFuture<?> future;
        try {
            future = (CompletableFuture<?>) give.invoke(getInstance.invoke(null), player.getUUID(), name, amount);
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Economy] Failed to give {} LC to {}: give threw.", amount, name, e);
            onResult.accept(false);
            return;
        }
        future.whenComplete((ignored, cause) -> {
            if (cause != null) {
                EdenLD.LOGGER.error("[Economy] Failed to give {} LC to {}.", amount, name, cause);
            }
            OnServerThread.hop(server, () -> {
                if (cause == null) {
                    HubServer.sendBalance(player);
                }
                onResult.accept(cause == null);
            }, () -> {
                if (cause != null) {
                    EdenLD.LOGGER.error("[Economy] The server is stopping: {} LC that failed to reach {} ({}) can't be "
                            + "put back; staff, give them by hand.", amount, name, player.getUUID());
                }
            });
        });
    }

    /**
     * Gives back LC a take already took, when its callback can't run any more (the server is stopping): on the calling
     * thread, failures logged with the player and amount for staff.
     */
    private static void refund(ServerPlayer player, long amount) {
        String name = player.getGameProfile().getName();
        try {
            ((CompletableFuture<?>) give.invoke(getInstance.invoke(null), player.getUUID(), name, amount))
                    .whenComplete((ignored, cause) -> {
                        if (cause != null) {
                            EdenLD.LOGGER.error("[Economy] Failed to refund {} LC to {} ({}); staff, give them by hand.",
                                    amount, name, player.getUUID(), cause);
                        } else {
                            EdenLD.LOGGER.info("[Economy] Refunded {} LC to {}: the server stopped before the payment "
                                    + "was used.", amount, name);
                        }
                    });
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Economy] Failed to refund {} LC to {} ({}); staff, give them by hand.", amount, name,
                    player.getUUID(), e);
        }
    }

    /**
     * Takes LC; {@code onResult(true)} only when the balance covered it. Server thread, exactly once while the server
     * runs. When the server stops first (the answer comes during the stop, or it was queued in the last tick and never
     * ran), {@code onResult} isn't called and LC already taken are given back: at once, or at SERVER_STOPPED before
     * Economy_LD closes its database (review finding 33 and the review of 1.3.133: execute ran the callback on the DB
     * thread, next to the stopping server thread, and a queued callback the stop dropped kept the LC).
     */
    public static void take(ServerPlayer player, long amount, java.util.function.Consumer<Boolean> onResult) {
        MinecraftServer server = player.getServer();
        if (amount <= 0) {
            onResult.accept(true);
            return;
        }
        if (server == null || !available()) {
            onResult.accept(false);
            return;
        }
        try {
            @SuppressWarnings("unchecked")
            CompletableFuture<Boolean> future = (CompletableFuture<Boolean>) take.invoke(getInstance.invoke(null),
                    player.getUUID(), player.getGameProfile().getName(), amount);
            future.whenComplete((ok, cause) -> OnServerThread.hop(server, () -> {
                if (cause != null) {
                    EdenLD.LOGGER.error("[Economy] Failed to take {} LC from {}.", amount,
                            player.getGameProfile().getName(), cause);
                }
                boolean paid = cause == null && Boolean.TRUE.equals(ok);
                if (paid) {
                    HubServer.sendBalance(player);
                }
                onResult.accept(paid);
            }, () -> {
                if (cause == null && Boolean.TRUE.equals(ok)) {
                    refund(player, amount);
                }
            }));
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Economy] take threw.", e);
            onResult.accept(false);
        }
    }

    // ---------------------------------------------------------------- staff reads (1.3.141, Moderation's Economy tab)

    /**
     * One row of Economy_LD's transaction log ({@code /ecoadmin history}): {@code type} as Economy_LD logs it
     * ({@code PAY}, {@code ADMIN_GIVE}, {@code ADMIN_TAKE}, {@code ADMIN_SET}, {@code COIN_DEPOSIT},
     * {@code COIN_WITHDRAW}), the wallets' names (null for the server side), {@code time} epoch seconds.
     */
    public record Transaction(String type, @org.jetbrains.annotations.Nullable String from,
                              @org.jetbrains.annotations.Nullable String to, long amount,
                              @org.jetbrains.annotations.Nullable String note, long time) {
    }

    /**
     * One mail in a player's mailbox as staff see it: no body, no items, only what it carries. {@code title} is the
     * written title in its default language (blank for a translated mail, which has {@code titleKey} and {@code args});
     * {@code created} / {@code expires} epoch seconds.
     */
    public record MailRow(long id, String kind, String sender, String title, String titleKey, List<String> args,
                          long coins, int stacks, int extras, long created, long expires, boolean read,
                          boolean claimed, boolean unclaimed) {
    }

    /**
     * Economy_LD's transaction log for a player, newest first (at most {@code limit}, Economy_LD caps it at 100): a
     * database read on Economy_LD's own thread. {@code onResult} runs once on the server thread: the rows, or empty when
     * Economy_LD is missing, failed, or gave no answer in {@link #ANSWER_TIMEOUT_SECONDS}.
     */
    public static void fetchHistory(@org.jetbrains.annotations.Nullable MinecraftServer server, UUID uuid, int limit,
                                    Consumer<Optional<List<Transaction>>> onResult) {
        if (server == null || !available()) {
            onResult.accept(Optional.empty());
            return;
        }
        CompletableFuture<List<Transaction>> future;
        try {
            future = Api.history(uuid, limit);
        } catch (Exception | LinkageError e) {
            EdenLD.LOGGER.warn("[Economy] Reading the transactions of {} threw.", uuid, e);
            onResult.accept(Optional.empty());
            return;
        }
        answerOnce(server, future, "transactions of " + uuid, onResult);
    }

    /** A player's mailbox (what they can still see), newest first; as {@link #fetchHistory} otherwise. */
    public static void fetchMail(@org.jetbrains.annotations.Nullable MinecraftServer server, UUID uuid,
                                 Consumer<Optional<List<MailRow>>> onResult) {
        if (server == null || !available()) {
            onResult.accept(Optional.empty());
            return;
        }
        CompletableFuture<List<MailRow>> future;
        try {
            future = Api.mail(uuid);
        } catch (Exception | LinkageError e) {
            EdenLD.LOGGER.warn("[Economy] Reading the mail of {} threw.", uuid, e);
            onResult.accept(Optional.empty());
            return;
        }
        answerOnce(server, future, "mail of " + uuid, onResult);
    }

    /** Delivers {@code future}'s value on the server thread once: by the answer, or empty after the timeout. */
    private static <T> void answerOnce(MinecraftServer server, CompletableFuture<T> future, String what,
                                       Consumer<Optional<T>> onResult) {
        java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean();
        future.whenComplete((value, cause) -> OnServerThread.run(server, () -> {
            if (!answered.compareAndSet(false, true)) {
                return;
            }
            if (cause != null) {
                EdenLD.LOGGER.warn("[Economy] Reading the {} failed: {}", what, cause.toString());
            }
            onResult.accept(cause == null ? Optional.ofNullable(value) : Optional.empty());
        }));
        CompletableFuture.delayedExecutor(ANSWER_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
                .execute(() -> OnServerThread.run(server, () -> {
                    if (answered.compareAndSet(false, true)) {
                        EdenLD.LOGGER.warn("[Economy] Reading the {} gave no answer in {} s.", what,
                                ANSWER_TIMEOUT_SECONDS);
                        onResult.accept(Optional.empty());
                    }
                }));
    }

    /**
     * Economy_LD's classes, referenced only from here (loaded on first use, after {@link #available()} said the mod is
     * there; Eden compiles against its jar as compileOnly, as the Mail tab does). The mapping runs on Economy_LD's
     * database thread: plain records, no game state.
     */
    private static final class Api {

        static CompletableFuture<List<Transaction>> history(UUID uuid, int limit) {
            return net.ledok.economy_ld.manager.EconomyManager.getInstance().getTransactionHistory(uuid, limit)
                    .thenApply(entries -> {
                        List<Transaction> rows = new java.util.ArrayList<>(entries.size());
                        for (net.ledok.economy_ld.db.EconomyDatabase.TransactionEntry entry : entries) {
                            rows.add(new Transaction(entry.type() == null ? "" : entry.type(), entry.fromName(),
                                    entry.toName(), entry.amount(), entry.note(), entry.timestamp()));
                        }
                        return rows;
                    });
        }

        static CompletableFuture<List<MailRow>> mail(UUID uuid) {
            if (!net.ledok.economy_ld.manager.EconomyManager.getInstance().isRunning()) {
                return CompletableFuture.failedFuture(new IllegalStateException("Economy_LD is not running"));
            }
            return net.ledok.economy_ld.mail.EconomyMail.list(uuid).thenApply(mails -> {
                List<MailRow> rows = new java.util.ArrayList<>(mails.size());
                for (net.ledok.economy_ld.mail.Mail mail : mails) {
                    net.ledok.economy_ld.mail.MailContent content = mail.content();
                    String title = "";
                    String titleKey = "";
                    List<String> args = List.of();
                    if (content != null && content.isTranslated()) {
                        titleKey = content.titleKey() == null ? "" : content.titleKey();
                        args = content.args() == null ? List.of() : List.copyOf(content.args());
                    } else if (content != null) {
                        net.ledok.economy_ld.mail.MailContent.Text text =
                                content.forLanguage(content.defaultLanguage() == null ? "" : content.defaultLanguage());
                        title = text == null || text.title() == null ? "" : text.title();
                    }
                    rows.add(new MailRow(mail.id(), mail.kind() == null ? "" : mail.kind().name(),
                            mail.senderName() == null ? "" : mail.senderName(), title, titleKey, args, mail.coins(),
                            mail.items().size(), mail.extras().size(), mail.createdAt(), mail.expiresAt(), mail.read(),
                            mail.claimed(), mail.hasUnclaimed()));
                }
                return rows;
            });
        }
    }

    private static synchronized boolean resolve() {
        if (resolved) {
            return available;
        }
        resolved = true;
        try {
            Class<?> managerClass = Class.forName("net.ledok.economy_ld.manager.EconomyManager");
            getInstance = managerClass.getMethod("getInstance");
            getBalance = managerClass.getMethod("getBalance", UUID.class, String.class);
            give = managerClass.getMethod("give", UUID.class, String.class, long.class);
            take = managerClass.getMethod("take", UUID.class, String.class, long.class);
            available = true;
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[Economy] Economy_LD present but its API did not resolve; balance hidden.", e);
            available = false;
        }
        return available;
    }
}
