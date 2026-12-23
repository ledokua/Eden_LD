package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.client.ally.AllyFramesScreen;
import net.ledok.eden_ld.client.ally.AllyFramesSettings;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.client.freecursor.FreeCursorSettings;
import net.ledok.eden_ld.client.freecursor.Shortcuts;
import net.ledok.eden_ld.client.theme.HubTheme;
import net.ledok.eden_ld.client.theme.HubThemes;
import net.ledok.eden_ld.client.theme.ThemePreview;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubSettings;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.settings.Option;
import net.ledok.vectorlib.client.canvas.settings.Settings;
import net.ledok.vectorlib.client.canvas.settings.SettingsView;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Settings tab: per-player preferences, stored and enforced server side. Declared as a VectorLib
 * {@link Settings} page — sections (Privacy, Chat, Notifications, Visual) as sub-tabs, each a list of
 * "label + description | control" rows under headings, a search over all of them, and a reset button on
 * any setting moved off its default. Every change goes to the server, whose echo rebuilds the tab (the
 * page remembers its section, search and scroll).
 */
final class SettingsTab {

    private SettingsTab() {
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.hub.settings." + key, args);
    }

    private static void send(String key, int value) {
        ClientPlayNetworking.send(new HubPayloads.SettingChange(key, value));
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    static void build(HubScreen screen, Flex content) {
        HubPayloads.SettingsData data = HubState.settingsData;
        if (data == null) {
            Flex center = Flex.column().justify(Justify.CENTER).alignItems(Align.CENTER);
            center.sizing(Sizing.fill(), Sizing.expand());
            center.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.home.loading"),
                    EdenParchment.INK_DIM));
            content.item(center);
            return;
        }

        // 1.3.173: Simple (the everyday options) or Advanced (everything), this computer's choice.
        boolean advanced = SettingsMode.advanced();
        content.item(modeBar(screen, advanced));
        Settings settings = advanced ? advanced(screen, data) : simple(screen, data);

