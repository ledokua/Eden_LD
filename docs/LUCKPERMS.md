# LuckPerms setup

Commands for setting up LuckPerms on the Fallen Eden server: groups, prefixes, and every
permission and meta key that Eden_LD, Economy_LD, Kits_LD, Arenas_LD and Effortless Building read. Type them in the server
console without the `/`, or in game with it.

Group names below (`default`, `prime`, `media`, `helper`, `moderator`, `admin`) are examples;
use your own.

## Basics

| Command | What it does |
| --- | --- |
| `/lp editor` | Opens the web editor (the page from your screenshot). Changes apply when you press Save and paste the command it gives you. |
| `/lp listgroups` | All groups with their weights. |
| `/lp group <group> info` | A group's parents, prefix, weight. |
| `/lp user <player> info` | A player's groups and prefix. |
| `/lp user <player> permission check <node>` | Whether a player has a node, and where it comes from. |
| `/lp user <player> meta info` | A player's meta values (the `eden_ld.*` keys below) and where they come from. |
| `/lp sync` | Reloads everything from storage (after editing files or the database by hand). |

Values with spaces go in quotes: `"&c[Admin] "`. Durations: `30d`, `12h`, `1w`, `90m`.

## 1. Groups

```
/lp creategroup prime
/lp creategroup media
/lp creategroup helper
/lp creategroup moderator
/lp creategroup admin
```

`default` already exists; every player is in it.

**Weight** decides the order: which prefix wins when a player is in several groups (see
priority below), and the tab list order (highest first).

```
/lp group default setweight 0
/lp group prime setweight 10
/lp group media setweight 20
/lp group helper setweight 50
/lp group moderator setweight 70
/lp group admin setweight 100
```

**Display name** (shown by LuckPerms and other mods, optional):

```
/lp group prime setdisplayname Prime
```

**Inheritance**: a group gets everything its parents have. A chain means each staff rank has
everything below it:

```
/lp group prime parent add default
/lp group media parent add prime
/lp group helper parent add prime
/lp group moderator parent add helper
/lp group admin parent add moderator
```

## 2. Prefix and suffix

```
/lp group <group> meta setprefix <priority> "<text>"
/lp group <group> meta setsuffix <priority> "<text>"
/lp group <group> meta removeprefix <priority>
/lp group <group> meta removesuffix <priority>
```

The **priority** number picks the winner when a player gets prefixes from several groups (the
highest one shows). Use the group's weight so the two agree.

Formatting in the text:

