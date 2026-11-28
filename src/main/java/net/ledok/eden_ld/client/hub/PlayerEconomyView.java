package net.ledok.eden_ld.client.hub;

import net.ledok.eden_ld.hub.moderation.PlayerRows;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

import static net.ledok.eden_ld.client.hub.ModerationScreen.BAD;
import static net.ledok.eden_ld.client.hub.ModerationScreen.DIM;
import static net.ledok.eden_ld.client.hub.ModerationScreen.GOOD;
import static net.ledok.eden_ld.client.hub.ModerationScreen.TEXT;
import static net.ledok.eden_ld.client.hub.ModerationScreen.text;

/**
 * The player page's read-only <b>Economy</b> tab (1.3.141), from {@code PlayerEconomy}'s data: the LC balance,
 * Economy_LD's transaction log for the player (newest first) and their mailbox (what each mail carries, claimed or not).
 * Nothing here changes money; ⟳ asks the server again. A part Economy_LD didn't answer says so instead of a list.
 */
final class PlayerEconomyView {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final int WARN = 0xFFE0C850;

    private PlayerEconomyView() {
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.moderation.economy." + key, args);
    }

    /** Whether the states answer gave this staff member the Economy tab. */
    static boolean right(@Nullable CompoundTag states) {
        return states != null && states.getCompound("rights").getBoolean("economy");
    }

    static String lc(long amount) {
        return String.format(Locale.ROOT, "%,d", amount).replace(',', ' ');
    }

    private static String when(long epochSeconds) {
        return epochSeconds <= 0 ? "—" : WHEN.format(Instant.ofEpochSecond(epochSeconds));
    }

    /**
     * The tab before its answer is in: "Loading…" with ⟳, so a request that got lost (or refused by the rate limit)
     * can be sent again; {@code limited} says the server refused it as too many requests.
     */
    static void waiting(Flex box, UUID target, float w, boolean limited) {
        Flex top = PlayerTabs.row(w);
        top.item(text(limited ? tr("limited") : Component.translatable("gui.eden_ld.hub.home.loading"),
                limited ? WARN : DIM));
        top.item(PlayerTabs.spacer());
        Button refresh = ModerationScreen.icon("⟳", () -> PlayerTabs.request(PlayerRows.ECONOMY, target));
        refresh.tooltip(tr("refresh"));
        top.item(refresh);
        box.item(top);
    }

    static void economy(Flex box, CompoundTag data, UUID target, float w) {
        if (data.getBoolean("limited")) {
            waiting(box, target, w, true);
            return;
        }
        // Balance, with ⟳ to read everything again.
        Flex top = PlayerTabs.row(w);
        top.item(text(data.contains("lc") ? tr("balance", lc(data.getLong("lc"))) : tr("balance_unknown"),
                data.contains("lc") ? TEXT : DIM));
        top.item(PlayerTabs.spacer());
        Button refresh = ModerationScreen.icon("⟳", () -> PlayerTabs.request(PlayerRows.ECONOMY, target));
        refresh.tooltip(tr("refresh"));
        top.item(refresh);
        box.item(top);

        // Mailbox totals.
        if (data.getBoolean("mail_ok")) {
            Component totals = data.contains("mail_unclaimed")
                    ? tr("mail_totals", data.getInt("mail_count"), data.getInt("mail_unclaimed"),
                    lc(data.getLong("mail_unclaimed_lc")), data.getInt("mail_unclaimed_stacks"))
                    : tr("mail_totals_hidden", data.getInt("mail_count"));
            box.item(text(totals, DIM, (int) w));
        }

        // Transactions.
        box.item(ModerationScreen.gap(2));
        if (data.getBoolean("history_hidden")) {
            // Left out by the server (a target hidden from this staff member); worded so it names no reason.
            box.item(text(tr("history"), TEXT));
            box.item(text(tr("history_hidden"), DIM, (int) w));
        } else if (!data.getBoolean("history_ok")) {
            box.item(text(tr("history"), TEXT));
            box.item(text(tr("history_failed"), BAD, (int) w));
        } else {
            ListTag history = data.getList("history", Tag.TAG_COMPOUND);
            box.item(text(tr("history_count", history.size()), TEXT));
            if (history.isEmpty()) {
                box.item(text(Component.translatable("gui.eden_ld.moderation.none"), DIM));
            }
            for (int i = 0; i < history.size(); i++) {
                box.item(transaction(history.getCompound(i), w));
            }
            if (history.size() >= data.getInt("history_cap") && data.getInt("history_cap") > 0) {
                box.item(text(tr("history_more"), DIM, (int) w));
            }
        }

        // Mail.
        box.item(ModerationScreen.gap(2));
        if (!data.getBoolean("mail_ok")) {
            box.item(text(tr("mail"), TEXT));
            box.item(text(tr("mail_failed"), BAD, (int) w));
            return;
        }
        ListTag mail = data.getList("mail", Tag.TAG_COMPOUND);
        box.item(text(tr("mail_count", mail.size(), data.getInt("mail_count")), TEXT));
        if (mail.isEmpty()) {
            box.item(text(Component.translatable("gui.eden_ld.moderation.none"), DIM));
        }
        for (int i = 0; i < mail.size(); i++) {
            box.item(mail(mail.getCompound(i), w));
        }
    }

