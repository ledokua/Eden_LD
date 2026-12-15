package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.api.hub.EdenReportsClientApi;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.ReportCandidate;
import net.ledok.eden_ld.hub.HubPayloads.ReportEntry;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Dropdown;
import net.ledok.vectorlib.client.canvas.widget.Label;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.ledok.vectorlib.client.canvas.widget.TextArea;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * The «Звернення» tab: send staff a bug report, a complaint about a player, an idea or anything else, and see every
 * submission with its status (Нове / Розглядається / Прийнято / Відхилено) and staff's reply — other mods'
 * suggestions (Codex entries, recipes) among them. A complaint says up front what's attached to it (recent chat and
 * positions). Opened from the hub, the inventory's button and {@code /report [player]}.
 */
public final class ReportsTab {

    /** Eden's kinds, in the form's order (the server's {@code ReportDesk.PLAYER_KINDS}). */
    private static final List<String> KINDS = List.of("eden_ld:bug", "eden_ld:complaint", "eden_ld:idea", "eden_ld:other");
    private static final String COMPLAINT = "eden_ld:complaint";
    private static final int MAX_TEXT = 500;
    private static final float LANE = 6;
    private static final float TWO_PANE_WIDTH = 520;
    private static final int[] STATUS_COLORS = {0xFF3A6EA5, 0xFFB07A1E, 0xFF3C8A3C, 0xFFA03A32};

    /** The form, kept while the hub is open (rebuilds keep what was typed). */
    private static String kind = KINDS.get(0);
    private static UUID target;
    private static String text = "";
    private static boolean composerOpen;
    /**
     * A submission is on its way: the newest submission id seen when it was sent (-1: none on its way).
     * The form empties once the server's list holds a newer id. Review finding 85: this used to compare
     * the list's size, which is capped at 100, so past 100 submissions the form never emptied.
     */
    private static long sentAt = -1;
    /** The submission whose conversation is open (-1: the form and the list), and the reply being typed. */
    private static long openThread = -1;
    private static String reply = "";
    /** A reply is on its way: the box empties once the thread holds one more message. */
    private static int replySentAt = -1;
    /** The open thread's first text is being edited (1.3.172): the box holds it and Save replaces it. */
    private static boolean editing;

    private ReportsTab() {
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.hub.reports." + key, args);
    }

    /** {@code /report <player>}: the form as a complaint about them (matched by name once the list arrives). */
    static void preselect(String name) {
        composerOpen = true;
        openThread = -1;
        kind = COMPLAINT;
        target = null;
        pendingName = name;
    }

    private static String pendingName;

    /** Fresh data: a pending complaint name finds its player; a sent submission empties the form. */
    public static void onData(HubPayloads.ReportsData data) {
        if (pendingName != null) {
            for (ReportCandidate candidate : data.players()) {
                if (candidate.name().equalsIgnoreCase(pendingName)) {
                    target = candidate.uuid();
                }
            }
            pendingName = null;
        }
        if (sentAt >= 0 && newestId(data) > sentAt) {
            text = "";
            target = null;
            sentAt = -1;
            composerOpen = false;
        }
        // A staff reply arriving while its thread is open is read at once.
        ReportEntry shown = openThread >= 0 ? entry(data, openThread) : null;
        if (shown != null && shown.unread() && HubState.lastTab == HubTab.REPORTS
                && net.minecraft.client.Minecraft.getInstance().screen instanceof HubScreen) {
            ClientPlayNetworking.send(new HubPayloads.ReportThreadAction(shown.id(), HubPayloads.ReportThreadAction.READ, ""));
        }
        if (replySentAt >= 0) {
            ReportEntry open = entry(data, openThread);
            if (open == null || open.messages().size() > replySentAt) {
                reply = "";
                replySentAt = -1;
                editing = false;
            }
        }
    }

    /** The newest submission's id (ids only grow), or 0 for none (review finding 85). */
    private static long newestId(HubPayloads.ReportsData data) {
        long newest = 0;
        for (ReportEntry entry : data.entries()) {
            newest = Math.max(newest, entry.id());
        }
        return newest;
    }

