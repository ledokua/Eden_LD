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
     * Sends the mail: the new mail's id, or -1 when it couldn't be sent (no Economy_LD, database down, or it reached
     * nobody). The future completes off the server thread. An online player's Mail tab and its badge update as for any mail;
     * a chat line is yours to send. More items than the server's per-mail limit are sent in as many mails as needed (the last id is returned).
     */
    public static CompletableFuture<Long> sendReward(Reward reward) {
        return MailHub.sendReward(reward);
    }
}
