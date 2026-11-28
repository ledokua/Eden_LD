package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.client.chat.ui.EmojiPicker;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.GuildAction;
import net.ledok.eden_ld.hub.HubPayloads.GuildAction.Action;
import net.ledok.eden_ld.hub.HubPayloads.GuildData;
import net.ledok.eden_ld.hub.HubPayloads.GuildInvite;
import net.ledok.eden_ld.hub.HubPayloads.GuildMember;
import net.ledok.eden_ld.hub.HubPayloads.GuildRef;
import net.ledok.eden_ld.hub.HubPayloads.NameRef;
import net.ledok.eden_ld.hub.HubPayloads.PartyMember;
import net.ledok.eden_ld.hub.guild.Guild;
import net.ledok.eden_ld.hub.guild.GuildRank;
import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.settings.Option;
import net.ledok.vectorlib.client.canvas.settings.Settings;
import net.ledok.vectorlib.client.canvas.settings.SettingsView;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Dropdown;
import net.ledok.vectorlib.client.canvas.widget.Label;
import net.ledok.vectorlib.client.canvas.widget.Modal;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.ledok.vectorlib.client.canvas.widget.TextField;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Guild discovery, membership and management. The server validates actions and responds with fresh {@link GuildData}.
 */
final class GuildTab {

    /** The roster's width until the player drags the divider beside it. */
    private static final float ROSTER_WIDTH = 152;
    private static final float ROSTER_MIN = 126;
    private static final float CHAT_MIN = 200;
    private static final float GAP = 8;
    /** Narrowest directory card before the list drops back to one column. */
    private static final float DIRECTORY_CARD_MIN = 178;
    private static final float DIRECTORY_COLUMN_GAP = 4;
    /** A ScrollPanel's scrollbar lane (default bar 5 + 1). */
    private static final float LANE = 6;

    /** Guild colors offered on creation and in settings: bright chat colors that read on parchment and in chat. */
    static final List<ColorOption> COLORS = List.of(
            color("dark_red", ChatFormatting.DARK_RED),
            color("red", ChatFormatting.RED),
            color("gold", ChatFormatting.GOLD),
            color("yellow", ChatFormatting.YELLOW),
            color("dark_green", ChatFormatting.DARK_GREEN),
            color("green", ChatFormatting.GREEN),
            color("dark_aqua", ChatFormatting.DARK_AQUA),
            color("aqua", ChatFormatting.AQUA),
            color("dark_blue", ChatFormatting.DARK_BLUE),
            color("blue", ChatFormatting.BLUE),
            color("dark_purple", ChatFormatting.DARK_PURPLE),
            color("light_purple", ChatFormatting.LIGHT_PURPLE),
            color("gray", ChatFormatting.GRAY),
            color("white", ChatFormatting.WHITE));

    private static UUID selectedMember;
    private static String rosterQuery = "";
    /** The chat field and its unsent text survive rebuilds (pushes land while typing). */
    private static TextField chatInput;
    private static boolean refocusChat;
    private static String chatDraft = "";
    /** The chat's emoji picker: beside the chat, only while the right panel is collapsed (it takes that room). */
    private static final EmojiPicker.State PICKER = new EmojiPicker.State();

    // Create form and directory search survive tab rebuilds (pushes land while typing).
    private static String createName = "";
    private static String createTag = "";
    private static int createColor = COLORS.get(2).rgb();
    private static TextField nameField;
    private static TextField tagField;
    private static String directoryQuery = "";
    private static TextField directoryField;
    private static DirectoryView directoryView = DirectoryView.BROWSE;
    private static DirectoryFilter directoryFilter = DirectoryFilter.ALL;

    private enum DirectoryView { BROWSE, INVITATIONS, CREATE }
    private enum DirectoryFilter { ALL, JOINABLE, APPLIED }

    record ColorOption(String key, int rgb) {
    }

    private static ColorOption color(String key, ChatFormatting formatting) {
        Integer rgb = formatting.getColor();
        return new ColorOption(key, rgb == null ? 0xFFFFFF : rgb);
    }

    private GuildTab() {
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.hub.guild." + key, args);
    }

    private static void send(GuildAction action) {
        ClientPlayNetworking.send(action);
    }