    private static ReportEntry entry(HubPayloads.ReportsData data, long id) {
        for (ReportEntry entry : data.entries()) {
            if (entry.id() == id) {
                return entry;
            }
        }
        return null;
    }

    /** Submissions with staff replies the player hasn't read (the tab's badge). */
    static int unread() {
        HubPayloads.ReportsData data = HubState.reportsData;
        if (data == null) {
            return 0;
        }
        int unread = 0;
        for (ReportEntry entry : data.entries()) {
            if (entry.unread()) {
                unread++;
            }
        }
        return unread;
    }

    static void build(HubScreen screen, Flex content) {
        screen.titleActions();
        HubPayloads.ReportsData data = HubState.reportsData;
        if (data == null) {
            Flex center = Flex.column().justify(Justify.CENTER).alignItems(Align.CENTER);
            center.sizing(Sizing.fill(), Sizing.expand());
            center.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.home.loading"), EdenParchment.INK_DIM));
            content.item(center);
            return;
        }
        float width = HubScreen.innerWidth();
        ReportEntry open = openThread >= 0 ? entry(data, openThread) : null;
        if (open == null) {
            openThread = -1;
        }
        boolean compact = HubWindow.compact();
        int spacing = compact ? 4 : 6;
        int padding = compact ? 5 : 8;
        int actionHeight = compact ? 14 : 16;
        if (composerOpen && data.allowed()) {
            screen.titleActions(EdenParchment.fitButton(tr("mine"), 80, actionHeight, () -> backToList(screen)));
            Flex editor = Flex.column().gap(spacing).padding(padding);
            editor.sizing(Sizing.fill(), Sizing.content());
            editor.background(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE));
            editor.item(EdenParchment.text(tr("new_report"), EdenParchment.INK));
            editor.item(form(screen, data, width - 2 * padding - LANE));
            var scroll = HubScroll.panel("reports/compose", width, 80, editor);
            scroll.sizing(Sizing.fill(), Sizing.expand());
            content.item(scroll);
            return;
        }
        if (data.allowed()) {
            Component action = tr(text.isBlank() ? "new_report" : "continue_draft");
            Button compose = EdenParchment.fitButton(action, 80, actionHeight, () -> {
                composerOpen = true;
                openThread = -1;
                screen.onReportsData();
            });
            compose.style(EdenParchment.TAB_ACTIVE);
            screen.titleActions(compose);
        }
        if (width < TWO_PANE_WIDTH && open != null) {
            thread(screen, content, open, width, data.allowed(), true);
            return;
        }
        if (data.entries().isEmpty()) {
            content.item(HubScreen.emptyState(HubTab.REPORTS, tr("mine"), tr(data.allowed() ? "none" : "not_allowed")));
            return;
        }
        if (width < TWO_PANE_WIDTH) {
            reportList(screen, content, data, width);
            return;
        }
        var split = screen.splitLeft("reports/columns", width * 0.38f, 192, 280, 8);
        float[] sizes = split.sizesFor(width);
        reportList(screen, split.first().gap(4), data, sizes[0]);

