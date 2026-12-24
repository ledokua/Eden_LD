package net.ledok.eden_ld.client.hub;

import net.ledok.eden_ld.hub.moderation.StaffAuditLog;
import net.ledok.eden_ld.hub.moderation.StaffLogDesk;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.Stroke;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Dropdown;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.ledok.vectorlib.client.canvas.widget.TextField;
import net.ledok.vectorlib.client.canvas.widget.Toggle;
import net.ledok.vectorlib.client.canvas.widget.UiSounds;
import net.ledok.vectorlib.client.canvas.widget.Widget;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.ledok.eden_ld.client.hub.ModerationScreen.ACCENT;
import static net.ledok.eden_ld.client.hub.ModerationScreen.BAD;
import static net.ledok.eden_ld.client.hub.ModerationScreen.DIM;
import static net.ledok.eden_ld.client.hub.ModerationScreen.GOOD;
import static net.ledok.eden_ld.client.hub.ModerationScreen.LINE;
import static net.ledok.eden_ld.client.hub.ModerationScreen.TEXT;
import static net.ledok.eden_ld.client.hub.ModerationScreen.text;

/**
 * The Moderation window's <b>Staff log</b> section (1.3.139, plan 5.5): the staff audit, newest first, a page of
 * {@value StaffLogDesk#PAGE_SIZE} at a time. Everyone in the window sees their own entries; {@code eden_ld.admin.audit}
 * sees everyone's and gets the "who" menu (the server decides, {@code hub.moderation.StaffLogDesk}). Filters: who,
 * section, player (name part or uuid, sent a moment after the last key), views only, and "this and last month" (the
 * audit files instead of the newest 2000 actions in memory). A row about a report opens that report; a row with a target
 * opens the player's page (both go on the window's back stack, so «← Журнал дій» returns here).
 */
final class StaffLogSection {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private static final long PLAYER_DELAY_MILLIS = 300;
    private static final float ROW_H = 23;
    private static final int TOOLTIP_WIDTH = 260;
    private static final int TOOLTIP_LINES = 12;

    private final ModerationScreen screen;
    private final float width;
    @Nullable
    private CompoundTag data;
    /** A month search runs on the server (its answer follows). */
    private boolean searching;
    private boolean failed;
    /** The filters as picked here (kept while the window is open; the server echoes what it used). */
    private String staff = "";
    private String section = "";
    private String player = "";
    private boolean views;
    private boolean month;
    private int page;
    private static final String LIST_KEY = "mod/staff_log/list";
    /** The page and filters the list was last built for (null: not built yet in this window). */
    @org.jetbrains.annotations.Nullable
    private String listShown;
    private long playerChangedAt;
    private boolean playerPending;

    StaffLogSection(ModerationScreen screen, float width) {
        this.screen = screen;
        this.width = width;
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.moderation.staff_log." + key, args);
    }

    /** Asks for the page the filters say (the section opened, Refresh, a filter or page change). */
    void request() {
        playerPending = false;
        CompoundTag args = new CompoundTag();
        args.putString("staff", staff);
        args.putString("section", section);
        args.putString("player", player.strip());
        args.putBoolean("views", views);
        args.putBoolean("month", month);
        args.putInt("page", page);
        PlayerTabs.action(StaffLogDesk.AREA, Util.NIL_UUID, "query", args);
    }

    /** A filter changed: back to the first page. */
    private void requestFirst() {
        page = 0;
        request();
    }

    /** Sends the player filter once typing paused (called every frame while the section shows). */
    void tick() {
        if (playerPending && System.currentTimeMillis() - playerChangedAt >= PLAYER_DELAY_MILLIS) {
            requestFirst();
        }
    }

    /** Returns whether it was this section's data. */
    boolean onData(String area, CompoundTag tag) {
        if (!area.equals(StaffLogDesk.AREA)) {
            return false;
        }
        if (tag.getBoolean("failed")) {
            if (!month) {
                // An abandoned month search failing after the toggle went off: the ring rows shown are fine.
                return true;
            }
            failed = true;
            searching = false;
            return true;
        }
        failed = false;
        if (tag.getBoolean("searching")) {
            // The rows stay until the search answers.
            searching = true;
            return true;
        }
        searching = false;
        data = tag;
        staff = tag.getString("staff");
        section = tag.getString("section");
        views = tag.getBoolean("views");
        month = tag.getBoolean("month");
        page = tag.getInt("page");
        // Only a different filter replaces the typed one (the server's is trimmed).
        if (!playerPending && !player.strip().equalsIgnoreCase(tag.getString("player"))) {
            player = tag.getString("player");
        }
        return true;
    }

