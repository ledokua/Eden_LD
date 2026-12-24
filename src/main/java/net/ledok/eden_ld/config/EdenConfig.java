package net.ledok.eden_ld.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class EdenConfig {
    public Minestar minestar = new Minestar();
    public LiquidMana liquid_mana = new LiquidMana();
    public Flight flight = new Flight();
    public Hub hub = new Hub();
    public Combat combat = new Combat();
    public Dailies dailies = new Dailies();
    public Guilds guilds = new Guilds();
    public Activities activities = new Activities();
    public Chat chat = new Chat();
    public SystemOnly chat_system_only = new SystemOnly();
    public TabList tab_list = new TabList();
    public Profile profile = new Profile();
    public Commands commands = new Commands();
    public Hazards hazards = new Hazards();
    public Tutorial tutorial = new Tutorial();
    public Villagers villagers = new Villagers();
    public Saving saving = new Saving();
    public Hoppers hoppers = new Hoppers();
    public Rental rental = new Rental();
    public Wardrobe wardrobe = new Wardrobe();
    public WorldSafety world_safety = new WorldSafety();
    public ClientCheck client_check = new ClientCheck();

    /**
     * Turning away games with an outdated modpack (1.3.180, {@code client_check.json}). The pack ships
     * {@code config/eden_ld/pack_version.txt} with one number; raise it in the pack and here together when an update
     * must be installed before playing. Read at start and again on /reload (1.3.182).
     */
    public static class ClientCheck {
        /** Lowest pack version that may join. 0 = no check. Games without Eden 1.3.180+ count as below any number. */
        public int min_pack_version = 0;
        /**
         * The text an outdated game shows when it doesn't have Eden's own screen yet (Eden before 1.3.180, or no Eden).
         * Games with 1.3.180+ show their own text in the player's language.
         */
        public String message = "У вас застарілий клієнт. Щоб зайти на сервер, перезапустіть гру через лаунчер, "
                + "щоб оновити збірку. Перепрошуємо за незручності.";
    }

    /** Safety nets for vanilla world state that another mod (or a bug) could leave inconsistent. */
    public static class WorldSafety {
        /**
         * Ghost players (1.3.155): when a player is still registered in a level they already left (the 1.3.133 tutorial
         * bug), clean that stale entry instead of letting vanilla remove the arriving player ("Force-added player with
         * duplicate UUID", player stuck), and check for such entries after every dimension change, logout and respawn.
         * Every cleanup is logged as "[Ghost] …" with the call that led to it. False = vanilla.
         */
        public boolean ghost_player_guard = true;
    }

    public static class Minestar {
        /**
         * Where friends and profiles come from (1.3.127): {@code auto} — the Minestar platform when its mod is installed,
         * else kept on this server; {@code platform} — only the platform (off without the mod); {@code local} — kept on
         * this server even with the Minestar mod installed (no platform calls at all). The website shop and prime syncing
         * need the platform; locally, prime is being in {@link #prime_group}.
         */
        public String mode = "auto";
        /** Local mode: most friends a player may have (0 = no limit). */
        public int local_friend_limit = 100;
        public boolean prime_role_sync_enabled = true;
        public String prime_group = "prime";
        public boolean shop_notify_on_join = true;
    }

    public static class LiquidMana {
        public double heal_percent = 5.0;
        public int heal_interval_ticks = 20;
    }

    public static class Flight {
        /** Dimensions where elytra/wing flight is blocked entirely. */
        public List<String> flight_disabled_dimensions = new ArrayList<>();
        /** Dimensions where firework boosting is blocked while gliding. */
        public List<String> boost_disabled_dimensions =
                new ArrayList<>(List.of("minecraft:overworld", "minecraft:the_nether"));
        /** When enabled, players with armor below the threshold may still boost. */
        public boolean boost_armor_threshold_enabled = true;
        public int boost_armor_threshold = 20;
        /** Give Slow Falling when flight is denied mid-air. */
        public boolean safe_landing_on_deny = true;
    }

    public static class Hub {
        /** Maximum party size (members + pending invites count toward it). */
        public int party_max_size = 5;
        /** How long a disconnected member stays in the party before auto-kick. */
        public int party_offline_grace_seconds = 180;
        /** Mob-kill XP is split among partymates within this radius of the killer (blocks). */
        public double party_xp_radius = 50.0;
        /** Bonus XP (percent of the mob's reward) added when XP is shared with a party. */
        public int party_xp_bonus_percent = 25;
        /**
         * Whether players may make FTB Teams parties. Off: FTB Teams refuses new ones (its Create
         * party button and /ftbteams party create point to the hub), so FTB Quests stays per player.
         */
        public boolean ftb_teams_parties = false;
        /**
         * Cooldown between hub waystone teleports (seconds). Per player/role override: the
         * LuckPerms meta key {@code eden_ld.waystone_cooldown} (e.g. 10, or 0 for none).
         */
        public int waystone_cooldown_seconds = 30;
        /** LC to found a guild (Economy_LD); 0 = free. */
        public long guild_create_cost = 0;
        /** Base guild size; upgrades bought from the guild bank add to it. */
        public int guild_member_limit = 5;
        /** Price of each vault tab in LC (paid from the guild bank), in order; the list length is the tab cap. */
        public List<Long> guild_tab_costs = new ArrayList<>(List.of(1_000L, 5_000L, 20_000L, 80_000L, 250_000L, 1_000_000L));
        /** Price of each member-limit upgrade (from the guild bank); each adds guild_member_upgrade_step slots. */
        public List<Long> guild_member_upgrade_costs = new ArrayList<>(List.of(1_000L, 5_000L, 10_000L, 20_000L, 40_000L));
        public int guild_member_upgrade_step = 1;
        /** Price of each claim-limit upgrade (Open Parties and Claims); each adds guild_claim_upgrade_step chunks. */
        public List<Long> guild_claim_upgrade_costs = new ArrayList<>(List.of(5_000L, 20_000L, 60_000L, 150_000L));
        public int guild_claim_upgrade_step = 25;
        /**
         * When a guild ends, its leader keeps the land only up to their own OPAC limit; the rest
         * is released. true = the most recently claimed chunks go first (the old base stays).
         */
        public boolean guild_release_newest_first = true;
        // Which themes are free is set in the Moderation window (Customization → Themes), like backgrounds.
    }

    public static class Dailies {
        /** Quests per day (drawn from the datapack pool, a different set for each player). */
        public int quest_count = 4;
        /** Hour of the day (0-23, in {@link #time_zone}) when the daily quests reset. */
        public int reset_hour = 4;
        /** Time zone for the reset, e.g. "Europe/Kyiv"; empty = the server machine's zone. */
        public String time_zone = "";
        /**
         * Free rerolls per day. Per player/role override: LuckPerms meta
         * {@code eden_ld.daily_free_rerolls}. {@code /dailies give-rerolls} adds extra ones for today.
         */
        public int free_rerolls = 1;
        /** LC cost of each paid reroll that day (after the free ones), in order; the last value repeats. */
        public List<Long> reroll_costs = new ArrayList<>(List.of(50L, 100L, 200L, 400L));
        /** Reward for claiming all of the day's quests. */
        public Bonus bonus = new Bonus();

        public static class Bonus {
            /** Items as "namespace:item count"; coins (bronze 1 LC, silver 100, gold 10 000, emerald 1 000 000). */
            public List<String> items = new ArrayList<>(List.of("economy_ld:silver_coin 5"));
            /** Experience points; 0 = none (the server rewards coins instead). */
            public int xp = 0;
            /** LC paid straight to the balance (needs Economy_LD); coins in {@link #items} are the usual way. */
            public long lc = 0;
            /** Server commands; {player} is replaced by the player's name. */
            public List<String> commands = new ArrayList<>();
        }
    }

    /**
     * The hub's Activities tab: dungeons, raids and mob arenas (from Arenas_LD, or datapack
     * {@code data/<ns>/hub_activities/}), locked behind a player level.
     */
    public static class Activities {
        /**
         * The Pufferfish Skills category (skill tree) whose level is the player's activity level,
         * e.g. {@code "puffish_skills:combat"}. Empty = nothing is locked (every activity is open).
         */
        public String level_category = "";
        /** How often online players are checked for activities their level just opened (seconds). */
        public int unlock_check_seconds = 30;
        /**
         * The hub's «Створити лобі» panel lists what a win can give (Arenas_LD's possibleDrops). Off by default
         * (LeDok 2026-11-16): hidden until Arenas reads Fallen Eden's gear tables reliably.
         */
        public boolean show_possible_drops = false;
    }

    /**
     * Guild levels, guild quests and what levels give. Quests themselves are datapack files
     * ({@code data/<ns>/guild_quests/}) or {@code config/eden_ld/guild_quests/*.json}.
     */
    public static class Guilds {
        /** Guild quests on the board each day (guild levels may add more: perk {@code daily_quests}). */
        public int daily_quests = 5;
        /** Guild quests on the board each week (perk {@code weekly_quests} adds more). */
        public int weekly_quests = 2;
        /** Day the weekly guild quests reset, at the dailies' reset hour and time zone. */
        public String weekly_reset_day = "MONDAY";
        /**
         * Guild XP needed for each next level: the first entry takes a guild from level 1 to 2.
         * The list length + 1 is the highest level. Default: level 10 in about 55 days for a guild
         * finishing 3 daily (100 XP) and both weekly (500 XP) guild quests — about 443 XP a day.
         */
        public List<Long> level_xp = new ArrayList<>(List.of(800L, 1_200L, 1_700L, 2_200L, 2_700L,
                3_200L, 3_700L, 4_100L, 4_600L));
        /** Guild XP a member's claimed daily quest gives their guild (a daily's own guild_xp overrides it). */
        public int daily_quest_xp = 5;
        /**
         * How many vault tabs / member upgrades / claim upgrades may be bought before level
         * perks add more ({@code extra_tabs}, …); -1 = the whole cost list (no level gating).
         * Default: 5 of the 6 vault tabs; guild level 6 opens the sixth.
         */
        public int tab_cap = 5;
        public int member_upgrade_cap = -1;
        public int claim_upgrade_cap = -1;
        /**
         * What guild levels give, in the format of profile.level_perks: {@code amount} of
         * {@code perk} at level {@code from}, then every {@code every} levels (0 = once), up to
         * {@code until} (0 = no end). Perks: {@code emoji_slots}, {@code sticker_slots} (every
         * member's favorite slots), {@code daily_rerolls} (every member's free daily quest rerolls
         * per day), {@code daily_quests}, {@code weekly_quests} (board slots),
         * {@code tab_discount}, {@code member_upgrade_discount}, {@code claim_upgrade_discount}
         * (percent off, 90 at most), {@code extra_tabs}, {@code extra_member_upgrades},
         * {@code extra_claim_upgrades} (purchases above the caps).
         */
        public List<Profile.LevelPerk> level_perks = new ArrayList<>(List.of(
                new Profile.LevelPerk("emoji_slots", 2, 0, 5),
                new Profile.LevelPerk("claim_upgrade_discount", 4, 0, 25),
                new Profile.LevelPerk("daily_quests", 5, 0, 1),
                new Profile.LevelPerk("extra_tabs", 6, 0, 1),
                new Profile.LevelPerk("weekly_quests", 7, 0, 1),
                new Profile.LevelPerk("tab_discount", 8, 0, 25),
                new Profile.LevelPerk("daily_quests", 9, 0, 1),
                new Profile.LevelPerk("daily_rerolls", 10, 0, 5)));
    }

    /**
     * Eden's chat (replaces Styled Chat): channels and the message format. Per-group looks come
     * from LuckPerms meta: {@code eden_ld.name_color} (name), {@code eden_ld.chat_color}
     * (message text), {@code eden_ld.silent_join} (true = no join/leave messages).
     */
    public static class Chat {
        /** LOCAL channel: players within this many blocks, same dimension. */
        public double local_radius = 100;
        /** Name color when the player's groups set no {@code eden_ld.name_color}. */
        public String default_name_color = "#00c8c9";
        /** Between the name and the message; legacy codes allowed. */
        public String separator = " &8» ";
        /**
         * Discord-style markdown in messages: **bold**, *italic* or _italic_, __underline__,
         * ~~strikethrough~~, ||spoiler||, `code` (Discord shows the same).
         */
        public boolean markdown = true;
        /**
         * Tags in messages: colors ({@code <red>}, {@code <#ff8800>}, {@code <color:gold>}),
         * {@code <b> <i> <u> <st> <spoiler>}; closed with {@code </red>} or {@code </>}.
         */
        public boolean color_tags = true;
        /**
         * Russian-only letters typed in chat become their Ukrainian counterparts (1.3.167): ы→і, ё→ї, э→є (and
         * capitals). Players' chat, DMs, staff chat and the hub chat panels; the Discord bridge gets what was typed.
         */
        public boolean ukrainian_letters = true;
        /**
         * How a Discord line from Minestar's bridge starts (colors ignored) — Minestar's default
         * format is "&9[Discord] &b{author}&7: &f{content}". Players can hide those lines.
         */
        public String discord_line_marker = "[Discord]";
        /** Recent Global chat (players and Discord) a joining player gets: this many lines (0 = off)… */
        public int join_history = 20;
        /** …no older than this (minutes). */
        public int join_history_minutes = 120;
        /** Clickable links in messages. */
        public String link_color = "#7878ff";
        /**
         * Links show shortened ("minestar.com.ua/chests", long paths as "host/…/last"), with the whole address on hover
         * and click; false = the full address.
         */
        public boolean short_links = true;
        /** The longest a shortened link reads (characters). */
        public int link_label_max = 32;
        /** "@name" of an online player: highlighted, and they hear a ping. */
        public String mention_color = "#7878ff";
        public boolean mention_sound = true;
        /** Leave messages in red (join stays yellow), as Styled Chat was set up. */
        public boolean red_leave_messages = true;
        /**
         * Discord emoji sync: a bot of your own in your Discord server (no permissions needed) lets
         * config/eden_ld/emoji.json follow the server's emojis by itself. Keep the token secret.
         */
        public String discord_bot_token = "";
        /** Your Discord server's id (right-click the server icon → Copy Server ID). */
        public String discord_guild_id = "";
        /** How often the sync checks Discord (minutes); 0 = only on start and /emojis reload. */
        public int emoji_sync_minutes = 60;
        /** Favorite emojis per player; per group: LuckPerms meta eden_ld.emoji_favorites (e.g. primes 20). */
        public int emoji_favorites = 5;
        /** Saved stickers per player (their own picker tab); per group: LuckPerms meta eden_ld.sticker_favorites. */
        public int sticker_favorites = 5;
        /**
         * The hub's party/guild chat and /p, /g, /l (typed chat has vanilla's own spam limit): a player may send this
         * many messages in a row… 0 = no limit.
         */
        public int rate_limit_messages = 6;
        /** …and as many again every this many seconds. */
        public int rate_limit_seconds = 5;
        /**
         * Role icons (1.3.134, {@code chat.RoleIcons}): a player in one of these LuckPerms groups (inherited groups
         * count) shows the group's Discord emoji instead of their LuckPerms prefix in chat, the tab list, the hub and
         * above their head; the first entry that matches wins, so keep the highest role first. Groups not listed keep
         * their text prefix. Needs a restart.
         */
        public List<RoleIcon> role_icons = defaultRoleIcons();

        /** One role icon: the LuckPerms group, its Discord emoji id, and the role's name per language (the hover). */
        public static class RoleIcon {
            public String group = "";
            public String emoji = "";
            public java.util.Map<String, String> name = new java.util.LinkedHashMap<>();

            static RoleIcon of(String group, String emoji, String ukrainian, String english) {
                RoleIcon icon = new RoleIcon();
                icon.group = group;
                icon.emoji = emoji;
                icon.name.put("uk_ua", ukrainian);
                icon.name.put("en_us", english);
                return icon;
            }
        }

        /** LeDok's roles (2026-11-27), highest first. */
        private static List<RoleIcon> defaultRoleIcons() {
            return new ArrayList<>(List.of(
                    RoleIcon.of("admin", "1483920627651051620", "Адміністратор", "Admin"),
                    RoleIcon.of("moderator", "1483920589575159912", "Модератор", "Moderator"),
                    RoleIcon.of("helper", "1483920544377077771", "Помічник", "Helper"),
                    RoleIcon.of("prime", "1227381931973414963", "Prime", "Prime")));
        }
    }

    /**
     * Lines that show only in the chat's System tab (1.3.2+, the new look), on top of Eden's own list (other admins'
     * command echoes, "Respawn point set", F3 feedback, login tips, ModBeacon, claim refusals…; README → Chat). Sent
     * to every player; re-read on /reload, which applies to everyone online at once.
     */
    public static class SystemOnly {
        /**
         * Translation keys of lines (find one with Inspector's translate, or in the mod's en_us.json); a trailing
         * {@code *} makes a prefix ({@code "chat.waystones.*"}). Matches the line's own key, or a part's inside an
         * empty wrapper.
         */
        public List<String> keys = new ArrayList<>();
        /**
         * How a line's text starts (leading spaces and § codes skipped; case counts), for mods that send plain text:
         * a translated line's text depends on the reader's language.
         */
        public List<String> text = new ArrayList<>();
        /**
         * Keys or text starts that stay where they are, over every rule: switches off one of Eden's, or keeps one
         * kind of admin echo by the echoed command's key ({@code "commands.ban.success"}).
         */
        public List<String> keep = new ArrayList<>();

        void fillMissing() {
            if (keys == null) keys = new ArrayList<>();
            if (text == null) text = new ArrayList<>();
            if (keep == null) keep = new ArrayList<>();
        }
    }

    /**
     * Eden's tab list (replaces Styled Player List): names as in chat (LuckPerms prefix, group
     * color, suffix) with the opt-in guild tag, a header and footer, and players sorted by rank.
     * Header/footer lines take legacy codes ({@code &6}, {@code &#00c8c9}) and {@code {online}},
     * {@code {max}}, {@code {player}}, {@code {ping}}, {@code {tps}}, {@code {mspt}}; with
     * Placeholder API installed, its {@code %…%} placeholders work too.
     */
    public static class TabList {
        public boolean enabled = true;
        public List<String> header = new ArrayList<>(List.of(
                "",
                "&#00c8c9&lFallen&#f5c542&lEden",
                "&8&m            &r &8[ &f{online}&7/&f{max} &8] &8&m            ",
                ""));
        public List<String> footer = new ArrayList<>(List.of(
                "",
                "&7TPS: {tps} &8| &7Ping: &e{ping}",
                ""));
        /** Players who turned on Settings → Show guild tag get "[TAG]" before their name. */
        public boolean guild_tags = true;
        /**
         * Highest rank first: LuckPerms meta {@code eden_ld.tab_weight}, else the weight of the
         * player's highest-weight group; equal ranks by name. Off = vanilla (by name).
         */
        public boolean sort_by_rank = true;
        /** How often names, header and footer refresh (ticks; 20 = 1 s). Only changes are sent. */
        public int update_ticks = 20;
    }

    /**
     * Player profiles (hub Profile tab) and what the Minestar activity level gives.
     */
    public static class Profile {
        /**
         * Online players' Minestar profiles are fetched again this often (minutes), so levels
         * (and the perks below) follow while they play; 0 = only on join and on the Friends tab.
         */
        public int refresh_minutes = 10;
        /**
         * Perks by Minestar level. Each rule gives {@code amount} of {@code perk} at level
         * {@code from}, then every {@code every} levels (0 = only once), up to {@code until}
         * (0 = no end). Perks: {@code emoji_slots} and {@code sticker_slots} (favorite slots),
         * {@code claims} (Open Parties and Claims bonus claims, on the player's own limit),
         * {@code daily_rerolls} (free daily quest rerolls per day), {@code etched_song_slots} (Etched song slots,
         * on top of Etched's own limit).
         */
        public List<LevelPerk> level_perks = new ArrayList<>(List.of(
                new LevelPerk("emoji_slots", 1, 2, 1),
                new LevelPerk("sticker_slots", 2, 2, 1),
                new LevelPerk("claims", 5, 10, 5),
                new LevelPerk("daily_rerolls", 10, 10, 1),
                new LevelPerk("etched_song_slots", 10, 0, 1)));

        public static class LevelPerk {
            public String perk = "";
            public int from = 1;
            public int every = 0;
            public int amount = 1;
            public int until = 0;

            public LevelPerk() {
            }

            public LevelPerk(String perk, int from, int every, int amount) {
                this.perk = perk;
                this.from = from;
                this.every = every;
                this.amount = amount;
            }
        }
    }

    /** Commands of other mods, restricted server-wide. */
    public static class Commands {
        /**
         * Commands only ops (level 2) may use, whatever the mod that adds them allows — for mods
         * that leave an admin command open to every player. Root names without the slash, e.g.
         * "structure_upgrade"; an alias ("tp" for "teleport") is a command of its own. Applied
         * when the server starts and on /reload (which re-reads this file).
         */
        public List<String> op_only = new ArrayList<>(List.of("structure_upgrade", "dungeon_difficulty_config_reload"));
        /**
         * Other mods' commands a busy player (BusyLib: a duel, a dungeon run, the tutorial) can't run — paying or
         * taking coins out, claiming kits. Root names without the slash; every subcommand is covered. Applied
         * when the server starts and on /reload.
         */
        public List<String> busy_blocked = new ArrayList<>(List.of("pay", "withdraw", "kit", "kits"));

        /** Blank names (audit M-13) name no command: dropped, as nulls are, before the lists are applied or kept. */
        void dropBlank() {
            if (op_only != null) op_only.removeIf(name -> name == null || name.isBlank());
            if (busy_blocked != null) busy_blocked.removeIf(name -> name == null || name.isBlank());
        }
    }

    /** Villager AI costs (opening-day spark profile: their point-of-interest search was 13% of the server thread). */
    public static class Villagers {
        /**
         * How long a villager without a bed, job site or meeting point waits between searches for one (ticks; the
         * wait is this plus a random part up to this again). Vanilla: 20 (+ up to 20). Each search pathfinds to up to
         * 5 free spots within 48 blocks, and unreachable beds and workstations (village structures) make it fail and
         * repeat. Higher = cheaper, and such a villager finds its bed or job a few seconds later. 20 or less = vanilla.
         */
        public int poi_search_interval_ticks = 100;
    }

    /** Rental builds (Arenas_LD runs and ranked Duels_LD with a rented kit, {@code rental/RentalStash}, the picker). */
    public static class Rental {
        /**
         * Rental builds in Arenas_LD dungeons and raids (1.3.161). False = Eden doesn't offer its rental kits to Arenas:
         * runs use the players' own gear (a controller set to "rental kits only" then refuses to start; set it to
         * optional or off). Duels and tournaments keep the rental picker either way. Needs a restart.
         */
        public boolean arenas = true;
        /**
         * Players keep their own Pufferfish skill tree while renting a kit (it gives max health and class stats since
         * the 2026-11-15 damage split). False = the tree is put aside with their items and every skill is locked until
         * the rental ends. A stash that already holds a tree (put aside before this was turned on) still gives it back.
         */
        public boolean keep_skill_tree = true;
        /**
         * The Pufferfish Skills tree whose branch is a player's class: the branch with the most unlocked nodes (node
         * ids start with it, "rogue.t3.s2.b" is "rogue"). The rental picker puts that class's presets first, marked
         * "Recommended", and a player who doesn't pick in time gets the first of them. Empty = nothing recommended.
         */
        public String class_tree = "falleneden:classes";
        /**
         * A skill-tree class → the preset class its kits use, where the names differ ("earth": "terra"). Unlisted
         * classes use their own name. Replaces Arenas_LD's {@code rental_class_presets}.
         */
        public java.util.Map<String, String> class_presets = new java.util.LinkedHashMap<>();
        /**
         * Rental spell books: the highest spell tier each kit level folder may pick ("0": 1, "15": 2, …; the highest
         * folder at or below the kit's level counts). Empty = the book's whole pool. Replaces Arenas_LD's
         * {@code rental_spell_max_tier}.
         */
        public java.util.Map<String, Integer> spell_max_tier = new java.util.LinkedHashMap<>();
        /**
         * Rental spell books: the spell tiers the picker offers, one spell each (LeDok 2026-11-18: "3 pairs" per
         * class). Pool spells of other tiers are hidden and can't be picked. Empty = free choice of the pool, up to the
         * book's size. Replaces Arenas_LD's {@code rental_spell_tiers}.
         */
        public List<Integer> spell_tiers = new ArrayList<>(List.of(2, 3, 4));

        /** Defaults for settings a hand-edited file set to null. */
        void fillMissing() {
            if (class_tree == null) class_tree = "";
            if (class_presets == null) class_presets = new java.util.LinkedHashMap<>();
            if (spell_max_tier == null) spell_max_tier = new java.util.LinkedHashMap<>();
            if (spell_tiers == null) spell_tiers = new ArrayList<>();
        }
    }

    /**
     * Where the Wardrobe keeps what players own and picked, and the sale rules ({@code hub.wardrobe.WardrobeStore},
     * 1.3.134): a folder outside the world, so a new world or season wipe keeps it.
     */
    public static class Wardrobe {
        /**
         * The wardrobe folder: relative to the server root (next to {@code world/} and {@code mods/}) or an absolute
         * path. Read at server start only. One running server per folder.
         */
        public String folder = "eden_ld_wardrobe";
        /**
         * Attributes title effects may change (ids like {@code "minecraft:generic.luck"}); empty = every attribute
         * (LeDok, 2026-11-27). A title effect on an attribute not listed is logged at load and left out. Read at the
         * server start only.
         */
        public List<String> title_attributes = new ArrayList<>();
    }

    /** Hopper costs (Observable: a hopper feeding an Extended Drawers access point took 328 µs every tick). */
    public static class Hoppers {
        /**
         * When a hopper can't push into (or pull from) another mod's storage with 128+ slots (storage networks such as
         * an Extended Drawers access point or Tom's Storage), it retries after 2, 4, 8, 16, then 20 ticks instead of
         * every tick: each try checks every slot of the network. Reset when the hopper's contents or the block it
         * faces change. Vanilla containers and small storages keep vanilla timing. False = vanilla.
         */
        public boolean back_off_on_large_storages = true;
    }

    /** World saving costs (live spark profile: the 5-minute autosave froze the server 2–4 s, mostly writing .dat files). */
    public static class Saving {
        /**
         * Write world data files ({@code .dat} in each world's {@code data/}: every mod's saved data, Lootr's chests)
         * off the server thread: the server thread builds the data, one writer thread compresses and writes it
         * through {@code <world>/eden_ld_saving/} and moves it into place. {@code /save-all flush} and the server stop
         * wait for it. False = vanilla (written on the server thread during the save).
         */
        public boolean async_saved_data = true;

        /**
         * Saved data classes (full Java class names) whose {@code save} builds every tag fresh, so the writer can take
         * their data without the defensive copy the others get (in case a mod hands out tags it keeps changing). The
         * copy was a third of the autosave's saved-data time on live (2026-11-19 spike profile); Lootr's chest data is
         * the largest and is built from scratch. Only add a class after checking its {@code save}.
         */
        public List<String> no_copy_saved_data = new ArrayList<>(List.of(
                "noobanidus.mods.lootr.common.data.LootrSavedData"));

        /**
         * Write a player's advancement file only when their progress changed (and once per session). False = vanilla:
         * every online player's file at every save.
         */
        public boolean skip_unchanged_advancement_saves = true;

        /**
         * Don't load recipe-unlock advancements ({@code <namespace>:recipes/…}): they only unlock recipes in the vanilla
         * recipe book (crafting doesn't need them; EMI shows all recipes) and were 90% of players' advancement files.
         * Needs a restart or /reload. False = vanilla.
         */
        public boolean skip_recipe_advancements = true;

        /**
         * In a save of all players (the autosave, /save-all, the stop), each player's file is built on the server thread
         * and compressed and written by the same writer as world data (vanilla's {@code .dat_old} backup kept). A
         * player's own save (logout) waits for their queued file first. False = vanilla.
         */
        public boolean async_player_saves = true;

        /**
         * level.dat: the world's generator and dimension settings (unchanged while the server runs) are encoded once per
         * start and reused; every save re-encoded them (fabric-dimensions' codec: 10% of the autosave). False = vanilla.
         */
        public boolean cache_world_gen_settings = true;
    }

    public static class Combat {
        /**
         * PvP combat tag: when a player damages another player, both are tagged this long
         * (seconds). Tagged players can't use hub waystone teleports.
         */
        public int pvp_tag_seconds = 30;
        /** Tagged players also can't fly (elytra and wings) — enforced through the flight rules. */
        public boolean pvp_tag_blocks_flight = true;

        /**
         * More Relics' Liandry's Torment: damage per second per stack, as a share of the caster's spell power in
         * {@link #liandry_spell_school} when the torment landed (More Relics: 3% of the target's max health, any
         * stacks). 0 = no damage (its damage-taken bonus stays).
         */
        public double liandry_power_per_second = 0.10;
        /** The spell power attribute Liandry's Torment scales with. */
        public String liandry_spell_school = "spell_power:arcane";

        /**
         * Effects that hide a player the way mrpg_lib's stealth does (Infiltrator's Vanish): others see nothing, not even
         * armor or held items; the player sees themself faded. Rogues' Stealth on its own leaves the armor showing.
         * Needs mrpg_lib. Each player's own config draws it; the server's config decides the particles below.
         */
        public List<String> stealth_effects = new ArrayList<>(List.of("rogues:stealth"));
        /** A player in stealth (mrpg_lib's or {@link #stealth_effects}) sends no effect particles. */
        public boolean stealth_hides_effect_particles = true;

        /**
         * Haste's attack speed per effect level (vanilla 0.1: +10% each, multiplied on top of everything). 0 = Haste
         * only speeds up mining (LeDok, 2026-11-09: Haste pushed attack speed past the soft cap). Mining Fatigue's
         * slower attacks stay vanilla. Each side reads its own config: the server's decides the attack speed, the
         * client's only the potion tooltip.
         */
        public double haste_attack_speed_per_level = 0.0;

        /**
         * Shields in the off-hand add {@code eden_ld:damage_reduction} by tag ({@code #falleneden:shield_reduction/6},
         * {@code /8}, {@code /10}; gear rework 2), under the cap and the PvP share like the armor's.
         */
        public boolean shield_reduction_enabled = true;
        /**
         * Dummmmmmy's target dummy carries {@code eden_ld:damage_reduction} (and {@code max_health_percent}) and its armor's
         * reduction applies to the hits it shows, as against a mob: up to the cap, never halved for PvP.
         */
        public boolean target_dummy_damage_reduction = true;
        /** Most a player's {@code eden_ld:damage_reduction} can lower a hit, in percent (gear and buffs stack up to it). */
        public double damage_reduction_cap = 80.0;
        /** Share of the damage reduction that works against other players' hits (0.5 = half). */
        public double damage_reduction_pvp_share = 0.5;
        /**
         * Open-world PvP (1.3.158, LeDok 2026-12-11): all damage one player's side deals to another player (melee,
         * projectiles, spells, pets and summons, PvP-attributed burning/poison/wither/bleed) is multiplied by this,
         * after armor and the damage reduction. 1 = off. Not in duels (Duels_LD) nor in
         * {@link #pvp_damage_full_dimensions}.
         */
        public double pvp_damage_multiplier = 0.1;
        /** Dimensions where PvP keeps full damage: Arenas runs and deliberate PvP modes. */
        public List<String> pvp_damage_full_dimensions = new ArrayList<>(List.of("yggdrasil:dungeon_dim",
                "yggdrasil:raid_dim", "yggdrasil:pvp_dim"));
        /**
         * Damage types the reduction leaves alone, besides every hazard in {@code hazards.json} (falls, fire, lava,
         * drowning…, which scale with health). {@code minecraft:magic} is poison and Instant Damage.
         */
        public List<String> damage_reduction_exempt = new ArrayList<>(List.of("minecraft:magic", "minecraft:generic_kill"));
        /**
         * What the reduction does apply to although it's a hazard or exempt above (checked first): damage type ids, and
         * {@code poison} (the poison effect's ticks: its type, minecraft:magic, stays exempt for Instant Damage) and
         * {@code bleed} (every bleeding effect's ticks and bursts, {@code hazards.json} {@code bleed}). After the
         * hazard's health share; the PvP share applies as for any hit. Burning means the status (on_fire), not
         * standing in fire or lava.
         */
        public List<String> damage_reduction_applies_to = new ArrayList<>(List.of("minecraft:on_fire", "minecraft:wither",
                "poison", "bleed", "eden_ld:water_curse"));
        /**
         * Spells meet player armor (1.3.177, work order A2; LeDok 2026-12-22): direct hits of the damage types in
         * {@code #eden_ld:armor_affected_spells} (the Spell Power schools) go through armor like a physical hit, for
         * players and Dummmmmmy's target dummy only. Mobs, shields and the global {@code bypasses_armor} /
         * {@code bypasses_shield} tags are untouched; effect ticks (poison, bleeding, burning) keep their rules. Off =
         * exactly as before. The armor curve is Effective Armor Formula's (its {@code tuningConstant}).
         */
        public boolean spells_meet_armor = false;
        /** With {@link #spells_meet_armor}: spell hits also wear armor down (durability). Off: they never do (beams tick fast). */
        public boolean spell_armor_wears = false;
        /**
         * Share of armor's reduction that works against another player's hit (1.3.177), like
         * {@link #damage_reduction_pvp_share}: 0.75 = a 70%-armor set stops 52.5% of a player's hit. 1 = off (as before).
         * Players only (the target dummy shows a mob's hit).
         */
        public double armor_pvp_share = 1.0;
        /**
         * One shared limit for armor + Resistance + enchantments + {@code eden_ld:damage_reduction} (1.3.177), in percent:
         * a hit that went through armor never loses more than this together (80 = at least 20% gets through). Applied
         * before the open-world PvP multiplier. 0 = off (as before). Hits that skip armor (hazards, true damage, magic)
         * and a Resistance that blocks everything (level 5+, scripted immunity) are left alone.
         */
        public double defense_cap = 0.0;
        /**
         * Armor also counts for hits that skip armor but get the damage reduction (1.3.177, work order A2): burning,
         * wither, poison and bleeding ticks, {@code indirect_magic}, the water curse... For these the armor's own
         * reduction, {@code A / (A + armor_curve_constant)} up to 90%, is added to {@code eden_ld:damage_reduction}
         * points, so a set converted from DR to armor protects against them exactly as before. Then the DR cap, PvP
         * share and shared limit as usual. Players and the target dummy only. Off = as before.
         */
        public boolean armor_counts_as_reduction = false;
        /**
         * The armor curve's constant for {@link #armor_counts_as_reduction}: must match Effective Armor Formula's
         * {@code tuningConstant} ({@code config/effective_armor.json}), 30 on Fallen Eden.
         */
        public double armor_curve_constant = 30.0;
        /**
         * Rebuild old RPG Series armor pieces in players' inventories with the current set stats (damage reduction, no
         * armor points, 3% evasion), keeping Dungeon Difficulty's health and Limit Break's bonuses on them.
         */
        public boolean update_old_armor_stats = true;
        /** Healing a player gets while PvP combat-tagged ({@link #pvp_tag_seconds}), as a share: 0.5 = half. 1 = off. */
        public double pvp_healing_received = 0.5;
        /**
         * Slower natural regeneration in PvP (LeDok, 2026-11-20): see {@link PvpRegen}. On top of
         * {@link #pvp_healing_received}, which also halves natural regeneration while the player is combat-tagged.
         */
        public PvpRegen pvp_regen = new PvpRegen();

        /**
         * For {@code window_seconds} after a player last took damage from another player, each natural regeneration
         * heal (a full hunger bar or saturation) is {@code natural_regen_multiplier} of vanilla's. The heal still
         * costs vanilla's exhaustion, so food goes as fast for less healing. Every new PvP hit restarts the window.
         * PvP damage: hit, shot or cast by another player, or a hazard another player caused (their poison or wither,
         * fire they set, lightning they called, bleeding while they were hitting). Potions, spells, skill-tree heals
         * and the Regeneration effect are left alone.
         */
        public static class PvpRegen {
            public boolean enabled = true;
            public int window_seconds = 15;
            public double natural_regen_multiplier = 0.25;
        }

        /**
         * Slower natural regeneration after any damage (LeDok, 2026-12-04): see {@link CombatRegen}. Runs beside
         * {@link #pvp_regen}; while both windows are open the smaller multiplier wins.
         */
        public CombatRegen combat_regen = new CombatRegen();

        /**
         * For {@code window_seconds} after a player last took damage from any source (mobs, bosses, players,
         * environment), each natural regeneration heal (vanilla's from food, and FloraFare's curve heal) is
         * {@code natural_regen_multiplier} of the normal one, at the full food cost. Damage types listed in
         * {@code ignore_damage_types} (ids such as {@code minecraft:fall}) don't start the window. Potions, spells,
         * skill-tree heals, heals from other players and the Regeneration effect are left alone.
         */
        public static class CombatRegen {
            public boolean enabled = true;
            public int window_seconds = 10;
            public double natural_regen_multiplier = 0.1;
            public java.util.List<String> ignore_damage_types =
                    new java.util.ArrayList<>(java.util.List.of("minecraft:fall", "minecraft:starve"));
        }

        /**
         * Attack speed diminishing returns: above {@code attack_speed_soft_cap} only {@code attack_speed_share_above_cap}
         * of the rest counts, and the result never exceeds {@code attack_speed_hard_cap}. Soft cap 0 = off.
         */
        public double attack_speed_soft_cap = 4.5;
        public double attack_speed_share_above_cap = 0.5;
        public double attack_speed_hard_cap = 6.5;

        /** Combat Roll costs stamina instead of charges (needs Combat Roll; Balance/COMBAT-REWORK.md section 6). */
        public boolean stamina_enabled = true;
        /** Least ticks between two rolls. */
        public int roll_gap_ticks = 10;
        /** Ticks regen waits after each roll. */
        public int stamina_regen_pause_ticks = 10;
        /**
         * Rolls that take stamina to 0 lock rolls and regen for the dodge type's exhaustion delay. Off since the Prisms
         * stats work (LeDok 2026-12-23: "lets remove lock and make 0.5 pause"); {@code eden_ld:exhaustion_delay} stays
         * registered for items that still name it.
         */
        public boolean stamina_exhaustion_lock = false;
        /**
         * Prisms stats: a hit whose attacker is also the direct entity counts as melee (for
         * {@code eden_ld:melee_damage_reduction}) while the two hitboxes are at most this many blocks apart, else as
         * ranged. 6 is the Mobs_LD chat's guess from its bosses' reach; LeDok picks the number.
         */
        public double melee_range_blocks = 6.0;
        /**
         * "In a fight" with mobs (1.3.186, combat work order step 1A): you hurt a mob, a mob hurts you, or Mobs_LD's
         * {@code MobFight.involves} says a mob is fighting you (healers too). The fight ends this many seconds after
         * the last of these. Fights between players don't count (the PvP tag stays as it is).
         */
        public int fight_window_seconds = 8;
        /** Grey Health (1.3.186, LeDok 2026-12-23/24, Remnant 2's rules): see {@link GreyHealthConfig}. */
        public GreyHealthConfig grey_health = new GreyHealthConfig();
        /**
         * Players' base max health (1.3.186). 20 = vanilla; 100 = the new season. {@code eden_ld:max_health_percent}
         * multiplies this base, so it stays 20 until the new season's gear is there. Changing it keeps each player's
         * share of health (half stays half).
         */
        public double player_base_health = 20;

        /**
         * Grey Health: in a fight, {@code share} of the health each hit takes turns grey. The newest
         * {@code eden_ld:grey_hits} hits (base 2) are remembered; hits less than {@code merge_ticks} after the previous
         * damage join the newest one. Grey comes back at {@code regen_percent_per_second} of max health per second from
         * {@code delay_seconds} after the last damage. Every heal fills grey first. Damage types in
         * {@code merging_tick_damage_types} (Remnant's bleeding and burning) are 100% grey and join the newest hit; those
         * in {@code splitting_tick_damage_types} (Remnant's corrosion; {@code minecraft:magic} only without an attacker,
         * so poison) are normal hits. Every tick restarts the delay. Natural healing (food, FloraFare) is off in a fight
         * unless {@code natural_regen_in_fight}. Damage from other players makes no grey.
         */
        public static class GreyHealthConfig {
            public boolean enabled = true;
            public double share = 0.5;
            public int delay_seconds = 5;
            public double regen_percent_per_second = 1.0;
            public int merge_ticks = 2;
            public boolean natural_regen_in_fight = false;
            public java.util.List<String> merging_tick_damage_types =
                    new java.util.ArrayList<>(java.util.List.of("minecraft:on_fire", "minecraft:in_fire", "minecraft:wither"));
            public java.util.List<String> splitting_tick_damage_types =
                    new java.util.ArrayList<>(java.util.List.of("minecraft:magic"));

            void fillMissing() {
                if (merging_tick_damage_types == null) merging_tick_damage_types = new java.util.ArrayList<>();
                if (splitting_tick_damage_types == null) splitting_tick_damage_types = new java.util.ArrayList<>();
            }
        }
        /** Stamina in AsteorBar's oxygen bar (ARGB), and while exhausted. */
        public int stamina_color = 0xFFE8C23A;
        public int stamina_exhausted_color = 0xFF8A8A8A;
        /** Grey Health's part of AsteorBar's health bar (ARGB, silver). */
        public int grey_health_color = 0xFFC8CDD2;
        /**
         * Dodge types, picked from the worn armor's {@code falleneden:armor_roll/*} tags. Added to the base attributes
         * (max stamina 100, regen 30/s, roll cost 25, exhaustion delay 2 s) and Combat Roll's distance (3 blocks);
         * {@code invulnerable_ticks} replaces Combat Roll's. Defaults as LeDok decided on 2026-12-23: a roll costs
         * 25 / 31.25 / 37.5, regen 30/s for every type, no exhaustion delay.
         */
        public RollType roll_fast = new RollType(0, 0, 0, -0.25, 8, 10, 4, 0.7);
        public RollType roll_medium = new RollType(6.25, 0, 0, -0.5, 7, 13, 6, 0.7);
        public RollType roll_heavy = new RollType(12.5, 0, 0, -0.75, 7, 14, 7, 0.8);

        /**
         * One dodge type's numbers. 1.3.166 (Remnant-style rolls): {@code gap_ticks} the least ticks from one roll to the
         * next (0 = {@link #roll_gap_ticks}); {@code push_ticks} how many ticks Combat Roll's push is spread over (1 = its
         * own single push), each tick's share {@code push_decay} times the one before, same total distance.
         */
        public static class RollType {
            public double cost;
            public double regen;
            public double exhaustion_delay;
            public double distance;
            public int invulnerable_ticks;
            public int gap_ticks = 0;
            public int push_ticks = 1;
            public double push_decay = 1.0;

            public RollType() {
            }

            RollType(double cost, double regen, double exhaustionDelay, double distance, int invulnerableTicks,
                     int gapTicks, int pushTicks, double pushDecay) {
                this.cost = cost;
                this.regen = regen;
                this.exhaustion_delay = exhaustionDelay;
                this.distance = distance;
                this.invulnerable_ticks = invulnerableTicks;
                this.gap_ticks = gapTicks;
                this.push_ticks = pushTicks;
                this.push_decay = pushDecay;
            }

            /** The least ticks between rolls of this type. */
            public int gap(int fallback) {
                return gap_ticks > 0 ? gap_ticks : fallback;
            }
        }
    }

    /**
     * The tutorial ({@code docs/PLAN-tutorial.md}): first-time players are put into its room, alone in their own phase
     * and busy (locked out of teleports, guilds, rewards and spending) until the guide runs {@code /eden tutorial
     * finish}. Re-read on /reload.
     */
    public static class Tutorial {
        /** Put first-time players (no play time yet) into the tutorial. */
        public boolean enabled = true;
        /** The tutorial's dimension. */
        public String dimension = "yggdrasil:tutorial_dim";
        /** Where they arrive: "x y z" or "x y z yaw pitch"; empty = the dimension's spawn point. */
        public String spawn = "";
        /** Where they go when they finish or skip. */
        public String finish_dimension = "yggdrasil:spawn_dim";
        /** "x y z" or "x y z yaw pitch" in {@link #finish_dimension}; empty = its spawn point. */
        public String finish_spot = "";
        /** Server commands when a player starts ({player} = their name). By default: Realm Keys locks every dimension but the tutorial's. */
        public List<String> commands_on_start = new ArrayList<>(List.of(
                "realmkeys player {player} lockall",
                "realmkeys player {player} unlock yggdrasil:tutorial_dim"));
        /** Server commands when they finish or skip. By default: Realm Keys opens the first worlds. */
        public List<String> commands_on_finish = new ArrayList<>(List.of(
                "realmkeys player {player} unlock yggdrasil:spawn_dim",
                "realmkeys player {player} unlock yggdrasil:dungeon_dim",
                "realmkeys player {player} unlock yggdrasil:tower_dim",
                "realmkeys player {player} unlock yggdrasil:pvp_dim",
                "realmkeys player {player} unlock minecraft:overworld"));
        /**
         * Entity types every phase sees and hears (the guide and other NPCs): ids, or a namespace ending in ':'
         * for all of a mod's.
         */
        public List<String> always_visible = new ArrayList<>(List.of("npcs_ld:npc"));
        /**
         * The hub tabs' tours: what the tab shows → the NPCs_LD dialog the help window's ▶ starts. Keys are tab names
         * (home, guild, waystones, activities, mail…; {@code guild} is for players without a guild) or tab/sub-tab:
         * {@code guild/members|recruiting|quests|level|bank} for guild members, {@code activities/duels} (Ranked PvP),
         * {@code activities/wagers} (Duels; none by default). Nothing listed = no ▶. Tours a newer Eden adds join an existing file on load; {@code ""} turns one off.
         */
        public java.util.Map<String, String> tab_tours = defaultTours();

        /** The default tours, in tab order. */
        private static java.util.Map<String, String> defaultTours() {
            java.util.Map<String, String> tours = new java.util.LinkedHashMap<>();
            tours.put("home", "config:hub/home");
            tours.put("mail", "config:hub/mail");
            tours.put("profile", "config:hub/profile");
            tours.put("wardrobe", "config:hub/wardrobe");
            tours.put("friends", "config:hub/friends");
            tours.put("party", "config:hub/party");
            tours.put("guild", "config:hub/guild");
            tours.put("guild/members", "config:hub/guild_members");
            tours.put("guild/recruiting", "config:hub/guild_recruiting");
            tours.put("guild/quests", "config:hub/guild_quests");
            tours.put("guild/level", "config:hub/guild_level");
            tours.put("guild/bank", "config:hub/guild_bank");
            tours.put("waystones", "config:hub/waystones");
            tours.put("activities", "config:hub/activities");
            tours.put("activities/duels", "config:hub/duels");
            tours.put("dailies", "config:hub/dailies");
            tours.put("kits", "config:hub/kits");
            tours.put("settings", "config:hub/settings");
            return tours;
        }
        /**
         * Blocks in the tutorial each player gets their own copy of (items, progress, a lit furnace): ids, or a
         * namespace ending in ':'. Only blocks with a block entity; keep waystones, shops and the like off this list.
         */
        public List<String> private_blocks = new ArrayList<>(List.of("potions_ld:alchemy_table", "minecraft:chest",
                "minecraft:trapped_chest", "minecraft:barrel", "minecraft:furnace", "minecraft:smoker",
                "minecraft:blast_furnace", "minecraft:brewing_stand"));
        /**
         * Blocks tutorial players can't use (right-click): block ids, or #tags. By default (owner): signs of every
         * kind, chiseled bookshelves and trapdoors.
         */
        public List<String> locked_blocks = new ArrayList<>(List.of("#minecraft:all_signs",
                "minecraft:chiseled_bookshelf", "#minecraft:trapdoors"));

        void fillMissing() {
            if (dimension == null) dimension = "yggdrasil:tutorial_dim";
            if (spawn == null) spawn = "";
            if (finish_dimension == null) finish_dimension = "yggdrasil:spawn_dim";
            if (finish_spot == null) finish_spot = "";
            if (commands_on_start == null) commands_on_start = new ArrayList<>();
            if (commands_on_finish == null) commands_on_finish = new ArrayList<>();
            if (always_visible == null) always_visible = new ArrayList<>();
            if (private_blocks == null) private_blocks = new ArrayList<>();
            if (locked_blocks == null) locked_blocks = new ArrayList<>();
            if (tab_tours == null) tab_tours = new java.util.LinkedHashMap<>();
            // A file written by an older Eden lacks the tours added since (the Kits tour, 1.1.6).
            defaultTours().forEach(tab_tours::putIfAbsent);
        }
    }

    /**
     * Hazards scale with health (docs/PLAN-hazards.md): fire, lava, poison, falls… deal at least their
     * vanilla damage, else a share of the target's health × the target's multiplier. Armor doesn't
     * reduce them; Protection enchantments and effects (Fire Resistance, Resistance…) still do.
     * Re-read on /reload.
     */
    public static class Hazards {
        public boolean enabled = true;
        /** Multipliers on the health share: players, other living things, and bosses (#falleneden:bosses, else #c:bosses). */
        public double player = 1.0;
        public double mob = 0.5;
        public double boss = 0.1;
        /**
         * A player's hazard another player caused (rules with "pvp": true — burning, freezing, lightning,
         * wither, poison) deals this much of its health share.
         */
        public double pvp = 0.5;
        /** Burning and freezing count as another player's doing while one hit the target this recently. */
        public int pvp_seconds = 5;
        /** One rule per damage type id; armor doesn't reduce these types unless the rule says {@code "armor": true}. */
        public java.util.Map<String, Rule> damage_types = defaultRules();
        /** The poison effect (its damage type, minecraft:magic, is shared with harming potions). */
        public Rule poison = Rule.current(4).pvp().notLethal();
        /**
         * Bleeding, by effect (each keeps its own tick interval): every tick deals this share instead of the effect's flat
         * damage, never less than nothing, scaled like the other hazards. {@code per_stack}: times the effect's level
         * (amplifier + 1). Spell Engine's bleed keeps its movement multiplier on top (0.5 standing to 2 running).
         * Bursts are the one-off hits: Mine Cells' at 6 stacks, Souls Weaponry's blood loss when its meter fills
         * (Souls Weaponry's bleed resistance still applies after).
         */
        public java.util.Map<String, Rule> bleed = defaultBleed();
        /**
         * Damage types that keep vanilla's damage in these dimensions (1.3.151, LeDok 2026-12-05: dungeons and raids):
         * no health share, and armor/damage reduction as vanilla (fire and lava reduced like any hit, falls not, as
         * {@code #minecraft:bypasses_armor} says). Every target there, players, mobs and bosses.
         */
        public VanillaIn vanilla_in_dimensions = new VanillaIn();
        /**
         * Remnant-style statuses for players (1.3.187, LeDok 2026-12-24, for the new season: off until then): fire is
         * Burning, wither is Bleeding, poison is Corroded. Eden deals their ticks itself, as a share of
         * {@code combat.player_base_health} (Remnant's numbers are made for 100 health); vanilla's own fire, wither and
         * poison ticks on players stop. Mobs and bosses keep the hazard rules above.
         */
        public Statuses statuses = new Statuses();

        public static class Statuses {
            public boolean enabled = false;
            /** Ticks between two status ticks (Remnant: 0.5 s). */
            public int interval_ticks = 10;
            /** A status another player caused deals this much. */
            public double pvp = 0.5;
            /** Burning (fire): 100% of base health over 10 s; every roll takes 2.86 s off; water ends it (vanilla). */
            public Status burning = new Status(10.0, 10, true);
            public double burning_roll_seconds = 2.86;
            /** Bleeding (wither): 100% of base health over 90 s; heals on a bleeding player give this share. */
            public Status bleeding = new Status(1.11, 90, true);
            public double bleeding_heal_factor = 0.5;
            /** Corroded (poison): 50% of base health over 30 s, never the last point; damage taken +10% meanwhile. */
            public Status corroded = new Status(1.67, 30, false);
            public double corroded_damage_taken = 0.10;
            /**
             * Other mods' bleed effects (by effect class, subclasses too) become Bleeding on players with their duration
             * (LeDok: "add our and hide other's completely"). Souls Weaponry's blood loss gives Bleeding for
             * {@code souls_weaponry_bleed_seconds} instead of its burst.
             */
            public List<String> converted_bleed_effects = new ArrayList<>(List.of(
                    "net.spell_engine.api.effect.BleedStatusEffect", "com.mrpg_lib.effect.BleedingEffect",
                    "com.github.mim1q.minecells.effect.BleedingStatusEffect"));
            public int souls_weaponry_bleed_seconds = 30;
            /**
             * Armor on status ticks, Remnant's way: ticks x constant / (armor + constant) (Remnant 200: 100 armor = 33%
             * less; LeDok 2026-12-24: "or maybe replace 200 with 100"). 0 = armor doesn't count.
             */
            public double armor_constant = 200;
            /**
             * A status a mob caused scales with its Dungeon Difficulty level, as in Remnant: +5.85% per level above 1
             * (x1.24 at level 5, x2.11 at 20), at most {@code level_scaling_max}. Statuses other players cause don't.
             */
            public double level_scaling_per_level = 0.0585;
            public double level_scaling_max = 2.11;

            public static class Status {
                /** Percent of base health per second. */
                public double percent_per_second;
                /** The longest it lasts; getting it again adds time up to this. A higher level adds time, not damage. */
                public int max_seconds;
                public boolean lethal;

                public Status() {
                }

                Status(double percentPerSecond, int maxSeconds, boolean lethal) {
                    this.percent_per_second = percentPerSecond;
                    this.max_seconds = maxSeconds;
                    this.lethal = lethal;
                }
            }

            void fillMissing() {
                Statuses defaults = new Statuses();
                if (burning == null) burning = defaults.burning;
                if (bleeding == null) bleeding = defaults.bleeding;
                if (corroded == null) corroded = defaults.corroded;
                if (converted_bleed_effects == null) converted_bleed_effects = defaults.converted_bleed_effects;
            }
        }

        public static class VanillaIn {
            public List<String> dimensions = new ArrayList<>(List.of("yggdrasil:dungeon_dim", "yggdrasil:raid_dim"));
            public List<String> damage_types = new ArrayList<>(List.of("minecraft:lava", "minecraft:in_fire",
                    "minecraft:on_fire", "minecraft:campfire", "minecraft:hot_floor", "minecraft:fall"));
        }

        /**
         * Percentages of the target's max, current and missing health (added up), or of max health
         * per point of vanilla damage (falls: a point per block); {@code pvp}: halved (see {@link #pvp})
         * when another player caused it; {@code lethal}: false leaves at least 1 health.
         */
        public static class Rule {
            public double max_percent;
            public double current_percent;
            public double missing_percent;
            public double per_point_percent;
            public boolean pvp;
            public boolean lethal = true;
            /** Bleeding only: times the effect's level. */
            public boolean per_stack;
            /**
             * Damage types only (1.3.123): armor, armor toughness and {@code eden_ld:damage_reduction} reduce this hazard
             * like an ordinary hit, also for types vanilla lets through armor (falls). False: they leave it alone, as
             * before. Enchantment protection (Feather Falling, Fire Protection) applies either way.
             */
            public boolean armor;

            static Rule max(double percent) {
                Rule rule = new Rule();
                rule.max_percent = percent;
                return rule;
            }

            static Rule current(double percent) {
                Rule rule = new Rule();
                rule.current_percent = percent;
                return rule;
            }

            static Rule perPoint(double percent) {
                Rule rule = new Rule();
                rule.per_point_percent = percent;
                return rule;
            }

            Rule missing(double percent) {
                missing_percent = percent;
                return this;
            }

            Rule pvp() {
                pvp = true;
                return this;
            }

            Rule notLethal() {
                lethal = false;
                return this;
            }

            Rule perStack() {
                per_stack = true;
                return this;
            }

            Rule armor() {
                armor = true;
                return this;
            }
        }

        /** A file without the rules or poison gets the defaults. */
        void fillMissing() {
            if (damage_types == null) damage_types = defaultRules();
            if (poison == null) poison = Rule.current(4).pvp().notLethal();
            if (bleed == null) bleed = defaultBleed();
            if (vanilla_in_dimensions == null) vanilla_in_dimensions = new VanillaIn();
            if (vanilla_in_dimensions.dimensions == null) vanilla_in_dimensions.dimensions = new ArrayList<>();
            if (vanilla_in_dimensions.damage_types == null) vanilla_in_dimensions.damage_types = new ArrayList<>();
            if (statuses == null) statuses = new Statuses();
            statuses.fillMissing();
        }

        /** Proposed start (MCP eden, 2026-11-09): 1% of max health per stack per tick for Spell Engine's bleed. */
        private static java.util.Map<String, Rule> defaultBleed() {
            java.util.Map<String, Rule> rules = new java.util.LinkedHashMap<>();
            // Every 25 ticks, times the movement multiplier: 0.5-2% per stack.
            rules.put("spell_engine:bleed", Rule.max(1.0).perStack().pvp());
            // mrpg_lib (deprecated effect): every 40 ticks at level 1, 20 from level 2.
            rules.put("mrpg_lib:bleeding", Rule.max(1.0).perStack().pvp());
            // Mine Cells: every 20 ticks at level 1, faster with stacks (5 at most); the burst at 6 stacks.
            rules.put("minecells:bleeding", Rule.max(0.5).pvp());
            rules.put("minecells:bleeding_burst", Rule.max(6.0).pvp());
            // Souls Weaponry's blood loss (was 6 + 10% of max health).
            rules.put("soulsweaponry:bleed_burst", Rule.max(10.0).pvp());
            return rules;
        }

        private static java.util.Map<String, Rule> defaultRules() {
            java.util.Map<String, Rule> rules = new java.util.LinkedHashMap<>();
            rules.put("minecraft:lava", Rule.max(5));
            rules.put("minecraft:in_fire", Rule.max(1.5));
            rules.put("minecraft:campfire", Rule.max(1.5));
            rules.put("minecraft:hot_floor", Rule.max(1.5));
            rules.put("minecraft:on_fire", Rule.max(1.5).pvp());
            rules.put("minecraft:freeze", Rule.max(3).pvp());
            rules.put("minecraft:drown", Rule.max(5));
            rules.put("minecraft:in_wall", Rule.max(4));
            rules.put("minecraft:cramming", Rule.max(4));
            rules.put("minecraft:starve", Rule.max(4));
            rules.put("minecraft:out_of_world", Rule.max(10));
            rules.put("minecraft:outside_border", Rule.perPoint(1));
            rules.put("minecraft:cactus", Rule.max(1));
            rules.put("minecraft:sweet_berry_bush", Rule.max(1));
            rules.put("minecraft:lightning_bolt", Rule.max(15).pvp());
            // LeDok 2026-11-19: armor and damage reduction soften falls (spell launches in duels).
            rules.put("minecraft:fall", Rule.perPoint(3.5).armor());
            rules.put("minecraft:fly_into_wall", Rule.perPoint(3.5));
            rules.put("minecraft:stalagmite", Rule.perPoint(3.5));
            rules.put("minecraft:wither", Rule.max(1).missing(4).pvp());
            // Other mods' terrain: thorny plants as cactus, hot things as fire, Create's lava fan as lava.
            rules.put("biomesoplenty:bramble", Rule.max(1));
            rules.put("biomesoplenty:fumarole", Rule.max(1.5));
            rules.put("farmersdelight:stove_burn", Rule.max(1.5));
            rules.put("frightsdelight:soul_berry_bush", Rule.max(1));
            rules.put("frightsdelight:wither_berry_bush", Rule.max(1));
            rules.put("ubesdelight:kalan_burn", Rule.max(1.5));
            rules.put("yungscavebiomes:prickly_vines", Rule.max(1));
            rules.put("create:fan_fire", Rule.max(1.5));
            rules.put("create:fan_lava", Rule.max(5));
            // Yggdrasil Origins' water curse (Eden's own damage type, every 20 ticks in water or rain): as drowning.
            rules.put("eden_ld:water_curse", Rule.max(5));
            return rules;
        }
    }

    /** No HTML escaping (audit L-25): it rewrote {@code &}, {@code <}, {@code >}, {@code '} in hand-edited files at every start. */
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    /**
     * Everything Eden_LD reads lives in {@code config/eden_ld/}: one file per section of this
     * class, named after it ({@code chat.json}, {@code hub.json}, {@code tab_list.json}, …), next
     * to emoji.json, daily_quests/ and lang/. A missing file or setting gets its default (and is
     * written back); an unreadable file keeps its defaults and says so in the log, and is left
     * untouched on disk so the admin can fix it.
     */
    private static final Path FOLDER = FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID);
    /** Where all sections used to be; no longer read. */
    private static final Path OLD_FILE = FOLDER.resolve(EdenLD.MOD_ID + ".json");
    /** The commands section as last read well (review finding 6 follow-up), used when commands.json can't be read. */
    private static final String COMMANDS_LAST_GOOD = "commands.json.last-good";

    /**
     * Sections whose file exists but couldn't be parsed at load (review finding 6): {@link #save()} skips them, so one
     * typo no longer overwrites a hand-tuned file (Discord token, op-only list…) with defaults. A section leaves this set
     * once its file reads again (/reload) or staff save it on purpose (then the bad file is kept as a backup first).
     * Not a public field, so {@link #sections()} doesn't see it.
     */
    private final transient java.util.Set<String> unreadable = new java.util.HashSet<>();

    /**
     * Whether a section's file couldn't be parsed at load (its defaults are in use): for settings where a default would
     * do harm (the wardrobe folder: a default path would start everyone empty and sell looks twice).
     */
    public boolean isUnreadable(String section) {
        return unreadable.contains(section);
    }

    public static EdenConfig load() {
        EdenConfig config = new EdenConfig();
        if (Files.exists(OLD_FILE)) {
            EdenLD.LOGGER.warn("[Config] config/eden_ld/eden_ld.json is no longer read: settings now live in one file "
                    + "per section (chat.json, hub.json, …) in the same folder. Copy what you changed there, then delete it.");
        }
        for (java.lang.reflect.Field field : sections()) {
            Path file = FOLDER.resolve(field.getName() + ".json");
            if (!Files.exists(file)) {
                continue;
            }
            try {
                field.set(config, read(file, field.getType(), field.get(config)));
            } catch (Exception e) {
                config.unreadable.add(field.getName());
                EdenLD.LOGGER.error("[Config] Can't read {}, using its defaults until it is fixed; the file is left "
                        + "as it is (not rewritten).", file.getFileName(), e);
                if (field.getName().equals("commands")) {
                    config.commands = lastGoodCommands();
                }
            }
        }
        if (config.chat.discord_bot_token == null) config.chat.discord_bot_token = "";
        if (config.chat.discord_guild_id == null) config.chat.discord_guild_id = "";
        if (config.chat.role_icons == null) config.chat.role_icons = new ArrayList<>();
        if (config.wardrobe.title_attributes == null) config.wardrobe.title_attributes = new ArrayList<>();
        if (config.dailies.bonus == null) config.dailies.bonus = new Dailies.Bonus();
        if (config.hub.guild_tab_costs == null) config.hub.guild_tab_costs = new ArrayList<>();
        if (config.hub.guild_member_upgrade_costs == null) config.hub.guild_member_upgrade_costs = new ArrayList<>();
        if (config.hub.guild_claim_upgrade_costs == null) config.hub.guild_claim_upgrade_costs = new ArrayList<>();
        if (config.guilds.level_xp == null) config.guilds.level_xp = new ArrayList<>();
        if (config.guilds.level_perks == null) config.guilds.level_perks = new ArrayList<>();
        if (config.guilds.weekly_reset_day == null) config.guilds.weekly_reset_day = "MONDAY";
        if (config.dailies.reroll_costs == null) config.dailies.reroll_costs = new ArrayList<>();
        if (config.flight.flight_disabled_dimensions == null) config.flight.flight_disabled_dimensions = new ArrayList<>();
        if (config.flight.boost_disabled_dimensions == null) config.flight.boost_disabled_dimensions = new ArrayList<>();
        if (config.tab_list.header == null) config.tab_list.header = new ArrayList<>();
        if (config.tab_list.footer == null) config.tab_list.footer = new ArrayList<>();
        if (config.commands.op_only == null) config.commands.op_only = new ArrayList<>();
        if (config.commands.busy_blocked == null) config.commands.busy_blocked = new ArrayList<>();
        if (config.combat.pvp_regen == null) config.combat.pvp_regen = new Combat.PvpRegen();
        if (config.combat.combat_regen == null) config.combat.combat_regen = new Combat.CombatRegen();
        if (config.combat.pvp_damage_full_dimensions == null) {
            config.combat.pvp_damage_full_dimensions = new Combat().pvp_damage_full_dimensions;
        }
        if (config.combat.combat_regen.ignore_damage_types == null) config.combat.combat_regen.ignore_damage_types = new java.util.ArrayList<>();
        if (config.combat.grey_health == null) config.combat.grey_health = new Combat.GreyHealthConfig();
        config.combat.grey_health.fillMissing();
        config.hazards.fillMissing();
        config.tutorial.fillMissing();
        config.chat_system_only.fillMissing();
        config.rental.fillMissing();
        config.save();
        if (!config.unreadable.contains("commands")) {
            config.saveLastGoodCommands();
        }
        return config;
    }

    /**
     * The commands section from {@code commands.json.last-good}, for a commands.json that can't be read (review finding
     * 6 follow-up): its defaults would unlock every command the owner had made op-only, so the copy saved after the last
     * good read is used instead. Defaults only when that copy is missing or unreadable too.
     */
    private static Commands lastGoodCommands() {
        Path file = FOLDER.resolve(COMMANDS_LAST_GOOD);
        try {
            Commands section = Files.exists(file) ? read(file, Commands.class, new Commands()) : null;
            if (section != null) {
                if (section.op_only == null) section.op_only = new ArrayList<>();
                if (section.busy_blocked == null) section.busy_blocked = new ArrayList<>();
                EdenLD.LOGGER.error("[Config] commands.json can't be read: using {} (the op-only list as last read) "
                        + "until commands.json is fixed.", COMMANDS_LAST_GOOD);
                return section;
            }
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Config] Can't read {} either.", COMMANDS_LAST_GOOD, e);
        }
        EdenLD.LOGGER.error("[Config] commands.json can't be read and there is no usable {}: the op-only list is back to "
                + "its defaults, so commands locked there may be usable by everyone until commands.json is fixed.",
                COMMANDS_LAST_GOOD);
        return new Commands();
    }

    /** Copies the commands section as read now to {@code commands.json.last-good} (see {@link #lastGoodCommands}). */
    private void saveLastGoodCommands() {
        try {
            Files.createDirectories(FOLDER);
            write(FOLDER.resolve(COMMANDS_LAST_GOOD), GSON.toJson(commands));
        } catch (IOException e) {
            EdenLD.LOGGER.error("[Config] Failed to save {}.", COMMANDS_LAST_GOOD, e);
        }
    }

    /** Re-reads {@code commands.json} into this config (the op-only list follows /reload). */
    public void reloadCommands() {
        Path file = FOLDER.resolve("commands.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Commands section = read(file, Commands.class, new Commands());
            if (section != null) {
                if (section.op_only == null) {
                    section.op_only = new ArrayList<>();
                }
                if (section.busy_blocked == null) {
                    section.busy_blocked = new ArrayList<>();
                }
                commands = section;
                unreadable.remove("commands");
                saveLastGoodCommands();
            }
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Config] Can't read {}, keeping the previous list.", file.getFileName(), e);
        }
    }

    /** Re-reads {@code tutorial.json} (on /reload). */
    public void reloadTutorial() {
        Path file = FOLDER.resolve("tutorial.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Tutorial section = read(file, Tutorial.class, new Tutorial());
            if (section != null) {
                section.fillMissing();
                tutorial = section;
                unreadable.remove("tutorial");
            }
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Config] Can't read {}, keeping the previous values.", file.getFileName(), e);
        }
    }

    /** combat.json again (on /reload): balance numbers (rolls, damage reduction, Haste…) change without a restart. */
    public void reloadCombat() {
        Path file = FOLDER.resolve("combat.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Combat section = read(file, Combat.class, new Combat());
            if (section != null) {
                Combat defaults = new Combat();
                if (section.stealth_effects == null) section.stealth_effects = defaults.stealth_effects;
                if (section.damage_reduction_exempt == null) section.damage_reduction_exempt = defaults.damage_reduction_exempt;
                if (section.damage_reduction_applies_to == null) {
                    section.damage_reduction_applies_to = defaults.damage_reduction_applies_to;
                }
                if (section.roll_fast == null) section.roll_fast = defaults.roll_fast;
                if (section.roll_medium == null) section.roll_medium = defaults.roll_medium;
                if (section.roll_heavy == null) section.roll_heavy = defaults.roll_heavy;
                if (section.pvp_regen == null) section.pvp_regen = defaults.pvp_regen;
                if (section.combat_regen == null) section.combat_regen = defaults.combat_regen;
                if (section.pvp_damage_full_dimensions == null) section.pvp_damage_full_dimensions = defaults.pvp_damage_full_dimensions;
                if (section.combat_regen.ignore_damage_types == null) section.combat_regen.ignore_damage_types = new java.util.ArrayList<>();
                if (section.grey_health == null) section.grey_health = defaults.grey_health;
                section.grey_health.fillMissing();
                combat = section;
                unreadable.remove("combat");
                EdenLD.LOGGER.info("[Config] combat.json reloaded.");
            }
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Config] Can't read {}, keeping the previous values.", file.getFileName(), e);
        }
    }

    /**
     * Re-reads {@code client_check.json} (on /reload, 1.3.182): staff can put {@code min_pack_version} back to 0 without
     * a restart when players are turned away wrongly. Joins from then on use the new number.
     */
    public void reloadClientCheck() {
        Path file = FOLDER.resolve("client_check.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            ClientCheck section = read(file, ClientCheck.class, new ClientCheck());
            if (section != null) {
                client_check = section;
                unreadable.remove("client_check");
                EdenLD.LOGGER.info("[Config] client_check.json reloaded: min_pack_version {}.", section.min_pack_version);
            }
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Config] Can't read {}, keeping the previous values.", file.getFileName(), e);
        }
    }

    /** Re-reads {@code hazards.json} (the values follow /reload). */
    public void reloadHazards() {
        Path file = FOLDER.resolve("hazards.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Hazards section = read(file, Hazards.class, new Hazards());
            if (section != null) {
                section.fillMissing();
                hazards = section;
                unreadable.remove("hazards");
            }
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Config] Can't read {}, keeping the previous values.", file.getFileName(), e);
        }
    }

    /** Re-reads {@code chat_system_only.json} (on /reload; ChatChannels sends it to everyone online). */
    public void reloadSystemOnly() {
        Path file = FOLDER.resolve("chat_system_only.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            SystemOnly section = read(file, SystemOnly.class, new SystemOnly());
            if (section != null) {
                section.fillMissing();
                chat_system_only = section;
                unreadable.remove("chat_system_only");
            }
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Config] Can't read {}, keeping the previous lists.", file.getFileName(), e);
        }
    }

    /** Writes {@code commands.json} only (the Moderation window edits the op-only list). */
    public void saveCommands() {
        saveSection("commands", commands);
    }

    /** Writes {@code flight.json} only (Moderation → World settings edits the flight lists). */
    public void saveFlight() {
        saveSection("flight", flight);
    }

    /**
     * A section staff changed on purpose. If its file couldn't be read at load, the bad file is kept as
     * {@code <name>.json.broken-<millis>} first (review finding 6), so whatever else was in it can still be copied back.
     */
    private void saveSection(String name, Object section) {
        try {
            Files.createDirectories(FOLDER);
            Path file = FOLDER.resolve(name + ".json");
            if (unreadable.remove(name) && Files.exists(file)) {
                Path backup = FOLDER.resolve(name + ".json.broken-" + System.currentTimeMillis());
                Files.copy(file, backup);
                EdenLD.LOGGER.warn("[Config] {} couldn't be read at startup; kept it as {} before saving the new values.",
                        file.getFileName(), backup.getFileName());
            }
            write(file, GSON.toJson(section));
            if (name.equals("commands")) {
                saveLastGoodCommands();
            }
        } catch (IOException e) {
            EdenLD.LOGGER.error("[Config] Failed to save {}.json.", name, e);
        }
    }

    /**
     * Writes every section to its file (new settings appear with their defaults) — except sections whose file couldn't be
     * parsed at load (review finding 6): those keep the admin's file untouched instead of being reset to defaults.
     */
    public void save() {
        try {
            Files.createDirectories(FOLDER);
            for (java.lang.reflect.Field field : sections()) {
                if (unreadable.contains(field.getName())) {
                    EdenLD.LOGGER.warn("[Config] Not rewriting {}.json: it couldn't be read. Fix it and restart.",
                            field.getName());
                    continue;
                }
                write(FOLDER.resolve(field.getName() + ".json"), GSON.toJson(field.get(this)));
            }
        } catch (IOException | IllegalAccessException e) {
            EdenLD.LOGGER.error("[Config] Failed to save config.", e);
        }
    }

    /**
     * Writes through a temp file and an atomic rename (review finding 6), so a crash or full disk mid-write never leaves a
     * half-written config (which the next start couldn't parse).
     */
    private static void write(Path file, String json) throws IOException {
        ConfigFiles.write(file, json);
    }

    /**
     * One section's file, read the way every load and /reload reads it:
     * <ul>
     *   <li>a blank file is unreadable (audit M-7: Gson made it null, so the section silently took its defaults and
     *       they were written over the file, and over {@code commands.json.last-good});</li>
     *   <li>the file's JSON is laid over {@code defaults} (audit M-12): Gson builds a nested settings object with its
     *       own constructor, so a {@code roll_fast} block written before 1.3.166 got {@code gap_ticks 0} instead of the
     *       new defaults. Keys missing from a nested settings object, and keys set to {@code null} (audit L-25: the
     *       same null fix-ups for load and /reload), take the default's value; maps and lists come from the file as
     *       they are;</li>
     *   <li>null elements of every list and map (a trailing comma in {@code ["x", ]}) are dropped (audit M-13), so
     *       they can't crash a startup or reload, or reach {@code commands.json.last-good}.</li>
     * </ul>
     */
    private static <T> T read(Path file, Class<T> type, @org.jetbrains.annotations.Nullable Object defaults)
            throws IOException, ReflectiveOperationException {
        JsonElement json = JsonParser.parseString(ConfigFiles.readNonBlank(file));
        if (!json.isJsonObject()) {
            throw new JsonParseException(file.getFileName() + " is not a JSON object");
        }
        JsonObject merged = json.getAsJsonObject();
        if (defaults != null) {
            JsonElement tree = GSON.toJsonTree(defaults);
            if (tree.isJsonObject()) {
                overDefaults(merged, tree.getAsJsonObject(), type);
            }
        }
        T section = GSON.fromJson(merged, type);
        if (section == null) {
            throw new JsonParseException(file.getFileName() + " has no settings");
        }
        dropNulls(section);
        if (section instanceof Commands commands) {
            commands.dropBlank();
        }
        return section;
    }

    /** Fills {@code file} in place from {@code defaults}: missing or null keys, and nested settings objects key by key. */
    private static void overDefaults(JsonObject file, JsonObject defaults, Class<?> type) {
        for (java.util.Map.Entry<String, JsonElement> entry : defaults.entrySet()) {
            JsonElement mine = file.get(entry.getKey());
            if (mine == null || mine.isJsonNull()) {
                file.add(entry.getKey(), entry.getValue().deepCopy());
                continue;
            }
            java.lang.reflect.Field field = settingsField(type, entry.getKey());
            if (field != null && isSettingsClass(field.getType()) && mine.isJsonObject()
                    && entry.getValue().isJsonObject()) {
                overDefaults(mine.getAsJsonObject(), entry.getValue().getAsJsonObject(), field.getType());
            }
        }
    }

    /** A settings class of this file (not a map, list, string or number): its JSON is merged key by key. */
    private static boolean isSettingsClass(Class<?> type) {
        return !type.isPrimitive() && !type.isEnum() && type.getName().startsWith(EdenConfig.class.getName() + "$");
    }

    @org.jetbrains.annotations.Nullable
    private static java.lang.reflect.Field settingsField(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field field = c.getDeclaredField(name);
                int modifiers = field.getModifiers();
                return java.lang.reflect.Modifier.isStatic(modifiers) || java.lang.reflect.Modifier.isTransient(modifiers)
                        ? null : field;
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    /** Drops null elements of every list and null values of every map in a settings object, nested ones too (M-13). */
    private static void dropNulls(Object settings) throws IllegalAccessException {
        for (Class<?> c = settings.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                int modifiers = field.getModifiers();
                if (java.lang.reflect.Modifier.isStatic(modifiers) || java.lang.reflect.Modifier.isTransient(modifiers)
                        || !java.lang.reflect.Modifier.isPublic(modifiers)) {
                    continue;
                }
                Object value = field.get(settings);
                if (value instanceof List<?> list) {
                    if (list.stream().anyMatch(java.util.Objects::isNull)) {
                        List<Object> kept = new ArrayList<>(list);
                        kept.removeIf(java.util.Objects::isNull);
                        field.set(settings, kept);
                        list = kept;
                    }
                    for (Object element : list) {
                        if (isSettingsClass(element.getClass())) {
                            dropNulls(element);
                        }
                    }
                } else if (value instanceof java.util.Map<?, ?> map) {
                    if (map.entrySet().stream().anyMatch(e -> e.getKey() == null || e.getValue() == null)) {
                        java.util.Map<Object, Object> kept = new java.util.LinkedHashMap<>(map);
                        kept.entrySet().removeIf(e -> e.getKey() == null || e.getValue() == null);
                        field.set(settings, kept);
                        map = kept;
                    }
                    for (Object element : map.values()) {
                        if (isSettingsClass(element.getClass())) {
                            dropNulls(element);
                        }
                    }
                } else if (value != null && isSettingsClass(value.getClass())) {
                    dropNulls(value);
                }
            }
        }
    }

    /** The sections: this class's public instance fields (each a settings class of its own). */
    private static List<java.lang.reflect.Field> sections() {
        List<java.lang.reflect.Field> fields = new ArrayList<>();
        for (java.lang.reflect.Field field : EdenConfig.class.getFields()) {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                fields.add(field);
            }
        }
        return fields;
    }
}
