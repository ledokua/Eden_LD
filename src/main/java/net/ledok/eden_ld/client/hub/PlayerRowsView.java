package net.ledok.eden_ld.client.hub;

import net.ledok.eden_ld.hub.moderation.PlayerRows;
import net.ledok.eden_ld.hub.title.TitleDefinition;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.Stroke;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Dropdown;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static net.ledok.eden_ld.client.hub.ModerationScreen.BAD;
import static net.ledok.eden_ld.client.hub.ModerationScreen.DIM;
import static net.ledok.eden_ld.client.hub.ModerationScreen.GOOD;
import static net.ledok.eden_ld.client.hub.ModerationScreen.LINE;
import static net.ledok.eden_ld.client.hub.ModerationScreen.TEXT;
import static net.ledok.eden_ld.client.hub.ModerationScreen.small;
import static net.ledok.eden_ld.client.hub.ModerationScreen.text;

/**
 * The player page's P4 rows (1.3.140): the <b>Titles</b> tab (owned titles, the shown one, passive slots; Give, Take,
 * Show) and the <b>states</b> row under the summary (tutorial, rental, PvP), from {@link PlayerRows}' data. Every
 * button sends an action; the server checks the node, records it in the staff log and answers with a notice and fresh
 * data. A part the server left out (no node) isn't shown; a button that needs the player online is off with the reason
 * in its tooltip.
 */
final class PlayerRowsView {

    private static final int WARN = 0xFFE0C850;
    /** The title picked in the Give menu, kept across the rebuilds each action brings. */
    private static String giveChoice = "";

    private PlayerRowsView() {
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.moderation.rows." + key, args);
    }

    /** A title's name as the player would see it, else its id (no definition on this client). */
    private static Component titleName(String id) {
        Component rendered = ClientTitles.render(id);
        return rendered != null ? rendered : Component.literal(id);
    }

    // ---------------------------------------------------------------- titles tab

    static void titles(ModerationScreen screen, Flex box, CompoundTag data, UUID target, float w, String name) {
        List<String> owned = PlayerTabs.strings(data, "owned");
        List<String> passive = PlayerTabs.strings(data, "passive");
        String shown = data.getString("shown");
        int slots = data.getInt("slots");

        if (!data.getBoolean("saveable")) {
            box.item(text(tr("titles.unsaveable"), BAD, (int) w));
        }
        // Shown title, with «None» to take it off.
        Flex shownRow = PlayerTabs.row(w);
        shownRow.item(text(tr("titles.shown"), DIM));
        shownRow.item(TextNode.of(shown.isEmpty() ? tr("titles.none") : titleName(shown)).color(TEXT).shadow(false)
                .maxWidth((int) (w * 0.5f)).ellipsis(true));
        shownRow.item(PlayerTabs.spacer());
        if (!shown.isEmpty()) {
            Button none = small("gui.eden_ld.moderation.rows.titles.hide", 40, () -> setShown(target, ""));
            none.tooltip(tr("titles.hide_hint"));
            shownRow.item(none);
        }
        box.item(shownRow);

        long passiveCounted = passive.stream().filter(id -> owned.contains(id) && !id.equals(shown)).count();
        box.item(text(slots < 0 ? tr("titles.slots_offline", passiveCounted) : tr("titles.slots", passiveCounted, slots),
                DIM, (int) w));

        box.item(ModerationScreen.gap(2));
        box.item(text(tr("titles.owned", owned.size()), TEXT));
        if (owned.isEmpty()) {
            box.item(text(Component.translatable("gui.eden_ld.moderation.none"), DIM));
        }
        for (String id : owned) {
            TitleDefinition definition = ClientTitles.definition(id);
            Flex row = PlayerTabs.row(w);
            MutableComponent mark = Component.literal(id.equals(shown) ? "★ " : passive.contains(id) ? "◆ " : "  ");
            // The right-hand parts first, so the name gets exactly the room they leave (their widths differ by
            // language): row padding 4 + 4, a gap of 5 between items (name, spacer, the parts).
            TextNode undefined = null;
            Button show = null;
            float rightWidth = 0;
            int items = 3;
            if (definition == null) {
                Component label = tr("titles.undefined");
                undefined = text(label, WARN);
                rightWidth += Minecraft.getInstance().font.width(label);
                items++;
            } else if (!id.equals(shown)) {
                show = small("gui.eden_ld.moderation.rows.titles.show", 40, () -> setShown(target, id));
                show.tooltip(tr("titles.show_hint"));
                rightWidth += show.width();
                items++;
            }
            Button take = small("gui.eden_ld.moderation.rows.titles.take", 40, () -> PlayerTabs.confirm(screen,
                    tr("titles.take_confirm", titleName(id), name), "gui.eden_ld.moderation.rows.titles.take",
                    () -> titleAction(target, "take", id)));
            rightWidth += take.width();
            float nameRoom = w - 8 - 5 * (items - 1) - rightWidth;
            row.item(TextNode.of(mark.append(titleName(id))).color(TEXT).shadow(false)
                    .maxWidth((int) Math.max(30, nameRoom)).ellipsis(true));
            row.item(PlayerTabs.spacer());
            if (undefined != null) {
                row.item(undefined);
            } else if (show != null) {
                row.item(show);
            }
            row.item(take);
            List<Component> tip = new ArrayList<>();
            tip.add(Component.literal(id));
            if (definition != null && !ClientTitles.description(definition).isEmpty()) {
                tip.add(Component.literal(ClientTitles.description(definition)));
            }
            if (id.equals(shown)) {
                tip.add(tr("titles.shown_mark"));
            } else if (passive.contains(id)) {
                tip.add(tr("titles.passive_mark"));
            }
            row.tooltip(tip.toArray(Component[]::new));
            box.item(row);
        }

        // Give: a picker over every defined title they don't own yet.
        box.item(ModerationScreen.gap(4));
        List<String> options = new ArrayList<>();
        for (String id : ClientTitles.definitions().keySet()) {
            if (!owned.contains(id)) {
                options.add(id);
            }
        }
        if (options.isEmpty()) {
            box.item(text(tr("titles.give_none"), DIM, (int) w));
            return;
        }
        if (!options.contains(giveChoice)) {
            giveChoice = options.get(0);
        }
        Flex give = Flex.row().gap(4).alignItems(Align.CENTER);
        give.sizing(Sizing.fixed(w), Sizing.content());
        give.item(text(tr("titles.give_label"), TEXT));
        Component giveLabel = tr("titles.give");
        float buttonWidth = Math.max(40, Minecraft.getInstance().font.width(giveLabel) + 10);
        float labelWidth = Minecraft.getInstance().font.width(tr("titles.give_label"));
        Dropdown<String> picker = new Dropdown<>(Math.max(60, w - labelWidth - buttonWidth - 12), options, giveChoice,
                id -> Component.empty().append(titleName(id)).append(Component.literal("  " + id)
                        .withStyle(s -> s.withColor(DIM & 0xFFFFFF))),
                id -> giveChoice = id);
        picker.searchable(true);
        give.item(picker);
        give.item(small("gui.eden_ld.moderation.rows.titles.give", 40, () -> {
            String id = picker.selected();
            if (id != null && !id.isEmpty()) {
                titleAction(target, "give", id);
            }
        }));
        box.item(give);
    }