    void build(Flex main) {
        Flex header = Flex.row().gap(4).alignItems(Align.CENTER);
        header.sizing(Sizing.fill(), Sizing.content());
        header.item(TextNode.of(Component.translatable("gui.eden_ld.moderation.section.staff_log")).color(TEXT)
                .shadow(false).maxWidth(120).ellipsis(true));
        header.item(PlayerTabs.spacer());
        Toggle wholeMonth = new Toggle(118, tr("month"), month, on -> {
            month = on;
            requestFirst();
        });
        wholeMonth.tooltip(tr("month.hint"));
        wholeMonth.tooltipWhenCut(true);
        header.item(wholeMonth);
        int pages = data == null ? 1 : Math.max(1, data.getInt("pages"));
        int shownPage = data == null ? 0 : data.getInt("page");
        Button previous = ModerationScreen.icon("‹", () -> {
            UiSounds.click();
            page = Math.max(0, shownPage - 1);
            request();
        });
        previous.tooltip(tr("previous"));
        previous.enabled(shownPage > 0);
        header.item(previous);
        header.item(TextNode.of(tr("page", shownPage + 1, pages)).color(DIM).shadow(false).maxWidth(64).ellipsis(true));
        Button next = ModerationScreen.icon("›", () -> {
            UiSounds.click();
            page = shownPage + 1;
            request();
        });
        next.tooltip(tr("next"));
        next.enabled(shownPage + 1 < pages);
        header.item(next);
        Button refresh = ModerationScreen.icon("⟳", () -> {
            UiSounds.click();
            request();
        });
        refresh.tooltip(tr("refresh"));
        header.item(refresh);
        main.item(header);

        main.item(filters());

        if (failed) {
            main.item(text(tr("failed"), BAD, (int) width));
        } else if (searching) {
            main.item(text(tr("searching"), DIM, (int) width));
        }
        if (data == null) {
            if (!searching && !failed) {
                main.item(text(Component.translatable("gui.eden_ld.hub.home.loading"), DIM));
            }
            return;
        }
        if (!searching && !failed) {
            main.item(TextNode.of(info()).color(DIM).shadow(false).scale(0.8f).maxWidth((int) width).ellipsis(true));
        }

        float rowWidth = width - 8;
        Flex rows = Flex.column().gap(2);
        ListTag list = data.getList("rows", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            rows.item(new Row(list.getCompound(i), rowWidth));
        }
        if (list.isEmpty()) {
            rows.item(text(tr("none"), DIM, (int) rowWidth));
        }
        // Another page or filter starts at the top; the same one (a refresh, back from a player page) keeps its place.
        String shown = data.getInt("page") + "|" + data.getString("staff") + "|" + data.getString("section") + "|"
                + data.getString("player") + "|" + data.getBoolean("views") + "|" + data.getBoolean("month");
        if (!shown.equals(listShown)) {
            if (listShown != null) {
                HubScroll.forget(LIST_KEY);
            }
            listShown = shown;
        }
        ScrollPanel scroll = HubScroll.panel(LIST_KEY, width, 100, rows);
        scroll.sizing(Sizing.fixed(width), Sizing.expand());
        main.item(scroll);
    }

