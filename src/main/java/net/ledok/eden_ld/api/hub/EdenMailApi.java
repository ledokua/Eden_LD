package net.ledok.eden_ld.api.hub;

import net.ledok.eden_ld.hub.mail.MailHub;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Reward mail (1.3.165+): items and coins (LC) into a player's Eden mail (the hub's Mail tab; online or not), with a
 * title and body in the reader's language. Stored by Economy_LD: without it (or before its database runs)
 * {@link #available()} is false and {@link #sendReward} completes with -1. Server thread.
 */
public final class EdenMailApi {

    private EdenMailApi() {
    }

    /**
     * A reward mail. {@code titleKey}/{@code bodyKey} are lang keys your mod ships (the reader's game translates them;
     * {@code bodyKey} may be null), {@code args} their %s values (plain text, in order). {@code sender} is the name
     * shown as the sender ("Турніри"; "" = none). {@code items} are attached as given (counts may exceed a stack; empty
     * stacks are skipped); {@code coins} LC (0 = none). {@code expiryDays} 0 = the server's default for automatic mail.
     * {@code note} your own label for the staff mail log, e.g. {@code "duels_ld:tournament t7 place 1"}.
     */
    public record Reward(UUID to, String sender, String titleKey, @Nullable String bodyKey, List<String> args,
                         List<ItemStack> items, long coins, int expiryDays, String note) {
        public Reward {
            args = args == null ? List.of() : List.copyOf(args);
            items = items == null ? List.of() : items.stream().filter(stack -> !stack.isEmpty())
                    .map(ItemStack::copy).toList();
            sender = sender == null ? "" : sender;
            note = note == null ? "" : note;
            coins = Math.max(0, coins);
            expiryDays = Math.max(0, expiryDays);
        }
    }

    /** Whether reward mail can be sent now (Economy_LD loaded and its database running). */
    public static boolean available() {
        return MailHub.mailRunning();
    }

    /**
     * {@link #sendReward}'s result when a reward split into several mails arrived only in part (1.3.170, audit M-8):
     * the first mails (the coins ride in the first) were delivered, a later one failed and the rest were not sent. Do
     * not send the whole reward again (that would duplicate what arrived); Eden logs what is missing for staff.
     */
    public static final long PARTIAL = -2;

    /**
     * Sends the mail: the new mail's id, or -1 when nothing was sent (no Economy_LD, database down, it reached nobody,
     * or the reward couldn't be built, e.g. a broken item). The future completes off the server thread, and never
     * exceptionally for these cases. An online player's Mail tab and its badge update as for any mail; a chat line is
     * yours to send.
     * <p>
     * More items than the server's per-mail limit are sent in as many mails as needed, one after another, coins in the
     * first. The result is then the first mail's id when every part arrived; when a later part fails the sending stops
     * there (nothing is sent twice) and the result is {@link #PARTIAL}. So: an id &gt; 0 means all of it arrived, -1
     * means none of it (safe to retry), {@link #PARTIAL} means some of it (don't retry the whole reward).
     */
    public static CompletableFuture<Long> sendReward(Reward reward) {
        return MailHub.sendReward(reward);
    }
}