    private static void setShown(UUID target, String id) {
        titleAction(target, "set", id);
    }

    private static void titleAction(UUID target, String action, String id) {
        CompoundTag args = new CompoundTag();
        args.putString("id", id);
        PlayerTabs.action(PlayerRows.TITLES, target, action, args);
    }

    // ---------------------------------------------------------------- states row

    /** Whether the states answer gives this staff member the Titles tab. */
    static boolean titlesRight(@Nullable CompoundTag states) {
        return states != null && states.getCompound("rights").getBoolean("titles");
    }

    /**
     * The states row: one line each for tutorial, rental and PvP, only those the server sent (the staff member has the
     * node). Null when there is nothing to show.
     */
    @Nullable
    static Flex states(ModerationScreen screen, @Nullable CompoundTag data, UUID target, float w, String name) {
        if (data == null || !(data.contains("tutorial") || data.contains("rental") || data.contains("pvp"))) {
            return null;
        }
        Flex box = Flex.column().gap(1).padding(Insets.of(3, 5, 3, 5));
        box.sizing(Sizing.fill(), Sizing.content());
        box.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(0xFF22252A).stroke(Stroke.of(LINE, 1)));
        int inner = (int) w - 12;
        boolean online = data.getBoolean("online");

        if (data.contains("tutorial")) {
            String state = data.getCompound("tutorial").getString("state");
            List<Button> buttons = new ArrayList<>();
            if (!state.equals("active")) {
                Button start = small("gui.eden_ld.moderation.rows.tutorial.start", 40, () -> PlayerTabs.confirm(screen,
                        tr("tutorial.start_confirm", name), "gui.eden_ld.moderation.rows.tutorial.start",
                        () -> PlayerTabs.action(PlayerRows.STATES, target, "tutorial_start", new CompoundTag())));
                offlineOff(start, online, tr("tutorial.start_hint"));
                buttons.add(start);
            }
            if (state.equals("active") || state.equals("unknown")) {
                Button finish = small("gui.eden_ld.moderation.rows.tutorial.finish", 40, () -> PlayerTabs.confirm(screen,
                        tr("tutorial.finish_confirm", name), "gui.eden_ld.moderation.rows.tutorial.finish",
                        () -> PlayerTabs.action(PlayerRows.STATES, target, "tutorial_finish", new CompoundTag())));
                offlineOff(finish, online, tr("tutorial.finish_hint"));
                buttons.add(finish);
            }
            int color = switch (state) {
                case "done", "skipped" -> GOOD;
                case "active" -> WARN;
                default -> DIM;
            };
            box.item(line(tr("tutorial.label", tr("tutorial.state." + state)), color, inner, buttons, List.of()));
        }