    /** Who (with the audit node; else "only yours"), section, player, views only. */
    private Flex filters() {
        Flex row = Flex.row().gap(4).alignItems(Align.CENTER);
        row.sizing(Sizing.fill(), Sizing.content());
        float who = 92;
        float sectionWidth = 92;
        float playerWidth = 112;
        if (data != null && data.getBoolean("all")) {
            Map<String, String> names = new LinkedHashMap<>();
            names.put("", tr("who.all").getString());
            for (Tag entry : data.getList("staff_list", Tag.TAG_COMPOUND)) {
                CompoundTag one = (CompoundTag) entry;
                names.put(one.getString("uuid"), one.getString("name"));
            }
            if (!names.containsKey(staff)) {
                // Picked before the ring lost them: kept so the menu still shows it.
                names.put(staff, staff.length() > 8 ? staff.substring(0, 8) + "…" : staff);
            }
            Dropdown<String> menu = new Dropdown<>(who, new ArrayList<>(names.keySet()), staff,
                    value -> Component.literal(names.getOrDefault(value, value)), value -> {
                staff = value;
                requestFirst();
            });
            menu.searchable(names.size() > 8);
            menu.tooltip(tr("who.hint"));
            row.item(menu);
        } else {
            net.ledok.vectorlib.client.canvas.widget.Label mine = net.ledok.vectorlib.client.canvas.widget.Label.of(who,
                    tr("who.mine"));
            mine.color(DIM);
            mine.tooltip(tr("who.mine.hint"));
            mine.pickable(true);
            row.item(mine);
        }
        List<String> sections = new ArrayList<>();
        sections.add("");
        sections.addAll(StaffAuditLog.SECTIONS);
        Dropdown<String> sectionMenu = new Dropdown<>(sectionWidth, sections, sections.contains(section) ? section : "",
                value -> value.isEmpty() ? tr("section.all") : sectionLabel(value), value -> {
            section = value;
            requestFirst();
        });
        sectionMenu.visibleRows(sections.size());
        sectionMenu.tooltip(tr("section.hint"));
        row.item(sectionMenu);
        TextField find = new TextField(playerWidth, player, value -> {
            player = value;
            playerChangedAt = System.currentTimeMillis();
            playerPending = true;
        });
        find.id("mod/staff_log/player");
        find.onSubmit(this::requestFirst);
        find.size(playerWidth, 16);
        find.maxLength(36);
        find.hint(tr("player_hint").getString());
        row.item(find);
        float rest = Math.max(60, width - who - sectionWidth - playerWidth - 12);
        Toggle viewsOnly = new Toggle(rest, tr("views"), views, on -> {
            views = on;
            requestFirst();
        });
        viewsOnly.tooltip(tr("views.hint"));
        viewsOnly.tooltipWhenCut(true);
        row.item(viewsOnly);
        return row;
    }

    /** Where the rows come from and how many matched. */
    private Component info() {
        int total = data.getInt("total");
        if (data.getBoolean("month")) {
            return total >= data.getInt("month_max") ? tr("info.month_capped", total) : tr("info.month", total);
        }
        long oldest = data.getLong("ring_oldest");
        if (oldest <= 0) {
            return tr("info.empty");
        }
        Component since = Component.literal(TIME.format(Instant.ofEpochMilli(oldest)));
        return data.getBoolean("ring_full") ? tr("info.ring_full", total, data.getInt("ring_size"), since)
                : tr("info.ring", total, since);
    }

    static Component sectionLabel(String id) {
        String key = "gui.eden_ld.moderation.staff_log.section." + id;
        return I18n.exists(key) ? Component.translatable(key) : Component.literal(id);
    }

    private static int sectionColor(String id) {
        return switch (id) {
            case "punish" -> BAD;
            case "report" -> 0xFFF0A040;
            case "tp" -> 0xFF7CC0FF;
            case "view" -> 0xFFC090FF;
            case "mail" -> GOOD;
            default -> DIM;
        };
    }

    /**
     * The action as shown: a readable name when the lang has one
     * ({@code gui.eden_ld.moderation.staff_log.action.<action, ':' as '.'>}, e.g. DeathsHelper_LD's restores, 1.3.187),
     * else without its section ({@code punish.tempban} → tempban); whole when the section is derived.
     */
    private static String shortAction(String action, String section) {
        String key = "gui.eden_ld.moderation.staff_log.action." + action.replace(':', '.');
        if (I18n.exists(key)) {
            return I18n.get(key);
        }
        return action.startsWith(section + ".") ? action.substring(section.length() + 1) : action;
    }

    private static List<Component> wrap(String text) {
        List<Component> lines = new ArrayList<>();
        for (FormattedText line : Minecraft.getInstance().font.getSplitter().splitLines(text, TOOLTIP_WIDTH, Style.EMPTY)) {
            if (lines.size() == TOOLTIP_LINES) {
                lines.add(Component.literal("…"));
                break;
            }
            lines.add(Component.literal(line.getString()));
        }
        return lines;
    }

    /** One entry: time, staff, section, action and target; the detail on the second line; all of it in the tooltip. */
    private final class Row extends Widget {
        private final CompoundTag row;
        private final long report;
        @Nullable
        private final UUID target;
        private final String targetName;