        SettingsView view = new SettingsView(settings, HubScreen.innerWidth())
                .tabs(bar -> {
                    EdenParchment.styleTabs(bar, 50);
                    bar.id(HubSpotlights.SETTINGS_SECTIONS);
                })
                .rowBackground(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE))
                .searchable(true)
                .searchWidth(Math.min(168, HubScreen.innerWidth() / 3))
                .remember(advanced ? "eden_ld/settings" : "eden_ld/settings_simple");
        view.sizing(Sizing.fill(), Sizing.expand());
        if (HubState.openSettingsSection != null) {
            // Asked for a section (the chat channel menu's "Chat settings"): its options are in Advanced.
            if (!advanced && settings.section(HubState.openSettingsSection) == null) {
                SettingsMode.setAdvanced(true);
                screen.onSettingsData();
                return;
            }
            view.section(HubState.openSettingsSection);
            HubState.openSettingsSection = null;
        }
        content.item(view);
        shownView = new java.lang.ref.WeakReference<>(view);
    }

    /** «Прості · Розширені» above the page, right-aligned. */
    private static Flex modeBar(HubScreen screen, boolean advanced) {
        Flex row = Flex.row().alignItems(Align.CENTER);
        row.sizing(Sizing.fill(), Sizing.content());
        row.spacer();
        row.item(EdenParchment.tabs(List.of(false, true), on -> tr(on ? "mode.advanced" : "mode.simple"), advanced,
                on -> {
                    SettingsMode.setAdvanced(on);
                    screen.onSettingsData();
                }, 50, "settings_mode"));
        return row;
    }

    /**
     * Simple (1.3.173): the everyday options under Privacy, Chat and Look, each section ending in «More settings in
     * Advanced». That row carries every Advanced option's name as keywords, so a search for one of them finds the way.
     */
    private static Settings simple(HubScreen screen, HubPayloads.SettingsData data) {
        StringBuilder words = new StringBuilder();
        for (Settings.Section section : advanced(screen, data).sections()) {
            for (Settings.Entry entry : section.entries()) {
                if (entry instanceof Option<?, ?> option) {
                    words.append(option.label().getString()).append(' ');
                } else if (entry instanceof Settings.Heading heading) {
                    words.append(heading.text().getString()).append(' ');
                }
            }
        }
        String keywords = words.toString().trim();

        Settings settings = new Settings();
        Settings privacy = settings.section("privacy", tr("tab.privacy"));
        privacy.heading(tr("section.party"));
        privacy.add(whoMay("invites_from", HubSettings.PARTY_INVITES_FROM, data.partyInvitesFrom(), data));
        if (HubState.dmOff >= 0) {
            dmPrivacy(privacy, data);
        }
        privacy.heading(tr("section.profile"));
        privacy.add(whoMay("profile_visible_to", HubSettings.PROFILE_VISIBLE_TO, data.profileVisibleTo(), data));
        if (DUELS) {
            privacy.heading(tr("section.duels"));
            privacy.add(duelChallenges(data));
        }
        ignored(privacy);
        moreInAdvanced(screen, privacy, keywords);

        Settings chat = settings.section("chat_simple", tr("tab.chat"));
        chat.heading(tr("section.messages"));
        chat.add(messages(HubSettings.CHAT_DEATHS, "deaths", data.chatDeaths()));
        chat.add(messages(HubSettings.CHAT_ADVANCEMENTS, "advancements", data.chatAdvancements()));
        chat.heading(tr("section.notifications"));
        chat.add(mentionVolume(data));
        chat.heading(tr("section.channels"));
        channelSwitches(chat, data);
        moreInAdvanced(screen, chat, keywords);

        Settings look = settings.section("look", tr("tab.visual"));
        look.add(language(data));
        look.add(theme(screen, data));
        look.add(compactLayout(screen));
        look.add(freeCursor());
        // LeDok 2026-12-23: all ally frame settings on the first (simple) page too.
        allyFrames(screen, look);
        moreInAdvanced(screen, look, keywords);
        return settings;
    }

    private static void moreInAdvanced(HubScreen screen, Settings settings, String keywords) {
        settings.heading(tr("mode.more_heading"));
        settings.add(Option.action(tr("mode.more"), tr("mode.show_advanced"), () -> {
                    SettingsMode.setAdvanced(true);
                    screen.onSettingsData();
                })
                .hint(tr("mode.more.hint")).keywords(keywords));
    }

    /** Advanced: every option, as before 1.3.173. */
    private static Settings advanced(HubScreen screen, HubPayloads.SettingsData data) {
        Settings settings = new Settings();
        privacy(settings.section("privacy", tr("tab.privacy")), data);
        chat(settings.section("chat", tr("tab.chat")), data);
        notifications(settings.section("notifications", tr("tab.notifications")));
        visual(screen, settings.section("visual", tr("tab.visual")), data);
        // The free cursor and its shortcut bar (1.3.147): this computer's preferences, no server round trip.
        shortcuts(screen, settings.section("shortcuts", tr("tab.shortcuts")));
        // Arenas_LD's own client settings (4.36.1+: run HUD, loot reveal, ally sidebar, lobby badge), when it has them.
        List<ArenasClientSettings.Row> arenas = ArenasClientSettings.rows();
        if (!arenas.isEmpty()) {
            arenas(settings.section("arenas", tr("tab.arenas")), arenas);
        }
        return settings;
    }

    /** The Settings page's view, for the tours' locator. */
    private static java.lang.ref.WeakReference<SettingsView> shownView = new java.lang.ref.WeakReference<>(null);

    /**
     * {@link HubSpotlights#SETTINGS_LIST}: the open section's options are a panel {@link SettingsView} builds inside
     * itself (no id of its own), the last thing in it — under the tabs, the search and the line. Client init.
     */
    static void registerLocator() {
        net.ledok.vectorlib.client.presentation.Spotlight.registerLocator((screen, id) -> {
            if (!id.equals(HubSpotlights.SETTINGS_LIST) || !(screen instanceof HubScreen hub)) {
                return null;
            }
            SettingsView view = shownView.get();
            if (view == null || view.canvas() != hub.canvas() || !view.isVisible() || view.children().isEmpty()) {
                return null;
            }
            var list = view.children().get(view.children().size() - 1);
            var bounds = list.bounds();
            if (bounds == null) {
                return null;
            }
            float[] from = list.localToRoot(bounds.x(), bounds.y());
            float[] to = list.localToRoot(bounds.right(), bounds.bottom());
            float[] a = hub.canvasToScreen(from[0], from[1]);
            float[] b = hub.canvasToScreen(to[0], to[1]);
            return new net.ledok.vectorlib.client.canvas.Rect(a[0], a[1], b[0] - a[0], b[1] - a[1]);
        });
    }

    // ---------------------------------------------------------------- sections

    private static void privacy(Settings settings, HubPayloads.SettingsData data) {
        settings.heading(tr("section.party"));
        settings.add(whoMay("invites_from", HubSettings.PARTY_INVITES_FROM, data.partyInvitesFrom(), data));
        if (HubState.activityInvitesOff >= 0) {
            activityInvites(settings, data);
        }
        if (HubState.dmOff >= 0) {
            dmPrivacy(settings, data);
        }
        if (HubState.mapHidden >= 0) {
            settings.heading(tr("section.map"));
            settings.add(mapSharing("map.guild", HubSettings.MAP_HIDDEN_GUILD));
            settings.add(mapSharing("map.party", HubSettings.MAP_HIDDEN_PARTY));
        }
        settings.heading(tr("section.guild"));
        settings.add(guildTag(data));
        settings.add(tabShows(data));
        settings.heading(tr("section.profile"));
        settings.add(whoMay("profile_visible_to", HubSettings.PROFILE_VISIBLE_TO, data.profileVisibleTo(), data));
        if (DUELS) {
            duels(settings, data);
        }
        ignored(settings);
    }

    /**
     * Who may invite the player to raids, dungeons and arenas (Arenas_LD asks the server): one switch per group.
     * Someone in several groups may invite if any of theirs is on. Friends only with Minestar friendships.
     */
    private static void activityInvites(Settings settings, HubPayloads.SettingsData data) {
        settings.heading(tr("section.activity_invites"));
        int off = HubState.activityInvitesOff;
        if (data.friendsAvailable()) {
            settings.add(activityInvite("friends", HubSettings.ACTIVITY_INVITES_FRIENDS, off));
        }
        settings.add(activityInvite("party", HubSettings.ACTIVITY_INVITES_PARTY, off));
        settings.add(activityInvite("guild", HubSettings.ACTIVITY_INVITES_GUILD, off));
        settings.add(activityInvite("others", HubSettings.ACTIVITY_INVITES_OTHERS, off));
    }

    private static Option<?, ?> activityInvite(String who, int bit, int off) {
        String name = "activity_invites." + who;
        return Option.toggle(tr(name), (off & bit) == 0, on -> {
                    int now = Math.max(0, HubState.activityInvitesOff);
                    int next = on ? now & ~bit : now | bit;
                    HubState.activityInvitesOff = next;
                    send(HubSettings.ACTIVITY_INVITES_OFF, next);
                })
                .text(tr("activity_invites.toggle")).hint(tr(name + ".hint")).defaultValue(true);
    }

    /**
     * Who may write to the player privately and add them to group chats (1.3.94): one switch per group, as the
     * activity invites. Players the player ignores never may (nor may anyone they write to who ignores them).
     */
    private static void dmPrivacy(Settings settings, HubPayloads.SettingsData data) {
        settings.heading(tr("section.dm"));
        if (data.friendsAvailable()) {
            settings.add(dmSwitch("friends", HubSettings.ACTIVITY_INVITES_FRIENDS));
        }
        settings.add(dmSwitch("party", HubSettings.ACTIVITY_INVITES_PARTY));
        settings.add(dmSwitch("guild", HubSettings.ACTIVITY_INVITES_GUILD));
        settings.add(dmSwitch("others", HubSettings.ACTIVITY_INVITES_OTHERS));
    }

    private static Option<?, ?> dmSwitch(String who, int bit) {
        String name = "dm." + who;
        return Option.toggle(tr(name), (Math.max(0, HubState.dmOff) & bit) == 0, on -> {
                    int now = Math.max(0, HubState.dmOff);
                    int next = on ? now & ~bit : now | bit;
                    HubState.dmOff = next;
                    send(HubSettings.DM_OFF, next);
                })
                .text(tr("dm.toggle")).hint(tr(name + ".hint")).defaultValue(true);
    }

    /**
     * "Show me on my guild's / party's maps" (Xaero's minimap and world map), on by default; also in the party's own
     * settings dialog.
     */
    static Option<?, ?> mapSharing(String name, int bit) {
        return Option.toggle(tr(name), (Math.max(0, HubState.mapHidden) & bit) == 0, on -> {
                    int now = Math.max(0, HubState.mapHidden);
                    int next = on ? now & ~bit : now | bit;
                    HubState.mapHidden = next;
                    send(HubSettings.MAP_HIDDEN, next);
                })
                .text(tr("activity_invites.toggle")).hint(tr(name + ".hint")).defaultValue(true);
    }

    /** Duels_LD is on both sides: its switches show only where it's installed. */
    private static final boolean DUELS = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("duels_ld");

    /** Duels_LD's wager switches; Duels reads them from the server (EdenSettingsApi). */
    private static void duels(Settings settings, HubPayloads.SettingsData data) {
        settings.heading(tr("section.duels"));
        settings.add(duelChallenges(data));
        settings.add(Option.toggle(tr("duels_skip_loss_warning"), data.duelsSkipLossWarning(),
                        on -> send(HubSettings.DUELS_SKIP_LOSS_WARNING, on ? 1 : 0))
                .text(tr("channel.focus.toggle")).hint(tr("duels_skip_loss_warning.hint")).defaultValue(false)
                .keywords("duel", "wager", "stake", "warning", "popup"));
    }

    private static Option<?, ?> duelChallenges(HubPayloads.SettingsData data) {
        return Option.toggle(tr("duels_challenges"), data.duelsPersonalChallenges(),
                        on -> send(HubSettings.DUELS_PERSONAL_CHALLENGES, on ? 1 : 0))
                .text(tr("channel.focus.toggle")).hint(tr("duels_challenges.hint")).defaultValue(true)
                .keywords("duel", "challenge", "wager", "stake");
    }

    /** Everyone the player ignores, each with Stop ignoring — the only way back to someone offline. */
    private static void ignored(Settings settings) {
        settings.heading(tr("section.ignored", HubState.ignored.size()));
        if (HubState.ignored.isEmpty()) {
            settings.add(Option.custom(tr("ignored.none"), width -> new net.ledok.vectorlib.client.canvas.CanvasGroup())
                    .hint(tr("ignored.none.hint")).keywords("ignore", "mute", "block"));
            return;
        }
        HubState.ignored.forEach((uuid, name) -> settings.add(
                Option.action(Component.literal(name), tr("ignored.stop"), () -> Ignoring.stop(uuid))
                        .keywords("ignore", "mute", "block")));
    }

    private static void chat(Settings settings, HubPayloads.SettingsData data) {
        if (HubState.chatFlagKnown(HubPayloads.ChatFlags.NEW_LOOK)) {
            // Only when the server sent the chat flags (Eden 1.3.0+): an older one can't keep the choice.
            settings.heading(tr("section.look"));
            settings.add(Option.toggle(tr("chat_new_look"), HubState.chatNewLook(),
                            on -> send(HubSettings.CHAT_NEW_LOOK, on ? 1 : 0))
                    .text(tr("channel.focus.toggle")).hint(tr("chat_new_look.hint")).defaultValue(true)
                    .keywords("chat", "look", "style", "classic", "vanilla", "old"));
            // The closed chat's lines: only the new look draws strips, and only a server that knows the switch keeps it.
            if (HubState.chatNewLook() && HubState.chatFlagKnown(HubPayloads.ChatFlags.HUD_STRIPS)) {
                settings.add(Option.choice(tr("chat_hud_style"), List.of(true, false), HubState.chatHudStrips(),
                                strips -> tr(strips ? "chat_hud_style.strips" : "chat_hud_style.classic"),
                                strips -> send(HubSettings.CHAT_HUD_STYLE, strips ? 1 : 0))
                        .hint(tr("chat_hud_style.hint")).defaultValue(true)
                        .keywords("chat", "hud", "lines", "background", "classic", "strips"));
            }
        }
        settings.heading(tr("section.messages"));
        settings.add(messages(HubSettings.CHAT_DEATHS, "deaths", data.chatDeaths()));
        settings.add(messages(HubSettings.CHAT_ADVANCEMENTS, "advancements", data.chatAdvancements()));
        // Server tips (Eden 1.3.153+ servers: only one that knows the switch keeps it; /tips works everywhere).
        if (HubState.chatFlagKnown(HubPayloads.ChatFlags.SERVER_TIPS)) {
            settings.add(Option.toggle(tr("chat_server_tips"), HubState.chatServerTips(),
                            on -> send(HubSettings.CHAT_SERVER_TIPS, on ? 1 : 0))
                    .text(tr("channel.focus.toggle")).hint(tr("chat_server_tips.hint")).defaultValue(true)
                    .keywords("chat", "tips", "server", "announcements", "messages", "hints"));
        }
        settings.heading(tr("section.notifications"));
        settings.add(mentionVolume(data));
        settings.heading(tr("section.channels"));
        if (HubState.chatNewLook()) {
            // The new look's tabs: each switch only where the server keeps it (Eden 1.3.1+).
            if (HubState.chatFlagKnown(HubPayloads.ChatFlags.ALL_TAB)) {
                settings.add(Option.toggle(tr("chat_all_tab"), HubState.chatAllTab(),
                                on -> send(HubSettings.CHAT_ALL_TAB, on ? 1 : 0))
                        .text(tr("channel.focus.toggle")).hint(tr("chat_all_tab.hint")).defaultValue(true)
                        .keywords("chat", "tab", "all", "channels"));
            }
            if (HubState.chatFlagKnown(HubPayloads.ChatFlags.SYSTEM_IN_TABS)) {
                settings.add(Option.toggle(tr("chat_system_in_tabs"), HubState.chatSystemInTabs(),
                                on -> send(HubSettings.CHAT_SYSTEM_IN_TABS, on ? 1 : 0))
                        .text(tr("channel.focus.toggle")).hint(tr("chat_system_in_tabs.hint")).defaultValue(true)
                        .keywords("chat", "tab", "system", "server", "messages"));
            }
        } else {
            // The 1.2 look's view; the new look's is its tab strip.
            settings.add(Option.toggle(tr("channel.focus"), data.chatFocus(),
                            on -> send(HubSettings.CHAT_FOCUS, on ? 1 : 0))
                    .text(tr("channel.focus.toggle")).hint(tr("channel.focus.hint")).defaultValue(false));
        }
        channelSwitches(settings, data);
        // Per channel, as on its pip's right-click menu: notifications, and a mute while one runs.
        settings.heading(tr("section.channel_notify"));
        for (net.ledok.eden_ld.chat.ChatChannels.Channel channel : net.ledok.eden_ld.chat.ChatChannels.Channel.values()) {
            String name = lower(channel);
            settings.add(Option.choice(Component.translatable("chat.eden_ld.channel." + name),
                            List.of(HubSettings.ChannelNotify.ALL_MESSAGES, HubSettings.ChannelNotify.ONLY_MENTIONS,
                                    HubSettings.ChannelNotify.NOTHING),
                            HubSettings.ChannelNotify.of(HubNotifications.chatNotify(), channel.ordinal()),
                            net.ledok.eden_ld.client.chat.ChannelMenu::notifyLabel,
                            // Built at click time on any change still pending, not on this build's snapshot
                            // (review finding 84).
                            level -> HubNotifications.setChatNotify(channel.ordinal(), level))
                    // The explanation once, under the first channel.
                    .hint(channel.ordinal() == 0 ? tr("channel_notify.hint") : null)
                    .defaultValue(HubSettings.ChannelNotify.ONLY_MENTIONS)
                    .keywords("notifications", "mute", "ping", "mention"));
            Component muted = net.ledok.eden_ld.client.chat.ChannelMenu.mutedLine(channel);
            if (muted != null) {
                String key = HubSettings.CHAT_MUTE.get(channel.ordinal());
                settings.add(Option.action(tr("channel_muted", Component.translatable("chat.eden_ld.channel." + name)),
                                tr("unmute"), () -> send(key, 0))
                        .hint(muted).keywords("mute", "unmute"));
            }
        }
    }

    /** A channel shown or hidden in the game's chat (the player's own lines always show); with the new look, its tab. */
    private static void channelSwitches(Settings settings, HubPayloads.SettingsData data) {
        String[] keys = {HubSettings.CHAT_HIDE_GLOBAL, HubSettings.CHAT_HIDE_LOCAL, HubSettings.CHAT_HIDE_PARTY,
                HubSettings.CHAT_HIDE_GUILD, HubSettings.CHAT_HIDE_DISCORD};
        String[] names = {"global", "local", "party", "guild", "discord"};
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            boolean hidden = (data.chatHidden() & (1 << i)) != 0;
            settings.add(Option.toggle(tr("channel." + names[i]), !hidden, on -> send(key, on ? 0 : 1))
                    .text(tr("channel.toggle")).hint(tr("channel." + names[i] + ".hint")).defaultValue(true));
        }
    }

    /** One choice row per Arenas setting; a pick saves Arenas' client config and its HUDs follow at once. */
    private static void arenas(Settings settings, List<ArenasClientSettings.Row> rows) {
        for (ArenasClientSettings.Row row : rows) {
            String current = row.value().get();
            if (!row.values().contains(current) && !row.values().isEmpty()) {
                current = row.values().get(0);
            }
            var option = Option.choice(row.name(), row.values(), current, value -> {
                int index = row.values().indexOf(value);
                return index >= 0 ? row.labels().get(index) : Component.literal(value);
            }, row.set()).keywords("arenas", "dungeon", "raid", "hud", row.id());
            if (!row.description().getString().isEmpty()) {
                option.hint(row.description());
            }
            settings.add(option);
        }
    }

    private static void notifications(Settings settings) {
        settings.heading(tr("section.notify_kinds"));
        for (HubNotifications.Kind kind : HubNotifications.Kind.values()) {
            String name = lower(kind);
            settings.add(Option.toggle(tr("notify." + name), HubNotifications.enabled(kind),
                            on -> HubNotifications.setEnabled(kind, on))
                    .text(tr("channel.focus.toggle")).hint(tr("notify." + name + ".hint")).defaultValue(true));
        }
    }

    private static void visual(HubScreen screen, Settings settings, HubPayloads.SettingsData data) {
        settings.heading(tr("section.look"));
        settings.add(language(data));
        settings.add(theme(screen, data));
        settings.add(compactLayout(screen));
        settings.add(Option.toggle(tr("theme_icons"), !data.themeIconsOff(),
                        on -> send(HubSettings.THEME_ICONS_OFF, on ? 0 : 1))
                .text(tr("theme_icons.toggle")).hint(tr("theme_icons.hint")).defaultValue(true));
        // Report #18: a display preference of this computer (GearLevelBadge keeps it), no server round trip.
        settings.heading(tr("section.items"));
        settings.add(Option.toggle(tr("gear_level_badge"), net.ledok.eden_ld.client.GearLevelBadge.enabled(),
                        net.ledok.eden_ld.client.GearLevelBadge::setEnabled)
                .text(tr("gear_level_badge.toggle")).hint(tr("gear_level_badge.hint")).defaultValue(true));
        allyFrames(screen, settings);
        settings.heading(tr("section.notify_look"));
        settings.add(Option.choice(tr("notify_style"), List.of(HubSettings.NotifyStyle.values()),
                        HubSettings.NotifyStyle.of(data.notifyStyle()), style -> tr("notify_style." + lower(style)),
                        style -> send(HubSettings.NOTIFY_STYLE, style.ordinal()))
                .hint(tr("notify_style.hint")).defaultValue(HubSettings.NotifyStyle.BADGE));
        settings.add(notifyColor(data));
    }

    /** The ally frames (party and run members' health on the screen): this computer's, kept in config/eden_ld/client.json. */
    private static void allyFrames(HubScreen screen, Settings settings) {
        settings.heading(tr("section.ally_frames"));
        settings.add(Option.toggle(tr("ally_frames"), AllyFramesSettings.show(), AllyFramesSettings::setShow)
                .text(tr("ally_frames.toggle")).hint(tr("ally_frames.hint")).defaultValue(true)
                .keywords("party", "ally", "health", "hp", "frames"));
        settings.add(Option.choice(tr("ally_frames.text"), List.of(false, true), AllyFramesSettings.percent(),
                        percent -> tr(percent ? "ally_frames.text.percent" : "ally_frames.text.number"),
                        AllyFramesSettings::setPercent)
                .hint(tr("ally_frames.text.hint")).defaultValue(false)
                .keywords("party", "ally", "health", "hp", "percent", "number"));
        settings.add(Option.slider(tr("ally_frames.size"), AllyFramesSettings.MIN_SIZE, AllyFramesSettings.MAX_SIZE,
                        AllyFramesSettings.SIZE_STEP, AllyFramesSettings.size(),
                        value -> AllyFramesSettings.setSize((int) Math.round(value)))
                .formatter(value -> Component.literal((int) Math.round(value) + "%"))
                .hint(tr("ally_frames.size.hint")).defaultValue(100.0)
                .keywords("party", "ally", "frames", "scale"));
        settings.add(allyFramesPlace(screen));
        settings.add(Option.action(tr("ally_frames.reset"), tr("ally_frames.reset.button"), () -> {
                    AllyFramesSettings.resetPlace();
                    screen.onSettingsData();
                })
                .hint(tr("ally_frames.reset.hint")).keywords("party", "ally", "frames", "reset", "position", "size"));
    }

    private static Option<?, ?> allyFramesPlace(HubScreen screen) {
        return Option.action(tr("ally_frames.place"), tr("ally_frames.place.change"), () -> {
                    net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
                    minecraft.setScreen(new AllyFramesScreen(() -> {
                        minecraft.setScreen(screen);
                        screen.onSettingsData(); // the size and number may have changed there
                    }));
                })
                .hint(tr("ally_frames.place.hint")).keywords("party", "ally", "frames", "move", "position", "size", "hud");
    }

    /**
     * Shortcuts / Free cursor (1.3.147): the feature, its key (Controls), hold or toggle, movement while free, when the
     * bar shows, and one switch per button this player can use here (in bar order). Kept in config/eden_ld/client.json.
     */
    private static void shortcuts(HubScreen screen, Settings settings) {
        settings.heading(tr("section.free_cursor"));
        settings.add(freeCursor());
        net.minecraft.client.KeyMapping key = net.ledok.eden_ld.client.freecursor.FreeCursorController.key;
        if (key != null) {
            settings.add(Option.action(tr("free_cursor.key"), tr("free_cursor.key.change"), () -> {
                        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
                        minecraft.setScreen(new net.minecraft.client.gui.screens.options.controls.KeyBindsScreen(screen,
                                minecraft.options));
                    })
                    .hint(tr("free_cursor.key.hint", key.getTranslatedKeyMessage()))
                    .keywords("key", "alt", "controls", "bind", "free cursor"));
        }
        settings.add(Option.choice(tr("free_cursor.mode"), List.of(FreeCursorSettings.Mode.values()),
                        FreeCursorSettings.mode(), mode -> tr("free_cursor.mode." + lower(mode)), FreeCursorSettings::setMode)
                .hint(tr("free_cursor.mode.hint")).defaultValue(FreeCursorSettings.Mode.HOLD)
                .controlWidth(choiceWidth(List.of(tr("free_cursor.mode.hold"), tr("free_cursor.mode.toggle"))))
                .keywords("hold", "toggle", "free cursor"));
        settings.add(Option.toggle(tr("free_cursor.movement"), FreeCursorSettings.movement(),
                        FreeCursorSettings::setMovement)
                .text(tr("channel.focus.toggle")).hint(tr("free_cursor.movement.hint")).defaultValue(true)
                .keywords("move", "walk", "wasd", "free cursor"));
        settings.heading(tr("section.shortcut_bar"));
        settings.add(Option.choice(tr("shortcut_bar"), List.of(FreeCursorSettings.Bar.values()), FreeCursorSettings.bar(),
                        bar -> tr("shortcut_bar." + lower(bar)), FreeCursorSettings::setBar)
                .hint(tr("shortcut_bar.hint")).defaultValue(FreeCursorSettings.Bar.ONLY_FREE)
                .controlWidth(choiceWidth(List.of(tr("shortcut_bar.only_free"), tr("shortcut_bar.always_dimmed"))))
                .keywords("bar", "buttons", "shortcut", "hud", "dimmed"));
        settings.add(Option.choice(tr("shortcut_bar.position"), List.of(FreeCursorSettings.Position.values()),
                        FreeCursorSettings.position(), position -> tr("shortcut_bar.position." + lower(position)),
                        FreeCursorSettings::setPosition)
                .hint(tr("shortcut_bar.position.hint")).defaultValue(FreeCursorSettings.Position.TOP_RIGHT)
                .controlWidth(choiceWidth(List.of(tr("shortcut_bar.position.top_right"),
                        tr("shortcut_bar.position.left_edge"))))
                .keywords("bar", "position", "top", "right", "left", "minimap", "shortcut"));
        for (Shortcuts.Shortcut shortcut : Shortcuts.available()) {
            settings.add(Option.toggle(shortcut.label(), FreeCursorSettings.button(shortcut.id(), shortcut.byDefault()),
                            on -> FreeCursorSettings.setButton(shortcut.id(), on, shortcut.byDefault()))
                    .text(tr("shortcut_bar.button.toggle")).defaultValue(shortcut.byDefault())
                    .keywords("shortcut", "button", "bar", shortcut.id()));
        }
    }

    private static Option<?, ?> compactLayout(HubScreen screen) {
        return Option.toggle(tr("compact_layout"), HubWindow.compact(), screen::setCompactLayout)
                .text(tr("channel.focus.toggle")).hint(tr("compact_layout.hint")).defaultValue(false);
    }

    private static Option<?, ?> freeCursor() {
        return Option.toggle(tr("free_cursor"), FreeCursorSettings.enabled(), FreeCursorSettings::setEnabled)
                .text(tr("channel.focus.toggle")).hint(tr("free_cursor.hint")).defaultValue(true)
                .keywords("free cursor", "mouse", "alt", "shortcut", "cursor");
    }

    /** A dropdown wide enough for its longest label (never narrower than the others' 120). */
    private static float choiceWidth(List<Component> labels) {
        float width = 120;
        for (Component label : labels) {
            width = Math.max(width, net.minecraft.client.Minecraft.getInstance().font.width(label) + 22);
        }
        return width;
    }

    // ---------------------------------------------------------------- options

    /**
     * Who may send party invites / open the profile: anyone, friends, or no one. The "friends" choice needs
     * Minestar friendships, so it's left out where there are none.
     */
    private static Option<?, ?> whoMay(String name, String key, int value, HubPayloads.SettingsData data) {
        List<HubSettings.InvitesFrom> choices = new ArrayList<>();
        for (HubSettings.InvitesFrom choice : HubSettings.InvitesFrom.values()) {
            if (choice != HubSettings.InvitesFrom.FRIENDS || data.friendsAvailable()) {
                choices.add(choice);
            }
        }
        HubSettings.InvitesFrom current = HubSettings.InvitesFrom.of(value);
        if (!choices.contains(current)) {
            current = HubSettings.InvitesFrom.ANYONE;
        }
        return Option.choice(tr(name), choices, current, who -> tr(name + "." + lower(who)), who -> send(key, who.ordinal()))
                .hint(tr(name + ".hint")).defaultValue(HubSettings.InvitesFrom.ANYONE);
    }

    /** Opt-in: the player's guild tag in chat, the tab list, and above their head (only in a guild). */
    private static Option<?, ?> guildTag(HubPayloads.SettingsData data) {
        boolean inGuild = HubState.guildData != null ? HubState.guildData.inGuild() : data.inGuild();
        var option = Option.toggle(tr("guild_tag"), data.showGuildTag(), on -> send(HubSettings.SHOW_GUILD_TAG, on ? 1 : 0))
                .text(tr("guild_tag.toggle")).hint(tr("guild_tag.hint")).defaultValue(false);
        return inGuild ? option : option.disabled(tr("guild_tag.no_guild"));
    }

    /**
     * What the tab list shows beside the player's name: their guild tag (when shown at all) or their title (plan
     * 2026-11-27, option 2). Not tied to a guild: the title works without one.
     */
    private static Option<?, ?> tabShows(HubPayloads.SettingsData data) {
        int current = data.tabShows() == HubSettings.TAB_SHOWS_TITLE ? HubSettings.TAB_SHOWS_TITLE
                : HubSettings.TAB_SHOWS_GUILD_TAG;
        return Option.choice(tr("tab_shows"), List.of(HubSettings.TAB_SHOWS_GUILD_TAG, HubSettings.TAB_SHOWS_TITLE),
                        current,
                        choice -> tr(choice == HubSettings.TAB_SHOWS_TITLE ? "tab_shows.title" : "tab_shows.guild_tag"),
                        choice -> send(HubSettings.TAB_SHOWS, choice))
                .hint(tr("tab_shows.hint")).defaultValue(HubSettings.TAB_SHOWS_GUILD_TAG);
    }

    /** Whose deaths / advancements show in the player's chat: everyone, party & guild, or nobody. */
    private static Option<?, ?> messages(String key, String name, int value) {
        return Option.choice(tr(name), List.of(HubSettings.MessagesFrom.values()), HubSettings.MessagesFrom.of(value),
                        from -> tr("messages_from." + lower(from)), from -> send(key, from.ordinal()))
                .hint(tr(name + ".hint")).defaultValue(HubSettings.MessagesFrom.EVERYONE);
    }

    /** Mention ping volume, 0-100% (0 = off); letting go saves it and plays a test ping. */
    private static Option<?, ?> mentionVolume(HubPayloads.SettingsData data) {
        return Option.slider(tr("mention_sound"), 0, 100, 5, data.mentionVolume(), value -> {
                    int volume = (int) Math.round(value);
                    send(HubSettings.MENTION_VOLUME, volume);
                    net.ledok.eden_ld.client.chat.MentionSound.play(volume);
                })
                .formatter(v -> (int) Math.round(v) == 0 ? tr("mention_sound.off") : Component.literal((int) Math.round(v) + "%"))
                .hint(tr("mention_sound.hint")).defaultValue((double) HubSettings.DEFAULT_MENTION_VOLUME);
    }

    /** The hub's own language: the game's, English or Ukrainian (names in their own language). */
    private static Option<?, ?> language(HubPayloads.SettingsData data) {
        return Option.choice(tr("hub_language"), List.of(0, 1, 2), Math.max(0, Math.min(2, data.hubLanguage())),
                        choice -> switch (choice) {
                            case 1 -> Component.literal("English");
                            case 2 -> Component.literal("Українська");
                            default -> tr("hub_language.game");
                        },
                        choice -> send(HubSettings.HUB_LANGUAGE, choice))
                .hint(tr("hub_language.hint")).defaultValue(0);
    }

    /** The badge / glow color: the theme's own, or one of the fixed ones (each with a swatch). */
    private static Option<?, ?> notifyColor(HubPayloads.SettingsData data) {
        List<Integer> choices = new ArrayList<>();
        for (int i = 0; i <= HubNotifications.COLORS.length; i++) {
            choices.add(i);
        }
        int current = data.notifyColor() >= 0 && data.notifyColor() <= HubNotifications.COLORS.length ? data.notifyColor() : 0;
        return Option.choice(tr("notify_color"), choices, current, SettingsTab::colorLabel,
                        choice -> send(HubSettings.NOTIFY_COLOR, choice))
                .hint(tr("notify_color.hint")).defaultValue(0);
    }

    private static Component colorLabel(int choice) {
        int rgb = (choice == 0 ? EdenParchment.NOTIFY : HubNotifications.COLORS[choice - 1]) & 0xFFFFFF;
        Component name = tr(choice == 0 ? "notify_color.theme" : "notify_color." + HubNotifications.COLOR_NAMES[choice - 1]);
        // Only the swatch takes the color (an appended name would inherit it).
        return Component.empty().append(Component.literal("■ ").withStyle(style -> style.withColor(rgb))).append(name);
    }

    /**
     * The player's hub themes: the ones the server lets them use (open, their groups', unlocked or
     * bought) that this client also has (a resource pack may be missing one), then the locked ones
     * the server shows (🔒, with the price when for sale). Picking a locked one offers to buy it.
     */
    private static Option<?, ?> theme(HubScreen screen, HubPayloads.SettingsData data) {
        List<HubTheme> choices = new ArrayList<>();
        for (String id : data.themes()) {
            HubTheme theme = theme(id);
            if (theme != null) {
                choices.add(theme);
            }
        }
        java.util.Map<HubTheme, Long> offers = new java.util.LinkedHashMap<>();
        for (HubPayloads.LookOffer offer : data.themeOffers()) {
            HubTheme theme = theme(offer.id());
            if (theme != null && !choices.contains(theme)) {
                offers.put(theme, offer.price());
                choices.add(theme);
            }
        }
        HubTheme current = HubThemes.get(HubThemes.selected());
        if (current == null || !choices.contains(current) || offers.containsKey(current)) {
            current = choices.isEmpty() ? HubTheme.PARCHMENT : choices.get(0);
        }
        java.util.function.Function<HubTheme, Component> label = theme -> {
            Long price = offers.get(theme);
            if (price == null) {
                return theme.name();
            }
            net.minecraft.network.chat.MutableComponent text = Component.literal("🔒 ").append(theme.name());
            return price > 0 ? text.append(" · " + price + " " + net.ledok.eden_ld.client.HubGlyphs.LC_TEXT) : text;
        };
        // Wide enough for the longest entry ("🔒 Name · 500 LC" included), never narrower than the others.
        float width = 120;
        for (HubTheme theme : choices) {
            width = Math.max(width, net.minecraft.client.Minecraft.getInstance().font.width(label.apply(theme)) + 22);
        }
        var option = Option.choice(tr("theme"), choices, current, label, theme -> {
            Long price = offers.get(theme);
            if (price == null) {
                ClientPlayNetworking.send(new HubPayloads.ThemeSelect(theme.id().toString()));
                return;
            }
            // A locked theme isn't picked: the dropdown goes back, and it's offered for sale.
            screen.onSettingsData();
            if (price > 0) {
                confirmThemeBuy(screen, theme, price);
            } else {
                net.ledok.vectorlib.client.canvas.widget.Toast.text(screen.canvas(), tr("theme.locked"),
                        EdenParchment.DANGER);
            }
        }).hint(offers.isEmpty() ? tr("theme.hint") : tr("theme.hint_shop")).controlWidth(width);
        return choices.contains(HubTheme.PARCHMENT) ? option.defaultValue(HubTheme.PARCHMENT) : option;
    }

    @org.jetbrains.annotations.Nullable
    private static HubTheme theme(String id) {
        net.minecraft.resources.ResourceLocation location = net.minecraft.resources.ResourceLocation.tryParse(id);
        return location == null ? null : HubThemes.get(location);
    }

    /** "Spend N on the NAME theme?" with a preview of it and the player's balance; Buy asks the server. */
    private static void confirmThemeBuy(HubScreen screen, HubTheme theme, long price) {
        Flex dialog = Flex.column().gap(6).padding(Insets.of(8, 10, 8, 10));
        dialog.sizing(Sizing.fixed(300), Sizing.content());
        dialog.background(EdenParchment.panel());
        dialog.item(EdenParchment.text(tr("theme.buy_title"), EdenParchment.INK));
        Flex framed = Flex.column();
        framed.sizing(Sizing.fixed(280), Sizing.fixed(110));
        framed.item(ThemePreview.node(theme, 280, 110));
        dialog.item(framed);
        dialog.item(EdenParchment.text(tr("theme.buy_question", price, theme.name()), EdenParchment.INK, 280));
        HubPayloads.HomeData home = HubState.homeData;
        boolean known = home != null && home.hasEconomy();
        boolean affordable = !known || home.balance() >= price;
        if (known) {
            dialog.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.profile.background.buy_balance",
                    home.balance()), affordable ? EdenParchment.INK_DIM : EdenParchment.DANGER, 280));
        }
        net.ledok.vectorlib.client.canvas.widget.Modal[] modal = new net.ledok.vectorlib.client.canvas.widget.Modal[1];
        Flex buttons = Flex.row().gap(6).justify(Justify.END);
        buttons.sizing(Sizing.fill(), Sizing.content());
        net.ledok.vectorlib.client.canvas.widget.Button buy = EdenParchment.fitButton(tr("theme.buy"), 60, 14, () -> {
            ClientPlayNetworking.send(new HubPayloads.LookBuy(true, theme.id().toString()));
            ClientPlayNetworking.send(HubPayloads.HomeDataRequest.INSTANCE);
            modal[0].close();
        });
        buy.enabled(affordable);
        buttons.item(buy);
        buttons.item(EdenParchment.fitButton(Component.translatable("gui.eden_ld.hub.profile.close"), 60, 14,
                () -> modal[0].close()));
        dialog.item(buttons);
        modal[0] = net.ledok.vectorlib.client.canvas.widget.Modal.open(screen.canvas(), dialog);
        modal[0].closeOnClickOutside(true);
    }
}