        if (data.contains("rental")) {
            CompoundTag rental = data.getCompound("rental");
            List<Button> buttons = new ArrayList<>();
            Component value;
            int color;
            List<Component> tip = new ArrayList<>();
            if (!rental.getBoolean("renting")) {
                value = tr("rental.none");
                color = DIM;
            } else {
                String kit = rental.getString("kit");
                String classPart = kit.isEmpty() ? "" : kit.substring(kit.lastIndexOf('/') + 1);
                value = classPart.isEmpty() ? tr("rental.active") : tr("rental.active_kit", classPart);
                color = rental.getBoolean("stale") ? BAD : WARN;
                tip.add(tr("rental.session", rental.getString("session").isEmpty() ? "—" : rental.getString("session")));
                if (!kit.isEmpty()) {
                    tip.add(Component.literal(kit));
                }
                if (rental.getLong("started") > 0) {
                    long minutes = Math.max(0, (System.currentTimeMillis() - rental.getLong("started")) / 60_000L);
                    tip.add(tr("rental.minutes", minutes));
                }
                if (rental.getBoolean("stale")) {
                    tip.add(tr("rental.stale"));
                }
                if (!online) {
                    tip.add(tr("rental.offline"));
                }
                if (rental.getBoolean("ending")) {
                    // Ended while dead: everything comes back at the respawn, nothing left to end.
                    tip.add(tr("rental.ending"));
                    value = tr("rental.ending_short");
                    color = WARN;
                }
            }
            if (rental.getBoolean("renting") && !rental.getBoolean("ending")) {
                Button end = small("gui.eden_ld.moderation.rows.rental.end", 40, () -> PlayerTabs.confirm(screen,
                        tr(online ? "rental.end_confirm" : "rental.end_confirm_offline", name),
                        "gui.eden_ld.moderation.rows.rental.end",
                        () -> PlayerTabs.action(PlayerRows.STATES, target, "rental_end", new CompoundTag())));
                end.tooltip(tr("rental.end_hint"));
                buttons.add(end);
            }
            box.item(line(tr("rental.label", value), color, inner, buttons, tip));
        }

        if (data.contains("pvp")) {
            CompoundTag pvp = data.getCompound("pvp");
            boolean flag = pvp.getBoolean("flag");
            MutableComponent value = Component.empty().append(tr(flag ? "pvp.on" : "pvp.off"));
            if (pvp.contains("mode")) {
                String mode = pvp.getString("mode");
                value.append(" · ").append(tr("pvp.world", tr("pvp.mode." + mode)));
            } else {
                value.append(" · ").append(tr("pvp.world_offline"));
            }
            List<Button> buttons = new ArrayList<>();
            Button toggle = small(flag ? "gui.eden_ld.moderation.rows.pvp.turn_off" : "gui.eden_ld.moderation.rows.pvp.turn_on",
                    40, () -> {
                        CompoundTag args = new CompoundTag();
                        args.putBoolean("on", !flag);
                        PlayerTabs.action(PlayerRows.STATES, target, "pvp", args);
                    });
            toggle.tooltip(tr("pvp.toggle_hint"));
            buttons.add(toggle);
            List<Component> tip = new ArrayList<>();
            if (pvp.contains("dimension")) {
                tip.add(Component.literal(pvp.getString("dimension")));
            }
            if (pvp.getLong("cooldown") > 0) {
                tip.add(tr("pvp.cooldown", pvp.getLong("cooldown")));
            }
            box.item(line(tr("pvp.label", value), flag ? WARN : DIM, inner, buttons, tip));
        }
        return box;
    }

    /** A button that needs the player online: off, with the reason, while they are offline. */
    private static void offlineOff(Button button, boolean online, Component hint) {
        button.enabled(online);
        button.tooltip(online ? hint : tr("offline_hint"));
    }

    /**
     * «Label: value» cut with "…", then the buttons at the right. One tooltip on the whole row and the label alike: the
     * full text, then {@code details} (the label's own tooltip would otherwise hide the row's over the text).
     */
    private static Flex line(Component value, int color, int width, List<Button> buttons, List<Component> details) {
        Flex row = Flex.row().gap(4).alignItems(Align.CENTER);
        row.sizing(Sizing.fixed(width), Sizing.content());
        float room = width;
        for (Button button : buttons) {
            room -= button.width() + 4;
        }
        Flex label = Flex.row();
        label.sizing(Sizing.content(), Sizing.content());
        label.item(TextNode.of(value).color(color).shadow(false).maxWidth((int) Math.max(30, room - 4)).ellipsis(true));
        List<Component> tip = new ArrayList<>();
        tip.add(value);
        tip.addAll(details);
        Component[] lines = tip.toArray(Component[]::new);
        label.tooltip(lines);
        row.tooltip(lines);
        row.item(label);
        row.item(PlayerTabs.spacer());
        buttons.forEach(row::item);
        return row;
    }
}