        Row(CompoundTag row, float rowWidth) {
            super(rowWidth, ROW_H);
            this.row = row;
            sizing(Sizing.fixed(rowWidth), Sizing.fixed(ROW_H));
            long id = row.getLong("report");
            this.report = id >= 0 && row.contains("report") && screen.mayOpenReports() ? id : -1;
            this.target = row.hasUUID("target") && screen.mayOpenPlayers() ? row.getUUID("target") : null;
            this.targetName = row.getString("target_name");
            List<Component> tip = new ArrayList<>();
            tip.add(Component.literal(FULL.format(Instant.ofEpochMilli(row.getLong("time")))));
            tip.add(tr("tip.staff", row.getBoolean("console") ? tr("console") : Component.literal(row.getString("staff_name"))));
            tip.add(tr("tip.action", sectionLabel(row.getString("section")), row.getString("action")));
            if (row.hasUUID("target")) {
                String uuid = row.getUUID("target").toString();
                tip.add(tr("tip.target", targetName.isEmpty() ? uuid : targetName + " (" + uuid + ")"));
            }
            if (!row.getString("detail").isEmpty()) {
                tip.addAll(wrap(row.getString("detail")));
            }
            if (report >= 0) {
                tip.add(tr("tip.open_report", report));
            } else if (target != null) {
                tip.add(tr("tip.open_player", targetName.isEmpty() ? target.toString() : targetName));
            }
            tooltip(tip.toArray(Component[]::new));
        }

        private boolean linked() {
            return report >= 0 || target != null;
        }

        @Override
        protected void rebuild() {
            boolean link = linked();
            add(Shapes.rect(0, 0, width, height).fill(0xFF22252A)
                    .stroke(Stroke.of(focused ? ACCENT : hovered && link ? DIM : LINE, 1)));
            float x = 4;
            add(TextNode.of(Component.literal(TIME.format(Instant.ofEpochMilli(row.getLong("time"))))).at(x, 3.5f)
                    .color(DIM).shadow(false).scale(0.8f).maxWidth(50).ellipsis(true));
            x += 52;
            Component who = row.getBoolean("console") ? tr("console") : Component.literal(row.getString("staff_name"));
            add(TextNode.of(who).at(x, 3).color(TEXT).shadow(false).maxWidth(70).ellipsis(true));
            x += 74;
            String sectionId = row.getString("section");
            add(TextNode.of(sectionLabel(sectionId)).at(x, 3).color(sectionColor(sectionId)).shadow(false)
                    .maxWidth(58).ellipsis(true));
            x += 62;
            add(TextNode.of(Component.literal(shortAction(row.getString("action"), sectionId))).at(x, 3.5f)
                    .color(DIM).shadow(false).scale(0.8f).maxWidth(74).ellipsis(true));
            x += 78;
            Component about = report >= 0 ? Component.literal("#" + report + (targetName.isEmpty() ? "" : " · " + targetName))
                    : targetName.isEmpty() ? (row.hasUUID("target") ? Component.literal(row.getUUID("target").toString())
                    : Component.empty()) : Component.literal("→ " + targetName);
            add(TextNode.of(about).at(x, 3).color(link ? ACCENT : TEXT).shadow(false)
                    .maxWidth((int) Math.max(20, width - x - 4)).ellipsis(true));
            String detail = row.getString("detail").replace('\n', ' ').replace('\r', ' ');
            add(TextNode.of(Component.literal(detail)).at(4, 13).color(DIM).shadow(false).scale(0.8f)
                    .maxWidth((int) width - 8).ellipsis(true));
        }

        @Override
        public boolean onMouseDown(float x, float y, int button) {
            if (button != 0 || !linked()) {
                return false;
            }
            follow();
            return true;
        }

        @Override
        public boolean focusable() {
            return linked();
        }

        @Override
        public boolean onKeyPressed(int key, int scanCode, int modifiers) {
            if (linked() && (key == 257 || key == 335 || key == 32)) {
                follow();
                return true;
            }
            return false;
        }

        private void follow() {
            UiSounds.click();
            if (report >= 0) {
                screen.openReportFromLog(report);
            } else if (target != null) {
                screen.openPlayer(target, targetName.isEmpty() ? target.toString() : targetName);
            }
        }
    }
}