    /** «2026-11-28 14:02 · Payment · from Bob    +1 500 LC», the note in the tooltip. */
    private static Flex transaction(CompoundTag t, float w) {
        Flex row = PlayerTabs.row(w);
        String type = t.getString("type");
        Component kind = Component.translatableWithFallback(
                "gui.eden_ld.moderation.economy.type." + type.toLowerCase(Locale.ROOT), type);
        int dir = t.getInt("dir");
        String from = t.getString("from");
        String to = t.getString("to");
        MutableComponent line = Component.literal(when(t.getLong("time")) + " · ").append(kind);
        if (dir > 0 && !from.isEmpty()) {
            line.append(" · ").append(tr("from", from));
        } else if (dir < 0 && !to.isEmpty()) {
            line.append(" · ").append(tr("to", to));
        }
        Component amount = dir == 0 && type.equals("ADMIN_SET")
                ? tr("set_to", lc(t.getLong("amount")))
                : Component.literal((dir > 0 ? "+" : dir < 0 ? "−" : "") + lc(t.getLong("amount")) + " LC");
        int amountWidth = net.minecraft.client.Minecraft.getInstance().font.width(amount);
        // Row padding 4 + 4 and two gaps of 5 around the spacer.
        int room = (int) Math.max(40, w - 8 - 10 - amountWidth);
        row.item(TextNode.of(line).color(TEXT).shadow(false).maxWidth(room).ellipsis(true));
        row.item(PlayerTabs.spacer());
        row.item(text(amount, dir > 0 ? GOOD : dir < 0 ? BAD : DIM));
        if (t.getString("note").isEmpty()) {
            row.tooltip(line);
        } else {
            row.tooltip(line, tr("note", t.getString("note")));
        }
        return row;
    }

    /** «2026-11-28 · Reward · Administration · Title    500 LC, 3 stacks · unclaimed», expiry in the tooltip. */
    private static Flex mail(CompoundTag m, float w) {
        Flex row = PlayerTabs.row(w);
        String kind = m.getString("kind");
        Component sender = m.getBoolean("sender_key") ? Component.translatable(m.getString("sender"))
                : Component.literal(m.getString("sender"));
        Component title;
        if (!m.getString("title_key").isEmpty()) {
            Object[] args = PlayerTabs.strings(m, "args").toArray();
            title = Component.translatable(m.getString("title_key"), args);
        } else {
            title = Component.literal(m.getString("title"));
        }
        MutableComponent line = Component.literal(when(m.getLong("created")) + " · ")
                .append(Component.translatableWithFallback("gui.eden_ld.moderation.economy.kind." + kind, kind))
                .append(" · ").append(sender);
        if (!title.getString().isBlank()) {
            line.append(" · ").append(title);
        }

        MutableComponent carries = Component.empty();
        if (m.getLong("coins") > 0) {
            carries.append(lc(m.getLong("coins")) + " LC");
        }
        if (m.getInt("stacks") > 0) {
            if (!carries.getString().isEmpty()) {
                carries.append(", ");
            }
            carries.append(tr("stacks", m.getInt("stacks")));
        }
        if (m.getInt("extras") > 0) {
            if (!carries.getString().isEmpty()) {
                carries.append(", ");
            }
            carries.append(tr("extras", m.getInt("extras")));
        }
        Component state;
        int stateColor;
        if (!m.contains("claimed")) {
            // Left out by the server (a vanished target this staff member may not see).
            state = null;
            stateColor = DIM;
        } else if (m.getBoolean("claimed")) {
            state = tr("claimed");
            stateColor = DIM;
        } else if (carries.getString().isEmpty()) {
            state = m.getBoolean("read") ? tr("read") : tr("unread");
            stateColor = DIM;
        } else {
            state = tr("unclaimed");
            stateColor = WARN;
        }
        MutableComponent right = carries.copy();
        if (state != null) {
            if (!right.getString().isEmpty()) {
                right.append(" · ");
            }
            right.append(state);
        }
        int rightWidth = net.minecraft.client.Minecraft.getInstance().font.width(right);
        int room = (int) Math.max(40, w - 8 - 10 - rightWidth);
        row.item(TextNode.of(line).color(TEXT).shadow(false).maxWidth(room).ellipsis(true));
        row.item(PlayerTabs.spacer());
        if (!right.getString().isEmpty()) {
            row.item(text(right, stateColor == WARN ? WARN : carries.getString().isEmpty() ? DIM : TEXT));
        }
        row.tooltip(line, tr("expires", when(m.getLong("expires"))), tr("mail_id", m.getLong("id")));
        return row;
    }
}