        Flex detail = Flex.column().gap(spacing).padding(padding);
        detail.sizing(Sizing.fill(), Sizing.fill());
        detail.background(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE));
        if (open == null) {
            Flex prompt = Flex.column().alignItems(Align.CENTER).justify(Justify.CENTER);
            prompt.sizing(Sizing.fill(), Sizing.expand());
            prompt.item(EdenParchment.text(tr("select_report"), EdenParchment.INK_MID, (int) sizes[1] - 2 * padding));
            detail.item(prompt);
        } else {
            thread(screen, detail, open, sizes[1] - 2 * padding, data.allowed(), false);
        }
        split.second().item(detail);
        content.item(split);
    }

    private static void reportList(HubScreen screen, Flex container, HubPayloads.ReportsData data, float width) {
        container.item(EdenParchment.text(tr("mine"), EdenParchment.INK));
        Flex list = Flex.column().gap(HubWindow.compact() ? 3 : 4);
        List<ReportEntry> entries = new ArrayList<>(data.entries());
        entries.sort(Comparator.comparing(ReportEntry::unread).reversed());
        for (ReportEntry entry : entries) {
            list.item(card(screen, entry, width - LANE));
        }
        ScrollPanel panel = HubScroll.panel("reports/list", width, 80, list);
        panel.sizing(Sizing.fill(), Sizing.expand());
        container.item(panel);
    }

    // ---------------------------------------------------------------- the form

    private static Flex form(HubScreen screen, HubPayloads.ReportsData data, float width) {
        Flex form = Flex.column().gap(4);
        form.sizing(Sizing.fill(), Sizing.content());

        // Eden's kinds, then other mods' suggestion starters the player may use (EdenReportsClientApi).
        List<String> choices = new ArrayList<>(KINDS);
        for (EdenReportsClientApi.Starter starter : EdenReportsClientApi.starters()) {
            if (available(starter)) {
                choices.add(starter.category());
            }
        }
        if (!choices.contains(kind)) {
            kind = KINDS.get(0);
        }
        Flex row = Flex.row().gap(6).alignItems(Align.CENTER);
        row.item(EdenParchment.text(tr("kind"), EdenParchment.INK_MID));
        Dropdown<String> kinds = new Dropdown<>(130, choices, kind, value -> kindName(value), value -> {
            kind = value;
            screen.onReportsData();
        });
        row.item(kinds);
        boolean complaint = kind.equals(COMPLAINT);
        if (complaint) {
            row.item(EdenParchment.text(tr("player"), EdenParchment.INK_MID));
            List<UUID> ids = new ArrayList<>();
            ids.add(null);
            data.players().forEach(candidate -> ids.add(candidate.uuid()));
            if (target != null && !ids.contains(target)) {
                target = null;
            }
            Dropdown<UUID> players = new Dropdown<>(130, ids, target, id -> playerName(data, id), id -> {
                target = id;
                screen.onReportsData();
            });
            players.searchable(true);
            row.item(players);
        }
        form.item(row);

        EdenReportsClientApi.Starter starter = starter(kind);
        if (starter != null) {
            // A mod's own editor files this kind: a hint and the button that opens it (back to the hub on close).
            form.item(EdenParchment.text(tr("starter_hint"), EdenParchment.INK_DIM, (int) width));
            Flex open = Flex.row().gap(6).alignItems(Align.CENTER);
            open.spacer();
            open.item(EdenParchment.fitButton(tr("open_editor"), 90, 14, () -> {
                try {
                    starter.open().accept(screen);
                } catch (RuntimeException e) {
                    net.ledok.eden_ld.EdenLD.LOGGER.error("[Reports] The {} editor failed to open", starter.category(), e);
                }
            }));
            form.item(open);
            return form;
        }

        if (complaint) {
            // Said plainly, so nobody is surprised (LeDok, 2026-11-15).
            form.item(EdenParchment.text(tr("evidence"), EdenParchment.INK_DIM, (int) width));
        }
        Button send = EdenParchment.fitButton(tr("send"), 70, 14, () -> send(data));
        TextArea area = new TextArea(width, !HubWindow.compact() && width >= TWO_PANE_WIDTH ? 64 : 46, text, value -> {
            text = value;
            updateSend(send, complaint, value);
        });
        updateSend(send, complaint, text);
        area.hint(tr("hint." + kindKey(kind)).getString()).maxLength(MAX_TEXT);
        form.item(area);

        Flex actions = Flex.row().gap(6).alignItems(Align.CENTER);
        actions.sizing(Sizing.fill(), Sizing.content());
        if (!HubWindow.compact()) {
            send.style(EdenParchment.TAB_ACTIVE);
        }
        actions.spacer();
        actions.item(send);
        form.item(actions);
        return form;
    }

    private static void updateSend(Button button, boolean complaint, String value) {
        Component missing = complaint && target == null ? tr("pick_player")
                : value.isBlank() ? tr("message_required") : null;
        button.enabled(missing == null);
        if (missing == null) {
            button.tooltip();
        } else {
            button.tooltip(missing);
        }
    }

    private static void send(HubPayloads.ReportsData data) {
        if (text.isBlank()) {
            return;
        }
        boolean complaint = kind.equals(COMPLAINT);
        if (complaint && target == null) {
            return;
        }
        sentAt = newestId(data);
        ClientPlayNetworking.send(new HubPayloads.ReportSubmit(kind, complaint ? Optional.of(target) : Optional.empty(),
                text));
    }

    private static Component playerName(HubPayloads.ReportsData data, UUID id) {
        if (id == null) {
            return tr("pick_player");
        }
        for (ReportCandidate candidate : data.players()) {
            if (candidate.uuid().equals(id)) {
                return candidate.online() ? Component.literal(candidate.name())
                        : tr("left_recently", candidate.name());
            }
        }
        return Component.literal("?");
    }

    // ---------------------------------------------------------------- the list

    /** A submission in the list: #, kind, status, the start of its text, a new-reply mark, and Open. */
    private static Flex card(HubScreen screen, ReportEntry entry, float width) {
        // Room on the right past the theme's row border, and a gap before the scrollbar (1.3.113: «Відкрити» sat
        // against the edge).
        width -= 3;
        int verticalPadding = HubWindow.compact() ? 2 : 4;
        Flex card = Flex.column().gap(2).padding(Insets.of(verticalPadding, 12, verticalPadding, 8));
        card.sizing(Sizing.fixed(width), Sizing.content());
        boolean selected = entry.id() == openThread;
        int border = selected ? EdenParchment.ACCENT
                : entry.unread() ? EdenParchment.NOTIFY : EdenParchment.HAIRLINE;
        int fill = selected || entry.status() >= 2 ? EdenParchment.ROW_BG_ALT : EdenParchment.ROW_BG;
        card.background(EdenParchment.framed(fill, border));
        float inner = width - 20;
        card.item(head(entry, inner));

        Flex line = Flex.row().gap(6).alignItems(Align.CENTER);
        Component open = tr("open_thread");
        float openWidth = EdenParchment.fitWidth(open, 60);
        String first = entry.text().replace('\n', ' ');
        Label excerpt = Label.of(inner - openWidth - 6, Component.literal(first));
        excerpt.color(EdenParchment.INK_MID);
        excerpt.tooltipWhenCut(true);
        line.item(excerpt);
        line.spacer();
        line.item(EdenParchment.fitButton(open, 60, 14, () -> openThread(screen, entry)));
        card.item(line);

        Component meta = Component.literal(HubDates.full(entry.time()));
        if (entry.unread()) {
            meta = Component.empty().append(meta).append("  ").append(Component.translatable("gui.eden_ld.hub.reports.new_reply")
                    .withStyle(style -> style.withColor(EdenParchment.NOTIFY)));
        } else if (!entry.messages().isEmpty()) {
            meta = Component.empty().append(meta).append("  ").append(tr("messages", entry.messages().size() + 1));
        }
        card.item(Label.of(inner, meta).color(EdenParchment.INK_MID).tooltipWhenCut(true));
        return card;
    }

    /** "#2 · Баг · …" and the status, on one line. */
    private static Flex head(ReportEntry entry, float inner) {
        Flex head = Flex.row().gap(6).alignItems(Align.CENTER);
        Component title = Component.literal("#" + entry.id() + " · ").append(kindName(entry.category()))
                .append(entry.target().isEmpty() ? Component.empty() : Component.literal(" · " + entry.target()))
                .append(entry.reference().isEmpty() || !entry.target().isEmpty() ? Component.empty()
                        : Component.literal(" · " + entry.reference()));
        Component status = tr("status." + Math.max(0, Math.min(3, entry.status())));
        float statusWidth = EdenParchment.fitWidth(status, 40);
        Label label = Label.of(inner - statusWidth - 6, title);
        label.color(EdenParchment.INK);
        label.tooltipWhenCut(true);
        head.item(label);
        head.spacer();
        head.item(EdenParchment.text(status, STATUS_COLORS[Math.max(0, Math.min(3, entry.status()))]));
        return head;
    }

    private static void openThread(HubScreen screen, ReportEntry entry) {
        if (openThread != entry.id()) {
            reply = "";
            replySentAt = -1;
            editing = false;
        }
        composerOpen = false;
        openThread = entry.id();
        if (entry.unread()) {
            HubScroll.forget("reports/thread/" + entry.id());
            ClientPlayNetworking.send(new HubPayloads.ReportThreadAction(entry.id(), HubPayloads.ReportThreadAction.READ, ""));
        }
        screen.onReportsData();
    }

    static boolean backToList(HubScreen screen) {
        if (openThread < 0 && !composerOpen) {
            return false;
        }
        composerOpen = false;
        openThread = -1;
        if (editing) {
            editing = false;
            reply = "";
        }
        screen.onReportsData();
        return true;
    }

    // ---------------------------------------------------------------- the conversation

    /**
     * One submission as a conversation: the player's messages on the right, staff's on the left with their name, system
     * lines in the middle; then, while it's open, a reply box with Надіслати and «Питання вирішено». Without the right
     * to file ({@code allowed}) only «Питання вирішено» stays: the server refuses their replies (review finding 31).
     */
    private static void thread(HubScreen screen, Flex content, ReportEntry entry, float width, boolean allowed,
                               boolean showBack) {
        Flex top = Flex.row().gap(6).alignItems(Align.CENTER);
        top.sizing(Sizing.fill(), Sizing.content());
        float headWidth = width;
        if (showBack) {
            top.item(EdenParchment.fitButton(tr("back"), 40, 14, () -> backToList(screen)));
            headWidth -= EdenParchment.fitWidth(tr("back"), 40) + 6;
        }
        top.item(head(entry, headWidth));
        content.item(top);

        float bubble = (width - LANE) * 0.8f;
        Flex list = Flex.column().gap(4);
        list.item(message(new HubPayloads.ReportLine(entry.time(), "", 0, entry.text()), width - LANE, bubble));
        for (HubPayloads.ReportLine line : entry.messages()) {
            list.item(message(line, width - LANE, bubble));
        }
        ScrollPanel panel = HubScroll.panel("reports/thread/" + entry.id(), width, 80, list, true);
        panel.sizing(Sizing.fill(), Sizing.expand());
        content.item(panel);

        if (entry.status() >= 2) {
            content.item(EdenParchment.text(tr("thread_closed"), EdenParchment.INK_DIM, (int) width));
            return;
        }
        if (!allowed) {
            content.item(EdenParchment.text(tr("not_allowed"), EdenParchment.INK_DIM, (int) width));
            Flex actions = Flex.row().gap(6).alignItems(Align.CENTER);
            actions.sizing(Sizing.fill(), Sizing.content());
            actions.item(closeButton(entry));
            content.item(actions);
            return;
        }
        boolean editable = editable(entry);
        if (editing && !editable) {
            // Staff answered or took it meanwhile: back to a normal reply (what was typed stays in the box).
            editing = false;
        }
        Button send = EdenParchment.fitButton(tr(editing ? "save_edit" : "send"), 70, 14, () -> {
            replySentAt = entry.messages().size();
            ClientPlayNetworking.send(new HubPayloads.ReportThreadAction(entry.id(),
                    editing ? HubPayloads.ReportThreadAction.EDIT : HubPayloads.ReportThreadAction.WRITE, reply));
        });
        TextArea area = new TextArea(width, 34, reply, value -> {
            reply = value;
            updateSend(send, false, value);
        });
        updateSend(send, false, reply);
        area.hint(tr(editing ? "edit_hint" : "reply_hint").getString()).maxLength(MAX_TEXT);
        content.item(area);
        Flex actions = Flex.row().gap(6).alignItems(Align.CENTER);
        actions.sizing(Sizing.fill(), Sizing.content());
        if (editing) {
            actions.item(EdenParchment.fitButton(tr("cancel_edit"), 60, 14, () -> {
                editing = false;
                reply = "";
                screen.onReportsData();
            }));
        } else {
            actions.item(closeButton(entry));
            if (editable) {
                Button edit = EdenParchment.fitButton(tr("edit"), 60, 14, () -> {
                    editing = true;
                    reply = entry.text();
                    screen.onReportsData();
                });
                edit.tooltip(tr("edit.hint"));
                actions.item(edit);
            }
        }
        actions.spacer();
        actions.item(send);
        content.item(actions);
    }

    /**
     * Whether the player may still replace their first text (1.3.172): new and no staff answer yet, as far as the tab
     * knows (the server also refuses once someone on staff took it).
     */
    private static boolean editable(ReportEntry entry) {
        if (entry.status() != 0 || !entry.reply().isEmpty()) {
            return false;
        }
        for (HubPayloads.ReportLine line : entry.messages()) {
            if (line.role() == 1) {
                return false;
            }
        }
        return true;
    }

    /** «Питання вирішено»: the player closes their own submission. */
    private static Button closeButton(ReportEntry entry) {
        Button close = EdenParchment.fitButton(tr("close_thread"), 80, 14, () -> ClientPlayNetworking.send(
                new HubPayloads.ReportThreadAction(entry.id(), HubPayloads.ReportThreadAction.CLOSE, "")));
        close.tooltip(tr("close_thread.hint"));
        return close;
    }

    /** A message: the player's own on the right, staff's on the left (their name above), a system line centered. */
    private static Flex message(HubPayloads.ReportLine line, float width, float bubble) {
        Flex row = Flex.row().gap(0);
        row.sizing(Sizing.fixed(width), Sizing.content());
        if (line.role() == 3) {
            row.spacer();
            row.item(EdenParchment.text(tr("system." + line.text()), EdenParchment.INK_DIM));
            row.spacer();
            return row;
        }
        boolean mine = line.role() == 0;
        Flex box = Flex.column().gap(1).padding(Insets.of(3, 5, 3, 5));
        box.sizing(Sizing.fixed(bubble), Sizing.content());
        box.background(EdenParchment.framed(mine ? EdenParchment.ROW_BG : EdenParchment.PANEL_2, EdenParchment.HAIRLINE));
        Component who = mine ? tr("you") : tr("staff_name", line.author());
        box.item(EdenParchment.text(Component.empty().append(who).append(" · " + HubDates.full(line.time())),
                mine ? EdenParchment.INK_DIM : EdenParchment.ACCENT));
        box.item(EdenParchment.text(Component.literal(line.text()), EdenParchment.INK, (int) bubble - 10));
        if (mine) {
            row.spacer();
            row.item(box);
        } else {
            row.item(box);
            row.spacer();
        }
        return row;
    }

    private static boolean available(EdenReportsClientApi.Starter starter) {
        try {
            return starter.available().getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static EdenReportsClientApi.Starter starter(String category) {
        for (EdenReportsClientApi.Starter starter : EdenReportsClientApi.starters()) {
            if (starter.category().equals(category)) {
                return starter;
            }
        }
        return null;
    }

    /**
     * Eden's kinds by name; a starter's by its own label; any other mod's category by its lang key
     * {@code gui.eden_ld.hub.reports.category.<ns>.<path>}.
     */
    private static Component kindName(String category) {
        if (KINDS.contains(category)) {
            return tr("kind." + kindKey(category));
        }
        EdenReportsClientApi.Starter starter = starter(category);
        if (starter != null) {
            return Component.translatable(starter.labelKey());
        }
        return Component.translatableWithFallback("gui.eden_ld.hub.reports.category." + category.replace(':', '.'),
                category);
    }

    private static String kindKey(String category) {
        int colon = category.indexOf(':');
        return (colon < 0 ? category : category.substring(colon + 1)).toLowerCase(Locale.ROOT);
    }
}
