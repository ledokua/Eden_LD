package net.ledok.eden_ld.client.hub;

import net.ledok.eden_ld.hub.moderation.AdminTools;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.Stroke;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Dropdown;
import net.ledok.vectorlib.client.canvas.widget.Modal;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.ledok.vectorlib.client.canvas.widget.TextField;
import net.ledok.vectorlib.client.canvas.widget.UiSounds;
import net.ledok.vectorlib.client.canvas.widget.Widget;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static net.ledok.eden_ld.client.hub.ModerationScreen.ACCENT;
import static net.ledok.eden_ld.client.hub.ModerationScreen.DIM;
import static net.ledok.eden_ld.client.hub.ModerationScreen.GOOD;
import static net.ledok.eden_ld.client.hub.ModerationScreen.LINE;
import static net.ledok.eden_ld.client.hub.ModerationScreen.PANEL;
import static net.ledok.eden_ld.client.hub.ModerationScreen.TEXT;
import static net.ledok.eden_ld.client.hub.ModerationScreen.small;
import static net.ledok.eden_ld.client.hub.ModerationScreen.text;

/**
 * The Moderation window's server-wide sections: <b>Parties</b> (every one with its members, each with a ▸ to their
 * page; disband with a reason), and <b>Server</b> (reload emojis, write the command list, and the op-only
 * command list — commands only ops may use, whatever their mod allows).
 */
final class ServerSections {

    private static final float LIST = 170;

    private final ModerationScreen screen;
    private final float width;
    private final Map<String, CompoundTag> data = new HashMap<>();
    @Nullable
    private String selectedParty;
    /** The op-only list as edited here; null until the server's arrives (or after saving). */
    @Nullable
    private List<String> opOnly;
    private boolean opOnlyDirty;

    ServerSections(ModerationScreen screen, float width) {
        this.screen = screen;
        this.width = width;
    }

    void request(String area) {
        PlayerTabs.request(area, Util.NIL_UUID);
    }

    /** Returns whether it was one of these sections' data. */
    boolean onData(String area, CompoundTag tag) {
        if (!area.equals(AdminTools.PARTIES) && !area.equals(AdminTools.SERVER)) {
            return false;
        }
        data.put(area, tag);
        if (area.equals(AdminTools.SERVER) && !opOnlyDirty) {
            opOnly = PlayerTabs.strings(tag, "op_only");
        }
        return true;
    }

    // ---------------------------------------------------------------- parties

    void buildParties(Flex main) {
        String area = AdminTools.PARTIES;
        main.item(text(Component.translatable("gui.eden_ld.moderation.section." + area), TEXT));
        CompoundTag tag = data.get(area);
        if (tag == null) {
            main.item(text(Component.translatable("gui.eden_ld.hub.home.loading"), DIM));
            return;
        }
        ListTag list = tag.getList(area, Tag.TAG_COMPOUND);
        Flex columns = Flex.row().gap(8);
        columns.sizing(Sizing.fill(), Sizing.expand());
        Flex rows = Flex.column().gap(2);
        if (list.isEmpty()) {
            rows.item(text(Component.translatable("gui.eden_ld.moderation.admin.none_" + area), DIM, (int) LIST - 10));
        }
        CompoundTag open = null;
        String selected = selectedParty;
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            if (selected == null) {
                selected = entry.getString("tag");
            }
            if (entry.getString("tag").equals(selected)) {
                open = entry;
            }
            rows.item(new GroupRow(entry, entry.getString("tag").equals(selected)));
        }
        selectedParty = selected;
        ScrollPanel scroll = new ScrollPanel(LIST, 100, rows);
        scroll.sizing(Sizing.fixed(LIST), Sizing.fill());
        columns.item(scroll);