    static void build(HubScreen screen, Flex content) {
        screen.titleActions();
        GuildData data = HubState.guildData;
        if (data == null) {
            Flex center = Flex.column().justify(Justify.CENTER).alignItems(Align.CENTER);
            center.sizing(Sizing.fill(), Sizing.expand());
            center.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.home.loading"),
                    EdenParchment.INK_DIM));
            content.item(center);
            return;
        }
        if (!data.inGuild()) {
            if (HubState.guildView == GuildView.BANK) {
                GuildBankView.closed();
            }
            HubState.guildView = GuildView.OVERVIEW;
            buildDirectory(screen, content, data);
            return;
        }
        directoryView = DirectoryView.BROWSE;
        if (!HubState.guildView.visibleTo(data.myRank())) {
            HubState.guildView = GuildView.OVERVIEW;
        }
        content.item(header(screen, data));
        switch (HubState.guildView) {
            case OVERVIEW -> overview(content, data);
            case MEMBERS -> {
                var split = screen.splitLeft("guild/members", ROSTER_WIDTH, ROSTER_MIN, CHAT_MIN, GAP);
                float[] widths = split.sizesFor(HubScreen.innerWidth());
                split.first().item(rosterColumn(screen, data, widths[0]));
                split.second().item(chatColumn(screen, data, widths[1]));
                content.item(split);
            }
            case RECRUITING -> recruiting(screen, data, content);
            case QUESTS -> GuildQuestsView.build(content);
            case LEVEL -> GuildLevelView.build(content);
            case BANK -> {
                Flex body = Flex.row();
                body.sizing(Sizing.fill(), Sizing.expand());
                GuildBankView.build(screen, body, data, HubScreen.innerWidth());
                content.item(body);
            }
        }
    }

    private static void buildDirectory(HubScreen screen, Flex content, GuildData data) {
        Flex sections = Flex.row().gap(4).alignItems(Align.CENTER);
        sections.sizing(Sizing.fill(), Sizing.content());
        sections.item(directoryButton(DirectoryView.BROWSE, tr("browse")));
        int invites = data.myInvites().size();
        Component inviteLabel = tr("invites", invites);
        if (invites > 0 && directoryView != DirectoryView.INVITATIONS) {
            inviteLabel = inviteLabel.copy().withColor(EdenParchment.NOTIFY & 0xFFFFFF);
        }
        Button invitations = directoryButton(DirectoryView.INVITATIONS, inviteLabel);
        invitations.id(HubSpotlights.GUILD_INVITES_TOGGLE);
        sections.item(invitations);
        sections.spacer();
        Button create = directoryButton(DirectoryView.CREATE, tr("create"));
        create.id(HubSpotlights.GUILD_CREATE_TOGGLE);
        sections.item(create);
        content.item(sections);

        float width = HubScreen.innerWidth();
        switch (directoryView) {
            case BROWSE -> content.item(directoryColumn(screen, data, width));
            case INVITATIONS -> content.item(invitations(data, width));
            case CREATE -> content.item(createPage(screen, data, width));
        }
    }

    private static Button directoryButton(DirectoryView view, Component label) {
        Button button = EdenParchment.fitButton(label, 60, actionHeight(), () -> {
            directoryView = view;
            refresh();
        });
        if (view == directoryView) {
            button.style(EdenParchment.TAB_ACTIVE);
        }
        return button;
    }

    // ---------------------------------------------------------------- no guild: create

    private static ScrollPanel createPage(HubScreen screen, GuildData data, float width) {
        float formWidth = Math.min(380, width - LANE);
        float inner = formWidth - 16;
        float tagWidth = Math.max(76, inner * 0.3f);
        float nameWidth = inner - tagWidth - GAP;
        Flex box = panel(6, 8);
        box.id(HubSpotlights.GUILD_CREATE);
        box.sizing(Sizing.fixed(formWidth), Sizing.content());
        box.item(EdenParchment.text(tr("create_title"), EdenParchment.INK));

        boolean nameFocus = nameField != null && nameField.isFocused();
        boolean tagFocus = tagField != null && tagField.isFocused();

        float colorWidth = Math.min(132, nameWidth);
        Label preview = Label.of(inner - colorWidth - GAP, createPreview());
        preview.color(EdenParchment.INK);
        preview.tooltipWhenCut(true);

        TextField name = new TextField(nameWidth, createName, text -> {
            createName = text;
            preview.text(createPreview());
        });
        name.sizing(Sizing.fixed(nameWidth), Sizing.fixed(16));
        name.maxLength(24);
        name.hint(tr("name_hint").getString());
        nameField = name;

        TextField tag = new TextField(tagWidth, createTag, text -> {
            createTag = text;
            preview.text(createPreview());
        });
        tag.sizing(Sizing.fixed(tagWidth), Sizing.fixed(16));
        tag.maxLength(5);
        tag.hint(tr("tag_hint").getString());
        tagField = tag;
        Flex identity = Flex.row().gap(GAP);
        identity.item(labeled(tr("name"), name));
        identity.item(labeled(tr("tag"), tag));
        box.item(identity);

        ColorOption current = COLORS.stream().filter(c -> c.rgb() == createColor).findFirst().orElse(COLORS.get(0));
        var color = new Dropdown<>(colorWidth, COLORS, current, GuildTab::colorLabel, selected -> {
            createColor = selected.rgb();
            preview.text(createPreview());
        });
        Flex appearance = Flex.row().gap(GAP);
        appearance.item(labeled(tr("color"), color));
        appearance.item(labeled(tr("appearance_preview"), preview));
        box.item(appearance);

        boolean affordable = data.createCost() <= 0 || data.economy();
        Button create = EdenParchment.fitButton(tr("create"), 90, actionHeight(),
                () -> send(GuildAction.create(createName.trim(), createTag.trim(), createColor)));
        create.enabled(affordable);
        if (!affordable) {
            create.tooltip(tr("no_economy"));
        }
        create.id(HubSpotlights.GUILD_CREATE_BUTTON);
        create.style(EdenParchment.TAB_ACTIVE);
        Flex footer = Flex.row().gap(GAP).alignItems(Align.CENTER);
        footer.sizing(Sizing.fill(), Sizing.content());
        footer.item(EdenParchment.text(data.createCost() > 0 ? tr("cost", data.createCost()) : tr("free"),
                affordable ? EdenParchment.INK_MID : EdenParchment.DANGER, (int) (inner - create.width() - GAP * 2)));
        footer.spacer();
        footer.item(create);
        box.item(EdenParchment.hairline());
        box.item(footer);

        if (nameFocus) {
            screen.canvas().focus(name);
        } else if (tagFocus) {
            screen.canvas().focus(tag);
        }
        Flex area = Flex.column().alignItems(Align.CENTER);
        area.sizing(Sizing.fill(), Sizing.content());
        area.item(box);
        return scrolling("guild/create-page", width, area);
    }

    private static Flex labeled(Component label, CanvasNode input) {
        Flex field = Flex.column().gap(3);
        field.item(EdenParchment.text(label, EdenParchment.INK_MID));
        field.item(input);
        return field;
    }

    // ---------------------------------------------------------------- no guild: directory

    private static Flex directoryColumn(HubScreen screen, GuildData data, float width) {
        Flex column = Flex.column().gap(5);
        column.id(HubSpotlights.GUILD_DIRECTORY);
        column.sizing(Sizing.fill(), Sizing.expand());
        float rowWidth = width - LANE;

        column.item(EdenParchment.text(tr("directory", data.directory().size()), EdenParchment.INK_MID));

        boolean hadFocus = directoryField != null && directoryField.isFocused();
        Flex list = Flex.column().gap(2);
        float filterWidth = 120;
        TextField search = new TextField(width - filterWidth - GAP, directoryQuery, query -> {
            directoryQuery = query;
            fillDirectory(list, data, rowWidth);
        });
        search.sizing(Sizing.expand(), Sizing.fixed(16));
        search.hint(tr("search").getString());
        directoryField = search;
        search.id(HubSpotlights.GUILD_SEARCH);
        Flex filters = Flex.row().gap(GAP).alignItems(Align.CENTER);
        filters.sizing(Sizing.fill(), Sizing.content());
        filters.item(search);
        filters.item(new Dropdown<>(filterWidth, List.of(DirectoryFilter.values()), directoryFilter,
                filter -> tr("directory_filter." + filter.name().toLowerCase(Locale.ROOT)), filter -> {
                    directoryFilter = filter;
                    HubScroll.forget("guild/directory");
                    refresh();
                }));
        column.item(filters);

        column.item(scrolling("guild/directory", width, list));
        fillDirectory(list, data, rowWidth);

        if (hadFocus) {
            screen.canvas().focus(search);
        }
        return column;
    }

    private static void fillDirectory(Flex list, GuildData data, float rowWidth) {
        list.clear();
        String needle = directoryQuery.trim().toLowerCase(Locale.ROOT);
        // Give each card enough room for the membership state and its action.
        int gridColumns = Math.max(1, Math.min(3,
                (int) ((rowWidth + DIRECTORY_COLUMN_GAP) / (DIRECTORY_CARD_MIN + DIRECTORY_COLUMN_GAP))));
        float cardWidth = (rowWidth - DIRECTORY_COLUMN_GAP * (gridColumns - 1)) / gridColumns;
        int shown = 0;
        Flex line = null;
        for (GuildRef guild : data.directory()) {
            if (!needle.isEmpty()
                    && !guild.name().toLowerCase(Locale.ROOT).contains(needle)
                    && !guild.tag().toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            boolean applied = data.myApplications().contains(guild.id());
            if (directoryFilter == DirectoryFilter.APPLIED && !applied
                    || directoryFilter == DirectoryFilter.JOINABLE
                        && (guild.members() >= guild.limit() || joinMode(guild.joinMode()) == Guild.JoinMode.INVITE_ONLY)) {
                continue;
            }
            // Shading alternates per line, so neighbors in a line match.
            Flex card = directoryRow(guild, cardWidth, applied, shown / gridColumns % 2 == 1);
            if (gridColumns == 1) {
                list.item(card);
            } else {
                if (shown % gridColumns == 0) {
                    line = Flex.row().gap(DIRECTORY_COLUMN_GAP);
                    list.item(line);
                }
                line.item(card);
            }
            shown++;
        }
        if (shown == 0) {
            list.item(EdenParchment.text(tr(data.directory().isEmpty() ? "no_guilds" : "no_matches"),
                    EdenParchment.INK_DIM, (int) rowWidth));
        }
    }

    private static Flex directoryRow(GuildRef guild, float width, boolean applied, boolean alt) {
        Flex card = Flex.column().gap(4).padding(6);
        card.sizing(Sizing.fixed(width), Sizing.content());
        card.background(EdenParchment.framed(alt ? EdenParchment.ROW_BG_ALT : EdenParchment.ROW_BG,
                applied ? EdenParchment.ACCENT : EdenParchment.HAIRLINE));
        float inner = width - 12;

        Label title = Label.of(inner, guildTitle(guild.tag(), guild.name(), guild.color()));
        title.color(EdenParchment.INK);
        title.tooltipWhenCut(true);
        card.item(title);

        Flex bottom = Flex.row().gap(3).alignItems(Align.CENTER);
        bottom.sizing(Sizing.fixed(inner), Sizing.content());
        boolean full = guild.members() >= guild.limit();
        Guild.JoinMode mode = joinMode(guild.joinMode());
        Button action = switch (mode) {
            case OPEN -> {
                Button join = EdenParchment.fitButton(tr("join"), 34, actionHeight(),
                        () -> send(GuildAction.of(Action.JOIN, guild.id())));
                join.enabled(!full);
                yield join;
            }
            case APPLICATIONS -> {
                if (applied) {
                    yield EdenParchment.fitButton(tr("cancel_application"), 34, actionHeight(),
                            () -> send(GuildAction.of(Action.CANCEL_APPLICATION, guild.id())));
                }
                Button apply = EdenParchment.fitButton(tr("apply"), 34, actionHeight(),
                        () -> send(GuildAction.of(Action.APPLY, guild.id())));
                apply.enabled(!full);
                yield apply;
            }
            case INVITE_ONLY -> null;
        };
        if (action != null && full && !applied) {
            action.tooltip(tr("full"));
        }
        float actionWidth = action == null ? 0 : action.bounds().width() + 3;

        Component info = tr("level_short", Math.max(1, guild.level())).copy().append(" · ")
                .append(tr("size", guild.members(), guild.limit()));
        card.item(Label.of(inner, info).color(EdenParchment.INK_MID).tooltipWhenCut(true));
        Component status = tr(applied ? "application_pending" : full ? "full" : "join_mode." + mode.ordinal());
        bottom.item(Label.of(inner - actionWidth, status)
                .color(applied ? EdenParchment.ACCENT : full ? EdenParchment.WARN : EdenParchment.INK_MID)
                .tooltipWhenCut(true));
        bottom.spacer();
        if (action != null) {
            bottom.item(action);
        }
        card.item(bottom);
        return card;
    }

    // ---------------------------------------------------------------- no guild: invitations

    private static ScrollPanel invitations(GuildData data, float width) {
        Flex list = Flex.column().gap(4);
        list.id(HubSpotlights.GUILD_INVITES);
        list.sizing(Sizing.fill(), Sizing.content());
        list.item(EdenParchment.text(tr("invites", data.myInvites().size()), EdenParchment.INK));
        if (data.myInvites().isEmpty()) {
            list.item(EdenParchment.text(tr("no_invites"), EdenParchment.INK_MID, (int) width - (int) LANE));
        }
        for (GuildInvite invite : data.myInvites()) {
            GuildRef guild = invite.guild();
            Flex card = panel(4, 7);
            card.sizing(Sizing.fill(), Sizing.content());
            boolean full = guild.members() >= guild.limit();
            float inner = width - LANE - 14;
            card.item(Label.of(inner, guildTitle(guild.tag(), guild.name(), guild.color()))
                    .color(EdenParchment.INK).tooltipWhenCut(true));
            Flex actions = Flex.row().gap(4).alignItems(Align.CENTER);
            actions.sizing(Sizing.fill(), Sizing.content());
            Button accept = EdenParchment.fitButton(tr("accept"), 52, actionHeight(),
                    () -> send(GuildAction.of(Action.ACCEPT_INVITE, guild.id())));
            accept.enabled(!full);
            if (full) {
                accept.tooltip(tr("full"));
            } else {
                accept.style(EdenParchment.TAB_ACTIVE);
            }
            Button decline = EdenParchment.fitButton(tr("decline"), 52, actionHeight(),
                    () -> send(GuildAction.of(Action.DECLINE_INVITE, guild.id())));
            Component summary = tr("invited_by", invite.inviterName()).copy().append(" · ")
                    .append(tr("size", guild.members(), guild.limit()));
            actions.item(Label.of(inner - accept.width() - decline.width() - 12, summary)
                    .color(EdenParchment.INK_MID).tooltipWhenCut(true));
            actions.spacer();
            actions.item(decline);
            actions.item(accept);
            card.item(actions);
            list.item(card);
        }
        return scrolling("guild/invitations-page", width, list);
    }

    // ---------------------------------------------------------------- in guild: members

    private static Flex rosterColumn(HubScreen screen, GuildData data, float width) {
        Flex column = Flex.column().gap(4);
        column.sizing(Sizing.fill(), Sizing.fill());

        float inner = width - 12;
        Flex members = Flex.column().gap(2);
        ScrollPanel roster = scrolling("guild/roster/" + data.guild().id(), inner, members);
        TextField search = new TextField(inner, rosterQuery, query -> {
            rosterQuery = query;
            fillRoster(members, data, inner - LANE);
            roster.scrollTo(0);
        });
        search.sizing(Sizing.fill(), Sizing.fixed(16));
        search.hint(tr("member_search").getString());

        Flex box = panel(4, 6);
        box.id(HubSpotlights.GUILD_ROSTER);
        box.sizing(Sizing.fill(), Sizing.expand());
        box.item(Label.of(inner, tr("members", data.members().size(), data.guild().limit()))
                .color(EdenParchment.INK).tooltipWhenCut(true));
        box.item(search);
        box.item(roster);
        column.item(box);
        fillRoster(members, data, inner - LANE);
        column.item(selectedMember(screen, data, inner));
        return column;
    }

    private static void fillRoster(Flex list, GuildData data, float width) {
        list.clear();
        String needle = rosterQuery.trim().toLowerCase(Locale.ROOT);
        List<GuildMember> ordered = new ArrayList<>(data.members());
        ordered.sort(Comparator.comparingInt((GuildMember member) -> -member.rank())
                .thenComparingInt(member -> Ignoring.order(member.uuid(), member.online()))
                .thenComparing(member -> member.name().toLowerCase(Locale.ROOT)));
        for (GuildMember member : ordered) {
            if (!member.name().toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            Flex row = Flex.row().gap(3).alignItems(Align.CENTER);
            row.item(PlayerFace.of(member.uuid(), member.name(), 11));
            boolean ignored = HubState.ignores(member.uuid());
            MutableComponent label = Component.literal(rankMark(member.rank()) + (ignored ? Ignoring.MARK : "") + member.name());
            if (!member.online() || ignored) {
                label.withColor(EdenParchment.INK_DIM & 0xFFFFFF);
            }
            Button select = new Button(width - 14, actionHeight(), label, () -> {
                selectedMember = member.uuid();
                refresh();
            });
            select.secondary(Component.empty()).cutSecondaryFirst(true);
            select.tooltip(Component.literal(member.name()), rankName(member.rank()), tr(member.online() ? "online" : "offline"));
            if (member.uuid().equals(selectedMember)) {
                select.style(EdenParchment.TAB_ACTIVE);
            }
            row.item(select);
            list.item(row);
        }
        if (list.children().isEmpty()) {
            list.item(EdenParchment.text(tr("member_no_matches"), EdenParchment.INK_MID, (int) width));
        }
    }

    private static Flex selectedMember(HubScreen screen, GuildData data, float inner) {
        Flex card = panel(3, 6);
        card.id(HubSpotlights.GUILD_MEMBER_CARD);
        card.sizing(Sizing.fill(), Sizing.content());
        GuildMember member = data.members().stream().filter(m -> m.uuid().equals(selectedMember)).findFirst().orElse(null);
        if (member == null) {
            card.item(EdenParchment.text(tr("select_member"), EdenParchment.INK_MID, (int) inner));
        } else {
            Component summary = Component.literal(member.name()).append(" · ").append(rankName(member.rank()));
            card.item(Label.of(inner, summary).color(EdenParchment.INK).tooltipWhenCut(true));
            card.item(EdenParchment.fitButton(tr("member_details"), 72, actionHeight(), () -> openMember(screen, data, member)));
        }
        return card;
    }

    private static void openMember(HubScreen screen, GuildData data, GuildMember member) {
        float width = 210;
        Modal[] modal = new Modal[1];
        Runnable dismiss = () -> modal[0].close();
        Flex card = Flex.column().gap(4).padding(10);
        card.sizing(Sizing.fixed(width), Sizing.content());
        card.background(EdenParchment.panel());
        float inner = width - 20;
        Label name = Label.of(inner, Component.literal(member.name()));
        name.color(EdenParchment.INK);
        name.tooltipWhenCut(true);
        card.item(name);
        card.item(EdenParchment.text(rankName(member.rank()), EdenParchment.INK_MID));
        card.item(EdenParchment.text(member.online() ? tr("online") : tr("offline"),
                member.online() ? EdenParchment.GOOD : EdenParchment.INK_DIM));
        Button profile = new Button(inner, actionHeight(), Component.translatable("gui.eden_ld.hub.profile.open"), () -> {
            dismiss.run();
            screen.openProfile(member.uuid());
        });
        profile.enabled(member.profile());
        if (!member.profile()) {
            profile.tooltip(Component.translatable("gui.eden_ld.hub.profile.private_hint"));
        }
        card.item(profile);

        int my = data.myRank();
        int rank = member.rank();
        boolean leader = my == GuildRank.LEADER.level;
        boolean officer = my >= GuildRank.OFFICER.level;
        if (!isSelf(member.uuid())) {
            Flex actions = Flex.column().gap(2);
            // Mirrors GuildManager: up to one step below your own rank; only ranks below you.
            boolean canPromote = officer && rank + 1 < my;
            boolean canDemote = officer && rank < my && rank > GuildRank.RECRUIT.level;
            if (canPromote) {
                actions.item(new Button(inner, 13, tr("promote"),
                        () -> {
                            dismiss.run();
                            send(GuildAction.of(Action.PROMOTE, member.uuid()));
                        }));
            }
            if (canDemote) {
                actions.item(new Button(inner, 13, tr("demote"),
                        () -> {
                            dismiss.run();
                            send(GuildAction.of(Action.DEMOTE, member.uuid()));
                        }));
            }
            if (leader) {
                // Irreversible from the leader's side — confirm first.
                actions.item(new Button(inner, 13, tr("transfer"), () -> {
                    dismiss.run();
                    confirm(screen, tr("confirm_transfer", member.name()), tr("transfer"),
                            () -> send(GuildAction.of(Action.TRANSFER, member.uuid())));
                }));
            }
            if (officer && rank < my) {
                actions.item(new Button(inner, 13, tr("kick"),
                        () -> {
                            dismiss.run();
                            confirm(screen, tr("confirm_kick", member.name()), tr("kick"),
                                    () -> send(GuildAction.of(Action.KICK, member.uuid())));
                        }));
            }
            card.item(actions);
        } else {
            // The last member leaving ends the guild (level, upgrades, quest board, log): confirm first, like a disband
            // (review finding 55). Still sent as LEAVE: if someone joined meanwhile, the server refuses instead of
            // disbanding a guild that has members again.
            boolean last = leader && data.members().size() == 1;
            Button leave = new Button(inner, 13, tr("leave"), () -> {
                dismiss.run();
                if (last) {
                    confirm(screen, Component.translatableWithFallback("gui.eden_ld.hub.guild.confirm_leave_last",
                                    "You're the only member: leaving disbands %s for good, with its level, upgrades "
                                    + "and quest board. This can't be undone.", data.guild().name()),
                            tr("leave"), () -> send(GuildAction.of(Action.LEAVE)));
                } else {
                    send(GuildAction.of(Action.LEAVE));
                }
            });
            if (leader && data.members().size() > 1) {
                leave.enabled(false);
                leave.tooltip(tr("leave_transfer_first"));
            }
            card.item(leave);
        }
        Button close = EdenParchment.fitButton(Component.translatable("gui.eden_ld.hub.profile.close"), width - 20,
                actionHeight(), dismiss);
        card.item(close);
        modal[0] = Modal.open(screen.canvas(), card);
        modal[0].closeOnClickOutside(true);
    }

    // ---------------------------------------------------------------- in guild: chat

    private static Flex chatColumn(HubScreen screen, GuildData data, float width) {
        Flex column = panel(4, 6);
        column.sizing(Sizing.fill(), Sizing.fill());
        column.item(EdenParchment.text(tr("chat_title"), EdenParchment.INK));
        column.item(EdenParchment.hairline());

        boolean picker = EmojiPicker.showing(PICKER);
        // The open picker sits right of the chat lines, above the chat field.
        float linesWidth = width - 12 - (picker ? HubPicker.WIDTH + 4 : 0);
        Flex chat = Flex.column().gap(2).padding(Insets.of(2, 3, 2, 3));
        if (HubState.guildChat.stream().allMatch(entry -> HubState.ignores(entry.sender()))) {
            chat.item(EdenParchment.text(tr("chat_empty"), EdenParchment.INK_DIM, (int) (linesWidth - 20)));
        }
        int index = 0;
        for (HubPayloads.ChatEntry entry : HubState.guildChat) {
            boolean images = index++ >= HubState.guildChat.size() - ChatText.STICKER_MESSAGES;
            if (entry.sender().equals(Guild.ChatLine.SYSTEM)) {
                // From Eden itself (staff renamed the guild, …): no face, no name.
                chat.item(EdenParchment.text(entry.text(), EdenParchment.INK_MID, (int) (linesWidth - 6 - LANE)));
                continue;
            }
            if (HubState.ignores(entry.sender())) {
                continue;
            }
            Flex line = Flex.row().gap(3);
            line.item(PlayerFace.of(entry.sender(), entry.name(), 8));
            // Hover and click work as in chat (items, spoilers, emojis, links, :pos:).
            // The name follows its player's look (role icon, prefix, color) without the page rebuilding (report #40).
            screen.liveName(line, entry.sender(), () -> ChatText.message(PlayerNames.chatName(entry.sender(),
                    entry.name()).copy().append(": ").append(entry.text()), (int) (linesWidth - 8 - 3 - 6 - LANE), images));
            chat.item(line);
        }
        ScrollPanel chatPanel = HubScroll.panel("guild/chat/" + data.guild().id(), linesWidth, 100, chat, true);
        chatPanel.id(HubSpotlights.GUILD_CHAT);
        if (picker) {
            Flex area = Flex.row().gap(4);
            area.sizing(Sizing.fill(), Sizing.expand());
            chatPanel.sizing(Sizing.expand(), Sizing.fill());
            area.item(chatPanel);
            area.item(HubPicker.panel(screen, PICKER, () -> chatInput, GuildTab::refresh));
            column.item(area);
        } else {
            chatPanel.sizing(Sizing.fill(), Sizing.expand());
            column.item(chatPanel);
        }

        Flex compose = Flex.row().gap(4).alignItems(Align.CENTER);
        compose.sizing(Sizing.fill(), Sizing.content());
        // Any push (chat line, someone joining) rebuilds the tab with a new field: carry the
        // unsent draft and the keyboard focus over to it.
        boolean hadFocus = refocusChat || chatInput != null && chatInput.isFocused();
        refocusChat = false;
        TextField input = new TextField(120, chatDraft, text -> chatDraft = text);
        input.sizing(Sizing.expand(), Sizing.fixed(16));
        input.maxLength(256);
        input.hint(tr("chat_hint").getString());
        Runnable sendChat = () -> {
            String message = input.text().trim();
            if (!message.isEmpty()) {
                send(GuildAction.of(Action.CHAT, net.ledok.eden_ld.client.chat.EmojiFont.expandStickers(message, 256)));
                input.text("");
                chatDraft = "";
                // The Send button took the focus; the echoed line's rebuild gives it back.
                refocusChat = true;
            }
        };
        input.onSubmit(sendChat);
        compose.item(input);
        if (EmojiPicker.available()) {
            compose.item(HubPicker.button(PICKER, GuildTab::refresh));
        }
        compose.item(EdenParchment.fitButton(tr("send"), 34, 16, sendChat));
        column.item(compose);
        chatInput = input;
        ChatMentions.target(input, () -> HubState.guildData == null ? List.of()
                : HubState.guildData.members().stream().map(GuildMember::name).filter(name -> !isSelfName(name)).toList());
        if (hadFocus) {
            screen.canvas().focus(input);
        }
        return column;
    }

    // ---------------------------------------------------------------- in guild: header + sub-tabs

    /** Guild identity and level, followed by the views available to the player's rank. */
    private static Flex header(HubScreen screen, GuildData data) {
        GuildRef guild = data.guild();
        List<GuildView> views = java.util.Arrays.stream(GuildView.values())
                .filter(view -> view.visibleTo(data.myRank())).toList();
        boolean compact = HubWindow.compact();
        var tabs = EdenParchment.tabs(views, view -> {
            Component label = viewLabel(view);
            if (view == GuildView.RECRUITING && !data.applications().isEmpty()) {
                return label.copy().append(Component.literal(" (" + data.applications().size() + ")")
                        .withColor(EdenParchment.NOTIFY & 0xFFFFFF));
            }
            return label;
        }, HubState.guildView, GuildTab::show, 30, "guild/view").height(actionHeight());
        if (compact) {
            tabs.tabPadding(4);
        }
        tabs.id(HubSpotlights.GUILD_SUBTABS);

        int pad = compact ? 4 : 6;
        float barWidth = 88;
        float nameWidth = HubScreen.innerWidth() - barWidth - 2 * pad - GAP * 2;
        Flex identity = Flex.row().gap(GAP).padding(pad).alignItems(Align.CENTER);
        identity.sizing(Sizing.fill(), Sizing.content());
        identity.background(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE));
        Flex name = Flex.column().gap(2);
        name.item(Label.of(nameWidth, guildTitle(guild.tag(), guild.name(), guild.color()))
                .color(EdenParchment.INK).tooltipWhenCut(true));
        name.item(EdenParchment.text(rankName(data.myRank()), EdenParchment.INK_MID));
        identity.item(name);
        identity.spacer();
        identity.item(xpBar(tr("level_short", Math.max(1, guild.level())), barWidth));

        if (data.myRank() >= GuildRank.OFFICER.level) {
            Button settings = EdenParchment.fitButton(tr("settings"), 64, actionHeight(), () -> openSettings(screen, data));
            settings.id(HubSpotlights.GUILD_SETTINGS);
            screen.titleActions(settings);
        }
        Flex header = Flex.column().gap(compact ? 3 : 5);
        header.sizing(Sizing.fill(), Sizing.content());
        header.item(identity);
        header.item(tabs);
        return header;
    }

    private static Component viewLabel(GuildView view) {
        return tr("view." + view.name().toLowerCase(Locale.ROOT));
    }

    private static void overview(Flex content, GuildData data) {
        float width = HubScreen.innerWidth() - LANE;
        boolean canRecruit = GuildView.RECRUITING.visibleTo(data.myRank());
        float column = canRecruit ? (width - GAP * 2) / 3 : (width - GAP) / 2;
        Flex board = Flex.column().gap(6);
        board.sizing(Sizing.fill(), Sizing.content());

        Flex notice = panel(4, 7);
        notice.sizing(Sizing.fill(), Sizing.content());
        notice.item(EdenParchment.text(tr("motd"), EdenParchment.INK));
        notice.item(EdenParchment.text(data.motd().isBlank() ? tr("no_motd") : Component.literal(data.motd()),
                EdenParchment.INK_MID, (int) width - 14));
        board.item(notice);

        long online = data.members().stream().filter(GuildMember::online).count();
        Component rosterSummary = tr("overview.online", online, data.members().size()).copy().append(" · ")
                .append(tr("size", data.members().size(), data.guild().limit()));
        HubPayloads.GuildQuestsData quests = HubState.guildQuests;
        Component questSummary = quests == null ? Component.translatable("gui.eden_ld.hub.home.loading")
                : quests.quests().isEmpty() ? tr("quests.none")
                : tr("overview.quests", quests.quests().stream().filter(HubPayloads.GuildQuestEntry::done).count(), quests.quests().size());
        Flex summaries = Flex.row().gap(GAP).alignItems(Align.STRETCH);
        summaries.sizing(Sizing.fill(), Sizing.content());
        summaries.item(overviewCard(GuildView.MEMBERS, rosterSummary, column));
        summaries.item(overviewCard(GuildView.QUESTS, questSummary, column));
        if (canRecruit) {
            Component recruiting = tr("join_mode." + joinMode(data.guild().joinMode()).ordinal()).copy()
                    .append(" · ").append(tr("applications", data.applications().size()))
                    .append(" · ").append(tr("pending", data.outgoing().size()));
            summaries.item(overviewCard(GuildView.RECRUITING, recruiting, column));
        }
        board.item(summaries);
        content.item(scrolling("guild/overview/" + data.guild().id(), width + LANE, board));
    }

    private static Flex overviewCard(GuildView view, Component summary, float width) {
        Flex card = panel(4, 7);
        card.sizing(Sizing.fixed(width), Sizing.content());
        card.item(EdenParchment.text(viewLabel(view), EdenParchment.INK));
        card.item(EdenParchment.text(summary, EdenParchment.INK_MID, (int) width - 14));
        card.item(EdenParchment.fitButton(tr("open_view"), 55, actionHeight(), () -> show(view)));
        return card;
    }

    /**
     * "Lv 3" as text with a thin unframed bar under it toward the next level (full at the top
     * level), XP on hover — not drawn like a button, since it sits beside the sub-tab buttons.
     */
    private static Flex xpBar(Component level, float width) {
        HubPayloads.GuildQuestsData quests = HubState.guildQuests;
        float ratio = quests == null ? 0 : quests.xpNeeded() <= 0 ? 1 : (float) quests.xpInto() / quests.xpNeeded();
        float fill = Math.max(0, Math.min(1, ratio));
        Flex bar = Flex.column().gap(1).alignItems(Align.CENTER);
        bar.id(HubSpotlights.GUILD_XP);
        bar.sizing(Sizing.fixed(width), Sizing.content());
        bar.item(Label.of(width, level).color(EdenParchment.INK_MID).align(net.ledok.vectorlib.client.canvas.TextNode.Align.CENTER));
        Flex track = Flex.row();
        track.sizing(Sizing.fixed(width - 4), Sizing.fixed(3));
        track.background(rect -> {
            net.ledok.vectorlib.client.canvas.CanvasGroup group = new net.ledok.vectorlib.client.canvas.CanvasGroup();
            group.add(net.ledok.vectorlib.client.canvas.Shapes.rect(0, 0, rect.width(), rect.height()).fill(EdenParchment.BAR_TRACK));
            if (fill > 0) {
                group.add(net.ledok.vectorlib.client.canvas.Shapes.rect(0, 0, rect.width() * fill, rect.height()).fill(EdenParchment.BAR_FILL));
            }
            return group;
        });
        bar.item(track);
        bar.pickable(true);
        bar.tooltip(quests == null ? Component.empty()
                : quests.xpNeeded() <= 0 ? tr("level.max")
                : tr("level.xp", quests.xpInto(), quests.xpNeeded()));
        return bar;
    }

    /** Opens a sub-tab: the bank subscribes or unsubscribes, quests and level ask for fresh data. */
    static void show(GuildView view) {
        if (view == HubState.guildView || !(Minecraft.getInstance().screen instanceof HubScreen screen)) {
            return;
        }
        if (HubState.guildView == GuildView.BANK) {
            GuildBankView.closed();
        }
        HubState.guildView = view;
        if (view == GuildView.BANK) {
            GuildBankView.opened(screen);
        } else if (view == GuildView.OVERVIEW || view == GuildView.QUESTS || view == GuildView.LEVEL) {
            ClientPlayNetworking.send(HubPayloads.GuildQuestsRequest.INSTANCE);
        }
        screen.onGuildData();
    }

    // ---------------------------------------------------------------- in guild: recruiting (officers)

    private static String inviteQuery = "";
    private static TextField inviteSearch;

    private static void recruiting(HubScreen screen, GuildData data, Flex content) {
        float width = HubScreen.innerWidth();
        boolean wide = width >= 540;
        float inviteWidth = width * (wide ? 0.36f : 0.44f);
        float reviewWidth = width - inviteWidth - GAP;
        boolean full = data.members().size() >= data.guild().limit();

        Flex columns = Flex.row().gap(GAP);
        columns.sizing(Sizing.fill(), Sizing.expand());
        columns.item(invitePlayers(screen, data, inviteWidth, full));
        Flex review = wide ? Flex.row().gap(GAP) : Flex.column().gap(GAP);
        review.sizing(Sizing.fixed(reviewWidth), Sizing.fill());
        float panelWidth = wide ? (reviewWidth - GAP) / 2 : reviewWidth;
        review.item(applications(data, panelWidth, full));
        review.item(pendingInvites(data, panelWidth));
        columns.item(review);
        content.item(columns);
    }

    private static Flex invitePlayers(HubScreen screen, GuildData data, float width, boolean full) {
        Flex box = recruitBox(width, HubSpotlights.GUILD_RECRUIT_INVITE, tr("invite_menu"));
        float inner = width - 12;
        box.item(Label.of(inner, full ? tr("full") : tr("size", data.members().size(), data.guild().limit()))
                .color(full ? EdenParchment.WARN : EdenParchment.INK_MID).tooltipWhenCut(true));
        boolean hadFocus = inviteSearch != null && inviteSearch.isFocused();
        Flex list = Flex.column().gap(3);
        ScrollPanel scroll = scrolling("guild/invite", inner, list);
        TextField search = new TextField(inner, inviteQuery, query -> {
            inviteQuery = query;
            fillInviteList(list, data, query, inner - LANE, full);
            scroll.scrollTo(0);
        });
        search.sizing(Sizing.fill(), Sizing.fixed(16));
        search.hint(tr("invite_search").getString());
        box.item(search);
        box.item(scroll);
        fillInviteList(list, data, inviteQuery, inner - LANE, full);
        inviteSearch = search;
        if (hadFocus) {
            screen.canvas().focus(search);
        }
        return box;
    }

    private static Flex applications(GuildData data, float width, boolean full) {
        Flex box = recruitBox(width, HubSpotlights.GUILD_APPLICATIONS, tr("applications", data.applications().size()));
        Flex list = Flex.column().gap(4);
        float inner = width - 12 - LANE;
        for (NameRef applicant : data.applications()) {
            Button accept = EdenParchment.fitButton(tr("accept"), 38, actionHeight(),
                    () -> send(GuildAction.of(Action.ACCEPT_APPLICATION, applicant.uuid())));
            accept.enabled(!full);
            if (full) {
                accept.tooltip(tr("full"));
            }
            Button decline = EdenParchment.fitButton(tr("decline"), 38, actionHeight(),
                    () -> send(GuildAction.of(Action.DECLINE_APPLICATION, applicant.uuid())));
            list.item(playerActionRow(applicant.uuid(), applicant.name(), inner, false, decline, accept));
        }
        if (data.applications().isEmpty()) {
            list.item(EdenParchment.text(tr("no_applications"), EdenParchment.INK_MID, (int) inner));
        }
        box.item(scrolling("guild/applications", width - 12, list));
        return box;
    }

    private static Flex pendingInvites(GuildData data, float width) {
        Flex box = recruitBox(width, HubSpotlights.GUILD_PENDING_INVITES, tr("pending", data.outgoing().size()));
        Flex list = Flex.column().gap(4);
        float inner = width - 12 - LANE;
        for (NameRef invited : data.outgoing()) {
            Button cancel = EdenParchment.fitButton(tr("cancel_invite"), 56, actionHeight(),
                    () -> send(GuildAction.of(Action.CANCEL_INVITE, invited.uuid())));
            list.item(playerActionRow(invited.uuid(), invited.name(), inner, false, cancel));
        }
        if (data.outgoing().isEmpty()) {
            list.item(EdenParchment.text(tr("no_pending"), EdenParchment.INK_MID, (int) inner));
        }
        box.item(scrolling("guild/pending", width - 12, list));
        return box;
    }

    private static Flex recruitBox(float width, String id, Component title) {
        Flex box = panel(4, 6);
        box.id(id);
        box.sizing(Sizing.fixed(width), Sizing.expand());
        box.item(Label.of(width - 12, title).color(EdenParchment.INK).tooltipWhenCut(true));
        box.item(EdenParchment.hairline());
        return box;
    }

    private static void fillInviteList(Flex list, GuildData data, String query, float width, boolean full) {
        list.clear();
        String needle = query.trim().toLowerCase(Locale.ROOT);
        List<PartyMember> friends = new ArrayList<>();
        List<PartyMember> others = new ArrayList<>();
        for (PartyMember candidate : data.inviteCandidates()) {
            if (!needle.isEmpty() && !candidate.name().toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            (candidate.friend() ? friends : others).add(candidate);
        }
        // Ignored players last.
        Comparator<PartyMember> byName = Comparator.comparing((PartyMember m) -> HubState.ignores(m.uuid()))
                .thenComparing(m -> m.name().toLowerCase(Locale.ROOT));
        friends.sort(byName);
        others.sort(byName);

        if (!friends.isEmpty()) {
            list.item(EdenParchment.text(tr("friends_heading"), EdenParchment.INK_MID));
            friends.forEach(candidate -> list.item(inviteRow(candidate, width, full)));
        }
        if (!others.isEmpty()) {
            list.item(EdenParchment.text(tr("players_heading"), EdenParchment.INK_MID));
            others.forEach(candidate -> list.item(inviteRow(candidate, width, full)));
        }
        if (friends.isEmpty() && others.isEmpty()) {
            list.item(EdenParchment.text(tr("no_candidates"), EdenParchment.INK_DIM, (int) width - 22));
        }
    }

    private static Flex inviteRow(PartyMember candidate, float width, boolean full) {
        Button invite = EdenParchment.fitButton(tr("invite"), 44, actionHeight(),
                () -> send(GuildAction.of(Action.INVITE, candidate.uuid())));
        invite.enabled(!full);
        if (full) {
            invite.tooltip(tr("full"));
        }
        return playerActionRow(candidate.uuid(), candidate.name(), width, HubState.ignores(candidate.uuid()), invite);
    }

    private static Flex playerActionRow(UUID uuid, String name, float width, boolean ignored, Button... actions) {
        Flex row = Flex.row().gap(4).alignItems(Align.CENTER);
        row.sizing(Sizing.fixed(width), Sizing.content());
        float remaining = width - 14 - actions.length * 4;
        for (Button action : actions) {
            remaining -= action.width();
        }
        row.item(PlayerFace.of(uuid, name, 10));
        row.item(Label.of(Math.max(12, remaining), Component.literal((ignored ? Ignoring.MARK : "") + name))
                .color(ignored ? EdenParchment.INK_DIM : EdenParchment.INK).tooltipWhenCut(true));
        for (Button action : actions) {
            row.item(action);
        }
        return row;
    }

    private static Flex panel(float gap, float padding) {
        return Flex.column().gap(gap).padding(padding)
                .background(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE));
    }

    private static ScrollPanel scrolling(String key, float width, Flex list) {
        ScrollPanel panel = HubScroll.panel(key, width, 100, list);
        panel.sizing(Sizing.fill(), Sizing.expand());
        return panel;
    }

    private static int actionHeight() {
        return HubWindow.compact() ? 14 : 16;
    }

    // ---------------------------------------------------------------- settings dialog

    private static void openSettings(HubScreen screen, GuildData data) {
        GuildRef guild = data.guild();
        // Leader and vice-leader edit everything; only the leader disbands.
        boolean manager = data.myRank() >= GuildRank.VICE_LEADER.level;
        boolean leader = data.myRank() == GuildRank.LEADER.level;
        float inner = 300;
        Flex dialog = Flex.column().gap(5).padding(Insets.of(8, 10, 8, 10));
        dialog.sizing(Sizing.fixed(inner + 20), Sizing.content());
        dialog.background(EdenParchment.panel());

        dialog.item(EdenParchment.text(tr("settings"), EdenParchment.INK));
        dialog.item(EdenParchment.hairline());

        // Each field saves with its button or Enter (not by clicking away: a rename shouldn't happen by accident).
        Settings form = new Settings();
        if (manager) {
            form.heading(tr("settings_identity"));
            form.add(Option.text(tr("name"), guild.name(), name -> send(GuildAction.of(Action.RENAME, name.trim())))
                    .maxLength(24).button(tr("rename")));
            form.add(Option.text(tr("tag"), guild.tag(), tag -> send(GuildAction.of(Action.SET_TAG, tag.trim())))
                    .maxLength(5).button(tr("set_tag")));
            List<ColorOption> colors = new ArrayList<>(COLORS);
            ColorOption current = colors.stream().filter(c -> c.rgb() == guild.color()).findFirst().orElse(null);
            if (current == null) {
                // A color set some other way (commands): keep it selectable as "Custom".
                current = new ColorOption("custom", guild.color());
                colors.add(0, current);
            }
            form.add(Option.choice(tr("color"), colors, current, GuildTab::colorLabel,
                    selected -> send(GuildAction.of(Action.SET_COLOR, selected.rgb()))));
            List<Integer> modes = new ArrayList<>();
            for (Guild.JoinMode mode : Guild.JoinMode.values()) {
                modes.add(mode.ordinal());
            }
            form.add(Option.choice(tr("join_mode"), modes, joinMode(guild.joinMode()).ordinal(),
                    mode -> tr("join_mode." + mode), selected -> send(GuildAction.of(Action.SET_JOIN_MODE, selected.intValue()))));
        }
        form.heading(tr("settings_messages"));
        form.add(Option.text(tr("motd"), data.motd(), motd -> send(GuildAction.of(Action.SET_MOTD, motd.trim())))
                .maxLength(120).placeholder(tr("motd_hint").getString()).button(tr("save")));
        var options = new SettingsView(form, inner).controlWidth(138).rowGap(4)
                .rowBackground(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE));
        options.sizing(Sizing.fixed(inner), Sizing.fixed(170));
        dialog.item(options);

        Flex actions = Flex.row().gap(6);
        actions.sizing(Sizing.fill(), Sizing.content());
        Modal[] modal = new Modal[1];
        if (leader) {
            actions.item(EdenParchment.fitButton(tr("disband"), 85, actionHeight(),
                    () -> confirmDisband(screen, guild)));
        }
        actions.spacer();
        actions.item(EdenParchment.fitButton(Component.translatable("gui.eden_ld.hub.profile.close"), 50, actionHeight(),
                () -> modal[0].close()));
        dialog.item(actions);
        modal[0] = Modal.open(screen.canvas(), dialog);
        modal[0].closeOnClickOutside(true);
    }

    private static void confirmDisband(HubScreen screen, GuildRef guild) {
        confirm(screen, tr("confirm_disband", guild.name()), tr("disband"), () -> send(GuildAction.of(Action.DISBAND)));
    }

    /** Small yes/cancel dialog for actions that can't be undone. */
    private static void confirm(HubScreen screen, Component message, Component yes, Runnable action) {
        Flex dialog = Flex.column().gap(8).padding(Insets.of(8, 10, 8, 10)).alignItems(Align.CENTER);
        dialog.sizing(Sizing.fixed(180), Sizing.content());
        dialog.background(EdenParchment.panel());
        dialog.item(EdenParchment.text(message, EdenParchment.INK, 160));

        Modal[] modal = new Modal[1];
        Flex buttons = Flex.row().gap(6);
        buttons.item(EdenParchment.fitButton(yes, 70, 14, () -> {
            action.run();
            modal[0].close();
        }));
        buttons.item(EdenParchment.fitButton(tr("cancel"), 70, 14, () -> modal[0].close()));
        dialog.item(buttons);

        modal[0] = Modal.open(screen.canvas(), dialog);
        modal[0].closeOnClickOutside(true);
    }

    // ---------------------------------------------------------------- helpers

    /** "[TAG] Name" with the tag in the guild's color. */
    private static Component guildTitle(String tag, String name, int rgb) {
        return Component.empty()
                .append(Component.literal("[" + tag + "] ").withColor(rgb & 0xFFFFFF))
                .append(Component.literal(name));
    }

    private static Component createPreview() {
        String tag = createTag.isBlank() ? "TAG" : createTag.trim();
        String name = createName.isBlank() ? tr("name_hint").getString() : createName.trim();
        return guildTitle(tag, name, createColor);
    }

    /** A small colored square + the color's name. */
    static Component colorLabel(ColorOption option) {
        return Component.empty()
                .append(Component.literal("■ ").withColor(option.rgb() & 0xFFFFFF))
                .append(tr("color." + option.key()));
    }

    private static Guild.JoinMode joinMode(int ordinal) {
        Guild.JoinMode[] modes = Guild.JoinMode.values();
        return modes[Math.floorMod(ordinal, modes.length)];
    }

    private static String rankMark(int rank) {
        if (rank == GuildRank.LEADER.level) {
            return "♛ ";
        }
        if (rank == GuildRank.VICE_LEADER.level) {
            return "♚ ";
        }
        if (rank == GuildRank.OFFICER.level) {
            return "★ ";
        }
        return rank == GuildRank.RECRUIT.level ? "· " : "";
    }

    private static Component rankName(int rank) {
        return tr("rank." + GuildRank.of(rank).name().toLowerCase(Locale.ROOT));
    }

    private static boolean isSelfName(String name) {
        var player = Minecraft.getInstance().player;
        return player != null && player.getGameProfile().getName().equals(name);
    }

    private static boolean isSelf(UUID uuid) {
        var player = Minecraft.getInstance().player;
        return player != null && player.getUUID().equals(uuid);
    }

    /** Rebuild the guild tab of the open hub screen, if any. */
    static void refresh() {
        if (Minecraft.getInstance().screen instanceof HubScreen screen) {
            screen.onGuildData();
        }
    }
}