| Code | Result |
| --- | --- |
| `&0`–`&9`, `&a`–`&f` | the 16 standard colors |
| `&#ff8800` | any hex color |
| `&l` `&o` `&n` `&m` `&k` | bold, italic, underline, strikethrough, obfuscated |
| `&r` | back to plain |
| `<#ff8800>text</#ff8800>` | a hex color, as the TAB plugin writes it |
| `<#ffffff>text</#ffff00>` | a gradient from the first color to the second (TAB's form) |
| `<red>`, `<color:gold>` | a named color |
| `<b>` `<i>` `<u>` `<st>` `<obf>` (or `<bold>` …), `<reset>` | formatting |

Codes and tags can be mixed. A tag ends at its closing tag (`</red>`, `</b>`, or `</>` for the
last one), else at the end of the prefix. Anything that isn't a known tag stays as text. Not
supported: the Spigot form `&x&f&f&8&8&0&0`.

**End the prefix with a space** — nothing is added between it and the name. A suffix starts with
one.

```
/lp group prime meta setprefix 10 "&#e8c070&l[Prime]&r "
/lp group media meta setprefix 20 "&#b070f0[Media]&r "
/lp group helper meta setprefix 50 "&a[Helper]&r "
/lp group moderator meta setprefix 70 "&9[Mod]&r "
/lp group admin meta setprefix 100 "&c&l[Admin]&r "
/lp user LeDok meta setsuffix 100 " &b✔"
```

The prefix shows in chat, the tab list and the hub's player names; a change shows within a
second, no relog.

### Role icons (Eden_LD 1.3.134)

Admin, moderator, helper and Prime show a **role icon** (a Discord emoji, the role's name on hover) **instead of
the prefix**. The icons are not LuckPerms meta: they come from `config/eden_ld/chat.json` → `role_icons`, a list of
LuckPerms group → Discord emoji id + the role's name in Ukrainian and English (README → Chat). A player gets the icon
of the first listed group they are in, directly or through a parent group. The icon replaces the prefix only when
the prefix they get comes from a listed group (by where LuckPerms inherits it from); a prefix from another group
(e.g. `media`, a youtuber group) stays and shows after the icon, and a player's own prefix (`/lp user … setprefix`)
stays too. While an icon's image can't be loaded, the prefix shows alone. Moving a player in or out of a group
switches the icon within a second, like a prefix. Keep the prefixes set anyway: they are the fallback, and other mods
(placeholders, Discord bridges) may still read them.

## 3. Eden_LD meta keys

Meta is a key with a value, set per group (or per player):

```
/lp group <group> meta set <key> <value>
/lp group <group> meta unset <key>
/lp user <player> meta settemp <key> <value> <duration>
```

A player gets the value of their highest-weight group that sets the key; a value set on the
player wins over every group.

| Key | Value | Without it | What it does |
| --- | --- | --- | --- |
| `eden_ld.name_color` | a color: `#ff4040`, `&c`, `gold` | `chat.default_name_color` (`#00c8c9`) | Color of the player's name in chat, the tab list and the hub. The prefix's color doesn't carry into the name. |
| `eden_ld.chat_color` | a color | white | Color of their message text. |
| `eden_ld.silent_join` | `true` / `false` | `false` | `true`: no join/leave messages for them (staff, vanish). |
| `eden_ld.tab_weight` | a number | the group weight | Tab list order (highest first) when it should differ from the weight. |
| `eden_ld.emoji_favorites` | a number | `chat.emoji_favorites` (5) | Favorite emoji slots. Level perks and `/emojis bonus` add on top. |
| `eden_ld.sticker_favorites` | a number | `chat.sticker_favorites` (5) | Saved sticker slots. Level perks and `/emojis bonus` add on top. |
| `eden_ld.daily_free_rerolls` | a number | `dailies.free_rerolls` (1) | Free daily quest rerolls per day. Level perks and `/dailies give-rerolls` add on top. |
| `eden_ld.waystone_cooldown` | seconds | `hub.waystone_cooldown_seconds` (30) | Cooldown between hub waystone teleports; `0` = none. |
| `eden_ld.title_passive_slots` | a number (0–64) | 5 | Passive title slots (Wardrobe → Titles, 1.3.134): how many owned titles besides the shown one give their passive effects. When it drops, the extra slotted titles stay listed but stop working until it rises again. |

Examples:

```
/lp group admin meta set eden_ld.name_color #ff4040
/lp group moderator meta set eden_ld.name_color #5c9dff
/lp group prime meta set eden_ld.name_color #e8c070
/lp group prime meta set eden_ld.emoji_favorites 20
/lp group prime meta set eden_ld.sticker_favorites 20
/lp group prime meta set eden_ld.daily_free_rerolls 3
/lp group prime meta set eden_ld.waystone_cooldown 10
/lp group admin meta set eden_ld.waystone_cooldown 0
/lp group prime meta set eden_ld.title_passive_slots 10
lp group media meta set eden_ld.tab_weight 60
lp group prime meta set economy_ld.auction_max_listings 25
lp group default meta set xaero.pac_max_claims 20
lp group default meta set xaero.pac_max_forceloads 1
lp group prime meta set xaero.pac_max_claims 50
lp group prime meta set xaero.pac_max_forceloads 5
/lp group admin meta set eden_ld.silent_join true
/lp group media meta set eden_ld.tab_weight 60
```

## 4. Permission nodes

```
/lp group <group> permission set <node> true
/lp group <group> permission unset <node>
/lp user <player> permission settemp <node> true <duration>
```

`*` at the end covers everything below it: `economy_ld.admin.*`.

### Eden_LD

| Node | Without it | What it gives |
| --- | --- | --- |
| `eden_ld.emoji_picker` | ops only | The emoji picker button next to the chat box. Typing `:name:` works for everyone. |
| your emoji group nodes | — | Emoji groups in `config/eden_ld/emoji.json` with a `"permission"` (e.g. `eden_ld.emoji.cats`): only players with it see and use those emojis. |

Give the picker to everyone:

```
/lp group default permission set eden_ld.emoji_picker true
```

**Admin commands.** Unset, OPs have them (the console always does); set to `true` a group gets
them without OP, set to `false` an OP loses them. Changes apply live.

| Node | Commands |
| --- | --- |
| `eden_ld.admin.themes` | `/hub theme unlock\|lock` (a player name or uuid, offline too, or a selector), the Moderation window's Customization → Hub themes tab, and the player page's Unlocks tab |
| `eden_ld.admin.backgrounds` | `/hub background unlock\|lock`, the Moderation window's Customization → Backgrounds tab and the Unlocks tab |
| `eden_ld.admin.emojis` | `/emojis reload`, `/emojis bonus …`, the Emojis tab and Server → Reload emojis |
| `eden_ld.admin.dailies` | `/dailies give-rerolls`, `/dailies reset`, and the Dailies tab |
| `eden_ld.admin.dungeons` | `/activities complete\|reset\|level`, and the Activities tab of the Moderation player page |
| `eden_ld.admin.guilds` | `/guild-admin list\|disband\|xp\|quests`, and the Guilds section (every guild's overview, members, bank, quest boards and staff log; rename, retag, recolor, ranks, kick, leadership, guild XP, new quests, bank LC, freezing the bank, disband) |
| `eden_ld.admin.parties` | `/party-admin list\|disband`, and the Parties section |
| `eden_ld.admin.commands` | `/eden commands dump` (every command and the level it needs, to a file), and Server → the op-only command list |
| `eden_ld.admin.mail` | the Moderation window's mail composer, and your own mail's log and recall |
| `eden_ld.admin.mail.log` | everyone's mail in the log, and recalling any of it |
| `eden_ld.admin.announcements` | `/eden announce list\|send\|next\|reload` (1.3.153): the [server tips](../README.md#server-tips) in the Global chat. Commands only: alone it doesn't open the Moderation window. Admins |
| `eden_ld.admin.news` | the Moderation window's News section (publishing the Home tab's news) |
| `eden_ld.admin.punish.log` | the Moderation window's Punishments log (everyone's BanHammer punishments) |
| `eden_ld.admin.world` | Moderation → World settings, `/eden gamerule`, `/eden pvp`, `/eden difficulty` (a dimension's own gamerules, PvP mode, difficulty and border; the server-wide gamerules), `/eden pvp player` (players' own PvP switch, no cooldown), and since 1.3.140 the player page's **PvP** line (their switch and where they are the world's mode; **Turn on / off**, offline too, audited as `pvp.on\|off`). The line is on the player page, so it also needs one of the nodes that open the **Players** section (a BanHammer punish node, see "Punishing" below, or `eden_ld.admin.backgrounds`, `.themes`, `.dailies`, `.dungeons` or `.emojis`) |
| `eden_ld.admin.tutorial` | `/eden tutorial start\|finish\|status` (the guide runs `finish` from the console), and since 1.3.140 the player page's **Tutorial** line (done / in progress / not started; **Start** / **Finish** for online players, audited as `tutorial.start\|finish`). The line is on the player page, so it also needs one of the nodes that open the **Players** section (a BanHammer punish node, see "Punishing" below, or `eden_ld.admin.backgrounds`, `.themes`, `.dailies`, `.dungeons` or `.emojis`) |
| `eden_ld.tutorial.enter` | Go into the tutorial dimension without being in the tutorial (waystones, `/tp`, portals); since 1.3.156. Ops and spectators always may |
| `eden_ld.admin.reports` | Moderation → Reports (players' own reports, complaints and ideas from the hub's «Звернення» tab, and other mods' reports and suggestions): status, reply, `/hub reports`, and the chat lines about new and open ones; since 1.3.139 also a report's **Promise** (set, edit, done, remove); since 1.3.141 **Merge into…** (duplicates), **Close selected** (up to 50 at once) and the case's OPAC land-owner line, with no extra node. **Reward** (a mail linked to the report) needs `eden_ld.admin.mail` as well |
| `eden_ld.admin.reports.self` | With `eden_ld.admin.reports`: see and handle complaints **about yourself** (1.3.170, audit M-9). Without it a staff member who is a complaint's target gets no chat line or toast about it, doesn't see it in the Reports list, counts or player pages, and can't open, change, merge, bulk-close or punish from it. **Off unless set** (ops too); give it only to the owner, if anyone |
| `eden_ld.admin.poll` | Polls for every online player: `/poll start <seconds> "question" [answers]`, `/poll stop`, and Moderation → Polls (who voted what) |
| `eden_ld.report.submit` | Not an admin node: filing from the hub's «Звернення» tab and `/report`. **On for everyone unless set to false** (take it away from a player who abuses it) |
| `eden_ld.admin.titles` | `/eden title give\|take\|list\|set\|grants apply` (wardrobe titles, 1.3.134: give and take titles, offline players and names never seen too, and apply the grant lists in `eden_ld_wardrobe/grants/`). Since 1.3.140 also the player page's **Titles** tab (owned titles, shown title, passive slots; Give / Take / Show, offline players too, each audited as `title.give\|take\|set`). An add-on to the Players section: alone it doesn't open the Moderation window |
| `eden_ld.admin.rental` | The player page's **Rental** line (1.3.140): whether the player has a rental build running (session, kit, a stash left over from a restart) and **End** (as `/eden rental end`: rental items removed, their own items back; an offline renter gets them at the next login), audited as `rental.end`. Without it the line is hidden and the server refuses. Alone it doesn't open the Moderation window. Moderators and admins |
| `eden_ld.admin.guild_chat` | Moderation → Guilds → Chat: reading a guild's stored chat (with `eden_ld.admin.guilds`; without it the sub-tab is hidden) |
| `eden_ld.admin.teleport` | Staff teleports (1.3.138): Moderation → Reports' **TP** to where a report's reporter or target was when it was filed, and the player page's teleport buttons. Before 1.3.138 report TP came with `eden_ld.admin.reports`; now it needs this node, so **give it to the helper group** (below) or helpers lose TP. Without it the TP buttons are hidden and the server refuses the action. Alone it doesn't open the Moderation window. Every teleport is written to the staff audit |
| `eden_ld.admin.audit` | Moderation → Staff log for **everyone** (1.3.139): every staff member's audited actions and the Who menu. Without it the Staff log shows only your own actions (anyone who can open the Moderation window has that). Checked on the server for every request. Alone it opens the Moderation window on the Staff log. Give it to admins only (it's in `eden_ld.admin.*`) |
| `eden_ld.admin.staffchat` | Staff chat (1.3.140): `/s <message>` to every online player with this node (tagged [STAFF] / [ПЕРСОНАЛ]), `/s` alone toggles your typed chat into it, and receiving its lines. Not kept for complaints, never sent to Discord, not in the staff audit. Alone it doesn't open the Moderation window. Helpers and up |
| `eden_ld.admin.vanish` | `/vanish` (1.3.140): hidden from everyone without this node (entity, tab list, join/leave lines, server list, Eden's online lists), and **seeing** vanished staff (marked "[vanished]" in the tab list). Kept across a relog; on and off are audited (`vanish.on` / `vanish.off`). Taking the node from a vanished player makes them visible. Alone it doesn't open the Moderation window. Moderators and admins |
| `eden_ld.admin.*` | all of the above |

```
/lp group admin permission set eden_ld.admin.* true
/lp group moderator permission set eden_ld.admin.guilds true
/lp group moderator permission set eden_ld.admin.parties true
/lp group moderator permission set eden_ld.admin.titles true
/lp group moderator permission set eden_ld.admin.tutorial true
/lp group moderator permission set eden_ld.admin.rental true
/lp group helper permission set eden_ld.admin.dailies true
/lp group helper permission set eden_ld.admin.teleport true
/lp group helper permission set eden_ld.admin.staffchat true
/lp group moderator permission set eden_ld.admin.vanish true
```

**`/duty`** (1.3.140) needs no node of its own: anyone who can open the Moderation window may use it. On-duty
staff idle for more than 10 minutes don't count, so a forgotten `/duty` doesn't silence the others.

Taking `eden_ld.admin.staffchat` from someone with `/s` toggled on switches the toggle off with a notice; their next
typed line is never sent publicly by mistake. Taking `eden_ld.admin.vanish` from a vanished player makes them visible,
and they stop seeing other vanished staff at once.

**Player page tool buttons** (1.3.138) run the other mod's command as you, so they need that mod's own nodes:
**Inventory** / **Ender chest** need InvView's `invview.command.root` plus `invview.command.inv` /
`invview.command.echest`; **Deaths** needs DeathsHelper_LD's `deathshelper_ld.view` (falls back to op level 4);
**Ledger 24h** (1.3.141) needs Ledger's `ledger.commands.root` and `ledger.commands.search` (fall back to op level 3).
Without them the button is hidden.

```
/lp group moderator permission set invview.command.root true
/lp group moderator permission set invview.command.inv true
/lp group moderator permission set invview.command.echest true
/lp group moderator permission set deathshelper_ld.view true
/lp group moderator permission set ledger.commands.root true
/lp group moderator permission set ledger.commands.search true
```

The player page's read-only **Economy** tab (1.3.141: balance, transaction log, mailbox) needs Economy_LD's
`economy_ld.admin.history` (what `/ecoadmin history` needs; unset, OPs of level 2 have it) and
`economy_ld.balance.others`, the node the summary's LC line uses (unset, everyone has it). Grant `history` to the
staff groups that should read players' transactions and mail:

```
/lp group moderator permission set economy_ld.admin.history true
```

**Staff audit** (1.3.138). Every staff action taken in the Moderation window or with `/poll` — punishments and
lifts, report status, replies, notes, assignment and TP, guild staff actions and disbands, staff mail sent and
recalled, polls started and stopped, theme/background unlocks, dailies rerolls and resets, emoji bonus grants and
clears, party disbands, activity admin actions, the op-only command list — is appended to
`eden_ld_staff_audit/YYYY-MM.jsonl` in the server root (beside `eden_ld_wardrobe/`, outside `world/`, so a season wipe
keeps it; UTC months, one JSON object per line: who, what, about whom, detail). Eden never deletes these files. The
old server-log lines stay as they were. Punishments are audited as they were asked; BanHammer's own history says
whether they went through. Since 1.3.139 each line also has `target_name` (the player's name when recorded). It is
read in game in Moderation → **Staff log**: your own entries for every staff member, everyone's with
`eden_ld.admin.audit`; the newest 2000 actions from memory, or this and last month's files on request. Since 1.3.140
the player page's Titles tab and states row are audited too (`title.*`, `tutorial.*`, `rental.end`, `pvp.on|off`;
Staff log sections Titles, Tutorial, Rental, PvP).

**Punishing** in the Moderation window's Players section uses BanHammer's own nodes — the same ones
its commands check (`banhammer.punish.ban`, `.tempban`, `.ban-ip`, `.tempban-ip`, `.mute`,
`.tempmute`, `.warn`, `.tempwarn`, `.kick`; `banhammer.unpunish.unban`, `.unban-ip`, `.unmute`,
`.unwarn`, `.pardon`). Anyone with at least one of them gets the Moderation tab with only that
section; a helper who may only mute sees only Mute.

Since 1.3.139: **Change** (lift an active punishment and issue it again, audited as `punish.change`) needs both the
lift node for its kind (`banhammer.unpunish.unmute` for a mute, …) and the node for the new one (`.mute` or
`.tempmute`, …); a helper with only `punish.*` nodes doesn't get the button. **Rule / Preset** menus and reply
**Templates** come from `config/eden_ld/moderation.json` and need no node of their own: presets show to anyone who can
punish, templates to anyone with `eden_ld.admin.reports`; a preset never lets anyone issue what their nodes don't allow.
A punishment issued or changed "for report #128" names the report (and writes its thread line) only when the staff
member also has `eden_ld.admin.reports` and the punished player is that report's target or reporter.

```
/lp group helper permission set banhammer.punish.mute true
/lp group helper permission set banhammer.punish.tempmute true
/lp group helper permission set banhammer.punish.warn true
/lp group moderator permission set banhammer.punish.* true
/lp group moderator permission set banhammer.unpunish.* true
```

### Economy_LD

Same rules as Eden's: unset, OPs have them (the console always does); `true` grants one without
OP, `false` takes it from an OP. `/balance <player>` is open to everyone until you set
`economy_ld.balance.others` to `false`. Command changes apply live.

| Node | What it gives |
| --- | --- |
| `economy_ld.balance.others` | `/balance <player>` (everyone by default); in Eden, the LC line of the Moderation player page (and, with `history`, the **Economy** tab) |
| `economy_ld.auction.remote` | `/ah` from anywhere, when `accessMode` is `"block"` (a VIP perk) |
| `economy_ld.admin.give` / `take` / `set` / `balance` / `history` | `/eco` money commands; `history` also opens Eden's **Economy** tab on the Moderation player page (transaction log and mailbox) |
| `economy_ld.admin.reload` | `/eco reload` |
| `economy_ld.admin.adminmode` | Admin mode |
| `economy_ld.admin.auction_cancel` | Cancel anyone's auction |
| `economy_ld.admin.auction_limit` | Auction limit bonus commands |
| `economy_ld.admin.shop.place` / `shop.manage` | Place and manage admin shops |
| `economy_ld.admin.*` | all admin nodes |

```
/lp group admin permission set economy_ld.admin.* true
/lp group default permission set economy_ld.balance.others false
/lp group moderator permission set economy_ld.balance.others true
/lp group prime permission set economy_ld.auction.remote true
```

Meta:

| Key | Value | Without it | What it does |
| --- | --- | --- | --- |
| `economy_ld.auction_max_listings` | a number | `auction.defaultMaxListingsPerPlayer` (10) | Active auction listings. `/ah bonus_listing_limit` grants add on top. |

```
/lp group prime meta set economy_ld.auction_max_listings 25
```

### Kits_LD

Without a node set, ops have it.

| Node | What it gives |
| --- | --- |
| `kits_ld.manage` | Every kit admin command and the kit editor |
| `kits_ld.kit.<name>` | Claiming kit `<name>` (and seeing it in `/kits`) |

```
/lp group default permission set kits_ld.kit.starter true
/lp group prime permission set kits_ld.kit.prime true
/lp group admin permission set kits_ld.manage true
```

### Arenas_LD

Meta only, no permission nodes. The perks boost a raid win, a dungeon completion and the mob
arena; per-room dungeon rewards never change.

| Key | Value | Without it | What it does |
| --- | --- | --- | --- |
| `arenas_ld.raid_loot_rolls` | a number, 1–10 | 1 | How many times the raid's per-player loot table rolls; everything is given together. |
| `arenas_ld.dungeon_loot_rolls` | a number, 1–10 | 1 | The same for the dungeon completion loot table. |
| `arenas_ld.arena_loot_rolls` | a number, 1–10 | 1 | Multiplies the player's rolls on every per-player mob-arena wave reward. Shared floor drops don't change. |
| `arenas_ld.currency_multiplier` | a decimal, 0–10 | 1.0 | Currency × this, rounded (`1.1` = +10%), after the hardcore ×2. Raid win, dungeon completion, arena end. |
| `arenas_ld.xp_multiplier` | a decimal, 0–10 | 1.0 | Skill XP × this, rounded, at the same three payouts. |

```
/lp group default meta set arenas_ld.raid_loot_rolls 2
/lp group default meta set arenas_ld.dungeon_loot_rolls 2
/lp group default meta set arenas_ld.arena_loot_rolls 2
/lp group prime meta set arenas_ld.raid_loot_rolls 3
/lp group prime meta set arenas_ld.dungeon_loot_rolls 3
/lp group prime meta set arenas_ld.arena_loot_rolls 3
/lp group prime meta set arenas_ld.currency_multiplier 1.5
/lp group prime meta set arenas_ld.xp_multiplier 1.25
```

A player who logs off before the payout still gets their perks: Arenas_LD saves each player's
values when the run starts and pays offline winners with those (LuckPerms only has online players
loaded).

### Effortless Building (4.2-ld2+)

Optional. Without LuckPerms, or for a node / key not set, the mod's own server config applies (the
"Functional Settings" screen), so nothing changes until you set something. Changes reach players
right away (the mod listens for LuckPerms updates and re-sends each player their limits); after
editing storage by hand, run `/lp sync`.

**Nodes.** Without a node set: allowed, except `break` (follows the config's "allow breaking in
survival"; creative always allowed) and `admin.config` (ops).

| Node | What it gives |
| --- | --- |
| `effortlessbuilding.use` | Using build modes at all (with `false`, the player only has vanilla placing) |
| `effortlessbuilding.mode.<mode>` | One build mode. Modes: `single`, `line`, `wall`, `floor`, `cube`, `diagonal_line`, `diagonal_wall`, `slope_floor`, `circle`, `cylinder`, `sphere` |
| `effortlessbuilding.modifier.<modifier>` | One modifier: `mirror`, `array`, `radial_mirror`. A denied modifier is skipped (no copies) |
| `effortlessbuilding.break` | Breaking blocks with build modes |
| `effortlessbuilding.replace` | Building over existing blocks (replace modes). Without it, only air and replaceable blocks (grass, water) are filled |
| `effortlessbuilding.undo` | Undo and redo |
| `effortlessbuilding.randomizer` | Building with the Randomizer Tool |
| `effortlessbuilding.tools` | Build shapes with axes, shovels and hoes (strip, path, till) |
| `effortlessbuilding.admin.config` | Editing the Functional Settings in game |

**Meta (numbers).** Separate keys for survival and creative; each replaces the config value for that
game mode. Values are clamped to the ranges shown.

| Key | Range | Config default (survival / creative) | What it limits |
| --- | --- | --- | --- |
| `effortlessbuilding.survival.max_blocks` / `.creative.max_blocks` | 1–100000 | 2000 / 50000 | Blocks per build |
| `effortlessbuilding.survival.reach` / `.creative.reach` | 1–1000 | 32 / 200 | Build-mode reach |
| `effortlessbuilding.survival.max_blocks_per_axis` / `.creative.…` | 1–1000 | 64 / 1000 | Shape size along each axis |
| `effortlessbuilding.survival.max_array_count` / `.creative.…` | 1–1000 | 64 / 256 | Copies per array modifier |
| `effortlessbuilding.survival.max_array_offset` / `.creative.…` | 1–1000 | 64 / 256 | Distance between array copies |
| `effortlessbuilding.survival.max_mirror_size` / `.creative.…` | 1–1000 | 256 / 256 | Mirror / radial mirror area |

```
# Normal players: small builds, no radial mirror, no breaking with build modes
/lp group default meta set effortlessbuilding.survival.max_blocks 500
/lp group default meta set effortlessbuilding.survival.max_array_count 8
/lp group default permission set effortlessbuilding.modifier.radial_mirror false
/lp group default permission set effortlessbuilding.break false

# Prime: bigger builds, everything allowed
/lp group prime meta set effortlessbuilding.survival.max_blocks 4000
/lp group prime meta set effortlessbuilding.survival.max_array_count 32
/lp group prime permission set effortlessbuilding.modifier.radial_mirror true
/lp group prime permission set effortlessbuilding.break true

# Staff edit the settings
/lp group admin permission set effortlessbuilding.admin.config true
```

Claims (Open Parties and Claims) always apply on top of these; LuckPerms can't let a player build
in someone else's claim.

### Open Parties and Claims

OPAC reads its own meta keys. In the server's `config/openpartiesandclaims-server.toml` set
`permissionSystem = "luck_perms"` (the pack ships `"prometheus"`), and set `maxPlayerClaims` /
`maxPlayerClaimForceloads` to the normal players' values — they apply to anyone without the meta.
Eden's level perk (+5 claims every 10 levels) adds on top of either.

| Key | What it does |
| --- | --- |
| `xaero.pac_max_claims` | Claimed chunks, replaces `maxPlayerClaims` |
| `xaero.pac_max_forceloads` | Forceloaded chunks, replaces `maxPlayerClaimForceloads` |

```
/lp group default meta set xaero.pac_max_claims 20
/lp group default meta set xaero.pac_max_forceloads 1
/lp group prime meta set xaero.pac_max_claims 50
/lp group prime meta set xaero.pac_max_forceloads 5
```

OPAC can only read these while the player is online.

## 5. Players

```
/lp user <player> parent add prime                 add a group
/lp user <player> parent addtemp prime 30d         add a group for 30 days (a bought rank)
/lp user <player> parent remove prime
/lp user <player> parent set admin                 only this group (plus default)
```

**Tracks** (optional) promote along a ladder:

```
/lp createtrack staff
/lp track staff append helper
/lp track staff append moderator
/lp track staff append admin
/lp user <player> promote staff
/lp user <player> demote staff
```

## Import file

[`luckperms/eden-perms-new.json.gz`](luckperms/eden-perms-new.json.gz) holds the whole setup below as a
LuckPerms export (`eden-perms-new.json` next to it is the same, readable). Put it in the server's
`config/luckperms/` and run `lp import eden-perms-new` in the console. Import **merges**: nodes the
server already has stay, so remove old ones by hand. `lp export <name> --without-users` saves the
current setup first.

## A full setup to paste

In the server console (no `/`), one line at a time:

```
lp creategroup prime
lp creategroup media
lp creategroup helper
lp creategroup moderator
lp creategroup admin
lp group prime setweight 10
lp group media setweight 20
lp group helper setweight 50
lp group moderator setweight 70
lp group admin setweight 100
lp group prime parent add default
lp group media parent add prime
lp group helper parent add prime
lp group moderator parent add helper
lp group admin parent add moderator
lp group prime meta setprefix 10 "&#e8c070&l[Prime]&r "
lp group media meta setprefix 20 "&#b070f0[Media]&r "
lp group helper meta setprefix 50 "&a[Helper]&r "
lp group moderator meta setprefix 70 "&9[Mod]&r "
lp group admin meta setprefix 100 "&c&l[Admin]&r "
lp group prime meta set eden_ld.name_color #e8c070
lp group helper meta set eden_ld.name_color #7fd08f
lp group moderator meta set eden_ld.name_color #5c9dff
lp group admin meta set eden_ld.name_color #ff4040
lp group prime meta set eden_ld.emoji_favorites 20
lp group prime meta set eden_ld.sticker_favorites 20
lp group prime meta set eden_ld.daily_free_rerolls 3
lp group prime meta set eden_ld.waystone_cooldown 10
lp group admin meta set eden_ld.waystone_cooldown 0
lp group prime meta set eden_ld.title_passive_slots 10
lp group default meta set arenas_ld.raid_loot_rolls 2
lp group default meta set arenas_ld.dungeon_loot_rolls 2
lp group default meta set arenas_ld.arena_loot_rolls 2
lp group prime meta set arenas_ld.raid_loot_rolls 3
lp group prime meta set arenas_ld.dungeon_loot_rolls 3
lp group prime meta set arenas_ld.arena_loot_rolls 3
lp group prime meta set arenas_ld.currency_multiplier 1.5
lp group prime meta set arenas_ld.xp_multiplier 1.25
lp group default permission set eden_ld.emoji_picker true
lp group default permission set economy_ld.balance.others false
lp group moderator permission set economy_ld.balance.others true
lp group helper permission set banhammer.punish.warn true
lp group helper permission set banhammer.punish.tempmute true
lp group moderator permission set banhammer.* true
lp group moderator permission set eden_ld.admin.titles true
lp group moderator permission set eden_ld.admin.tutorial true
lp group moderator permission set eden_ld.admin.rental true
lp group helper permission set eden_ld.admin.teleport true
lp group helper permission set eden_ld.admin.staffchat true
lp group moderator permission set eden_ld.admin.vanish true
lp group admin permission set eden_ld.admin.* true
lp group admin permission set economy_ld.admin.* true
lp group admin permission set kits_ld.manage true
```

In game, put `/` in front of each line.