        Flex detail = Flex.column().gap(4);
        if (open != null) {
            float w = width - LIST - 8 - 10;
            CompoundTag group = open;
            Component title = Component.literal(group.getString("name").isBlank() ? group.getString("tag") : group.getString("name"));
            detail.item(TextNode.of(title).color(TEXT).shadow(false).maxWidth((int) w).ellipsis(true));
            detail.item(text(Component.translatable("gui.eden_ld.moderation.admin.leader", group.getString("leader")), DIM, (int) w));
            ListTag members = group.getList("members", Tag.TAG_COMPOUND);
            detail.item(text(Component.translatable("gui.eden_ld.moderation.admin.members", members.size()), TEXT));
            Flex memberList = Flex.column().gap(1);
            for (int i = 0; i < members.size(); i++) {
                memberList.item(memberRow(members.getCompound(i), w - 10));
            }
            ScrollPanel memberScroll = new ScrollPanel(w, 100, memberList);
            memberScroll.sizing(Sizing.fill(), Sizing.expand());
            detail.item(memberScroll);
            detail.item(small("gui.eden_ld.moderation.admin.disband", 70, () -> disbandDialog(group.getString("tag"))));
        }
        Flex detailBox = Flex.column();
        detailBox.sizing(Sizing.expand(), Sizing.fill());
        detail.sizing(Sizing.fill(), Sizing.fill());
        detailBox.item(detail);
        columns.item(detailBox);
        main.item(columns);
    }

    /** A member: online dot, name and rank; ▸ opens their page in the Players section (1.3.140, «←» comes back). */
    private Flex memberRow(CompoundTag member, float w) {
        Flex row = Flex.row().gap(4).alignItems(Align.CENTER);
        row.sizing(Sizing.fixed(w), Sizing.content());
        boolean online = member.getBoolean("online");
        Component line = Component.literal(online ? "● " : "○ ").withStyle(s -> s.withColor((online ? GOOD : DIM) & 0xFFFFFF))
                .append(Component.literal(member.getString("name")).withStyle(s -> s.withColor(TEXT & 0xFFFFFF)))
                .append(Component.literal("  " + member.getString("rank").replace('_', ' ')).withStyle(s -> s.withColor(DIM & 0xFFFFFF)));
        boolean link = member.hasUUID("uuid") && screen.mayOpenPlayers();
        row.item(TextNode.of(line).color(TEXT).shadow(false).maxWidth((int) (w - (link ? 20 : 0))).ellipsis(true));
        if (link) {
            row.item(PlayerTabs.spacer());
            row.item(ModerationScreen.playerLink(screen, member.getUUID("uuid"), member.getString("name")));
        }
        return row;
    }

    /**
     * Disband with a reason (1.3.140): required, at most {@link AdminTools#PARTY_REASON_MAX} characters; the members
     * read it and the staff audit keeps it.
     */
    private void disbandDialog(String party) {
        float inner = 220;
        Flex dialog = Flex.column().gap(6).padding(Insets.of(8, 10, 8, 10));
        dialog.sizing(Sizing.fixed(inner + 20), Sizing.content());
        dialog.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(PANEL).stroke(Stroke.of(LINE, 1)));
        dialog.item(text(Component.translatable("gui.eden_ld.moderation.admin.disband_confirm_parties", party), TEXT, (int) inner));
        Button apply = small("gui.eden_ld.moderation.admin.disband", 60, () -> {
        });
        apply.enabled(false);
        TextField reason = new TextField(inner, "", value -> apply.enabled(!value.isBlank()));
        reason.size(inner, 16);
        reason.maxLength(AdminTools.PARTY_REASON_MAX);
        reason.hint(Component.translatable("gui.eden_ld.moderation.admin.disband_reason_hint", AdminTools.PARTY_REASON_MAX).getString());
        dialog.item(reason);
        Modal[] modal = new Modal[1];
        Runnable send = () -> {
            if (reason.text().isBlank()) {
                return;
            }
            CompoundTag args = new CompoundTag();
            args.putString("tag", party);
            args.putString("reason", reason.text().strip());
            PlayerTabs.action(AdminTools.PARTIES, Util.NIL_UUID, "disband", args);
            selectedParty = null;
            modal[0].close();
        };
        apply.onClick(send);
        reason.onSubmit(send);
        Flex buttons = Flex.row().gap(6).justify(Justify.END);
        buttons.sizing(Sizing.fill(), Sizing.content());
        buttons.item(apply);
        buttons.item(small("gui.eden_ld.moderation.cancel", 50, () -> modal[0].close()));
        dialog.item(buttons);
        modal[0] = Modal.open(screen.canvas(), dialog);
        modal[0].closeOnClickOutside(true);
        screen.canvas().focus(reason);
    }

    /** A party in the list: name, member count, leader. */
    private final class GroupRow extends Widget {
        private final CompoundTag entry;
        private final boolean on;

        GroupRow(CompoundTag entry, boolean on) {
            super(LIST - 8, 24);
            this.entry = entry;
            this.on = on;
            sizing(Sizing.fixed(LIST - 8), Sizing.fixed(24));
        }

        @Override
        protected void rebuild() {
            add(Shapes.rect(0, 0, width, height).fill(on ? PANEL : 0xFF22252A)
                    .stroke(Stroke.of(on ? ACCENT : hovered ? DIM : LINE, 1)));
            Component head = Component.literal(entry.getString("name").isBlank() ? entry.getString("tag") : entry.getString("name"))
                    .withStyle(s -> s.withColor(TEXT & 0xFFFFFF));
            add(TextNode.of(head).at(5, 3).maxWidth((int) width - 10).ellipsis(true).shadow(false));
            add(TextNode.of(Component.translatable("gui.eden_ld.moderation.admin.group_row",
                            entry.getList("members", Tag.TAG_COMPOUND).size(), entry.getString("leader")))
                    .at(5, 13).maxWidth((int) width - 10).ellipsis(true).color(DIM).shadow(false));
        }

        @Override
        public boolean onMouseDown(float x, float y, int button) {
            if (button != 0) {
                return false;
            }
            UiSounds.click();
            selectedParty = entry.getString("tag");
            screen.rebuildNow();
            return true;
        }

        @Override
        public Cursor cursor() {
            return Cursor.HAND;
        }
    }

    // ---------------------------------------------------------------- server

    void buildServer(Flex main) {
        main.item(text(Component.translatable("gui.eden_ld.moderation.section.server"), TEXT));
        CompoundTag tag = data.get(AdminTools.SERVER);
        if (tag == null) {
            main.item(text(Component.translatable("gui.eden_ld.hub.home.loading"), DIM));
            return;
        }
        float w = width;
        if (tag.getBoolean("emojis")) {
            Flex row = PlayerTabs.row(w);
            row.item(text(Component.translatable("gui.eden_ld.moderation.admin.emoji_reload_hint"), DIM, (int) (w - 110)));
            row.item(PlayerTabs.spacer());
            row.item(small("gui.eden_ld.moderation.admin.emoji_reload", 90,
                    () -> PlayerTabs.action(AdminTools.SERVER, Util.NIL_UUID, "emoji_reload", new CompoundTag())));
            main.item(row);
        }
        if (!tag.getBoolean("commands")) {
            return;
        }
        Flex dump = PlayerTabs.row(w);
        dump.item(text(Component.translatable("gui.eden_ld.moderation.admin.dump_hint"), DIM, (int) (w - 110)));
        dump.item(PlayerTabs.spacer());
        dump.item(small("gui.eden_ld.moderation.admin.dump", 90,
                () -> PlayerTabs.action(AdminTools.SERVER, Util.NIL_UUID, "dump", new CompoundTag())));
        main.item(dump);

        main.item(ModerationScreen.gap(4));
        main.item(text(Component.translatable("gui.eden_ld.moderation.admin.op_only"), TEXT));
        main.item(text(Component.translatable("gui.eden_ld.moderation.admin.op_only_hint"), DIM, (int) w));
        List<String> current = opOnly == null ? List.of() : opOnly;
        List<Widget> chips = new ArrayList<>();
        for (String name : current) {
            Button chip = new Button(Minecraft.getInstance().font.width("/" + name) + 16, 14,
                    Component.literal("/" + name + " ✕"), () -> {
                        List<String> next = new ArrayList<>(current);
                        next.remove(name);
                        opOnly = next;
                        opOnlyDirty = true;
                        screen.rebuildNow();
                    });
            chips.add(chip);
        }
        if (chips.isEmpty()) {
            main.item(text(Component.translatable("gui.eden_ld.moderation.none"), DIM));
        } else {
            Flex list = ModerationScreen.wrapped(chips, w - 10, 3);
            ScrollPanel scroll = new ScrollPanel(w, 70, list);
            scroll.sizing(Sizing.fill(), Sizing.fixed(Math.min(70, list.children().size() * 17)));
            main.item(scroll);
        }
        Flex add = Flex.row().gap(4).alignItems(Align.CENTER);
        add.sizing(Sizing.fill(), Sizing.content());
        List<String> roots = new ArrayList<>(PlayerTabs.strings(tag, "roots"));
        roots.removeAll(current);
        roots.add(0, "");
        Dropdown<String> picker = new Dropdown<>(160, roots, "", name -> name.isEmpty()
                ? Component.translatable("gui.eden_ld.moderation.admin.op_only_add")
                : Component.literal("/" + name), name -> {
            if (!name.isEmpty()) {
                List<String> next = new ArrayList<>(current);
                next.add(name);
                opOnly = next;
                opOnlyDirty = true;
                screen.rebuildNow();
            }
        });
        picker.searchable(true);
        picker.size(160, 14);
        add.item(picker);
        add.item(PlayerTabs.spacer());
        Button revert = small("gui.eden_ld.moderation.news_revert", 50, () -> {
            opOnlyDirty = false;
            opOnly = PlayerTabs.strings(tag, "op_only");
            screen.rebuildNow();
        });
        revert.enabled(opOnlyDirty);
        add.item(revert);
        Button save = small("gui.eden_ld.moderation.save", 60, () -> {
            CompoundTag args = new CompoundTag();
            ListTag names = new ListTag();
            current.forEach(n -> names.add(StringTag.valueOf(n)));
            args.put("names", names);
            opOnlyDirty = false;
            PlayerTabs.action(AdminTools.SERVER, Util.NIL_UUID, "op_only", args);
        });
        save.enabled(opOnlyDirty);
        add.item(save);
        main.item(add);
    }
}
