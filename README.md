# Eden_LD

The main server mod for **Fallen Eden** on Minecraft **1.21.1** (Fabric). Eden_LD is the hub the other
LeDok mods plug into: it carries the server's shared content (quest materials, Liquid Mana), controls
elytra and wing flight through a rule API, and connects the server to the Minestar platform (shop
delivery, prime role sync, player profiles). It replaces the old Yggdrasil_LD mod.

> Minecraft 1.21.1 · Java 21 · Fabric (needs [Fabric API](https://modrinth.com/mod/fabric-api) and
> BusyLib; VectorLib is bundled). Placeholder API (optional) adds `%eden_ld:guild_tag%`,
> `%eden_ld:guild_name%` and the Minestar ones (`%eden_ld:minestar_level%`, `_xp%`, `_playtime%`,
> `_rewards%`). Goes on the server **and** on every client. Optional, server
> side: the Minestar platform mod (shop + profiles), LuckPerms (prime role sync), Economy_LD
> (balance display), Waystones (hub Waystones tab) — everything else works without them.

## Contents

[Legacy content](#legacy-content-yggdrasil_ld) · [Liquid Mana](#liquid-mana) · [Gear salvage](#gear-salvage-create) · [Scroll of Uncursing](#scroll-of-uncursing) ·
[Flight control](#flight-control) · [World rules](#world-rules) · [Hazards](#hazards) · [Tutorial](#tutorial) · [Player stats](#player-stats) · [Fights and Grey Health](#fights-and-grey-health) · [Player statuses](#player-statuses-new-season-off) ·
[Ghost players](#ghost-players-safety-net) · [Chat](#chat) ·
[Minestar integration](#minestar-integration) ·
[Configuration](#configuration) · [Commands](#commands) · [Addon API](#addon-api) ·
[Compatibility](#compatibility) · [License](#license)

## Legacy content (`yggdrasil_ld:`)

Content carried over from Yggdrasil_LD keeps its original **`yggdrasil_ld:`** registry ids and asset
namespace, so existing worlds, FTB quests, and Puffish skill trees keep every reference:

- **16 quest/boss materials** (Cursed Skull, Sacred Leaf, Bat Wing, …) and the **`icon`** item
  (creative tab icon, used as a quest icon).
- All quest and skill-tree textures and the `yggdrasil_ld` lang files (en_us, uk_ua) — quests and
  Puffish trees reference these keys directly.

Removed on 2026-09-28: the 19-part hammer crafting line (handles and heads) and the
`yggdrasil_ld:tier_5_weapons_raid` item tag. Liquid Mana moved to `eden_ld:` (see below).

New Eden_LD content always uses the `eden_ld:` namespace; nothing new is added under the legacy one.

## Liquid Mana

`eden_ld:liquid_mana` (fluid), `eden_ld:liquid_mana_block`, `eden_ld:liquid_mana_bucket` — moved
from `yggdrasil_ld:` on 2026-09-28 (mana placed or bucketed under the old ids doesn't carry over).
A translucent violet fluid that heals living entities standing in it — by default 5% of max health
every second (both configurable). Source blocks behave like water (infinite, bucketable), sit in the
`minecraft:water` fluid tag, and are unbreakable by explosions.

## Gear salvage (Create)

Loot gear can be salvaged with Create (1.3.24): a **mechanical press** turns a weapon or armor piece into
**scrap** of its power-level tier, and **crushing wheels** turn scrap into a chance of Limit Breaker
enhancement stones.

- **12 scrap items**: `eden_ld:weapon_scrap_1` … `_6` and `eden_ld:armor_scrap_1` … `_6` (Weapon/Armor
  Scrap I–VI, stack 64, placeholder textures), each with a tooltip naming its source levels ("From gear of
  power level 11–20"; "51+" for VI). Tiers: I 1–10, II 11–20, III 21–30, IV 31–40, V 41–50, VI 51+.
- **`eden_ld:power_level` ingredient** (a Fabric custom ingredient, so it works in any recipe type, Create's
  included): a stack matching `base` whose Dungeon Difficulty power level — `dd.rsf` in its custom_data, the
  number behind "Power Level: N" — is in [`min`, `max`]. `min` defaults to 1, no `max` means open-ended, and
  gear without a level (crafted, vanilla) never matches, so crafted gear can't feed the press:

  ```json
  {"fabric:type": "eden_ld:power_level", "base": {"tag": "falleneden:gear/weapons/all"}, "min": 11, "max": 20}
  ```
- **Recipes** live on the server as a DataRewriter file, `config/datarewriter/salvage.json5` (template:
  [`docs/salvage/salvage.json5`](docs/salvage/salvage.json5)), so bands and chances change with `/reload`:
  12 `create:pressing` (gear of `#falleneden:gear/weapons/all` / `#falleneden:gear/armor/all` by band → 1
  scrap) and 12 `create:crushing` (scrap → normal stone 10/15/22/30/40/50 %, blessed stone –/–/1/2/5/10 %,
  experience nugget 25 %). Since 2026-12-05 the live file (`config/datarewriter/gear/salvage.json5`, "formula B")
  gives scrap by the average of the item's RPG Series rarity tier and its power-level band, rounded up (20 × 6 band
  recipes); the scrap tooltip (1.3.144) states that rule and names no bands, so the file can change freely.
- **EMI** shows the press recipes with their level range in the top left ("Looted gear, power level 11–20"), since the
  ingredient itself shows as the gear tag. The two gear tags get names ("Gear: Weapons", "Gear: Armor").

## Scroll of Uncursing

Player suggestion #74 (1.3.182). `eden_ld:curse_scroll` («Сувій зняття прокльонів», stack 16, epic, placeholder
texture) takes every curse off one item. Every other enchantment stays, and the item can't break. An enchanted book
loses the curses from its stored enchantments.

- **Use:** with the scroll on the cursor, right-click the item in any slot. This works on worn armor too, which Curse of
  Binding won't let the player take off. Or hold the scroll in the main hand and the item in the off hand, and use it.
  One scroll per item.
- **Confirm:** the first click only names what would go, in the action bar ("Removes from X: Curse of Binding, Leaf
  Walker. Click again to confirm."). A second click on the same item within 5 s removes them.
- **Which curses:** the enchantment tag `eden_ld:removed_by_curse_scroll`, which holds `#minecraft:curse` (LeDok
  2026-12-23: "Remove all"). That includes other mods' curses, including Passable Foliage's helpful Leaf Walker. A
  datapack can change the list.
- **Never:** on rented gear, or in the tutorial (its dimension, or while the tutorial holds the player's items).
- **Log:** `[CurseScroll] <player> removed [<curses>] from <item>.`
- **Source and price:** none yet. No recipe, loot or shop entry; those are added later as data.

## Flight control

One system gates **vanilla elytra** and **modded wings** (anything flying through Fabric's elytra
events — Icarus wings included), on takeoff *and* mid-flight:

- `flight_disabled_dimensions` — flight is blocked entirely in these dimensions. A player already
  gliding when the rule applies is stopped and, by default, gets Slow Falling so they land safely.
- `boost_disabled_dimensions` — flight is allowed, but firework boosting is blocked. With the armor
  threshold enabled, players whose armor value is **below** the threshold may still boost (light-armor
  builds keep mobility; tanks don't get free travel).

Denied players see a throttled action-bar message. Other mods can add their own allow/deny rules —
see [Addon API](#addon-api); an arena mod can, for example, force-allow flight inside an arena that
sits in a blocked dimension.

## World rules

A dimension can have **its own gamerules, PvP mode, difficulty and world border**, set in **Moderation → World
settings** (see [Moderation window](#moderation-window)) or with the commands below; the plan is
[docs/PLAN-world-rules.md](docs/PLAN-world-rules.md).
A dimension keeps only what it changes; everything else follows the **server-wide** value — the gamerules
in the world save as `/gamerule` sets them, PvP and difficulty in `server.properties` — including later
changes. `/gamerule` and `/difficulty` themselves stay server-wide.

- **Can differ per dimension**: every mod gamerule, and 35 of Minecraft's — doFireTick, mobGriefing,
  doMobSpawning, doMobLoot, doTileDrops, doEntityDrops, projectilesCanBreakBlocks, naturalRegeneration,
  fall/fire/drowning/freezeDamage, randomTickSpeed, maxEntityCramming, universalAnger,
  forgiveDeadPlayers, disableRaids, doWardenSpawning, showDeathMessages, announceAdvancements,
  commandBlockOutput, spectatorsGenerateChunks, disableElytraMovementCheck, playersSleepingPercentage,
  the two nether-portal delays, snowAccumulationHeight, water/lavaSourceConversion, the three
  explosion drop decays, globalSoundEvents, doVinesSpread and enderPearlsVanishOnDeath.
- **Server-wide only**: keepInventory, doDaylightCycle and doWeatherCycle (one clock and one weather
  for the whole server), reducedDebugInfo, doImmediateRespawn, doLimitedCrafting; the Overworld-only
  spawnRadius, spawnChunkRadius, doInsomnia, doPatrolSpawning, doTraderSpawning; and the command
  rules (sendCommandFeedback, logAdminCommands, maxCommandChainLength, maxCommandForkCount,
  commandModificationBlockLimit).
- **Set** with `/eden gamerule <dimension> <rule> <value>` (`eden_ld.admin.world`): the server-wide
  value means "follow it" and removes the change; `… <rule> reset` does the same; `… <rule>` shows
  the value and where it comes from; `/eden gamerule <dimension>` lists what the dimension changes.
- **PvP** — `/eden pvp <dimension> off|toggle|on|reset`, the dimension's PvP mode (see
  [PvP toggle](#pvp-toggle)): **off** — nobody fights there, everyone counts as PvP off (spawn); **toggle** —
  each player's own switch (`/pvp`, the inventory button) decides; **on** — everyone counts as PvP on (a
  forced-PvP zone). A dimension without its own mode follows `server.properties`: `pvp=true` means **toggle**,
  `pvp=false` means **off**; `reset` (or choosing that default) makes it follow again. It covers everything
  players do to each other — melee, arrows, tridents, potions, explosions they set off, **Spell Engine** spells
  (which never ask Minecraft's PvP switch), Better Combat sweeps and their pets and summons. Parties, guilds and
  run teams never hurt each other in any mode; a running **Duels** match fights in any mode (Duels keeps
  outsiders out itself). Eden answers Spell Engine and Better Combat for every pair of players (enemies as
  hostile — area and direct damage, no heals —, friends and ignored pairs as allies), so the two mods'
  `"minecraft:player"` relation settings (Fallen Eden: Spell Engine `NEUTRAL`, Better Combat `HOSTILE`) no
  longer decide anything between players.
- **Difficulty** — `/eden difficulty <dimension> peaceful|easy|normal|hard|reset`: mob damage, hunger,
  local difficulty and monster spawning there. **Peaceful** spawns no monsters and clears the ones
  there, as vanilla Peaceful does; a dimension on Easy or harder still spawns them while the server is on
  Peaceful (unless `spawn-monsters=false`). Players are told their dimension's difficulty when they join,
  change dimension or respawn, and when it changes.
- **Border** — every dimension has its own world border (this replaces Multi World Borders, and stays
  off while that mod is installed): `/worldborder` changes the border of the dimension it runs in
  (`execute in <dimension> run worldborder …` from the console), centers are in that dimension's own
  coordinates — the Nether's too — and players see the border of the dimension they're in. Each
  dimension's border is kept in the file (`"border"`: center, size, and the damage and warning
  settings when they differ from vanilla's) and set at every start; a dimension without one has none.
  Every change — `/worldborder`, other mods — is written back, so the file always matches the live
  borders. If the file has no Overworld border, the world save's is taken into it.
- **Kept** in `config/eden_ld/dimensions.json`, so it survives world resets; changes apply at once and
  are saved at once, and `/reload` re-reads a hand-edited file. Settings for a dimension or rule the
  server doesn't have (a removed mod's) stay in the file, unused, with a note in the log; a file with
  an error is left alone (changes are refused until it's fixed and re-read).

```json
{
  "minecraft:overworld": { "pvp": "toggle", "border": { "center_x": 0, "center_z": 0, "size": 30000 } },
  "yggdrasil:spawn_dim": { "pvp": false, "difficulty": "peaceful" },
  "minecraft:the_nether": { "difficulty": "hard", "gamerules": { "doFireTick": false, "randomTickSpeed": 6 },
                            "border": { "center_x": 0, "center_z": 0, "size": 20000 } },
  "minecells:prison": { "gamerules": { "doMobSpawning": false } }
}
```

**Mods.** Mods that read gamerules from the dimension follow its values with no extra work (36 of the
pack's mods do). Open Parties and Claims keeps protecting claims from mob griefing in a dimension that
changes mobGriefing.

`"pvp"` is `false` (off), `"toggle"` or `true` (on); the file from before the toggle reads as it was written (`true`
was "PvP on", now "on for everyone"), and Eden writes on and off the same way, so an older Eden still reads them.

## Hazards

Fire, lava, poison, falls and the like **scale with health**, so they stay dangerous from a fresh 20-health
player to a late-game one with hundreds (plan: [docs/PLAN-hazards.md](docs/PLAN-hazards.md)). A hazard deals
**the larger of its vanilla damage and a share of the target's health × the target's multiplier**: a fresh
player takes exactly vanilla damage, and the share takes over around 70–100 max health.

- **Shares** (`config/eden_ld/hazards.json`, re-read on `/reload`): of max health (lava 5% a hit, fire blocks
  1.5%, burning 1.5% a second, freezing 3%, drowning 5%, suffocation 4%, starving 4%, the void 10%,
  lightning 15%, cactus and berry bushes 1%), of current health (poison 4% a tick — it still can't kill),
  max plus missing (wither 1% + 4%), or per point of vanilla damage (falls, elytra crashes, dripstone: 3.5%
  of max health per block). Other mods' terrain counts too: Biomes O' Plenty's bramble and fumaroles,
  Farmer's Delight's stove, Fright's Delight's berry bushes, Ube's Delight's kalan, YUNG's prickly vines,
  Create's fire and lava fans.
- **Multipliers**: players 1, other living things 0.5, bosses 0.1 — `#falleneden:bosses` (the pack's global
  pack `falleneden_bosses`; without it, `#c:bosses`). Lava and fire can't melt a boss by percent.
- **Player against player**: burning, freezing, lightning, wither and poison another player caused deal half
  their share. Poison and wither count as theirs when they gave the effect (a potion, an arrow, a spell);
  lightning when their Channeling trident called it; burning when it started while another player was
  hitting them (until the fire goes out); freezing while one hit them in the last 5 seconds.
- **What protects**: not armor — hazards skip it (and don't wear it down), so heavy armor can't sit in lava.
  Protection enchantments still do (Protection, Fire Protection, Feather Falling…, up to 80%), and so do
  Fire Resistance, Resistance, Slow Falling, Water Breathing and leather against freezing.
  The exception is a rule with `"armor": true` — **falls** by default (1.3.123): armor softens them like an ordinary
  hit and wears down. Since 1.3.132 that goes through the server's armor curve (Effective Armor Formula's, not
  vanilla's; about 40% at 20 armor) and the hooks other mods put there (Arenas' blocked-by-armor stats count falls
  too).
- **Vanilla in dungeons and raids** (1.3.151, `vanilla_in_dimensions`): lava, fire blocks, burning, campfires,
  magma and falls keep vanilla's damage in `yggdrasil:dungeon_dim` and `yggdrasil:raid_dim`, for players, mobs and
  bosses. Armor works as in vanilla there: fire and lava are reduced by armor (and by the RPG sets' damage reduction),
  falls aren't (`#minecraft:bypasses_armor`); Protection enchantments as usual. Both lists are in `hazards.json`.
- Attacks stay as they are: mobs and players hitting, explosions, harming potions, falling anvils, and
  skills' damage over time (More RPG Classes' bleeding, fatal poison and molten, Soulslike's bleed, Mine
  Cells' bleeding).

## Tutorial

New players start in the tutorial (`docs/PLAN-tutorial.md`; config `tutorial.json`, re-read on `/reload`). It
replaces the old tutorial-mod-for-yggdrasil; the NPCs_LD guide dialog runs its stages.

**Entry (1.3.156):** only players in the tutorial can go into its dimension. Anyone else (a waystone there, `/tp`,
a portal) is refused with "The tutorial island is only for new players." / «Острів навчання — лише для нових гравців.»
and stays where they are. Ops, staff with `eden_ld.tutorial.enter` and spectators get through. The tutorial's own moves
(start, a relog during it, being spared from death) are allowed, because the player is in the tutorial by then.
Since 1.3.157 the tutorial's waystones are also hidden from everyone else's waystone menus (stones, scrolls, the
inventory button) and the hub's Waystones tab, and a waystone trip there is refused before Waystones starts it.

- **Entering**: a player's very first join (no play time yet) puts them in: their inventory and trinkets are put
  aside (kept in Eden's data, so a relog or restart doesn't lose them), they get Adventure mode and are sent to
  `spawn` in `dimension` (default `yggdrasil:tutorial_dim`; empty spot = its spawn point), and
  `commands_on_start` run (default: Realm Keys locks every dimension but the tutorial's). Players who have played
  before are never put in; staff use `/eden tutorial start`.
- **Alone together**: everyone in the tutorial shares one room, but each player is in their own **phase** — they
  don't see, hear, hurt, target or push other tutorial players, and the mobs, projectiles and items they make are
  theirs alone (and go when they log out or finish). The room and decorations are seen and heard by everyone; shared
  entities (`always_visible`: the guide NPCs `npcs_ld:npc`, on Fallen Eden also the target dummy
  `dummmmmmy:target_dummy`) are seen by everyone and anyone can hit them. Any other unphased entity in the room is
  out of sight for tutorial players — add it to the list (`/reload`).
- **Private containers**: the blocks in `private_blocks` (default: the alchemy table, chests, barrels, furnaces,
  smokers, blast furnaces, brewing stands) give each player their own copy — their own items, smelting or brewing
  and lit state; the world's block stays untouched. Keep waystones, shops and the binding table off this list.
- **Blocks they can't use**: `locked_blocks` (block ids or `#tags`; default: `#minecraft:all_signs`,
  `minecraft:chiseled_bookshelf`, `#minecraft:trapdoors`) — a right-click is refused with a line above the hotbar,
  and the block is sent again so a trapdoor their game already swung open closes.
- **Locked while in it** (the busy state `eden_ld:tutorial`, so dungeon runs and duels lock the same things): the
  hub's waystone teleports, guilds and parties, claiming mail, daily rewards and rerolls, the guild bank, Wardrobe
  purchases, website purchases, `/pay`, `/withdraw` and kits (`commands.busy_blocked`), dungeons and the duel queue.
  The Waystones mod's own menu lists only waystones in the tutorial dimension, and scrolls or stones can't leave
  it. Items can't be thrown away. The hub itself stays open to look at.
- **Dying** there is cancelled: back at the tutorial spawn, healed.
- **Finishing or skipping**: the guide's cleanup runs `/eden tutorial finish {player}` last: busy and phase off,
  the saved inventory and trinkets back (what they hold is kept too), their game mode back, `commands_on_finish`
  (default: Realm Keys opens `spawn_dim`, `dungeon_dim`, `tower_dim`, `pvp_dim` and the Overworld), and a teleport
  to `finish_spot` in `finish_dimension` (default `yggdrasil:spawn_dim`).
- **Natural mob spawning** in the tutorial dimension is best turned off in World settings (`doMobSpawning`).

## Player stats

Since 1.3.185 (Prisms stats, LeDok 2026-12-24). Attribute ids are fixed: Prisms_LD and Spell Engine Expansion_LD use them.

| Attribute | Base | What it does |
|---|--:|---|
| `eden_ld:melee_damage_reduction` | 0 | % less damage from melee hits, added to Eden's damage reduction (same cap and PvP share) |
| `eden_ld:ranged_damage_reduction` | 0 | the same for ranged hits |
| `eden_ld:roll_speed` | 1 | Combat Roll's push takes `push_ticks` / value ticks (at least 1); the invulnerable ticks don't change |
| `eden_ld:aiming_speed` | 1 | walking speed while drawing a bow or loading a crossbow × value, at most normal walking (casting: Spell Engine Expansion_LD) |
| `eden_ld:consumable_speed` | 1 | eating and drinking take time / value |
| `eden_ld:consumable_duration` | 1 | effects from food and potions you consume last × value |

**Melee or ranged** (in this order): no attacker or a hazard → neither; Mobs_LD's mark (`HitRange`, Mobs_LD 1.9.2+);
the damage-type tags `#eden_ld:melee` / `#eden_ld:ranged`; a projectile or a spell → ranged; the attacker itself
hitting within `combat.melee_range_blocks` (6) of the target's hitbox → melee, farther → ranged.

**Armor fractions:** Eden's damage reduction and the damage trace count armor with its fractions (10.5 stays 10.5); a
value within 0.001 of a whole number counts as that number (70 × 0.7 = 49).

**One crit** (needs Critical Strike and Spell Power): chance in % = `critical_strike:chance` + `spell_power:critical_chance`
− 205; multiplier = (`critical_strike:damage` + `spell_power:critical_damage` − 150) / 100 (start: 5%, ×1.5). It is used for
melee and arrows (Critical Strike's roll) and every spell school that can crit (healing spells still can't). This also
ends mrpg_lib's double count for its fire_ranged, frost_ranged and rage_melee schools. Mobs have no Critical Strike
attributes and count its start values. Vanilla's random bonus of fully drawn arrows is off for players.

**One lifesteal** (rules from Remnant 2): share in % = `mrpg_lib:lifesteal_modifier` + `mrpg_lib:spell_vampire` − 200,
fractions count. Every target of every hit, cloud or channel pulse and damage-over-time tick that lands heals
base × share / 100; no cooldown. Not from shield-blocked hits, thorns, armor stands or yourself; PvP halving applies.
The base is the weapon's own damage (its default modifiers: no item level, gear, skill, effect or crit), times the hit's
strength:
- swing: (1 + attack damage) × (0.2 + 0.8 × charge²) × Better Combat's combo;
- arrow: `ranged_weapon:damage` (6 for a bow / 7 for a crossbow without it) × the draw, stamped when shot;
- spell: the held weapon's flat power of the school (physical schools: the swing or arrow base) × the impact's
  coefficient × channel, distance and charge;
- anything else, such as damage-over-time ticks: the damage before armor, at most the held weapon's larger base.

**Reflect:** `mrpg_lib:damage_reflect_modifier` − 100 in %, fractions count: that share of a direct hit (before armor)
goes back as thorns damage. mrpg_lib's own lifesteal, spell vampire and reflect are switched off by a hidden modifier
(`eden_ld:mrpg_lifesteal_off`, ×0) that clients never receive, so stat panels show the real values.

## Fights and Grey Health

1.3.186, combat work order step 1 (`Design/work-orders/2026-12-24-combat-systems-order.md`), Remnant 2's rules
(`Prisms/remnant-ref/REMNANT-STATUS-AND-GREY.md`).

**In a fight** (`combat.json` `fight_window_seconds`, 8): a player is in a fight with mobs for 8 s after they hurt a
hostile mob, a mob hurt them, or Mobs_LD's `MobFight.involves` said a mob is fighting them (asked once a second for
every player, so healers count). Death ends it. Hits between players start nothing; the PvP combat tag is separate.

**Grey Health** (`combat.json` `grey_health`):
- In a fight, 50% (`share`) of the health each hit really takes (after armor and absorption) turns grey.
- `eden_ld:grey_hits` pieces are remembered (base 2). When there are more, a splitting tick's piece goes first, then
  the oldest hit: damage-over-time ticks never push a hit's grey out.
- Hits less than 2 ticks (`merge_ticks`) after the previous damage join the newest hit.
- Grey comes back at 1% of max health per second (`regen_percent_per_second`) from 5 s (`delay_seconds`) after the last damage.
- Every heal (potions, spells, relics, lifesteal, grey recovery) fills grey first, oldest hit first.
- Damage-over-time ticks: `merging_tick_damage_types` (fire, wither; Eden's hazard ticks except poison; Mobs_LD's
  `OverTime.is`) are 100% grey and join the newest hit; `splitting_tick_damage_types` (`minecraft:magic` without an
  attacker, i.e. poison; Eden's poison hazard tick) are 50% grey pieces of their own. Every tick restarts the 5 s.
- Natural healing (vanilla food, FloraFare's curve) is 0 in a fight (`natural_regen_in_fight` false).
- Damage from other players makes no grey. Death, respawn and logging out clear it (in memory only).
- AsteorBar shows grey as a silver part after the red health (`grey_health_color`), while no absorption is drawn there.

**Perfect dodge:** a hit from an attacker in the first `eden_ld:perfect_dodge_ticks` ticks of a roll (base 6, the
roll's start tick is tick 1, never past the roll's protection 8 / 7 / 7). It gives nothing by itself: Combat Roll still
cancels the hit, and Eden fires `EdenCombatEvents.PERFECT_DODGE` (server) and `EdenCombatClientEvents.PERFECT_DODGE`
(the player's client). Once per attacker per tick.

**Base health** (`combat.json` `player_base_health`, 20): the base of players' max health. Since 1.3.188 Eden sets it
once per player: it saves the number it applied with the player (`eden_ld:applied_base_health`) and sets the base again
only when the config differs, so `/attribute <player> minecraft:generic.max_health base set <n>` by staff stays, also
after rejoining and dying (Minecraft copies base values on respawn); a config change (checked once a second) still
reaches everybody. Statuses use each player's own base.
Changing it keeps each player's share of health and grey (half stays half). It stays 20 until the new season's gear:
`eden_ld:max_health_percent` multiplies this base.

**For other mods:** `EdenCombatApi.inFight(Player)` and `EdenCombatApi.greyHealth(Player)` (server; on the client for
the local player).

## Player statuses (new season, off)

1.3.187, `hazards.json` `statuses` (`enabled` **false**: made for the new season with 100 base health, not for live yet).
Players only; mobs and bosses keep the hazard rules. Eden deals the ticks itself every `interval_ticks` (10) as a share of
`combat.player_base_health`, Remnant 2's rules; vanilla's own fire, wither and poison ticks on players stop.

- **Burning** (fire): 10% of base health per second, at most 10 s (`burning.max_seconds`); every roll takes 2.86 s off;
  water ends it. Fire Protection and Fire Resistance still work.
- **Bleeding** (wither): 1.11% per second, at most 90 s; every heal on the player gives 50%, grey health's recovery too (`bleeding_heal_factor`).
- **Corroded** (poison): 1.67% per second, at most 30 s, never the last point; damage the player takes +10%.
- Getting a status again adds its time (times its level) up to the most, always at level I. A status another player
  caused does 50% (`pvp`). Eden's damage reduction applies.
- Grey Health: burning and bleeding ticks are 100% grey, corroded ticks 50% pieces of their own.
- Other mods' bleed effects (`converted_bleed_effects`: Spell Engine, mrpg_lib, Mine Cells) become Bleeding on players
  with their duration; Souls Weaponry's blood loss gives 30 s of Bleeding instead of its burst.
- Armor cuts the ticks Remnant's way: x `armor_constant` / (armor + `armor_constant`) (200: 30 armor = 13% less).
- A status a mob caused scales with its Dungeon Difficulty level: +5.85% per level above 1 (x1.24 at level 5, x1.53 at
  10), at most x2.11 (`level_scaling_per_level`, `level_scaling_max`). Another player's status doesn't.
- Getting wither or poison again within 0.25 s of the last time does nothing (multi-hit attacks), as in Remnant.
- Ticks don't touch the player's invulnerability frames; a tick during a Combat Roll's invulnerable ticks is dodged.
- The effects still show vanilla's Wither and Poison names and icons.

## Ghost players (safety net)

1.3.155, `world_safety.json` → `ghost_player_guard` (default on; false = vanilla). A **ghost** is a player still
registered in a level they already left (entity lookup, entity section, tick list, chunk tracker, player ticket,
players list). 1.3.133–1.3.153 made them (the tutorial's join teleport, fixed in 1.3.154): ghosts kept chunks loaded
("Fetching packet for removed entity"), and a player coming back into that level got stuck ("Force-added player with
duplicate UUID": vanilla removed the arriving player itself). The guard:

- **Entering a level** (join, dimension change, respawn): if that level still holds the same player object, a removed
  copy, or a copy that lives in another level, the stale entry is purged and the player is added normally. A
  different, live player with the same UUID is left to vanilla.
- **After a dimension change, logout or respawn**: any level other than the player's own that still holds the (old)
  player object is purged. A few lookups per event.
- The purge only clears indexes where they hold that exact object; it never removes the entity, so the player's own
  level is untouched. A failure is logged as an ERROR and the join or teleport goes on.

Log lines (WARN, each with the stack of the call that found it, to see what caused it):
`[Ghost] <player> entering <dim>: <reason>; purging the stale entry instead of removing the player.`,
`[Ghost] <player> moved to <dim> but is still registered in <dim>; purging it there.`,
`[Ghost] <player> is still registered in <dim> after logout|respawn; purging it there.`, then
`[Ghost] Purged <player> from <dim>: <what held it>.` Adding a player to a level other than their own (what creates a
ghost) logs `[Ghost] <player> is being added to <dim> but lives in <dim>…`.

Testing (`eden_ld.admin.commands`): `/eden debug ghost <player> <dimension>` leaves a ghost of the player in that
dimension the way 1.3.133 did (the player ends up where they were); entering that dimension then shows the guard (or,
with the guard off, the stuck player). `/eden debug ghost status <player>` lists every level's indexes holding the
player. `/eden debug ghost fake add <name> [<dimension>]|remove <name>|respawn <name>` makes test players without a
client (a FakePlayer added like a joining player; remove = vanilla logout, respawn = vanilla respawn; select it with
`@e[name=<name>]`). Only for test servers: a ghost on a live server keeps chunks loaded until a restart.

## Eden Hub

One parchment-styled hub screen (default key **F4**, or `/hub`) gathers the server's social and
progression features under bookmark tabs: Home · Profile · Wardrobe · Friends · Party · Guild ·
Waystones · Activities (with Ranked PvP and Duels) · Dailies · Kits, plus Settings. The hub remembers the last-opened tab during a play session and opens on
Home after joining.

The inventory has a hub button too, under the crafting grid (where the recipe book button is when Not
Enough Recipe Book keeps one, it sits beside it). Opened from there, the inventory closes first, as E closes
it, so nothing of it stays open behind the hub, and closing the hub goes back to the inventory. Opened with
the key, closing it goes back to the game. Right of it is the [PvP toggle](#pvp-toggle) button.

**Tabs are icons**, all the same width (the open one stands taller, so no tab moves when another
opens); each names itself on hover, and the open tab's name is the page title above its content.
The open sub-tab or filter inside a page (Settings sections, Mail filters, Guild views…) uses the
theme's accent-tinted button. **News on a tab**
shows Discord-style: a badge in its top right corner with a count (friend requests on Friends,
invites on Party and Guild, quests to claim on Dailies, kits ready on Kits, shop purchases on Home) or a dot on a tab
never opened; or a glow inside the tab, or both — see Settings → Notifications and → Visual.
**"?"** next to Settings explains the open tab (lang keys `gui.eden_ld.hub.help.<tab>`, so a
server can reword them in `config/eden_ld/lang/`) in a small window that can be moved, resized
and kept open while using the tab — it switches to the help of whichever tab opens; "?" again
closes it. When what the tab shows has a **tour** (`tutorial.tab_tours`), **▶** in its title bar starts a short
NPCs_LD walk-through of it — pinned lines that highlight its parts one by one — any time, as often as wanted (a
dialog waiting for something, like the guide, is set aside and comes back after). Every tab has one, going by
what's on screen: Guild for players without a guild, each guild sub-tab for members (`guild/members`, `guild/recruiting`,
`guild/quests`, `guild/level`, `guild/bank`), Ranked PvP in Activities (`activities/duels`; wager Duels can have one as
`activities/wagers`, none by default), and the tab itself everywhere
else (Home, Mail, Profile, Wardrobe, Friends, Party, Waystones, Activities, Dailies, Kits, Settings); ▶ follows
the sub-tab as it changes, and shows only for tours whose dialog NPCs_LD has. Tours a newer Eden adds join an
existing `tutorial.json` when it loads; set one to `""` to turn it off. The parts have stable names for dialogs
(`eden_ld:hub/home/…`, `…/profile/…`, `…/wardrobe/…`, `…/friends/…`, `…/party/…`, `…/guild/…`, `…/waystones/…`,
`…/activities/…`, `…/duels/…` (Ranked PvP), `…/wagers/…` (Duels), `…/dailies/…`, `…/mail/…`, `…/kits/…`, `…/settings/…`, listed in `HubSpotlights` and
in NPCs_LD's editor picker).

**Any size.** Drag the hub's sides or bottom (or the dotted corner) to make it bigger, or press
the maximize button to fill the window (again to go back); every tab stretches to
it — wider lists and chat, more cards a row. Labeled navigation wraps to fit the window by
default. Enable **Compact layout** under **Settings → Visual** for icon-only navigation and denser
views. Reports prioritizes unread replies and opens a split view at wider sizes in both layouts.
The minimum size is 440 × 292 GUI pixels (440 × 262 in Compact layout). Smaller
windows scale the hub down to fit. The size and layout are kept on this computer
(`config/eden_ld/hub_window.json`). Side-by-side panes with a gap
between them — Guild and Party members | chat, Mail list | letter, Waystones favorites | all — have
a divider to drag (double-click it to reset); it's remembered for the session.

**Home** is live today: your card (Minestar level ring, head, name, platform group, LC balance
with Economy_LD, today's dailies — over your [profile](#profile) background), pending shop
purchases, party invites and friend requests with action buttons, and the server's news (Markdown,
in the reader's language — written in the [Moderation window](#moderation-window)). **Friends**, **Party**, **Guild**, **Waystones**,
**Activities** (with **Ranked PvP** and **Duels**), **Dailies**, **Kits** and **Settings** are live too; the other
tabs arrive in future updates — see [docs/PLAN-hub.md](docs/PLAN-hub.md) for the roadmap.

### Guilds

Persistent guilds with **leader / vice-leader / officer / member / recruit** ranks. Found one from the Guild
tab (config `hub.guild_create_cost`, default free; paid in LC through Economy_LD otherwise):
a unique name (3–24 characters), a unique **tag of up to 5 letters or digits** (shown inside
the hub only — chat and nameplates keep the LuckPerms role prefixes), and a color.

- **The tab** (in a guild): a header with the `[TAG] name`, the guild level (the bar fills toward
  the next one; hover for XP) and the settings gear, over five sub-tabs — **Members** (roster,
  member card, MOTD and chat), **Recruiting** (officers and up: invite online players without a
  guild, accept or decline applications, cancel pending invites; waiting applications show on
  the button), **Quests**, **Level** (see [Guild quests and levels](#guild-quests-and-levels)),
  and **Bank**.
- **Joining**, per guild: *invite only*, *applications* (players apply from the guild
  directory; officers accept or decline — applications wait up to 7 days, also for offline
  officers), or *open* (anyone joins). Size limit `hub.guild_member_limit` (default 5; bank upgrades add more).
- **Ranks**: officers invite, handle applications, set the MOTD, and kick/promote/demote below
  their rank (up to member). The **vice-leader** has everything the leader has — settings
  (name, tag, color, join mode), managing officers, and the bank's leader controls (tabs,
  upgrades, permissions, full vault access) — except transferring leadership and disbanding,
  which stay with the leader. Promotions go up to one step below your own rank. A leader has
  to transfer before leaving (and becomes vice-leader when they do).
- The **Guild hub** lets you browse and filter the directory, review invitations, or create a guild. Members
  start on Overview for the message of the day, roster status, and quest progress. The Members
  view has a searchable roster, member details, and guild chat. Recruiting groups applications,
  sent invitations, and the player search.
- **Guild chat** is available through `/g <message>` and the chat panel in Members (history kept: the last 50 lines; staff
  renaming, retagging or recoloring the guild adds a line there too, and online members get it in chat). In the hub's guild
  and party chat, names show in their LuckPerms name color (`eden_ld.name_color`), clicking a
  name adds `@name` to your message, and Tab completes an `@` mention from the members.
- **Friendly fire is off** between guildmates exactly as between partymates (damage,
  projectiles, pets, Spell Engine/Better Combat) — and suspended the same way for duels. Guildmates whose
  [PvP](#pvp-toggle) differs (one on, one off) ignore each other instead: no heals or buffs either.
- **Guild tag**, opt-in per player (Settings → Show guild tag): the colored `[TAG]` above your
  head and before your name in [chat](#chat) (both drawn by Eden). The Placeholder API
  placeholders `%eden_ld:guild_tag%` / `%eden_ld:guild_name%` remain for other mods' formats.
  For the Minestar profile there are `%eden_ld:minestar_level%` (`12`), `%eden_ld:minestar_xp%`
  (`712/2500`, into the level), `%eden_ld:minestar_playtime%` (hours on all Minestar servers) and
  `%eden_ld:minestar_rewards%` (reward count) — empty until the player's profile is loaded.
- **Guild bank** (Guild tab → Bank), WoW-style:
  - **LC**: any member deposits from their balance; withdrawals follow a per-rank daily limit.
  - **Vault tabs** of 54 slots, bought by the leader **with the bank's LC** — the first is cheap,
    each next one costs much more (config `hub.guild_tab_costs`, whose length is the tab cap;
    guild levels can lower prices and gate how many may be bought — see level bonuses).
  - **Rights per rank and per tab**: none / view / deposit / withdraw, with a daily
    withdrawal limit in **items** (not stacks — stack sizes vary); plus each rank's daily LC
    limit. Leader and vice-leader always have full access. Defaults: officers withdraw freely, members take
    64 items a day, recruits view. The permissions window edits one rank at a time.
  - Items move by clicking or dragging: click a vault item to take it, an inventory item to
    deposit it. Left click = one item, shift + left click = the whole stack, **right or middle
    click = choose how many** (slider + number); **drag a stack** from your inventory onto the vault
    (or back) to move all of it — the grid it would land on is outlined. The server validates every
    move. The deposit box shows your own LC. The open tab's status ("Tab 1 · Items left: 5") sits
    left of the Log button.
  - **Audit log** of every deposit, withdrawal, purchase, and rights change — a window that stays
    open (and live) beside the vault, moved and resized like any hub window.
  - **Upgrades** paid from the bank: member limit (+`hub.guild_member_upgrade_step` per level,
    `hub.guild_member_upgrade_costs`) and claim limit (+`hub.guild_claim_upgrade_step` chunks per
    level, `hub.guild_claim_upgrade_costs`; see **Guild claims** below). With guild claims
    active, the upgrades box shows the guild's claims in use / limit.
  - A guild whose bank still holds LC or items can't be disbanded.
  - **Frozen by staff** (1.3.21, Moderation → Guilds): every withdrawal (items and LC) and every purchase
    (tabs, upgrades) is refused for everyone in the guild — "The guild bank is frozen by staff: <reason>" —
    while deposits still work. The Bank sub-tab says so (with the reason) and grays out the controls it
    refuses; staff LC changes and freezes show in the audit log with the staff member's name and reason.
- **Guild claims (Open Parties and Claims, optional).** Eden registers guilds as an OPAC party
  system named `eden_ld_guilds`. To make guilds own claims, set in OPAC's server config
  (`<world>/serverconfig/openpartiesandclaims-server.toml`; both need a restart):
  - `[serverConfig]` → `primaryPartySystem = "eden_ld_guilds"`;
  - `[serverConfig.claims]` → `partyOwnedClaims = true`;
  - optionally `[serverConfig.parties]` → `enabled = false`, so OPAC's own parties don't
    compete with guilds.

  Then, as OPAC documents, a guild's claims technically belong to its **leader**:
  - **Who can do what:** officers and above claim/unclaim as the guild and add players to the
    claim config's groups; the leader and vice-leader edit the guild's claim config. Guilds
    have no alliances.
  - **Claim upgrades** from the bank become OPAC *bonus chunk claims* on the leader's config
    (added on top of any bonus an admin set; only Eden's part is ever taken back).
  - **Members bring claims** (1.3.16): each member's LuckPerms meta `eden_ld.guild_claim_bonus` (whole number; e.g.
    15 on the prime group) is added to the guild's limit the same way, leader included —
    `/lp group prime meta set eden_ld.guild_claim_bonus 15`. Eden remembers each player's value, so offline members
    count; it's re-read on join, whenever LuckPerms recalculates a player (Prime bought or expired), and every 5
    minutes for offline members. Leaving the guild takes it away; a disbanded guild loses it like the upgrades.
  - **Leadership transfer** moves the bonus and every chunk the old leader claimed to the new
    leader — guild land always stays with the guild. Moved chunks use the new leader's main
    claim config (sub-configs are per player).
  - **Ending a guild** (disband, or the last member leaving) works like FTB Chunks when a
    team's last member leaves: the land stays with the leader only up to their **own** limit
    (without the guild-member bonus and the bought bonus), and the rest is released — the most
    recently claimed chunks first (`hub.guild_release_newest_first`, default on; false = oldest
    first), so the guild's original base survives. Released chunks go the way OPAC releases
    inactive players' land: **expired claims** when OPAC's `playerClaimsConvertExpiredClaims`
    is on (its default; protected per the expired-claim config), otherwise wilderness. The
    leader is told how many went. Without this, a group could claim with the guild's limit,
    disband, keep the land, and repeat in a new guild forever.
  - Claim times: OPAC doesn't record when a chunk was claimed, so Eden logs every claim-owner
    change (`<world>/data/eden_ld/claim_times.dat`). Chunks claimed before this was installed
    count as the oldest.
  - **Losing members** lowers the limit; a guild then over its limit keeps its land but OPAC's
    over-limit rules apply (access throttled by `overLimitClaimAccessCooldown`, no new claims)
    until members return or chunks are unclaimed. The land can never exceed the most the guild
    was allowed at once.
  - `/guild-admin disband` releases the excess the same way.
  - Without OPAC, or without that setup, guilds work as before and claims stay personal.
- **Spells in claims (Open Parties and Claims).** A player's harmful spells leave alone the mobs OPAC protects from
  them — animals and villagers in a claim they have no access to: OPAC stops the damage itself, and Eden refuses the
  rest at Spell Engine's action gate (the push-back area spells give after the hit, pulls, slows and other debuffs).
  Hostile mobs and other players are unaffected (players follow the PvP rules).
- **Guild waystones**: see [Waystones](#waystones) — "Visible to Team" stones are shared with
  the owner's guild.

### Guild quests and levels

Guilds earn **guild XP** and level up (config `guilds.level_xp`: the XP for each next level —
the first entry takes a guild from level 1 to 2; the list length + 1 is the top level). The
default curve (24 200 XP to level 10) is paced for guild quests worth **100 XP (daily) and 500 XP
(weekly)**: a guild finishing 3 dailies a day and both weeklies (~443 XP a day) reaches level 10 in
about 55 days, all 5 + both weeklies in ~38, 2 + 1 in ~89. Goals grow with the member count
(`count_per_member`), so the pace per player is the same for small and big guilds. XP comes
from **guild quests** and, a little, from the **daily quests members claim**
(`guilds.daily_quest_xp`, default 5, or a daily's own `guild_xp`; daily cards show it only to
players in a guild). Level-ups are announced to the members online with what the level gives.

**Guild quests** (Guild tab → Quests) are harder and shared: every member's actions count
toward the same goal, and each card shows your share and the top contributor. The board holds
`guilds.daily_quests` daily (default 5) and `guilds.weekly_quests` weekly ones (default 2),
drawn per guild from the quests its level allows, the same set all day/week. Dailies reset with
the daily quests (`dailies.reset_hour`, `dailies.time_zone`), weeklies on
`guilds.weekly_reset_day` (default `MONDAY`) at that hour. A quest completes by itself: its
`guild_xp` goes to the guild, its `lc` into the guild bank (logged), and its `items` are mailed
to **every member at that moment**, deleted at the next reset of that board (needs
Economy_LD's mail; joining after a quest finished gets nothing).

**Adding guild quests**: `config/eden_ld/guild_quests/*.json` (a `frost_mages.json.example` is
created there) or `data/<namespace>/guild_quests/<name>.json`, then `/reload`. Same objectives,
targets and naming as [daily quests](#daily-quests), plus:

```json
{
  "period": "weekly",
  "objective": "cast_spells",
  "target": "wizards:frostbolt",
  "count": 100,
  "count_per_member": 10,
  "icon": "minecraft:blue_ice",
  "min_level": 3,
  "rewards": {
    "guild_xp": 500,
    "lc": 5000,
    "items": [{ "id": "economy_ld:silver_coin", "count": 5 }]
  }
}
```

| Field | Meaning |
| --- | --- |
| `period` | `daily` (default) or `weekly`: which board it's drawn for. |
| `count_per_member` | Added to `count` for each member the guild has when the quest is drawn (so a big guild gets a bigger goal). Default 0. |
| `min_level` / `max_level` | Guild levels that may draw it (default 1 / 0 = no top): harder quests for higher levels. |
| `rewards.guild_xp` | Guild XP. |
| `rewards.lc` | LC straight into the guild bank. |
| `rewards.items` | Item stacks mailed to every member. |
| `dimension` | Members' progress only counts in that dimension (e.g. `"minecraft:the_end"`); the card says "… in the End". |
| `station` | Crafted things only count when made there, as for dailies. |

`name`, `objective`, `target`, `count`, `icon` and `weight` work as for dailies. A test pool
of 12 guild quests ships disabled: `/datapack enable "eden_ld:test_guild_quests"`, then
`/guild-admin quests <tag> reset`.

**Level bonuses** (Guild tab → Level shows them now, next, and per level) are set in
`guilds.level_perks`, in the same rule format as the [Profile](#profile) level perks — `amount`
of `perk` at level `from`, then every `every` levels (0 = once), up to `until` (0 = no end).
Defaults (owner's set):

| Level | Gives |
| --- | --- |
| 2 | +5 emoji favorite slots for every member |
| 4 | 25% off claim upgrades |
| 5 | +1 daily guild quest |
| 6 | +1 vault tab that can be bought (the 6th; `guilds.tab_cap` is 5) |
| 7 | +1 weekly guild quest |
| 8 | 25% off vault tabs |
| 9 | +1 daily guild quest |
| 10 | +5 free daily quest rerolls a day for every member |

Perks:

| Perk | What |
| --- | --- |
| `emoji_slots`, `sticker_slots` | Favorite emoji / saved sticker slots for every member. |
| `daily_rerolls` | Free daily quest rerolls a day for every member. |
| `daily_quests`, `weekly_quests` | Extra quests on the guild board (added at once on level-up). |
| `tab_discount`, `member_upgrade_discount`, `claim_upgrade_discount` | Percent off vault tabs / member upgrades / claim upgrades (90 at most). |
| `extra_tabs`, `extra_member_upgrades`, `extra_claim_upgrades` | Purchases allowed above `guilds.tab_cap` / `member_upgrade_cap` / `claim_upgrade_cap` (-1 = the whole cost list, no level gating; defaults: tabs 5, the others -1). |

### Daily quests

A few quests a day (config `dailies.quest_count`, default 4), drawn from a pool you define.
Each player gets their own set each day, never the same quest twice at once; it resets at
`dailies.reset_hour` (default 4:00) in `dailies.time_zone` (e.g. `"Europe/Kyiv"`; empty = the
server machine's zone). The day is derived from the clock and saved per player, so a restart
at reset time (or downtime across it) never skips or repeats a day. The tab shows a live
reset countdown and each quest with a progress bar and its rewards; the action slot holds a
**↻ reroll** while the quest is in progress (progress is lost; a reroll never gives a quest you
already have, nor the one it replaced — unless the pool has nothing else) and turns into
**Claim** at 100%. A reroll you can't afford is greyed out and says why. Claiming every quest unlocks the **all-missions bonus** (config `dailies.bonus`).
Players get a chat nudge when a quest completes; Home shows claimable rewards and a
"Dailies n / m" line.

**Rerolls**: `dailies.free_rerolls` free per day (default 1; per role via the LuckPerms meta
key `eden_ld.daily_free_rerolls`), then `dailies.reroll_costs` in LC (default 50, 100, 200,
400 — the last repeats; needs Economy_LD). `/dailies give-rerolls <players> <amount>` grants
extra free rerolls for today (e.g. as a quest or shop reward).

**Adding quests** — two ways, same JSON format:

- **Config folder** (easiest): drop `.json` files into `config/eden_ld/daily_quests/` and run
  `/reload`. Starting points are created there (`zombie_hunter.json.example`,
  `baker.json.example`, plus lang tables in `config/eden_ld/lang/`) — copy, drop the
  `.example`, edit.
- **Datapack**: `data/<namespace>/daily_quests/<name>.json`.

```json
{
  "objective": "kill_mobs",
  "target": "minecraft:zombie",
  "count": 20,
  "icon": "minecraft:rotten_flesh",
  "weight": 10,
  "rewards": {
    "items": [
      { "id": "minecraft:iron_ingot", "count": 4 },
      { "id": "economy_ld:bronze_coin", "count": 50 }
    ],
    "commands": ["give {player} minecraft:bread 3"],
    "text": { "translate": "daily.reward.bread" }
  }
}
```

**Conditions** (all optional) narrow where a quest counts and who draws it:

| Field | Meaning |
| --- | --- |
| `dimension` | Progress only counts while the player is in that dimension (`"minecraft:the_end"`). The card adds "in the End" (lang key `dimension.<ns>.<path>`; Eden ships the Overworld, the Nether and the End, a datapack's `eden_lang` adds others). Also a requirement, as below. |
| `requires` | Dimensions the player must have unlocked to draw the quest (`["minecraft:the_nether"]`), checked with [Realm Keys](https://github.com/thinkpad16/realm-keys) — exempt, globally and per-player unlocked dimensions all count. For quests whose target only lives there (blazes). Without Realm Keys every dimension counts as unlocked. |
| `loot_stage` | `{"min": 20, "max": 0}`: the loot stage range (DD Loot Stage's `loot_stage:loot_stage` attribute) that draws the quest; `max` 0 = no top. Harder quests for higher stages, easy ones that stop at a stage. Without DD Loot Stage every player is stage 1. |
| `station` | For `craft_items`: the block things must be made at, one id or a list — `"farmersdelight:cooking_pot"`, `["minecraft:smoker", "minecraft:furnace"]`. It's the open menu's block: `minecraft:crafting_table` (the inventory's own grid too), `minecraft:furnace`, `minecraft:smoker`, `minecraft:blast_furnace`, `minecraft:stonecutter`, `minecraft:merchant` (villager trades), a mod's menu id (Farmer's Delight's cooking pot; its meals served by right-clicking the pot with a bowl count there too). The card adds the block's name: "Craft Meals (Cooking Pot)". |

A player only draws (and rerolls into) quests they may draw at that moment. When fewer than `quest_count` + 2 are left,
stage tops (`max`) are ignored so the pool never runs dry; minimums and unlocked dimensions always hold. Unlocking a
dimension or gaining stages mid-day shows from the next draw or reroll. A player who is offline when their set is drawn
(an admin reset) counts as stage 1.

**Two languages, no resource pack.** Quests need no authored text at all: without a `name`
the card shows a generated objective line — "Kill Zombie ×20" / "Вбити: Зомбі ×20" — with mob,
item, and spell names from the game's own translations, so every player reads their own
language. Rewards show as item icons (hover for the vanilla tooltip) plus XP / LC. For your own
names and notes, use `{"translate": "your.key"}` and put the text in server lang tables —
`config/eden_ld/lang/<locale>.json` (e.g. `en_us.json`, `uk_ua.json`; re-read on `/reload`) or
`data/<ns>/eden_lang/<locale>.json` in a datapack. The server picks each player's client
language (falling back to `en_us`); a client resource pack that knows the key still wins. With
a `name`, the generated objective line shows under it.

| Field | Meaning |
| --- | --- |
| `name` | Optional title: text or `{"translate": "key"}` (server lang tables). Without it, the generated objective line is the title. |
| `objective` | `kill_mobs`, `craft_items`, `place_blocks`, `break_blocks`, `eat_food`, `catch_fish`, `cast_spells`, `complete_dungeon`, `stat`, or another mod's progress id (`modid:thing`). Required. |
| `target` | Optional filter: an id, or `#tag` — entity types for kills, items for crafting/eating, blocks for placing/mining, spells for casts. For `stat` it's required: the scoreboard stat name, e.g. `minecraft.custom:minecraft.jump`, or several joined by `|` (`minecraft.custom:minecraft.walk_one_cm|minecraft.custom:minecraft.sprint_one_cm`: walking and sprinting add up). Distance stats (`..._one_cm`) count centimeters but show in blocks (a `count` of 150000 reads "0 / 1500"). Omit to count anything. |
| `count` | How many are needed (default 1). |
| `icon` | Item shown on the card (default paper). |
| `weight` | Draw weight in the pool (default 10; 0 = never drawn). |
| `guild_xp` | Guild XP the claim gives the player's guild (default: config `guilds.daily_quest_xp`). |
| `rewards` | `items` (full item stacks, components allowed — pay money as Economy_LD coins: `economy_ld:bronze_coin` 1 LC, `silver_coin` 100, `gold_coin` 10 000, `emerald_coin` 1 000 000; stacks up to 99), optional `xp` points and `lc` (straight to the balance), `commands` run by the server (`{player}` = name), `text` note shown after the rewards (describe what commands give; text or `{"translate": ...}`). |

Eden counts kills (projectile kills count for the shooter), crafting (the game's "crafted" statistic: the crafting
grid with shift-click as the whole batch, furnaces and smokers, stonecutters, smithing, villager trades, and mod stations
that call `onCraftedBy`, such as Farmer's Delight's cooking pot — served with a bowl too, and shift-clicked with Fixes_LD), placing blocks (planting seeds counts), mining, eating, fishing, **finished Spell
Engine casts**, and **any vanilla statistic** (`stat` — same names as `/scoreboard` criteria;
distances are in centimeters, times in ticks).

**Test pool**: 15 starter quests (kill zombies/skeletons/spiders/cave spiders/#undead/blazes/
endermen, craft food, place blocks, eat, mine ores/logs, fish, cast spells, jump) ship in the
jar as a disabled datapack — `/datapack enable "eden_ld:test_dailies"` (then
`/dailies reset <player>` to redraw today's set). Disable it again once your own pool is ready. `complete_dungeon` counts won activity runs (target = the activity id), and
custom objectives from other mods through `EdenDailyApi` (see API.md).

### Kits

With **Kits_LD** (0.2.0+) on the server, the **Kits** tab lists the kits a player can see and lets them
claim them ([docs/PLAN-kits.md](docs/PLAN-kits.md)). Kits_LD decides everything: which kits show
(`hidden_when_locked` hides a kit from players without its permission), who may claim one (`kits_ld.kit.<name>`),
the cooldown or one-time claim, and the claim itself (items into their saved slots, the kit's commands). Kits are
made and edited with Kits_LD's `/kit save` and `/kit editor`.

Each kit is a card: its icon and name (with the kit's `&` colors), a status — **Ready** (with "once every 2d" or
"a one-time kit"), **Ready in 1h 20m** counting down (the card turns claimable at zero), **Claimed** for one-time
kits, or **Locked** with the kit's own `lock_message` — and **Preview** and **Claim**. Preview shows the kit laid
out like the inventory it lands in: armor and offhand on the left, the three rows and the hotbar beside them,
trinkets below, each item with its tooltip. Claiming says what happened in a notice; it's refused while the player
is busy (the tutorial, a duel), like every hub reward. The tab's badge counts the kits ready to claim (Settings →
Notifications → Kits to claim).

**`/kits`** opens the Kits tab for players with Eden on their client; vanilla clients keep Kits_LD's chat list, and
`/kit claim <name>` works as before. The tab shows only where the server runs Kits_LD.

### Waystones

With [Blay's Waystones](https://modrinth.com/mod/waystones) on the server, the hub mirrors
your waystones — the tab only appears when the mod is installed.

- **Favorites** (left): waystones you've starred (☆/★ on any row). This is the Waystones
  mod's own Favorites group, so stars match its menus. **Drag** favorites up or down into your own
  order (kept on the server, per player); drag a waystone from the right onto the favorites to star
  it right where you drop it, or a favorite out to the right to unstar it.
- **Right-click a waystone's name** for **Rename…** (your own name for it — the Waystones mod's
  per-player alias, shown in its menus too; only you see it; saving it empty brings the original
  back), **Use the original name**, favorites, and **Forget waystone…** (asks first; it leaves your
  list and the Waystones menus until you activate it again — global and guild-shared stones always
  stay). Hover a renamed stone for its real name.
- **Waystones** (right), in sections: **Mine** (you own it), **Guild** (owned by a guildmate,
  with their name), **Friends'** (owned by a Minestar friend, with their name), **Global**, and
  **Activated** (anything else you've activated); click a section's heading to fold it (kept on this
  computer). A divider between the two columns can be dragged.
  One search covers both columns and matches owner names too. Rows show the dimension, plus
  the distance in your current dimension.
- **Hub teleports follow Eden's rules, not the Waystones mod's**: no XP/item cost, a
  cooldown (config `hub.waystone_cooldown_seconds`, default 30), and no teleporting while
  **PvP combat-tagged** (see [PvP combat tag](#pvp-combat-tag)). Busy players (BusyLib) can't
  teleport either. Waystones itself still validates the stone and moves your pets.
- **Per-role cooldown**: set the LuckPerms meta key `eden_ld.waystone_cooldown` (seconds;
  `0` = no cooldown), e.g. `/lp group prime meta set eden_ld.waystone_cooldown 10`.
- A fixed status line at the bottom counts down the cooldown / PvP block and briefly shows
  why a teleport was refused; a successful teleport closes the hub.
- The list updates live when you activate a stone or one is renamed or removed, and when
  guild membership changes.
- **Guild waystones**: on this server, Waystones' **"Visible to Team"** setting means *visible
  to the owner's guild*. Guildmates see such a stone (without having to activate it) in the
  hub's Guild section and in all of Waystones' own menus — waystone blocks, warp stones and
  scrolls, the inventory button, portstones — and can travel there. Waystones' own
  scoreboard-team matching is replaced: TEAM stones it would offer through a shared scoreboard
  team (Duels_LD puts players in those during matches) are hidden unless you activated them.
  Sharestone networks and the admin `/waystones` inspection menu are left as they are. A stone
  switched to or from "Visible to Team" shows up in the hub the next time the tab is opened.
  Waystones' own wording follows: the option reads **"Visible to Guild"** and its menu group
  **"Guild"** (English and Ukrainian), via an always-on built-in resource pack (Eden's plain lang
  files would lose to Waystones', since mod assets load alphabetically).

### Activities

Dungeons, raids and mob arenas as picture cards — **All · Dungeons · Raids · Arenas · Ranked PvP · Duels**
filters, sorting by **name / required level / type** (ascending or descending), and "Your level: N"
on top. **Ranked PvP** (with Duels_LD) shows the [duel queues and top lists](#ranked-pvp) in the same page,
**Duels** (with a Duels_LD that has wager duels) the [wager duels](#duels-wager-duels). Each filter's tooltip says
which is which.

- **Cards** show only a picture and the name. A locked card is dimmed with "🔒 Locked · Minimum
  level N" — N is the level of its first enabled difficulty. Clicking an open card opens the
  activity's lobby screen (lobbies, leaderboard, invites — Arenas_LD); closing that screen with Esc
  brings the hub back on this tab.
- **Partymates below the level:** a ⚠ in the card's corner; its tooltip names who (online
  partymates, against the level the card opens at).
- **Closed for maintenance** (set in the Moderation window): the card is dimmed with "Closed" and
  can't be clicked, and nobody can enter — not the card, not a lobby block (Eden's entry gate refuses
  first, before the level). Staff with `eden_ld.admin.dungeons` still can, to test it; runs already
  going finish normally.
- **Set up in the Moderation window** (Activities section, `eden_ld.admin.dungeons`): every activity
  from every source is listed with whether the hub **shows** it, whether it's **closed for
  maintenance**, its **card art** (any profile background) and the **level** each difficulty needs
  (one level for arenas). **New activities are hidden** until turned on there; hidden ones aren't on
  the tab and give no unlock notice (their lobby block, if any, still works). Changes save themselves
  and reach players at once. The section also shows live runs and the run history — see
  [Moderation window](#moderation-window).
- **Levels** come from a Pufferfish Skills tree: config `activities.level_category` (a category id,
  e.g. `puffish_skills:combat`). While it's empty nothing is locked (the log says so once).
  Each difficulty needs its own level, and **every party member** must have it — Arenas_LD asks Eden
  when a lobby picks a difficulty, when someone joins, and for everyone when a run starts.
- **New unlocks**: when a player's level opens an activity (checked every
  `activities.unlock_check_seconds`, default 30), they get a chat line, the Activities tab a badge,
  Home a "New activity unlocked" card, and the card glows on their next visit. Settings →
  Notifications → "New activities" turns the badge and card off.
- **Stats** per player and difficulty (clears, best time; best wave for arenas) are kept in the world
  and shown in the Moderation window; won runs count for the `complete_dungeon` daily objective.
  Every finished run is also recorded once server-wide (`data/eden_ld/activity_history.dat`): the last
  50 runs of each activity and per difficulty its runs, wins, best clear and the last 200 clear times
  (for a median). A run staff ended is listed there but counts for nothing (no stats, no progress, no
  daily); staff recording a clear (Complete, `/activities complete`) adds player stats only.

**Where activities come from**: **Arenas_LD** 4.6.0+ (its `ArenasApi`: every dungeon, raid and
arena with its id, name and difficulties; the card opens its lobby screen from anywhere; Eden is its
entry gate; finished runs feed the stats and dailies — Arenas knows nothing of levels or card art),
and datapack files for anything else or for testing (their `level`s and `card_art` are the defaults
until the Moderation window changes them) — `data/<namespace>/hub_activities/<name>.json` (id `<namespace>:<name>`, `/reload`):

```json
{
  "type": "dungeon",
  "name": "Sunken Crypt",
  "difficulties": [{ "id": "easy", "level": 0 }, { "id": "normal", "level": 5 }, { "id": "hard", "level": 15 }],
  "card_art": "eden_ld:twilight",
  "open_command": "warp crypt {player}"
}
```

`type`: `dungeon`, `raid` or `arena` (arenas use `"level"` instead of difficulties). `card_art`: a
profile background id — backgrounds with no rule are locked and hidden in the profile picker, so
card pictures don't show there unless you open them in Moderation → Customization. `open_command`
runs as the server when the card is clicked (without it, the player is told there's no lobby).

### Wardrobe

Everything a player can wear, by category — **Backgrounds**, **Hub themes** and **Titles** (1.3.134, see
[Titles](#titles); built to take character cosmetics later) — looks filtered **All · Owned · Shop**. Each card shows the picture (a
drawn preview for themes) and **Worn ✔**, **Owned**, its price, or 🔒. Clicking one opens it big:

- **Wear** it (backgrounds can be **taken off**), or **Buy** it when it's for sale (prices and who
  sees what are set in Moderation → Customization).
- **Gift…** anything that has a price: type a player's name and an optional note; the giver pays,
  the other player gets it unlocked at once (online or not) and a mail — in their language — saying
  who it's from. Refused when they already have it, for yourself, or for unknown names.

**Where wardrobes live (1.3.134).** What each player owns and picked, and the sale rules, are kept in their own
folder **outside the world**, so a new world or a season wipe keeps them (the beta's wardrobes in `hub.dat` are no
longer read — dropped, no migration). Default: `eden_ld_wardrobe/` in the server root, next to `world/` and `mods/`:

```
eden_ld_wardrobe/
  README.txt               what the folder is and how to move it (written once)
  players/<uuid>.json      per player: owned + picked, one block per type
  themes/rules.json        hub themes: open/locked, groups, hidden, price (Moderation → Customization)
  backgrounds/rules.json   profile backgrounds: the same
  titles/definitions.json  title definitions (any other titles/*.json is merged in; see Titles)
  grants/                  bulk title grant lists (.txt); applied lists move to grants/done/
  grants/pending-by-name.json  titles given to names the server has never seen, until their next join
```

A player file is small, readable JSON (`name` is only for staff; the uuid in the file name counts):

```json
{
  "name": "Le_Dok",
  "themes":      { "owned": ["eden_ld:dark"],   "selected": "eden_ld:dark" },
  "backgrounds": { "owned": ["eden_ld:aurora"], "selected": "eden_ld:aurora" },
  "titles":      { "owned": ["beta_autumn_2026"], "active": "beta_autumn_2026", "passive": [] }
}
```

(`titles.unseen` lists titles given while the player was offline that they haven't been told about yet; it empties at
their next join.)

Blocks a newer Eden adds are kept when an older one rewrites the file. A rule file maps each id to
`{"locked", "groups", "hidden", "price"}`; it is read at the start and again on `/reload`, and written whenever staff
change a rule.

- **Loading and saving:** a player's file is read off the server thread when they join (their hub theme follows a
  moment later) or when someone needs it (a gift, a staff unlock, their profile or card). Changes are written by a
  background writer (temp file + move, so a file is never half-written): at most every 5 s while online, at once for
  offline players, and always at leave and at the server stop. A write that fails (full disk, I/O error) is logged and
  tried again every 5 s; what still fails at the stop is listed in the log. Gifts and
  `/hub theme|background unlock|lock` work for offline players.
- **Missing folder:** created empty at the start (everyone has the free looks only). **Missing player file:** they own
  nothing yet; the file appears with their first change.
- **Broken player file** (not valid JSON or not a wardrobe): renamed to `<uuid>.json.broken-<millis>` and logged as an
  ERROR; that player has the defaults and nothing is written for them until the next start. Fix the file and rename it
  back with the server stopped. **A disk error** reading it (I/O error, permissions) leaves the file where it is, with
  the same in-memory defaults and no writes. While a player's wardrobe can't be saved, buying, gifting to them and staff
  unlocks/locks are **refused** (a paid one is refunded), so nobody pays for a look that is gone at the restart.
- **Broken `rules.json`:** renamed the same way at the start (no rules of that kind until it is fixed); a single bad
  entry is skipped with a warning and the others apply. A disk error leaves the file alone and staff rule changes of
  that kind are refused until a `/reload` reads it. On `/reload` an unusable file keeps the rules in use, and a kind
  staff changed during the reload keeps their change.
- **Config:** `config/eden_ld/wardrobe.json` → `folder` (default `"eden_ld_wardrobe"`): relative to the server root or
  an absolute path; read at the start only. One running server per folder. If `wardrobe.json` itself can't be read,
  the server does **not** fall back to the default folder: wardrobes aren't loaded or saved that session and sales,
  gifts and unlocks are refused (ERROR in the log).

**Moving it between seasons or worlds:** stop the server, copy `eden_ld_wardrobe/` to the new server root (or leave
it where it is when only `world/` changes), start. Nothing in `world/` is needed. Keep it in the usual backups; to start
everyone's wardrobe empty on purpose, move the folder away (e.g. to `backup/`) before the start. Edit player files only
while the server is stopped (a running server writes over them).

### Titles

(1.3.134) A **title** is a short formatted text such as «Архітектор Едему · Осінь 2026», given for contests, events
and seasons. A player can own many: they **show one** (or none) and may put others into **passive slots**. Titles can
carry buffs (attribute modifiers): the shown title's `active` effects, and each slotted title's `passive` effects.

**Where they show:** a smaller line above the player's name tag (only where the name tag shows; dimmed and hidden
behind blocks while sneaking, like the name), under the name on their profile page and hover card, after the name on
Friends-tab cards (smaller), and in the tab list for players who chose *Title* there. Never in chat. Each viewer reads
titles in their hub language (Settings → Visual), else their game language; unknown languages fall back to `en_us`.

**Wardrobe → Titles:** every owned title in its own look, its description and effects ("When shown: +3 Block
Interaction Range", "In a passive slot: +1 …"), **Show / Hide**, and **Put in a passive slot / Take out of the slot**
with the slots used (`Passive slots: 2 / 5`). A title can't be shown and slotted at once (showing a slotted one takes it
out of its slot). The server checks every pick (owned, defined, free slot).

**Definitions:** `eden_ld_wardrobe/titles/definitions.json`; every other `titles/*.json` (except `rules.json`, kept
for sale rules later) is merged in, `definitions.json` first, then by file name (a later file wins a repeated id, with
a warning). Read at the start and on `/reload`, off the server thread. The first start with a wardrobe folder writes
the approved autumn 2026 titles into `definitions.json` when `titles/` has no `.json` yet, and leaves
`titles/.defaults-written`: while that marker exists they are never written again (deleting the titles on purpose
keeps them deleted). Only the effects that really apply (known, allowed attributes) are sent to clients and listed.

```json
{
  "base_contest_autumn_2026_1": {
    "name": { "uk_ua": "Архітектор Едему · Осінь 2026", "en_us": "Architect of Eden · Autumn 2026" },
    "description": { "uk_ua": "1 місце «Конкурсу баз», осінь 2026", "en_us": "1st place, «Base contest», autumn 2026" },
    "format": { "color": "#f0c040", "bold": false },
    "active":  [ { "attribute": "minecraft:player.block_interaction_range", "amount": 3.0 } ],
    "passive": [ { "attribute": "minecraft:player.block_interaction_range", "amount": 1.0 } ],
    "sort": 10
  },
  "beta_autumn_2026": {
    "name": { "uk_ua": "Бета Едему · Осінь 2026", "en_us": "Eden Autumn beta 2026" },
    "description": { "uk_ua": "+0.33 удачі (~5% більше здобичі)", "en_us": "+0.33 Luck (~5% more loot)" },
    "format": { "gradient": ["#5fd068", "#ff9a3c"] },
    "active": [ { "attribute": "minecraft:generic.luck", "amount": 0.33, "operation": "add_value" } ],
    "sort": 20
  }
}
```

- **id**: lowercase `a-z 0-9 _ . - /`, up to 64. Season titles get their own ids with the season in the name
  («<Title> · <Season> <Year>», e.g. `base_contest_winter_2026_1`).
- **name** (required) and **description** (optional): `{ "uk_ua": …, "en_us": … }`, or one string for every language.
  Names longer than 36 visible characters are cut (a warning in the log); descriptions at 256.
- **format**, one of three:
  - `{ "color": "#rrggbb" }` with optional `"bold"`, `"italic"`, `"underlined"`;
  - `{ "gradient": ["#5fd068", "#ff9a3c"] }` — 2 to 4 colors spread over the letters (the flags work too);
  - `{ "legacy": "&6&l" }` — LuckPerms-style codes (`&c`, `&l`, `&#rrggbb`, tags like `<#ff8800>`) put before the
    name, or around it with `{name}`: `"&#f0c040✦ &e{name}"`.
  No format: plain text.
- **active** / **passive**: effects `{ "attribute": id, "amount": number, "operation": "add_value" |
  "add_multiplied_base" | "add_multiplied_total" }` (`add_value` when left out; an id without a namespace means
  `minecraft:`). An unknown attribute, or one not in `config/eden_ld/wardrobe.json` → `title_attributes` when that list
  isn't empty (it is empty = every attribute allowed, LeDok), is logged and left out. Block reach is
  `minecraft:player.block_interaction_range` (placing and breaking). The shipped titles never touch
  `minecraft:player.entity_interaction_range` (melee reach), but every attribute is allowed: **a title someone gives
  `entity_interaction_range` changes melee reach, PvP included** (list allowed attributes in `title_attributes` to
  rule that out). Luck (`minecraft:generic.luck`) always `add_value` (its base is 0, so a multiplied one does
  nothing). A title raising `generic.max_health` keeps the player's health over a relog or respawn (the part the
  login cut off goes back; full after a death).
- **sort**: lower first in lists (then by id).
- A broken title is skipped with a warning and the rest load; a file that isn't JSON is skipped at the start, and on
  `/reload` the titles in use stay until it is fixed.
- A title removed from the files stays owned, but isn't shown or applied (and frees its slot) until it is back.

The autumn 2026 titles (written at the first start): `base_contest_autumn_2026_1` (gold, active +3 / passive +1
block reach), `_2` «Майстер будівель» (silver, +2 / +0.5), `_3` «Будівничий Едему» (bronze, +1.5 / +0.5),
`base_contest_autumn_2026_entrant` (grey, active +0.5), `beta_autumn_2026` (gradient green → orange, active +0.33
luck ≈ 5% more loot). **The reach values of places 2 and 3 are proposals: LeDok can change them in the file and
`/reload`.**

**Effects** are attribute modifiers with stable ids (`eden_ld:title/<id>/active/<n>`, `…/passive/<n>`), transient (not
saved with the player), so they never stack twice. They go on at the join (once the wardrobe file is read), after a
respawn, on every change and on `/reload`, and come off when a title is hidden, unslotted, taken, or its definition
removed. At a login or respawn any `eden_ld:title/…` modifier another mod saved on the player (even a permanent one)
is removed first. They stay on everywhere — rentals, ranked duels and runs too (LeDok).

**Passive slots:** 5, or the LuckPerms meta `eden_ld.title_passive_slots` (e.g. Prime 10; see
[LUCKPERMS.md](docs/LUCKPERMS.md)). When the number drops (Prime ends) the extra titles stay listed but only the first
ones work, until it rises again.

**Giving** (`eden_ld.admin.titles`, op 2 without LuckPerms): `/eden title give|take <player> <id>`,
`/eden title list [player]`, `/eden title set <player> active <id|none>`, `/eden title grants apply`. A player is a
name (online, or known to this server's user cache — never a Mojang lookup) or a uuid (anyone: offline and never-seen
players' files are written); `give`/`take` also take a selector (`@p`, online players). `give` to a name the server
has never seen is **remembered** (`grants/pending-by-name.json`) and becomes theirs at that name's **next join**
(whoever joins with that name; `take <name> <id>` cancels it, `list <name>` shows it). The server rewrites that file
whole on every change, so edit it by hand only while the server is stopped. A player whose wardrobe file can't be read
this session (README → Wardrobe) is never given or changed: the command answers in red, and a name's waiting grants
stay waiting. Other mods: [API.md](API.md) → Wardrobe titles.

**Bulk grant lists** (e.g. every beta player): a `.txt` file in `eden_ld_wardrobe/grants/`:

```
# beta_autumn_2026.txt — the title id from the file name, or from a "title:" line
title: beta_autumn_2026
0f3c2a6e-…-uuid  Le_Dok      (a uuid, with or without dashes; the name after it only helps staff)
Demanis                      (a name alone: known players by name, else remembered for their next join)
```

Applied at every start and with `/eden title grants apply` (one run at a time): idempotent (owning it already is
skipped), a summary per list in the log (`given / had it / remembered by name / not saveable now / bad lines`), then
the list moves to `grants/done/` (the command says whether the move worked). Players whose wardrobe can't be saved
right now get nothing; their lines go to a new `grants/<list>-retry-<time>.txt` to apply again later. A list for a
title that isn't defined stays in `grants/` with an error. Lists can be dropped in before a season opens (no world
needed).

**Telling the player:** a chat line and a toast — «Ви отримали титул «…»! Оберіть його в Гардеробі.» — at once when
online, else a few seconds after their next join.

**Payloads (server and pack together):** `wardrobe_data` (+ titles), `profile_data` (+ shown title), `name_styles`
(+ shown title), new `title_defs` (S2C, join and reload), `title_action` (C2S), `title_received` (S2C).

### Ranked PvP

With **Duels_LD** 1.4.0+ on the server, ranked duels in the hub — the **Ranked PvP** filter of the
[Activities](#activities) tab (it hides without the mod; it was called Duels until wager duels took the name in
1.3.12 — its tour and part ids still say `duels`):

- **A card per mode** (1v1, 2v2): rating, leaderboard place, wins · losses · draws with the win
  rate, and **Find match / Leave queue**. While searching the card shows the time and the rating
  range it has widened to; then "Match found" while an arena frees up, and "In a match". Both modes
  can search at once. Refusals (party too big, not the leader, partymate busy, no arena set up)
  come as a notice.
- **2v2 and parties**: a party of exactly 2 queues together and only its leader starts or stops the
  search; on your own you're paired with a random partner. The card says which applies.
- **Battle rewards today** (with Economy_LD): what you've earned from duels against the daily cap.
- **Recent matches** (your last 20: result, mode, opponents and teammate, rating change, length,
  when) and **Top 1v1 / Top 2v2** (the top 20; you're highlighted, or shown below with your place).
- While the tab is open, the server pushes every queue change, match start and end, and party
  change, and refreshes every 5 seconds. Duels' own screen (B) and commands keep working.
- **Outside the tab:** while you're in a queue, Home shows "Ranked PvP: searching for a 1v1 match · 0:42" with
  **Leave queue**; when your match starts, a bell and a notice in the screen corner (you may be
  looking elsewhere). Settings → Notifications → Ranked PvP turns both off.
- **Rental kit picker** (shared with Arenas_LD runs): every rental kit of the match's level with its items and spell
  choice. Since 1.3.159 a mod can limit it to some kits and open a **ban step** in the same screen (mark up to N kits
  red, then Confirm; banning none is allowed), used by Duels tournaments. Players on an older client skip the ban step.
  Staff can try it with `/eden rental ban-test <player> <level> <bans> [seconds]`. Details: API.md, "The rental picker".
  Rental kits in Arenas_LD dungeons and raids can be turned off with `rental.json` `"arenas": false` (1.3.161, needs a
  restart): runs then use players' own gear, while duels and tournaments keep the picker. A controller set to "rental
  kits only" refuses to start then, so set those to optional or off.

### Duels (wager duels)

With a **Duels_LD** that has wager duels (1.6.0+, switched on in its config, Economy_LD present) the **Duels**
filter of [Activities](#activities) shows players' 1v1 duels for a stake of items and coins: the winner takes both
stakes, ratings don't move. Duels_LD owns the rules, the duel bank (escrow) and the fights; Eden only draws these
pages from `DuelsApi` and calls its actions. Items never pass through the hub: the screens that move them are
Duels' own. Three pages, under **Create duel**:

- **Announcements** — every open announcement (and personal challenges to you) as a card: `#1042`, the author and
  their wager record (W · L · D), the stake (coins, the first three items with their full tooltips, "+N more" with
  the rest in its tooltip), the time left counting down (or "Preparing for the fight" / "Fight in progress" while
  the timer is paused, what's left in the tooltip), the number of offers, "Challenge to …" on a personal one, and
  the comment. Sort **Newest / Coins** (coins only: items can't be weighed), show **All / Money / Items** (a mixed
  stake is in both). Your own announcement is pinned on top whatever the filter, with **Offers** (to My duels)
  and **Cancel** (confirmed). Others' have **Terms**.
- **My duels** — "In the duel bank: 500 󿼀 + 3 items" (the items in its tooltip) and your record; your
  announcement with every offer on it (online dot, the challenger's stake, **Review**, **Accept**, **Decline** —
  Accept needs the challenger online and first asks "If you lose, you lose everything you staked", unless
  Settings → Privacy → Duels → Skip the stake-loss warning is on); your offers on others' announcements (state,
  **Withdraw** while pending); personal challenges to you (**Offer a stake**, **Decline**).
- **History** — your last 50 wager duels: number, opponent, result, fight time, date, both stakes, and **Report**
  (a complaint of up to 300 characters goes to Moderation → Reports with the duel's number and log; once per duel,
  then "Reported"). Your record on top.
- Announcements and My duels carry the moderator's fairness warning: nobody has to play fair; report a cheat with
  the duel number.
- **Create duel**, **Terms** / **Offer a stake** and **Review** open Duels' stake and review screens, which replace
  the hub. Until the server's Duels_LD can open them from the hub (`openCreate` / `openTerms` / `openReview`) they're
  disabled with "Coming soon" — `/duel` works meanwhile. Eden finds them by reflection, so a newer Duels_LD lights
  them up with no Eden update.
- Every action answers with Duels' own words as a toast (green done, red refused). While a page is open the server
  pushes it again on every change to your wagers, every change of a public announcement (Announcements), and every
  5 seconds on My duels (online dots).
- With an older Duels_LD (no wager API) or wager duels switched off, the filter isn't there. See
  [docs/PLAN-wager-duels-hub.md](docs/PLAN-wager-duels-hub.md).

### PvP toggle

Players choose whether they take part in PvP (docs/PLAN-pvp-toggle.md) — explorers who don't want it can still
play and explore the world. **Everyone starts with PvP off** (new and existing players).

- **Switching**: the button right of the hub button in the inventory (the Ranked PvP icon's crossed swords, lit while
  on, dimmed while off, shaded while the cooldown runs; its tooltip says the state, the cooldown or combat time
  left, and "PvP is off here" where the dimension overrides it), or `/pvp on` / `/pvp off`; `/pvp` alone shows the
  state. After any switch the next one waits **1 minute**, both ways, across relogs and restarts; a
  [combat-tagged](#pvp-combat-tag) player can't switch at all. Admins: `/eden pvp player <players> [on|off]` (no
  cooldown, no combat check; the player is told). Clients older than 1.3.3 get no button and count as off unless
  they use `/pvp`.
- **Where it counts**: each dimension's PvP mode ([World rules](#world-rules)) — **off** (spawn: everyone counts
  as off), **toggle** (the player's own switch; the default while `server.properties` has `pvp=true`) or **on**
  (everyone counts as on). A player's state where they stand is their *effective* state.
- **Who does what to whom** — between two players, their pets and summons counting as their owner. "Team" means
  the same party or guild (unless friendly-fire protection is suspended, as for a duel), or the same scoreboard
  team with friendly fire off (Arenas run teams, a Duels side):

  | | Same team | Different or no team |
  |---|---|---|
  | Both on, or both off | **Friends**: heals and buffs land, no damage | both on: **enemies** (damage, no heals); both off: **ignore** |
  | One on, one off | **Ignore** (party or guild) — a run team stays **friends** | **Ignore** |

  **Ignore** means nothing lands either way: no damage, heals or buffs, no slows, pulls or knockback; area spells
  and sweeps pass over them, they aren't spell targets or highlighted, arrows and spell projectiles fly through,
  splash and lingering potions skip them — so a PvP-off guildmate can't heal or buff a PvP-on fighter risk-free.
  Splash and lingering potions give friends only their beneficial effects and enemies only their harmful (and
  neutral) ones. **Duels**: two players in the same running match follow the duel's teams (opponents are
  enemies, partners friends) whatever their switches; a duelist and anyone outside the match ignore each other.
  Run teams (dungeons, raids, arenas) stay friends whatever the switches.
- **Pets and summons** follow their owner: tamed animals, horses, dragons, Spell Engine summons, Draugr's Flame
  Atronach and Archers Expansion's Alter Ego. Nobody can hurt a pet whose owner they may not hurt, and a pet never
  goes after a player, pet or summon its owner may not hurt (it doesn't take them as a target at all).
- **Hitting someone you ignore** (melee) says why in the action bar, at most every 2 seconds: "Bob has PvP off",
  "Bob is in a duel", "Your PvP is off (/pvp on)", "You're in a duel" or "PvP is off here".
- **Nameplates**: players whose effective state is on where they stand show the crossed swords after their name
  above their head (after a guild tag and the party tint).
- **Tutorials** can point at the button: spotlight id `eden_ld:inventory/pvp_button`.
- **Under the hood**: the flag and the last switch time are per-player hub settings (`pvp`, `pvp_switched`); the
  server tells each client its own state and the world's mode (`PvpState`) and everyone's switch and duel
  (`PvpPlayers`), so Spell Engine and Better Combat target on the client as the server decides. Spell Engine's
  relations have no "ignore", so Eden refuses ignored pairs at its action gate (`EntityRelations.actionAllowed`).

### PvP combat tag

When one player's damage lands on another (melee, arrows, spells), **both** are combat-tagged
for `combat.pvp_tag_seconds` (default 30). While tagged they can't use hub waystone teleports, switch their
[PvP](#pvp-toggle), and — with `combat.pvp_tag_blocks_flight` (default on) — can't fly: elytra and wings are
grounded through the flight rules (a player already gliding gets Slow Falling). Hits between
partymates never land, so they never tag anyone.

While tagged, every heal a player gets is multiplied by `combat.pvp_healing_received` (default 0.5).

**Open-world PvP damage** (1.3.158, `combat.pvp_damage_multiplier`, default 0.1, LeDok 2026-12-11): everything one
player's side deals to another player (melee, projectiles, spells, pets and summons, and burning, poison, wither or
bleeding that player caused) does a tenth of its damage, after armor and the damage reduction (its PvP share). 1 = off.
Full damage in Duels_LD matches and in `combat.pvp_damage_full_dimensions` (default `yggdrasil:dungeon_dim`,
`yggdrasil:raid_dim`, `yggdrasil:pvp_dim`). Self-damage and mobs are unchanged. Re-read on `/reload`.

**Slower natural regeneration after any damage** (1.3.143, `combat.combat_regen`, LeDok 2026-12-04). For
`window_seconds` (10) after a player last took damage from any source — mobs, bosses, players, the environment — each
natural-regeneration heal (vanilla's from food, and FloraFare's curve heal) is multiplied by
`natural_regen_multiplier` (0.1), at the full food cost. Every new hit restarts the window. Damage types in
`ignore_damage_types` (default `minecraft:fall`, `minecraft:starve`) don't start it. Potions, the Regeneration effect,
spells, skill-tree heals and heals from other players are untouched. It runs beside `pvp_regen` below: while both
windows are open the smaller multiplier wins (they don't multiply), and `pvp_healing_received` still applies on top
while combat-tagged. There is no HUD hint yet.

**Slower natural regeneration in PvP** (1.3.129, `combat.pvp_regen`). For `window_seconds` (15) after a player last
took damage from another player, each natural-regeneration heal (from a full hunger bar or saturation, including the
Saturation effect) is multiplied by `natural_regen_multiplier` (0.25). It still costs the full exhaustion, so food
drains at the normal rate for a quarter of the healing. With FloraFare's `regenMode "curve"` (the Fallen Eden
server's), FloraFare's own curve heal is shrunk the same way, and its cost is charged for the heal it meant to give. Every new PvP hit restarts the window. `pvp_healing_received`
applies on top, so with the defaults a tagged player's natural regeneration is 0.25 × 0.5 = 12.5% of vanilla.
- **What counts as PvP damage:** a hit, shot or spell from another player, or from their pet or summon. Hazards
  another player caused count too, as the `hazards.json` rules with `"pvp": true` attribute them: their poison or
  wither, lightning they called, fire they set (or burning within `hazards.pvp_seconds` of their hit), and freezing
  or bleeding within `hazards.pvp_seconds` of their hit.
- **What it leaves alone:** potions, spells, skill-tree heals and the Regeneration effect.
- **Where:** the server, in all PvP (open world, arenas, duels). The window lives in memory: a relog keeps it, a
  restart clears it.

### Mail

An MMO-style mailbox tab (needs [Economy_LD](../Economy_LD) 1.0.8 or newer, which stores the mail; without
it the tab stays hidden, and an older Economy_LD refuses to load alongside Eden). Everything a player is owed arrives here: dungeon, raid, arena and duel rewards, auction
results, offline payments, returned coins, messages from staff — and pending **website purchases**
(Minestar): one pinned entry per purchase (its name ×quantity) with **Claim**, and **Claim all** when there are
several. They are read from Minestar each time, so they never expire and stay pending on the website until
claimed; the join message about them opens this tab (`/hub mail`), and `/shop-receive` claims them all.

- **List** (newest first): the mail's kind, title, date and time left, an unread dot, and a marker when
  it still holds items or coins. Filters: All, Unread, With items. **Claim all** takes every mail whose
  items fit; **Delete read** clears read mail that holds nothing.
- **Open mail**: title, sender, date, "deleted in N days", the text, the attached items, coins and
  wardrobe unlocks, **Claim** (all items must fit the inventory; coins go straight to the wallet) or **Delete** once
  claimed. Opening a mail marks it read.
- **Wardrobe unlocks by mail** (1.3.135): a mail can carry hub themes, profile backgrounds and titles (staff add them
  in Moderation → Mail; other mods through `EdenWardrobeApi.mailExtra`, see API.md). They show as cards beside the
  items — the look's picture (a drawn preview for themes) or the title in its own format — and **Claim** unlocks them
  together with the items and coins, with the usual chat line (a title also gets its toast). A claim is all or
  nothing: while the player's wardrobe can't be saved (see [Wardrobe](#wardrobe)), or a mailed title no longer
  exists, nothing is given and the mail stays with the reason; something they already own counts as claimed (a look
  only open to them through a group or free rule is still recorded as theirs, so it stays if the rule changes). Claim
  all takes the other mails and says how many wait. A mail still holding an unlock can't be deleted. An unlock that
  can never be claimed (its title was deleted, or the data is broken) is marked on its card: it doesn't hold up the
  mail's items and LC — claiming them keeps it in a new *Undelivered attachments* mail — and a mail holding only such
  unlocks can be deleted. Stored as an
  Economy_LD mail extra of type `eden_ld:wardrobe` with the data `theme:<id>`, `background:<id>` or `title:<id>`.
- **Text** is Markdown (VectorLib's: `**bold**`, `*italic*`, `{#ff8800}color{/}`, `# headings`,
  `{size:1.5}sizes{/}`, `-# subtext`). Staff mail can carry one version per language — each player reads
  their own, else the default — and `{player}` / Placeholder API placeholders filled in for each reader.
- **Wallet bar** along the bottom shows your Economy_LD balance and **Deposit all**, which deposits
  every coin and money bag you carry. Economy_LD toasts the outcome and refreshes the balance.
- **Tab badge**: the unread count (Settings → Notifications → Unread mail), and a Home card.
- **On join**, about 3 seconds in (after the join messages): "You have 3 unread letters. **[Open mail]**"
  (it runs `/hub mail`) — only when there is unread mail, not during the tutorial, and not with
  Settings → Notifications → Unread mail off.
- **Letters from the administration** (1.3.21): when staff send one (Moderation → Mail), every recipient online gets
  "✉ New mail from the administration: «Title» **[Open mail]**" at once (the title in their language). On join, unread
  staff letters get their own line ("✉ You have an unread letter from the administration: «Title»", or the count and
  the newest title) — even with the Unread mail notification off, but not during the tutorial; the "unread letters"
  line then counts only the rest.
- Claiming (mail and purchases) is refused while BusyLib reports the player busy (duel, dungeon run, the
  tutorial).
- Expired mail is deleted with whatever it still holds (Economy_LD's `mail.systemExpiryDays`, 7 days,
  for automatic mail; staff choose up to `mail.maxExpiryDays`, 30).

### Moderation window

Staff get a **Moderation** tab (anyone with an `eden_ld.admin.*` node or a BanHammer command, or op)
that opens a separate window — a plain, dense editor rather than the hub theme. The sidebar lists only
the sections you may use:

- **Mail** (`eden_ld.admin.mail`): write a mail to **players** (by name), **everyone** (players who
  join later get it too, until it expires) or **LuckPerms groups** (their direct members when it's
  sent). Sender name, expiry (days, up to Economy_LD's `mail.maxExpiryDays`), coins, and items in up to
  `mail.maxItems` slots — click an item in your inventory, or drag one from **EMI**'s panel (it shows
  beside the window, which moves left to make room; the players' hub never shows EMI); the slots hold
  copies, you keep yours. Scrolling a slot changes the count, right-click clears it.
  - **Add from wardrobe** (1.3.135, under your inventory): pick a kind — hub theme, profile background or title —
    and one of the looks this client knows or the server's title definitions (searchable); up to 16 per mail, shown
    as chips (click one to take it out) and as cards in the preview. Recipients unlock them by claiming the mail (see
    [Mail](#mail)); same `eden_ld.admin.mail` node as items and LC. **Send** refuses a title that no longer exists.
  - One title and text **per language** (★ marks the default, read by players whose language has no
    version). **Edit text…** opens the text on a screen of its own: VectorLib's editor (bold,
    italic, colors, headings, sizes; **{PH}** lists every placeholder on the server — `{player}`,
    `{player_uuid}` and all Placeholder API ones — with its value for you) beside a **preview** of
    the mail exactly as the Mail tab will show it, with your own placeholder values.
  - **Drafts** save themselves on the server while you type — close the window, leave, restart, and
    they're still there; several per admin. The list names each by its title (or when it was
    started); **✎** gives one a name of its own, **+** starts a new one, **✕** deletes it.
  - **Send** checks first: how many players it reaches, names nobody has joined with, and anything
    missing (a title, recipients); then asks to confirm.
- **Mail log** (your own mail with `eden_ld.admin.mail`; everyone's with `eden_ld.admin.mail.log`):
  sent staff mail with its recipients, how many read and claimed it, the mail as players see it (wardrobe unlocks
  included), and
  **Recall** (it disappears for everyone; claimed items stay claimed).
- **News** (`eden_ld.admin.news`): the Home tab's news — Markdown, one text per language (★ the
  default), written on the same text screen with the Home tab as the preview. **Publish** puts it on
  everyone's Home tab at once (placeholders filled in for each reader); **Revert** drops unpublished
  changes. Kept in the world's data. From the console too (1.3.150): `/eden news export` writes
  `config/eden_ld/news/<lang>.md` + `news.json` (`{"default": "uk_ua"}`), `/eden news publish` publishes those files
  like the Publish button (a language without a file, or with an empty one, keeps its text; nothing is published if a
  file is too long or misnamed), `/eden news show` lists what's published, `/eden news remove <lang>` drops a language.
- **Customization**, with a tab each for **Backgrounds** (`eden_ld.admin.backgrounds`) and **Hub
  themes** (`eden_ld.admin.themes`): every profile background or theme with its state (themes as a
  small drawn preview); for the one picked, a big preview and its rule — **locked by default** (off: everyone may use it), **unlocked for
  LuckPerms groups** (checkboxes; members through other groups count too), **hidden while locked**
  (on: players who can't use it don't see it; off: they see it locked), and a **price** in LC (0: not
  for sale). Changes save themselves. See [Profile](#profile).
- **Activities** (`eden_ld.admin.dungeons`): every dungeon, raid and arena from every source, each in
  the list with its type, shown or hidden, the level it opens at and live markers — ▶ runs going,
  ⌛ instances cooling down, ⚠ setup warnings, **Closed**. For the one picked: the card preview;
  **Shown in the hub** and **Closed for maintenance** (see [Activities](#activities)); the required
  levels and card art; and, where its source supports them (Arenas_LD 4.9.0+; datapack activities have
  none), **Teleport** (to its controller; the window closes), **Admin screen** and **✎** rename (ops
  only — Arenas accepts op edits only; Esc on the admin screen comes back here), a **Live** block —
  every instance with a Free / Running / Cooldown chip and the cooldown left, the runs in progress
  (difficulty, phase, time and time left, players) each with **End run**, **End all runs**, open lobbies
  and the queue — and **Warnings** in words (no id given, no name, no difficulties, no instances,
  instances pending removal, controller gone — **Forget** drops a lost one). Ending a run asks first;
  its players leave as on a loss and nothing counts. **Run history** (every source): per difficulty
  "Normal · 34 runs · 62% won · median 8:12 · best 5:40" (best wave for arenas) and the last 10 runs
  (when, difficulty, won / lost / ended by staff, time or wave, players). While the section is open it
  refreshes about every 2 s (light: markers and the picked activity only). Every action is logged with
  who did it.
- **Players**: search anyone who has joined — with nothing typed, who's online and then the 30 most
  recently active ("3 h ago"); offline players need at least 2 letters, and the search waits a quarter second
  after the last key (1.3.137: names and dates come from an index built once at start, off the server thread,
  and kept by joins and quits, so searching costs the server no file reads) — and open their page.
  Its **summary** (1.3.138, folds away with ▴) heads every tab: the UUID (⧉ copies it), online or last seen and
  first seen, playtime on this server (shown to staff even when the player made their profile private, marked "(private)", and
  each such look is recorded in the staff audit as `playtime.view`), guild and rank, LuckPerms groups, LC
  (Economy_LD's `economy_ld.balance.others`), active punishments with their end and the warning count (with a
  BanHammer command or the punishment log), and the reports **filed by** and **about** them (with
  `eden_ld.admin.reports`; **Show** lists the newest of each, and a click opens the case in Reports with «←» back to
  the page; old complaints that only named their target aren't counted). The slow parts are read off the server
  thread and come in one answer. Then its buttons, each checked on the server and recorded in the staff audit:
  **TP** (`eden_ld.admin.teleport`, online players; `tp.player`), **Inventory** / **Ender chest** (with
  [InvView](https://www.curseforge.com/minecraft/mc-mods/inv-view): runs `/view inv|echest <player>` as you, so InvView's
  `invview.command.*` nodes and protected players apply; `inv.view` / `echest.view`) and **Deaths** (with
  DeathsHelper_LD: runs `/deaths view <player>` as you, opening its death log with restore and delete as its
  `deathshelper_ld.*` nodes allow; `deaths.view`) and **Ledger 24h** (1.3.141, with
  [Ledger](https://modrinth.com/mod/ledger): runs `/ledger search source:<player> after:1d` as you, so Ledger's
  `ledger.commands.search` node applies; its results come in your chat, so the window closes (a refusal is said in chat too); `ledger.search`; for
  a vanished player you may not see, only what they did before vanishing is searched). A button shows only when its
  mod is installed and you may run its command. Under the summary (1.3.140, folded with it) the **states** lines, each only with its node, each button
  checked on the server and recorded in the staff audit:
  - **Tutorial** (`eden_ld.admin.tutorial`): done / skipped / in progress / not started (offline: done or skipped from
    hub data, else "not done"); **Start** (as `/eden tutorial start`; refused while they rent a build) and **Finish**
    (as `/eden tutorial finish`, only while they're in it), online players only (`tutorial.start|finish`).
  - **Rental** (`eden_ld.admin.rental`): whether a rental build is running (kit, session and age in the tooltip, a
    stash left over from a restart marked red) and **End** — the same end as `/eden rental end`: rental items removed,
    their own items and skill tree back (a dead player gets them at the respawn, an offline one at the next login);
    `rental.end`.
  - **PvP** (`eden_ld.admin.world`): their own switch and, online, the mode where they stand (off for everyone, their
    switch, on for everyone); **Turn on / off** as `/eden pvp player` (no cooldown, they're told, offline too;
    `pvp.on|off`).
  A button that needs the player online is off with the reason in its tooltip. Its tabs, each for staff with its node:
  - **Punish** (with [BanHammer](https://modrinth.com/mod/banhammer)): **Ban, IP ban, Mute, Warn** —
    permanent or for a while (1h, 1d, 7d, 30d, or any length like `2d12h`) — or **Kick**, with a
    reason and optionally **Silent** (only staff see the chat message); lift active punishments
    (**Unban, Unban IP, Unmute, Unwarn**; **Pardon all**), and their history. It runs BanHammer's own
    commands as you, so its permission nodes (`banhammer.punish.ban`, `banhammer.unpunish.unban`, …),
    protected players, duration limits, messages, warn actions and Discord webhooks all apply — you
    only get the buttons you may use, and its replies show in the window.
    - **Rule ▾ / Preset ▾** (1.3.139, from [`moderation.json`](#moderation-presets-moderationjson)): **Rule** picks the
      rule broken, and the reason is written as `[R2.1] text`; **Preset** (only that rule's presets once a rule is
      picked) fills in the kind, the length, the reason (in your hub language) and its rule — nothing is applied until
      **Apply**. There is no warn ladder and no step counting: the presets are only suggestions.
    - **From a report**: a report's **Punish** opens the form *for that report* («For report #128», ✕ drops it): the
      reason ends in ` #128`, and the punishment adds a staff-only line to the report's thread («Punishment from this
      report: Mute for Bob (1h)»). A line under the reason shows it as it will be written. Another player clears it,
      and the picked rule too (as does Apply). The server takes the report only from staff with
      `eden_ld.admin.reports`, and only when the punished player is that report's target or reporter; otherwise the
      punishment goes through without the `#128` and the thread line.
    - **Change** (1.3.139), next to each active ban, IP ban, mute or warning you may both lift and issue: another
      length (or permanent) and reason in a small dialog; empty reason keeps the old one. The server removes exactly
      that punishment (not every one of its kind), issues the new one with BanHammer's command (so its nodes, limits
      and messages apply) with the reason ending in «(змінено, було: мут 1h)» / "(changed, was: mute 1h)" (in your
      language), and checks 3 s later that BanHammer has it. If not, the old one is put back as it was and you're told;
      a lifted warning is not put back (BanHammer would run its warn actions again) and the notice says to issue it by
      hand. Audited as `punish.change` (one entry, old and new) and, on failure, `punish.change.failed`; from a report
      the thread gets «Punishment changed …». The dialog has its own **Silent** switch (starting as the form's) and its
      own report — the `#128` already in the old reason (✕ drops it), never the form's — and shows the reason as it
      will read; the form's rule isn't sent (a `[R2.1]` already in the old reason stays). One change per player at a
      time, and while a change is being checked other punishments and lifts of that player from the window are
      refused. The new punishment gets a second look 3 s later before the old one is put back (a slow BanHammer
      database); `punish.change.failed` is written after the put-back and says whether it worked. The removal also
      drops the punishment from BanHammer's local cache (`cachePunishmentsLocally`), so it stops being enforced at
      once, and Eden's chat check rereads the mutes. If the server stops while a change is unchecked, it is checked
      (and put back) during the stop; one still being removed gets `punish.change.unverified` to check by hand.
    - **Kick** is off for offline players («Kick: unavailable — player offline»), and the server refuses it too.
  - **Unlocks** (`eden_ld.admin.themes` / `eden_ld.admin.backgrounds`): every hub theme and profile
    background with what the player has — open to them (free, by rule or group), unlocked for them
    (**Lock** takes it back), or locked (**Unlock**).
  - **Dailies** (`eden_ld.admin.dailies`): today's quests and progress, rerolls used, **Give** extra
    rerolls for today, **Reset today**.
  - **Activities** (`eden_ld.admin.dungeons`): the player's activity level (while online), and every
    activity with the level it opens at and clears per difficulty; **Complete** (records a won run
    without a time) and **Reset** (forgets its stats).
  - **Emojis** (`eden_ld.admin.emojis`): their favorite-emoji and sticker slots, bonus grants with
    when they end; give more (amount, duration like `30d` or permanent) or clear them.
  - **Titles** (`eden_ld.admin.titles`, 1.3.140): the titles they own (★ shown, ◆ in a passive slot), the shown one
    and the passive slots used (the limit while they're online); **Show** / **None** set the shown title, **Take**
    takes one (confirmed), **Give ▾** picks any defined title they don't have (searchable). The same calls as
    `/eden title give|take|set active`, offline players too (their wardrobe file); `title.give|take|set`.
  - **Economy** (1.3.141, with Economy_LD, its `economy_ld.admin.history` (unset: op level 2, as `/ecoadmin history`)
    and its `economy_ld.balance.others`; read-only): their LC balance,
    Economy_LD's transaction log for them (newest 60: payments, `/ecoadmin` gives / takes / sets, coin deposits and
    withdrawals, shop buys and sells, auction buyouts, sales and fees, with + / − and the other side; older ones with `/ecoadmin history`) and their mailbox (the newest 40
    mails: kind, sender, title, the LC / item stacks / extras each carries and whether it was claimed, with totals of
    what is still unclaimed). Read from Economy_LD's database off the server thread; ⟳ reads it again (rate-limited
    with the player page; when the limit refuses one, the tab says so and ⟳ asks again). Each look is recorded in the staff audit as `economy.view` (once per player per 10
    minutes). For a vanished player you may not see, the balance, the whole transaction log («not available right
    now»), mails from after they vanished and the mails' claimed marks are left out. Money is changed only with
    `/ecoadmin`.
- **Punishments** (`eden_ld.admin.punish.log`): everyone's latest punishments from BanHammer's history
  (`storeAllPunishmentsInHistory`, on by default); the player's name is a **▸ link** (with the Players section) that
  opens their page, and «← Покарання» comes back to the log.
- **Reports** (`eden_ld.admin.reports`): one queue for everything players send staff — their own **bug
  reports, complaints about a player, ideas and other** (the hub's «Звернення» tab, the inventory button,
  `/report [player]`), other mods' reports through `EdenModerationApi.report` (Duels_LD: disputed wager duels) and
  suggestions through `EdenModerationApi.suggest` (Codex_LD entries, DataRewriter recipes). A report is **New**,
  **Under review**, **Accepted** or **Rejected** (the last two count as handled). The list (the newest 500 of the
  filter) filters by state — **To do** (new and under review, with the count), **Needs staff** (open ones where the
  next move is staff's: nobody answered yet, or the reporter wrote last), **Waiting for player** (staff spoke last),
  **Mine** (open ones you took), **Closed** — each status on its own, **All** — and by type (every type, bugs, complaints, ideas, other, from mods). The
  **search** runs on the server over every report, not just the loaded rows: `#128` jumps to that report whatever
  the filters say; anything else (a name, a word, a bare number) looks in the reporter's and the reported
  player's names, the reference, the text and the conversation, within the filters. Each row shows #id, the type and
  reference, who sent it (● when they wrote last), an **age chip** (green under 2 hours, amber under a day, red after;
  dim once handled) and a **state pill**: **NEEDS STAFF** (blue while new), **WAITING FOR PLAYER** or **CLOSED**
  (in the status's color). The case: one header (#id and type, the state pill, the status and who set it, who has
  it with **Take it** / **Release**, when it was filed), then **Reporter** and, for a complaint, **Target**, each with
  **Profile** (their player page), **Punish** (the page on its Punish tab, with BanHammer rights) and **TP** (to where
  they were when it was filed). Old complaints that kept only the name find the player in the server's user cache
  only when filed within the last 37 days (a changed name can't pass to someone else sooner); older ones show the
  name with no player link. Below scrolls the **conversation**: the player's text, the **Evidence** fold (where the
  reporter — and for a complaint the reported player — was, the time and Eden's version, for a complaint what the
  reporter's chat showed, and the mod's log), replies to the player and **private notes** (tinted, staff only), up
  to 60 messages (staff-only promise, mail and punishment lines don't count: a report keeps the latest 40 of those
  besides). Under it one composer with two modes: **Reply to player** (they see it in their tab and get Eden
  mail; **Template ▾**: the server's reply templates from [`moderation.json`](#moderation-presets-moderationjson) that
  fit the report's kind, in the reporter's language — their hub language, else their game's while online, else
  Ukrainian — with `{player}` `{target}` `{id}` `{staff}` filled in; the text goes after what you typed, never over
  it, and a template with a status preselects it; without any, four built-in ones) with **Send and save**, which sends the reply and the status picked next to it in one
  step (one mail to the reporter; with nothing typed it saves the status only; a plain reply still takes a new
  report under review), or **Private note** (**Add note**). What you type is kept **per report** for the session
  (another case, a player page, an editor, closing the window); it clears only when the server confirms that very
  send. **Reward** (with `eden_ld.admin.mail`) opens the mail composer addressed to the reporter; **Open in editor**
  opens a suggestion in its mod's review screen, and Esc there comes back to the report. Every change is logged
  with who made it, and the reporter hears about a new status or reply by mail.
  - **Promised** (1.3.139): **Promise…** opens a small form under the header: what was promised (optional) and by
    when (1 / 3 / 7 days, or a typed date such as `30.11`). The header then shows «Обіцяно до 30.11 / Promised by
    Nov 30» (amber; red once the day has passed; green once kept) with **Done**, **Edit** and **Remove**, and the
    queue marks the report with ⏳ (red when overdue). Setting, changing, keeping and removing a promise each add a
    system line to the thread (staff only: the reporter's tab never shows promise or mail lines), raise the
    revision, and go to the staff audit (`report.promise.set|edit|done|remove`). Choosing **Accepted** or
    **Rejected** for a report with an open promise asks «close anyway?» first. Old reports simply have none.
  - **Reward ↔ mail** (1.3.139): a mail sent from **Reward** stays linked to its report (if the reporter is still a
    recipient): the thread gets «✉ Mail #57 sent», the case lists it with sent / read / claimed (asked of Economy_LD
    off the server thread when the case is opened, at most every 30 s, and when the reporter opens or claims mail),
    the mail log's audience says `· report #128`, and the audit has `report.reward` and `report.mail`. An open
    promise without a mail takes the first one sent; when the player **claims** it, the promise is marked kept on
    its own (a mail with nothing to claim, text only, needs **Done** by hand).
  - **Merge duplicates** (1.3.141): **Merge into…** on an open case lists the open reports from the same reporter or
    about the same complaint target (newest 8), and **Find** looks one up by `#number`. Merging closes this report as
    accepted with the state **MERGED** («ОБ'ЄДНАНО») and «Merged into #N», copies its text and the first 40 evidence
    lines (first, so a long thread never pushes them out) into #N's thread as a folded staff-only block (then its
    conversation, staff notes and the blocks of reports merged into it before; at most 8000 characters). A merged
    report is never pruned while the case it went into is still open, so its full thread and evidence stay there, and lists it on #N («Merged here: #a, #b», each a link). Its
    reporter gets a neutral line in their tab and a mail («handled together with another submission») without the
    other report's number or reporter. Not into itself or a closed report, not a closed report, not one with an
    open promise (keep or remove it first), at most 20 into one report. A report that was merged itself is followed to
    the report it went into (so there are no chains of closed reports). The edit lock applies to both reports; the
    audit has `report.merge`. Opening a merged report again (a status of New or Reviewing) undoes the merge both ways
    (staff-only lines in both threads); its copied block stays in #N, and merging it again replaces that block.
  - **Close selected** (1.3.141): **Select** in the header shows tick boxes on open reports (a click ticks, **All on
    the list**, **Clear**; at most 50). The panel picks **Accepted** or **Rejected** and an optional short public
    reply, sent to each reporter as with Send and save; a confirm dialog gives the count (and how many have an open
    promise). Ticks are kept only on open reports the list shows (a filter or search change drops the rest), and
    opening a case from elsewhere leaves selection mode. The server closes each one on its own, skips those changed
    since they were listed (the edit lock), already closed, or with an open promise (named in the answer), says
    "Closed: N. Skipped: M." and writes a `report.bulk_close` audit entry per report (with its reporter) plus one with
    all the ids. Skipped reports stay ticked (at their current state) with the typed reply, so they can be checked
    and closed again; the reply clears once some closed, and selection mode ends when no tick is left.
  - **Land owner** (1.3.141, with Open Parties and Claims): under the reporter and the target, «Land there: Bob's
    claim (party Foxes)» / unclaimed / server claim: who owns the claim now at the position the evidence recorded
    when the report was filed. Looked up in OPAC's memory when the case is sent; without OPAC (or if its API
    changes) the line is just missing.
  - **No overwrites**: every report has a revision number, raised by each change (staff or the reporter). A save
    made on an older one is refused — "#128 was changed by Evora first: reloaded" — with the fresh report shown, a
    line under the composer naming who changed it, and your typed reply and picked status kept, so you check and try
    again.
  - **Live**: when someone else changes or files a report, the window learns within a second. The list reloads by
    itself unless you are typing; then a banner says how many reports changed (**N changed: Refresh**, ⟳ in the
    header does the same). The sidebar shows the counts (**Reports 4 · 2!**: to do, and in orange how many wait
    for staff), and so does the hub's Moderation tab badge. A new report shows a pop-up while the window is open;
    **Alerts** in the header mutes it (kept on this computer, `config/eden_ld/moderation_client.json`). Picking a
    report or acting on one sends back only that report, not the 500 rows.
  - **Where the window opens** (from the hub tab): on Reports when you have the node and any are to do, else on
    the section you last used this session, else on your first one. From a report, Profile / Punish open the player
    page with **← Back to #128** in the sidebar (also from Punishments → a player, and Reward → Mail), back to the
    same case with the filters, search and scroll as they were; a sidebar click starts over.
  - **Small windows**: at comfortable sizes the queue sits beside the case; in a small window (1280×720 at GUI
    scale 3) the queue and the case each take the full width, with **← Reports** back to the queue.
  - **Sidebar**: Reports, Players and Punishments on top, then the other pages grouped — Communication (Mail, Mail
    log, News, Polls), World and groups (Activities, World settings, Guilds, Parties), Server (Customization,
    Server).
  Online staff with the node also get "New report #12 … **[Open]**" in chat when one is filed, and a count of open
  reports about 3 seconds after joining while any are open; [Open] runs `/hub reports` (on a new report:
  `/hub reports <id>`, which opens the window on that case). A player may file 5 reports
  per 10 minutes (and have at most 10 open); the world keeps the newest 2000 (`data/eden_ld/reports.dat`; past that,
  handled ones older than 90 days go first).
- **Guilds** (`eden_ld.admin.guilds`, 1.3.21): every guild in a list (`[TAG] name` in its color,
  members, leader; ❄ while its bank is frozen; a search field over it filters by tag or name, 1.3.140), and the picked
  one in sub-tabs:
  - **Overview**: founded, join mode, message of the day, level and XP (into the level / to the next,
    and in all), members / limit with the member upgrades bought, claims in use / limit with the claim
    upgrades and what members' Prime adds (without OPAC guild claims: says so), the bank's LC and vault
    tabs bought / the cap, pending applications (name, how long ago), and the guild's **staff log**
    (newest first: when, who, what, and the reason; the newest 200 are kept with the guild).
  - **Members**: online dot or when they were last here (from the same index as Players), a **▸** to the member's
    page in Players (1.3.140, for staff who have the Players section; «←» comes back to the guild),
    rank, the date they joined (members from before 1.3.21 show "—"), the claims their Prime brings,
    what they took from the bank today (items, LC), and on how many of the current board's quests
    they helped.
  - **Bank**: the balance, every vault tab as a read-only grid (hover an item for its tooltip; only
    the tab looked at is sent, and stacks too large to send whole come without their details), the
    tab's rights per rank and each rank's daily LC limit, and the **audit log** with a filter —
    all / deposits / withdrawals / purchases / rights / staff, and one player.
  - **Chat** (also needs `eden_ld.admin.guild_chat`; hidden without it, and the server refuses the
    data): the guild's stored chat (the last 50 lines), read-only, newest at the bottom.
  - **Quests**: the daily and weekly boards — each quest, its progress and goal (or done), when the
    board resets, and the three members who helped most.

  **Staff actions**, each confirmed with a **reason** (required, up to 200 characters), checked on
  the server, written to the server log and the guild's staff log, and answered with a toast:
  **Rename**, **Tag** and **Color** (the founding rules: unique name of 3–24 characters, unique tag of
  1–5 letters or digits; the members are told in chat and in the guild's chat, and tags above heads
  follow); per member **Rank** (anything below leader), **Kick** (not the leader) and **Make leader**
  (the old leader becomes vice-leader and the guild's claims follow, as in a normal transfer);
  **Guild XP** (add or take; levels follow as with `/guild-admin xp`), **New quests** (as
  `/guild-admin quests reset`), **Bank LC** (add or take, never below 0; in the bank's own log for the
  members too) and **Freeze bank** / **Unfreeze bank** (see the guild bank above); **Disband** as
  before (the reason goes to the server log only — the guild is gone).
- **Parties** (`eden_ld.admin.parties`): every one with its leader and members (online dot; **▸** opens a member's
  page in Players, 1.3.140), and **Disband** with a **reason** (1.3.140: required, up to 120 characters; the members
  read it in chat, the server log and the Staff log keep it).
- **Polls**: while a poll runs, its votes and time left refresh every 2 seconds as long as the section is open
  (1.3.140).
- **World settings** (`eden_ld.admin.world`): a column of pages — **GLOBAL**, then every dimension,
  each marked with how many things it changes and ⬜ when it has a border — each a settings page with a
  search box. GLOBAL: the server-wide gamerules (as `/gamerule`) — **Global**, the six with one value for the
  whole server that no dimension can change (keepInventory, doDaylightCycle, doWeatherCycle, reducedDebugInfo,
  doImmediateRespawn, doLimitedCrafting); **Gamerules** and **Modded** (the mods' rules), the defaults a dimension
  can set for itself — a rule some dimension does set says which, with their values ("Set differently in: Nether:
  Off").
  A dimension: **General** (PvP mode — server's, off, each player's choice, on —, difficulty, flight), **Gamerules** (only those that can differ per
  dimension; the Overworld's page also has the Overworld-only ones, which set the server-wide value),
  **Modded** and **Border**. A reset arrow takes a value back to GLOBAL's (on GLOBAL, to Minecraft's
  default); changes apply at once and are logged with who made them. A number is sent on Enter, on leaving
  its box, or by a wheel or arrow step once you've clicked into it — the wheel over a box or slider you
  haven't clicked scrolls the page. Moving a border — switching it on, its size or center (with their Set
  buttons), *Center on me* — asks first, saying where it will be. See [World rules](#world-rules).
- **Server**: **Reload emojis** (`eden_ld.admin.emojis`); **Write list** — every command and the level it
  needs, to `eden_ld-commands.md` (`eden_ld.admin.commands`); and the **op-only commands**
  (`eden_ld.admin.commands`) — pick commands to keep for ops whatever their mod allows; saved to
  `commands.json` and applied at once.
- **Staff log** (1.3.139, «Журнал дій»; last in the Server group): the staff audit, newest first, 50 a page.
  Everyone who can open the window sees **their own** actions; `eden_ld.admin.audit` (in `eden_ld.admin.*`) sees
  **everyone's** and gets a **Who** menu. The server decides whose rows go out, whatever the window asks. Filters:
  section (punish, reports, teleport, views, mail, guilds, parties, polls, activities, dailies, emojis, unlocks,
  server, titles, tutorial, rental, PvP, on duty, vanish, tournaments, and deaths: DeathsHelper_LD 1.0.7's
  `deathshelper_ld:deaths.restore` / `deaths.delete` / `deaths.view`, shown as "restore" / "delete" / "view"; with
  DeathsHelper 1.0.7+ it logs every `/deaths view`, typed or from Moderation, and Eden no longer adds its own `deaths.view`, 1.3.187), player (name part or UUID, sent a moment after the last key), **Views only** (`inv.view`, `echest.view`,
  `deaths.view`, `playtime.view`, `economy.view`, `ledger.search`). By default it pages through the **newest 2000 actions** kept in memory (this run
  plus what was read back from this and last month's files at start); **This and last month** searches those two
  files instead, off the server thread (the newest 5000 matches; kept a minute per staff member for paging). Older
  months are only on disk in `eden_ld_staff_audit/`. Each row: local time, staff member, section, action, the player
  (or report) and the detail; long text is cut, the tooltip has all of it. Clicking a row about a report opens that
  report, any other row with a player opens their page; «← Журнал дій» comes back with the filters and page kept.
  Since 1.3.139 each audit line also stores the target's name as it was then (`target_name`), so offline and renamed
  players read well; older lines show the current name. Reading the log isn't itself audited.

The inventory key doesn't close the window (it isn't an inventory); Esc does.

#### Staff chat, on duty, vanish (1.3.140)

- **Staff chat** (`eden_ld.admin.staffchat`): `/s <message>` goes to every online player with the node, tagged
  **[STAFF]** / **[ПЕРСОНАЛ]** in teal. `/s` alone toggles: your typed chat goes to staff chat until you type `/s`
  again (an action bar reminder shows meanwhile; a `!g` / `!l` / `!p` / `!gd` prefix still sends one line to that
  channel). Same checks as Eden's channels (256 characters, no `§` or control characters, the shared rate limit),
  **except mutes**: a staff member muted in public chat may still talk to staff with `/s <message>` — the mute is
  about public chat, and staff need to coordinate. The `/s` toggle doesn't help while muted: BanHammer blocks every
  typed chat line of a muted player before Eden sees it (the toggle message says to use `/s <message>`). A `!g`-style
  one-shot counts only for a line sent within 2 s, and switching the toggle on drops a pending one, so a line that
  never arrived as chat can't send a later staff line to a public channel. The lines are sent as plain system packets: never through a Fabric chat event (so
  Minestar's Discord bridge, which listens to `CHAT_MESSAGE`, never sees them), not in the recent Global chat, not
  kept for complaints (`ChatRecall`), not in the staff audit. The server log has them as `[Staff chat] name: text`.
  The toggle is in memory (off after a relog). Losing the node while it is on switches it off with a notice (the
  reminder checks every 3 s); a line typed in that moment is dropped with a notice, never sent to a public channel.
- **On duty**: `/duty` toggles it for anyone who can open the Moderation window. Saved in the player's own file
  (attachment `eden_ld:on_duty`), so it survives a relog. While at least one on-duty staff member with
  `eden_ld.admin.reports` is online, only on-duty staff get the report chat lines (new report, a player's reply) and
  the window's report toasts; with nobody on duty everyone with the node gets them, as before. The "store full" alert
  and the join summary still go to everyone. Only *active* on-duty staff count: idle for at most 10 minutes (vanilla's
  last-action time), not the report's own reporter or complained-about player, and, for toasts, running Eden's
  client; otherwise everyone with the node is told. A report's assignee always gets the reporter's replies. On-duty
  staff are reminded of it on every join. Moderation → Reports shows **Online staff: …** under its header (hover it
  for the full list), on-duty ones first and marked (vanished staff only to those who may see them). Audited as
  `duty.on` / `duty.off`.
- **Vanish** (`eden_ld.admin.vanish`): `/vanish` toggles it. Saved in the player's own file (attachment
  `eden_ld:vanished`): you rejoin vanished, with no join line. Players **with** the node still see you (marked
  "[vanished]" in the tab list) and get a quiet "joined / left (vanished)" note; everyone else:
  - never gets your entity (vanilla's tracker is told not to broadcast you), your tab list entry (removed from every
    player info packet they get, also the list a later joiner receives), your join / leave lines (vanishing shows them
    a fake leave line, unvanishing a fake join), your deaths and advancements, the sounds you make (also the ones
    vanilla plays for everyone, such as attacks, eating or an item breaking, when they come from within 1.5 blocks
    of you; a sound of someone else right next to you is held back too), or your block cracking;
  - doesn't count you in the server list (count and sample), the tab header's `{online}` or vanilla's `/list`;
  - doesn't get your name from `/report` or `/ignore` tab completion, nor your UUID in Eden's name styles or tab
    order payloads;
  - sees you offline in Eden's lists: party and guild members (and invite candidates), friends (offline, not "online
    elsewhere") and the server player list, complaint candidates, the Moderation search, Xaero's map tracking of
    guild and party members, activity cards' party levels, the Moderation player page (states row, party and guild
    member lists) for staff without the node; `@name` of a vanished player stays plain text; `/msg`, party, guild,
    DM group and Arenas invites answer "not online"; a vanished leaver isn't a "recently here" complaint candidate.
    A vanished party member only *looks* offline to party mates without the node: the membership is kept, vanishing
    starts no offline grace and doesn't hand the lead over (no "removed for being offline" while you're connected), and
    you keep the party alive when the last visible member logs out; a new leader is picked from visible members first.
    A real logout starts the normal offline grace. Friends see your "last seen"
    as when you were last visible (stamped when you vanish and when you leave visible, attachment
    `eden_ld:last_visible`), as does the player page for staff without the node; the page's TP button and its Titles
    tab treat you as offline for them.
  - Command selectors of players without the node don't find you (`EntitySelector`): `/duel <you>`, `/tp <you>`,
    `@a`, `/msg` from a client without Eden answer "No player was found". Eden's PvP players payload leaves you out.
  - Projectiles of players who may not see you fly through you; their damage (also explosions, area attacks, mob hits)
    and effects (splash and lingering potions) don't land. Damage without an attacker (falling, lava, `/kill`) does.
  - Chests, barrels, ender chests and shulker boxes you open stay shut for everyone (no lid, sound or vibration).
  - Simple Voice Chat asks Eden whether a player can see you (a mixin on its vanish check): its player list, groups and
    proximity audio leave you out for non-viewers, updated when you toggle. FTB Teams' presence reads offline while
    you are vanished (for everyone, viewers too).
  - `/op` and `/deop` re-check who may see you (the node falls back to op level 2).
  - Mobs don't target you, you count like a spectator for sleeping, and you pick up items, XP and arrows **only
    while sneaking**. Eden's chat channels (typed chat, `/p`, `/g`, `/l`, hub chat panels), `/me` and `/say` are
    refused with a hint so you don't give yourself away; `/s` and DMs still work. An action bar reminder
    (**VANISHED** / **НЕВИДИМИЙ**) shows every 3 s. Audited as `vanish.on` / `vanish.off`. Losing the node while
    vanished makes you visible (audited as `vanish.off`, detail "node removed").
  - **Arenas_LD 4.45.2+** (1.3.141): its lobby invite picker and the controllers' busy marks leave vanished staff
    out through `ArenasApi.setPlayerVisibility` (found by reflection; older Arenas_LD still lists them).
  - **Known leaks** (other mods Eden can't steer cleanly): the Arenas_LD invite picker before 4.45.2, Duels_LD's player
    pickers (they list online players themselves; they need a visibility hook of their own), Open Parties and Claims' party member list, Polls' "didn't vote" count,
    the profile's "last seen" (updated at join), the platform's own online state in Minestar mode, containers of
    other mods (only vanilla's opener counting is silenced), arrows you shoot and blocks you change (visible as
    usual), and XP orbs drifting toward you. The Minestar bridge only relays `CHAT_MESSAGE` (Global chat) and counts playtime at join /
    leave, so it sends no join or leave line for you.

#### Moderation presets (`moderation.json`)

`config/eden_ld/moderation.json` (1.3.139) holds the server's **rules**, **punish presets** and **reply templates**
for the Moderation window. On first start Eden writes an example (the same as
[`docs/moderation.example.json`](docs/moderation.example.json)) with a few Fallen Eden-style entries: replace them with
the server's real rules. No restart or `/reload` is needed: when staff open the punish form or a report, the server
checks the file's date (at most every 5 s, off the server thread) and reads it again if it changed; open windows ask
again at most once a minute. A broken entry is skipped and named in the server log; a file that isn't valid JSON keeps
the last good config (logged). Keys starting with `_` are ignored.

```json
{
  "rules":   [{"tag": "R2.1", "name": {"uk": "Флуд і спам", "en": "Flood and spam"}}],
  "presets": [{"rule": "R2.1", "kind": "tempmute", "duration": "1h",
               "reason": {"uk": "Флуд у глобальному чаті", "en": "Flooding the global chat"}}],
  "replies": [{"id": "more_info", "title": {"uk": "Потрібні деталі", "en": "More details"},
               "text": {"uk": "Привіт, {player}! Розкажіть детальніше… — {staff}",
                        "en": "Hi {player}! Could you tell us more… — {staff}"},
               "kinds": ["bug", "complaint"], "status": "reviewing"}]
}
```

- **rules** (at most 100): `tag` (letters, digits, `.` `_` `-`, at most 12; unique) and `name` in `uk` / `en` (at most 60 characters).
- **presets** (at most 200): `rule` (optional, one of the tags), `kind` — `mute`, `tempmute`, `warn`, `tempwarn`,
  `ban`, `tempban` or `kick` — `duration` for the temp kinds (BanHammer's form: `30m`, `1h`, `7d`, `2d12h`), `reason`
  in `uk` / `en` (at most 180 characters). No ladder, no step counting.
- **replies** (at most 200): `id` (unique), `title` and `text` in `uk` / `en` (text at most 500), placeholders
  `{player}` (the reporter), `{target}` (a complaint's player), `{id}` (the report number), `{staff}` (who sends it);
  `kinds` (optional) — `bug`, `complaint`, `idea`, `other`, `mod` (reports and suggestions from other mods) or a full
  category id; `status` (optional) — `new`, `reviewing`, `accepted` or `rejected`, preselected next to **Send and save**.
- A text given as one plain string is used for both languages; a missing language takes the other's.

Staff get it through the window's usual admin request (area `moderation_config`) — anyone with a BanHammer command or
`eden_ld.admin.reports`. It only fills the forms: every punishment still runs BanHammer's command as the staff member.

### Profile

Every player has a **profile page** (the Profile tab; `/hub profile`; the level-up message links
there), laid out like the Minestar site's profile, on a background of their choice:

- **Header**: head with the Minestar level on a badge, name, **Prime**, the platform group, the
  guild, "member since" (Minestar registration date).
- **Total time**: hours on all Minestar servers, and on this one.
- **Minestar activity level** (named so it isn't mistaken for this server's skill tree level): Minestar's level as a ring, XP into the level and XP to the next.
- **Rewards**: the player's Minestar rewards (achievements) as icons framed in their rarity's color
  (common, rare, epic, legendary) — hover for title and description.
- **Level rewards** (own page): what the level gives now, what the next level gives, and a track
  of the reward levels around yours.

**Other players' profiles** open by clicking a friend's card or a player's face and name on the
Friends tab (right-click there for more, like **Remove friend**) and from the **Profile** button on
party and guild member cards — unavailable when their Settings → Privacy → **Who can see my
profile** (Anyone / Friends / No one) says no. The Profile bookmark always leads back to your own
page. Minestar data for offline friends is
fetched when the page opens (kept a few minutes).

**Backgrounds** (Steam-style): picked (and bought) in the [Wardrobe](#wardrobe) tab; it shows on
your profile, your Home card and the mini profile others see when they hover your card in their
Friends tab (it shows whatever your privacy setting — that only guards the profile page). The
cards in the Friends lists themselves always use the hub theme, so every name reads the same. The default is **no background** —
pages and cards keep the hub theme's look. Built in: Twilight, Old Parchment, Aurora, Embers, Pine
Forest, Deep Sea, Starfall, Blossom, Clouds, Dark Castle, Space, Desert, Knight's Camp, Umbrella, Dark Peak,
Frieren in the Snow, Frieren in the Sun, Green Forest, Lantern Field, Bright Castle, Windmill, Pink Forest,
Red Stones and Sakura. Blossom
and Desert are light pictures with dark text (`assets/eden_ld/textures/gui/profile_backgrounds/blossom/`
is the example to copy); pictures can be any 2:1 size — the newer ones are 1024×512. Who may use
which is set in the [Moderation window](#moderation-window)'s **Customization** section: open to
everyone (Twilight and Old Parchment until changed), or locked — then open to chosen LuckPerms groups,
**hidden** from other players' lists (the default) or shown to them locked, and **for sale** when it
has a price: the player clicks it, sees a big preview and "spend N LC on it?", and it's theirs (and
on their profile) once paid. Per player, `/hub background unlock <player> <background>` /
`/hub background lock …` (`eden_ld.admin.backgrounds`; OPs by default) still work — e.g. a shop
item — for offline players too (by name or uuid). Who owns what is kept in the [wardrobe folder](#wardrobe).

**Making a background** works like a hub theme — a JSON file per background
(`background.json`, may be just `{}`) in the background's folder of pictures,
`assets/<ns>/textures/gui/profile_backgrounds/<name>/`: `background.png` (2:1, e.g. 1024 × 512), and optionally
`card.png` (Friends cards, 512 × 128) and `home.png` (the Home card, 1024 × 128). The JSON can set
text colors for light pictures and how much the picture is darkened. The full
guide with every size and aspect ratio: [docs/THEMES.md](docs/THEMES.md).

**Level rewards** — the Minestar activity level gives perks (config `profile.level_perks`):

| Level | Gives (default rules) |
| --- | --- |
| 1, 3, 5, … (odd) | +1 emoji favorite slot |
| 2, 4, 6, … (even) | +1 saved sticker slot |
| 5, 15, 25, … | +5 claims on the player's own Open Parties and Claims limit |
| 10, 20, 30, … | +1 free daily quest reroll per day |
| 10 | +1 Etched song slot (with Etched server-audio.3+) |

Each rule is `{"perk", "from", "every", "amount", "until"}` — `amount` of the perk at level
`from`, then every `every` levels (0 = once), up to `until` (0 = no end); perks `emoji_slots`,
`sticker_slots`, `claims`, `daily_rerolls`, `etched_song_slots` (added to Etched's own slot limit, base or
LuckPerms `etched.song_slots`, through Etched's `SongSlotBonuses` API; Etched asks on every slot check). They add to the LuckPerms/config limits and
`/emojis bonus` grants. The level is re-read on join, when the Friends tab opens, and every
`profile.refresh_minutes` (10) while playing; the last seen level is kept in the world data, so the
perks hold before the next fetch. A player who levels up is told what they got (or what the next
reward is), with a link to their profile; the first time Eden sees a player's level, they're told
what it already gives. Bonus claims are added to OPAC's per-player bonus as a tracked difference
(an admin's own bonus stays), and follow rule changes on the next fetch.

### Themes

The hub's look is a **theme**: Parchment (default), **Dark**, and **Stone Tablet** ship built in.
Players pick theirs on the Settings tab (only for themselves; saved on the server, applied
from login). Who may use which is set like backgrounds, in the Moderation window's
**Customization → Hub themes** tab: open to everyone (Parchment and Dark until changed), or locked —
then open to chosen LuckPerms groups, hidden from the picker or shown there with 🔒, and **for
sale** when it has a price: the player picks it in Settings → Visual, sees a preview and "spend N
on it?", and it's theirs (and on) once paid. Per player: `/hub theme unlock <player> <theme>` /
`/hub theme lock <player> <theme>` (`eden_ld.admin.themes`; OPs by default), e.g.
`/hub theme unlock @p eden_ld:stone_tablet` as a quest or shop reward (offline players by name or uuid too). Owned and
picked themes are kept in the [wardrobe folder](#wardrobe), outside the world.

**Making a theme** needs only a resource pack (ship it with the modpack) — sizes and details for
themes and profile backgrounds in [docs/THEMES.md](docs/THEMES.md):

- One folder per theme, `assets/<ns>/textures/gui/themes/<name>/` — the theme's id is
  `<ns>:<name>` — holding `theme.json` and its textures: `panel.png` (48×48 nine-slice, 8 px border)
  and `button_normal.png`, `button_hover.png`, `button_disabled.png` (32×16 nine-slice, 4 px border).
  (`"textures"` in the JSON points elsewhere, e.g. to reuse parchment's.)

```json
{
  "name": { "translate": "hub_theme.mypack.frost" },
  "textures": "mypack:textures/gui/themes/frost/",
  "text_shadow": true,
  "palette": {
    "panel": "#1E2A33", "panel_2": "#24323D", "hairline": "#4A6272", "hairline_hi": "#0A1116",
    "row_bg": "#2A3A46", "row_bg_alt": "#24323D",
    "ink": "#E6F0F5", "ink_mid": "#C2D2DB", "ink_dim": "#7E929E",
    "accent": "#7FC8E8", "good": "#7FD08F", "warn": "#E8C070", "danger": "#E87A6A",
    "bar_track": "#121A20", "bar_fill": "#4A9AB8",
    "button_text": "#E6F0F5", "button_text_hover": "#FFFFFF", "button_text_disabled": "#5E7280",
    "panel_tint": "#FFFFFF"
  }
}
```

Everything is optional — a theme can be a palette over the parchment textures, or textures
only. `name` without a value uses the lang key `hub_theme.<ns>.<name>`. Colors are `#RRGGBB`
or `#AARRGGBB`; `text_shadow` suits dark themes. F3+T reloads themes live. Then open, sell or
unlock it in Moderation → Customization → Hub themes.

### Settings

Per-player preferences, saved on the server and enforced there, in sub-tabs like a game's
options. The search field (top right) finds a setting in any sub-tab by its name or description;
a setting moved off its default gets a small reset arrow beside it (its tooltip names the default).

- **Privacy**
  - **Allow party invites from** — *Anyone* (default), *Friends* (Minestar friends only; shown
    when Minestar is installed), or *No one*. Enforced for the hub and `/invite` alike.
  - **Show guild tag** — your `[TAG]` in chat, the tab list and above your head (off by default).
  - **In the player list show** — *Guild tag* (default) or *Title*: what the tab list shows beside your name.
  - **Who can see my profile** — *Anyone* (default), *Friends*, or *No one*; others' Profile
    buttons follow it (you always see your own).
  - **Duels** (shown when Duels_LD is installed; Duels reads them through `EdenSettingsApi`):
    - **Accept personal duel challenges** — others may challenge you to a wager duel with
      `/duel <name>` (default on).
    - **Skip the stake-loss warning** — no "you can lose your stake" popup before a wager duel;
      Duels' ready check always stays (default off).
  - **Ignored players** — everyone you ignore, each with *Stop ignoring* (the way back to someone
    offline and not your friend). See [Ignoring players](#ignoring-players).
- **Chat**
  - **New chat look** — the rounded chat panels in your hub theme's colors, with smooth motion and channel tabs
    (default on); off brings back the 1.2 chat (its pips). It applies the next time you open chat. See [Chat](#chat).
  - **Closed chat lines** (with the new look) — *Rounded strips* (default): while the chat is closed, each message
    sits on its own rounded strip in your theme's plate color, as strong as *Text Background Opacity* sets it;
    *Classic*: the previous band. Applies at once. (Without the rounded-box shader the classic band is used.)
  - **Mention sound volume** — the ping when someone writes `@YourName`: a slider, 0–100% (0 = off,
    default 90%). Letting go plays a test ping. No game slider changes it — not "Players", not master
    volume (the ping makes up for it); only master at 0%, which mutes the whole game, silences it.
  - **Death messages** / **Advancement messages** — see *Everyone's* (default), only your
    *Party & guild's* (and your own), or *Nobody's*.
  - **Server tips in chat** (1.3.153 client and server) — the [server tips](#server-tips) in the Global chat (default
    on). `/tips on|off` and the tip's own *[hide]* do the same on any client.
  - **Channels** — show or hide Global, Local, Party and Guild chat, and Discord messages, in
    your chat; with the new look a hidden channel also loses its tab (it shows again while it's
    the one you type into, e.g. after `/ch` or a click on its `[tag]`). Your own messages always
    show; the hub's Party and Guild tabs keep their chat. Discord lines are recognized by
    `chat.discord_line_marker` (`[Discord]`, Minestar's default format). With the new look, on
    servers that keep them (Eden 1.3.1+):
    - **All tab** — the tab with every channel together, first in the chat's tabs (default on).
    - **System messages in channel tabs** — the server's and other mods' lines also show in the
      Global, Local, Party and Guild tabs (default on); All and System always have them (system-only
      lines: only System, see [Chat](#chat)). Deaths and advancements follow their own settings above in
      every tab.

    With the 1.2 look (*New chat look* off): **Only the selected channel** — the chat shows just the
    channel you type into (Discord counts as Global), switching with it.
  - Hiding is done by your client: every line still arrives (marked with its kind by an
    invisible piece of text), hidden ones are just left out of the chat window — turn a kind
    back on and what you missed shows again (up to the chat's history size).
- **Recent Global chat on join**: a joining player gets the last `chat.join_history` (20)
  Global and Discord lines no older than `chat.join_history_minutes` (120), under a
  "Recent Global chat" header (kept in memory; a restart starts fresh).
- **Notifications** — which news the tabs point out: tabs you haven't opened, friend requests,
  party invites, guild invites, daily quests to claim, shop purchases (all on by default). *Unread
  mail* also turns off the unread-letters line on join (see [Mail](#mail)).
- **Visual**
  - **Hub theme** — see [Themes](#themes).
  - **Notification style** — *Badge* (default), *Glow*, or *Badge and glow*.
  - **Notification color** — *Theme* (the theme's `notification` color; parchment's is red) or
    red, orange, yellow, green, cyan, blue, purple, pink.
  - **Gear level badge** (Items) — loot gear shows its Dungeon Difficulty power level as a small "Lv. N" in the
    bottom-left corner of its icon, in the inventory, chests and other container screens (not the hotbar, not EMI);
    nothing on crafted or vanilla items. Colored by the gear's tier from the pack's loot tags
    `falleneden:gear/<weapons|armor|jewelry|relics>/tier_0…5` (the gear-tier page's palette lightened for gray slots: 0 `#B8BCC3`,
    1 `#B0BFCE`, 2 `#76D4DB`, 3 `#D6AEC9`, 4 `#C2ACF0`, 5 `#F4BE82`); gear in no tier tag takes its name's color. On by default;
    a display preference of this computer, kept in `config/eden_ld/client.json` (not on the server). Other mods' screens
    draw the same badge through `EdenGearLevelBadgeApi` (1.3.182; see API.md).
- **Shortcuts** — the [free cursor and shortcut bar](#free-cursor-and-shortcuts) (this computer's preferences).
- **Ally frames** (under Visual) — see [Ally frames](#ally-frames) (this computer's preferences).

### Ally frames

Party frames on the screen (player suggestion 57): everyone else in the player's party, or in a dungeon, raid or arena
everyone in that run (Arenas_LD 4.62.1+; see [Compatibility](#compatibility)).

- **A frame**: the frame itself is the health bar, in the color of the ally's class, with the spell book they wear (Spell
  Engine), head, name and health. Light grey after the health is the ally's [grey health](#fights-and-grey-health)
  (1.3.187; never wider than their missing health). Gold is absorption; the lowest ally under half has a red outline; downed (with the
  seconds left), out and offline allies are dimmed. No book: a red bar. More than 8 allies: two columns, 16 at most.
- **Settings** (hub ⚙ Settings → **Visual**, on the simple page and in Advanced alike; kept in
  `config/eden_ld/client.json` under `ally_frames`, so they survive a game restart): **Show** (on), **Ally health**
  *Number* (default, `61/240`) or *Percent*, **Frame size** 50–200% in steps of 10 (default 100), **Move…** (a screen
  to drag the frames anywhere, arrow keys, Shift for 10, size with the wheel or − and +, and its own **Reset**), and
  **Reset** (place and size back to the defaults). The place is a share of the window, so it survives another GUI scale or window size; the
  default is the middle of the left edge.
- **What is sent**: `eden_ld:ally_health_v2` (every 5 ticks; `ally_health` until 1.3.186, so a 1.3.186 game shows no
  Eden frames on a 1.3.187 server and Arenas keeps its sidebar there) and `eden_ld:ally_books` (every 40), only to players whose list
  changed: name, health, absorption, grey health, state, and the book as a bare item with its icon data (only of allies in the
  same party or run). Vanished staff look offline, in parties and in runs. Clients that don't know the packets are skipped.

### Free cursor and shortcuts

**Hold Left Alt** (Controls → Eden LD → *Free cursor*) and the mouse cursor shows in the game with no window open, like
Alt in Genshin Impact. Walking, jumping and sneaking keep working; the camera stops turning; letting go grabs the mouse
again without a camera jump. While the cursor is free, clicks never reach the game: no attack, no block use, no item
pick, no spell cast, no Better Combat swing. The scroll wheel is left alone (Create's Alt+scroll on its value boxes
keeps working; it also scrolls the hotbar, as before).

- **Shortcut bar**: square buttons in one row at the **top right** (1.3.152), ending just left of Xaero's minimap and
  of the potion-effect icons, never reaching into the boss-bar area at the top center (buttons that don't fit wrap
  into more right-aligned rows below). The minimap's place and size are read from Xaero's HUD API about once a second
  (moved, resized or hidden maps are followed; a map in another corner leaves the screen's right edge free; without
  the API, Xaero's `config/xaerohud.txt` corner and a 90 px map; without Xaero, the screen's right edge). The hovered
  button's name (and its badge text) shows in a box just left of the row, or under it when there's no room. The
  old **left-edge** column (vertically centered above the chat, floating tooltip) is a setting. A click opens the hub
  on that tab, or another mod's window. Hub tabs carry
  the hub's badges (unread mail, dailies to claim, kits ready, invites, reports; a dot on a tab never opened). Hidden
  with F1, while any window is open, in the tutorial, and with the free cursor off.
- **Default buttons**: Activities, Skill tree (Pufferfish's Skills), Dailies, Party, Waystones. **Extras** to turn on:
  every other hub tab (Home, Mail, Kits, Friends, Guild, Profile, Wardrobe, Reports, Settings; Moderation for staff),
  Codex, FTB Quests book, Xaero's world map, Open Parties and Claims, My class, Attributes panel, Duels lobby, Arenas
  run details, death log, Hats, voice chat and its settings, vanilla Advancements. A button only shows when its target
  is there: the hub shows the tab, the mod's key mapping is registered (bound or not), or the mod is loaded.
- **Settings** (hub ⚙ Settings → **Shortcuts**, kept in `config/eden_ld/client.json` under `free_cursor`):
  - **Free cursor** — on (default) / off.
  - **Key** — shows the current key; *Controls…* opens vanilla's Controls to change it.
  - **The key** — *Hold* (default): free while held; *Toggle*: a press frees it, the next press takes it back.
  - **Movement while free** — on (default); off stops walking, jumping and sneaking while the cursor is free.
  - **Show the bar** — *While the cursor is free* (default) or *Always, dimmed* (faded and not clickable until the
    cursor is free; hidden while the F3 screen is open).
  - **Bar position** (1.3.152) — *Top right* (default, also for existing configs) or *Left edge* (`"position":
    "top_right" | "left_edge"`).
  - One **Show** switch per button this player can use, in bar order.
- **Key sharing**: Eden reads the key straight from the keyboard each tick, so it works even when another mod's key
  mapping uses the same key, and after a rebind. Vanilla gives a key's presses to one mapping only; Eden's mapping
  always lets the other one keep them (Create's alt modifier stays on Left Alt on purpose).
- **Clash hint**: once per install, on joining a world, if the free-cursor key is also Effortless Building's radial
  menu or Spell Engine's "bypass spell hotbar", a chat line names them with a **[Rebind]** link that opens Controls
  (client command `/eden_ld_controls`). Old installs keep their options.txt, so the pack's new key defaults don't reach
  them.
- Opening any window, losing window focus or dying ends the free cursor; with the key still held, let go and press
  again. Mods can add their own clickable HUD elements: see [API.md](API.md) ("Free cursor and click layer").
- **Click prompts** (1.3.148): a mod can show a big button low in the middle of the screen, such as **START** for a
  dungeon room. Hold Left Alt and click it, or bind **Press on-screen prompt** (Controls → Eden LD, unbound by default)
  to press the top one without freeing the cursor. Under the button a line names your keys while the cursor isn't
  free; a dimmed button says why it can't be pressed yet. Prompts go away when you die, respawn, change dimension or
  log out, and hide with F1, any open window and in the tutorial. For mods: [API.md](API.md) ("Click prompts").

### Friends

Your **Minestar platform** friends, in-game (the tab only appears when the Minestar mod is on
the server). Friendships live on the platform, so they are the same ones players see in the
launcher.

- **Friends list** (center), Steam-style: grouped under *IN GAME*, *ONLINE* and *OFFLINE* (click a
  heading to fold that group; it stays folded on this computer, `config/eden_ld/hub_folds.json`); each
  friend is a card with their head at the left, a status stripe (green here, blue online
  elsewhere, grey offline), their name and what they're doing — and no buttons: **click** opens
  their profile, **right-click** has *Invite to party* (friends on this server), *Ignore* and
  *Remove friend*, and **hovering** shows a mini profile card (their profile picture, head, name,
  status). Friends you ignore who are online have their own *IGNORED* group, right before *OFFLINE*.
  Both side panels fold away with slim bars, sliding in and out (so do the Guild tab's create form and invites
  without a guild); each hidden panel adds a column of friends (1 → 2 → 3).
  Search by name, and add `@pack` words to filter by modpack name or id — `@garden mas` finds
  friends named *…mas…* playing GardenMyth. Each friend shows head, name, and status — the dimension they're in (in game), *online*
  or *playing* a modpack elsewhere (launcher-reported), or *last seen … ago*. Removing a friend
  asks for confirmation.
- **On this server** (left): every other online player with an always-visible search, as the same
  cards as friends (green stripe: they're here) with the relation underneath — *Friend*, *Request
  sent*, *Wants to be friends*, or *On this server*. Right-click for **Add friend** / **Accept** /
  **Decline** / **Cancel request**, **Invite to party** and **Ignore** — friends or not; the hover card says
  why an invite can't be sent (already in a party, already invited, not accepting your invites,
  party full, …). Adding someone who already sent you a request makes you friends right away.
- **Requests** (right): incoming requests (accept / decline) and the ones you sent (cancel),
  in a side panel toggled by the slim bar on the right edge. It opens by itself while incoming
  requests wait; the Friends bookmark and the Home tab show the count.
- The tab re-fetches your profile each time it opens (at most every 15 seconds), and players
  joining or leaving update it live. Players with pending requests get a chat nudge on join.

#### Ignoring players

Right-click a player in the Friends tab → **Ignore** (friends too), or `/ignore <name>` (anyone who
has played here, online or not). From then on:

- **Their chat is hidden**: Global, Local, Party and Guild lines, the hub's party and guild chat
  panels, the recent chat on join, and their deaths and advancements. Your client hides the marked
  lines, so *Stop ignoring* brings back what's still in your chat history.
- **Private messages and group chats** (1.3.94): neither of you can write to the other or add the other to a group
  chat ("doesn't accept private messages from you"); their lines in a group chat you share are hidden. Whispers from
  clients without Eden (`/msg`, `/tell`, `/w`) and **`/me`** from them don't reach you (the server drops them; those
  don't come back).
- **Their @mentions don't ping you.**
- **Their party and guild invites** are refused like your "Allow party invites from" setting
  ("isn't accepting party invites from you"), and you're left out of their guild invite list.
- **Their friend requests** still arrive in the requests panel (last, marked ⊘), but without the
  chat notice, the join reminder or the badge count.
- **Lists put them last** among the players online, right before the offline ones, with a ⊘ before
  their name: On this server, the requests panel, the party and guild invite pickers, and the party
  and guild member lists (within each rank).

Anyone can be ignored, staff included, and they aren't told: their side works as usual (their
whisper shows as sent). Your list is kept on the server (up to 200 players), so it follows you to
another computer; Settings → Privacy → **Ignored players** lists it with *Stop ignoring*, and so do
`/ignore` (the list) and `/unignore <name>`. Discord lines can't be ignored (the bridge sends only the
author's name).

**Player names** in the Friends tab, party and guild chat, and Home show **LuckPerms
prefixes and suffixes** for players online on the server — legacy codes like
`&c`, `&l`, hex `&#ff8800`, and TAB-style tags (`<#ff8800>…</#ff8800>`, gradients, `<red>`, `<b>`)
are rendered. They update live when someone joins or leaves or
when LuckPerms data changes (group or prefix edits). Offline players show their plain name
(LuckPerms only has online players loaded). Party and guild member lists, invite pickers
and applications show plain names. Unsent party/guild chat text survives live updates.

### Parties

**Temporary** groups with **leader / vice-leader / member** ranks. There is no "create party"
button: invite someone (`/invite <player>` or the hub's searchable picker — online friends
first) and the party is born the moment they accept, with the inviter as leader. A party lives
only while its people do: it disbands when the member count drops below 2 or the last member
logs off. Nothing is saved across restarts.

- **Friendly fire is always off** between partymates — enforced server side for all damage and
  integrated with **Spell Engine** / **Better Combat** team matchers, so spell AoE and sweep
  attacks skip partymates natively. Arrows and other projectiles fly through partymates, and
  **pets count as their owner**: partymates can't hurt each other's pets (tamed animals,
  horses), pets can't hurt partymates, so pets never turn on the party. Partymates whose
  [PvP](#pvp-toggle) differs (one on, one off) ignore each other: no damage, and no heals or buffs either.
- **Nameplates**: partymates' overhead names render in cyan (each player sees their own party
  tinted — parties you're not in look normal).
- **Disconnect handling**: a disconnected member keeps their spot for a grace period (config,
  default 3 minutes) before being auto-kicked; a disconnecting **leader** hands leadership to
  the oldest active member immediately and returns as vice.
- **Join modes** (settings dialog): *Invite only* (default), *Friends join freely* (Minestar
  friends of any member can join from their Party tab, no invite needed), or *Open to everyone*.
  Joins are instant — there is no request queue.
- Leaders and vices also configure: party name (free-form, not unique — the party's identity is
  an auto-generated tag like `<creator>_party`), and who may invite. Invites expire after five
  minutes.
- **Party chat**: `/p <message>` from anywhere, plus a chat panel with history in the tab.
- **BusyLib**: busy players (e.g. mid-dungeon) can't grow a party — no inviting, accepting, or
  joining; leaving is always allowed.
- Other mods read parties through `EdenPartyApi` — see [API.md](API.md).
- **FTB Teams parties are off** (FTB Teams stays for FTB Quests): FTB Teams refuses new parties —
  its *Create a Party* button greys out and `/ftbteams party create` refuses, both saying parties and
  guilds are in the hub (with the hub key) — so FTB Quests' progress and rewards stay per player.
  Config `hub.ftb_teams_parties` (default `false`) turns them back on. Parties made before stay until
  an op runs `/ftbteams force-disband <name>#<first 8 characters of the team id>` (from
  `/ftbteams list parties`, e.g. `OldParty#a5fbbf60`; other characters than A–Z, 0–9 and _ become _).
  Fallen Eden also makes `/ftbteams` op-only (`commands.json`).

Planned (not yet built): shared mob-kill XP with a small group bonus for partymates in range.

## Chat

Eden formats and routes all player chat — it **replaces Styled Chat** (remove it; Eden logs a
warning while it's installed, since it would re-format every message).

**Eden's chat window** ([docs/PLAN-custom-chat.md](docs/PLAN-custom-chat.md)): on Eden servers the client draws the
chat itself instead of Minecraft's window — in the same place and size, following the game's chat settings (scale,
width, height, line spacing, opacity, text background, chat delay, hidden chat). Typing stays Minecraft's own input
(command suggestions, ↑/↓ history, signed chat), and every message still reaches Minecraft's chat too (the log, the
narrator, other mods). What it adds:
- **1000 messages** of history (Minecraft keeps 100), and switching channel view is instant. They stay through a
  server switch behind a proxy (a reconfiguration), as Minecraft keeps its own 100, still read or unread as they were.
- **Heads**: each player's face before their message.
- **Spam protection**: the very same line again from the same sender, right after it, adds a gray **×N** to the last
  one instead of a new line (it comes back on screen and counts as new).
- **Scrolling holds still** while you read older lines and new ones arrive.
- **Hover a message** in the open chat: its lines light up, and its line shows when it came ("22:41"; with the date
  for older days), then **↩ Reply** (someone else's message), **⧉ Copy** and **⋯** (the menu).
- **Right-click a message** (an emoji or sticker keeps its favorite toggle): **Reply** (switches to its channel and
  types "@Name "), **Copy text** (the message without the sender part; server emojis back as `:name:`, [GIF] and
  [Sticker] links as their addresses, spoilers as their text), **Open profile** (the hub), **Ignore** / Stop
  ignoring, and for staff who may punish, **Moderate** (the Moderation window on that player's page; since 1.3.140
  on its Punish tab with the reason prefilled as `Chat: «message»` — plain text, at most 150 characters of the
  message, edited freely before applying). The server's
  lines and your own only copy.
- **The look** (1.3.0, [docs/PLAN-chat-v2.md](docs/PLAN-chat-v2.md)): the open chat (bed chat too) sits on rounded,
  translucent panels in the hub theme's colors — dark glass on the light themes (parchment, stone tablet) — that fade
  in when it opens and out when it closes; everything stays where Minecraft puts it. Messages light up as rounded rows
  on hover, with their time and buttons on one rounded bar. **↓ New: N** shows while you've scrolled up (back to the
  newest line) and **↓ Mentions: N** while mentions wait (to the oldest one). A view with nothing in it says so. The
  game's *Text Background Opacity* fades the panels (its default, 50%, is the full look; 0% hides them). Themes can
  set the chat's colors in a `chat` block of their `theme.json` (`plate`, `plate_input`, `border`, `focus_border`,
  `ink`, `ink_dim`, `hover`, `unread`, `accent`; `glass`: `auto`, `on` or `off`). Settings → Chat → **New chat look**
  turns it off (the 1.2 look).
  - **Menus** in the same style: right-click a tab (see *Tabs* below) or a message (or its ⋯: Reply, Copy text,
    Open profile, Ignore and, for staff, Moderate). Submenus open on a short rest or a click; one Esc closes them
    all.
  - **The emoji picker** is the hub's: a tab grid, search (Enter inserts the first match), Shift+click to pick
    several, right-click to star an emoji or save/drop a sticker; it slides up beside the emoji button and one Esc
    closes it. Typing goes back to the chat line after a pick (Shift-picks while searching keep the search).
  - **Closed chat**: each message on its own rounded strip (Settings → Chat → *Closed chat lines* → Classic for the
    previous band).
- Other servers keep Minecraft's chat as it is.

**Channels** (Project Zomboid style): every message goes to one of

| Channel | Who reads it | Tag | Discord |
| --- | --- | --- | --- |
| **Global** | everyone | `[Global]` | ✔ (the only one) |
| **Local** | players within `chat.local_radius` blocks (default 100), same dimension | `[Local]` | ✘ |
| **Party** | your party (needs one) | `[Party]` | ✘ |
| **Guild** | your guild (needs one) | `[Guild]` | ✘ |

- **Tabs** (the new look, 1.3.1, [docs/PLAN-chat-v2.md](docs/PLAN-chat-v2.md) phase 5) in a row above the open chat:
  **All** (every channel together; Settings → Chat → *All tab* turns it off), **Global**, **Local**, **Party** and
  **Guild** (while you're in one), and **System** (the server's messages, deaths and advancements). The row wraps
  into a second one on a narrow chat; the chat then keeps its full height (a short screen shows a line or two
  fewer), so the tabs never move.
  - **A channel's tab is where you write**: clicking Local reads Local and sends your messages there. All and System
    keep the channel you write in, shown by the **sign left of the input line** (G, L, P, Gd — in Ukrainian З, П,
    Гр, Гд — in the channel's color; a typed `!l ` turns it to L, a `/` command to a dim "/"). **Click the sign** for
    the next channel (Shift+click: back), right-click it for that channel's menu. It pops when the channel changes.
  - **Switching**: click a tab (a channel's tab also jumps to its oldest mention you haven't seen), **Ctrl+Tab** /
    **Ctrl+Shift+Tab** for the next / previous tab, or **Shift+Tab** alone on an empty line (with text, Shift+Tab
    stays Minecraft's). The lit plate glides to the new tab and the lines slide in from its side; a new tab starts at
    its newest line. Page Up / Page Down page by the lines shown. The tab lasts until you quit the game.
  - **Hidden channels** (Settings → Chat → *Channels*, or *Hide tab*) have no tab and leave All; a hidden channel's
    tab still shows while it's the tab you're on (`/ch` or a `[tag]` click on a channel's tab moves you there),
    marked so in its tooltip. Ways back: *Show hidden tabs ▸* in any tab's menu, Settings → Chat,
    `/ch`, a `[tag]`, or `!x` for one message.
  - **Right-click a tab**: on a channel, its menu (below), plus **Discord messages** (Global: show or hide the
    Discord lines), **Hide tab** (never the last of All and the channels) or *Show tab* on a hidden one, **Show
    hidden tabs ▸**, and *Chat settings*. System: *Mark as read*, **Also in channel tabs** (the server's lines in the
    channel tabs too). All: **Mark all as read**, *Hide tab*.
  - **The closed chat** shows the tab you were on, plus mentions of you from other tabs you haven't seen yet.
  - **System-only lines** (1.3.2): routine lines go to the **System** tab alone. They don't show in All, the channel
    tabs, or the closed chat (unless System is your tab), and they never light a dot.
    - **Moved**: other admins', command blocks' and the console's command echoes (`[Name: …]`; your own commands'
      replies stay where they are), and game and mod notices: *Respawn point set*, F3 shortcuts (`[Debug]: …`),
      *Saved screenshot as …*, shader toggles, login tips (Observable, Axiom, Simple Voice Chat), ModBeacon's update
      list (its restart countdown stays), *Activated Waystone*, your grave's location, claim refusals (*(Main Hand) You are not allowed to interact
      with this block…*), and CraftTweaker's `/reload` lines.
    - **Unchanged**: player chat, Discord, deaths and advancements, joins and leaves, `/say` and announcements, and
      Eden's own messages.
    - The server adds or keeps lines in `chat_system_only.json` ([Configuration](#configuration)). At most 200 are
      kept, so they never push your chat history out.
    - The 1.2 look shows them as before and keeps all of them (its S pip dot ignores them).
- **Private messages and group chats** (1.3.94): each conversation is a **tab** after System (pink, up to 8 at once).
  A conversation's tab shows that conversation alone, and what you type there goes to it (the input's sign turns to
  a pink **@**; `!g ` in front still sends one message to a channel, `/` is still a command). Its lines also show in
  **All** (and the closed chat on All) as `[PM] Name: text` / `[PM → Name]` on your own, or `[Group] Name: text`,
  never in the channel tabs or System. New lines from others ping you and light the tab's dot.
  - **Starting**: right-click someone's message → **Write privately** («Написати»), or `/msg`, `/tell`, `/w` as
    always — with Eden on your client those land in the DM tab instead of a whisper (the console, a client without
    Eden or several targets keep Minecraft's whisper). The other side doesn't need Eden: they get the line as a plain
    chat line, and clicking its `[PM]` tag answers with `/msg`.
  - **Group chats**: any tab's menu → **New group chat…**: a name (up to 24 characters) and online players to add.
    Members add more players from the group tab's menu (**Add a player ▸**, up to 10 members), **Leave chat**, and its
    creator can **Rename…** it (when the creator leaves, the longest member takes over). A player is in up to 20 group
    chats. Members added later see the lines from when they joined.
  - **Closing**: the tab's menu → **Close tab** (or a middle click) hides it for you alone; the next line in it opens
    it again.
  - **History**: the server keeps each conversation's **last 100 lines for 7 days**, so you read what came while you
    were away, unread lines marked, when you join. A DM goes once its lines are gone and nothing happened in it for
    7 days, a group chat after 30 days without anything.
  - **Privacy**: Settings → Privacy → **Private messages and group chats** — who may write to you and add you to
    group chats: friends, your party, your guild, everyone else (all on by default; as the activity invites, someone
    in several groups may if any of theirs is on). Someone you wrote to in a DM can always answer you. Players who
    ignore each other can't write to each other or add each other to groups.
  - **Staff don't read them**: nothing is logged, and nobody can open them. A complaint about a player carries the DM
    lines between the two of you (as whispers did); DMs with anyone else and group chats never go into a complaint.
  - The 1.2 look has no tabs: the lines show in its chat as they come, and *Write privately* puts `/msg Name ` in the
    input.
- **Click a channel tag** in chat (`[Local]`, `[Party]`…) to switch straight to that channel. In the new look it
  switches at once, with no "Chat channel" line: on a channel's tab the tab moves, on All or System the sign turns
  and the bar above the hotbar says so.
- **Channel pips** (the 1.2 look, *New chat look* off; [docs/PLAN-chat-activity.md](docs/PLAN-chat-activity.md))
  left of the chat input: one per channel you can use (Party and Guild while you're in one); the one you type into
  shows its name, the others a letter. **Click** one to switch — also to a channel switched off in Settings → Chat
  (its lines show while it's selected); **Ctrl+Tab** (Shift+Ctrl+Tab: back) cycles, skipping switched-off channels.
  The input starts right after the pips. **System** (the **S** pip after the channels): only system lines — the
  server's messages, deaths and advancements (by their own settings); a channel pip or Ctrl+Tab goes back.
- The channel you write in is remembered. Without the Eden client: `/ch <global|local|party|guild>`.
- **What you missed**: a dot on a tab (or pip) means lines there you haven't seen yet (seen = shown in the open
  chat); **@N** counts mentions of you. A muted channel's tab (or one set to Nothing) is struck through. A line that
  mentions you gets a stripe and a tint in your notification color (Settings → Notifications), "You were mentioned"
  on hover, and stays on screen 30 s instead of 10. **↓ Mentions** jumps to the oldest one you haven't seen
  (switching channel and tab when needed; one no tab can show any more, e.g. from a party you left, is skipped);
  clicking a tab or pip with @N does the same for that channel.
- **Per channel** (right-click its tab or pip, Discord style): **Mute** for 5 or 15 minutes, 1 or 24 hours, or until
  you turn it back on (no dot, no "all messages" sound; mentions still count); **Notifications**: All messages (a soft
  sound for every line), Only @mentions (default: the ping and @N), Nothing; **Mark as read**; **Chat settings** opens
  the hub on Settings → Chat, which has the same per channel. Kept on the server with the other hub settings.
- **One message elsewhere**: start it with `!g`, `!l`, `!p` or `!gd` (global, local, party,
  guild) — e.g. `!p on my way`. The sign left of the input (the 1.2 look: that channel's pip) shows it while you type;
  sent from another channel's tab, the bar above the hotbar says where it went.
- `/p`, `/g`, `/l <message>` and the hub's party/guild chat panels post to the same channels.
  Party and guild messages typed in normal chat also land in the hub panels' history. They follow typed chat's
  rules: no `§` or control characters, at most 256 characters, nothing while muted in BanHammer (its database is
  read off the server thread: at join, when BanHammer mutes someone, and every few seconds while a muted player
  keeps trying, so an unmute takes effect within about 20 seconds), and a rate limit — `chat.rate_limit_messages`
  (6) in a row, as many again every `chat.rate_limit_seconds` (5); 0 turns it off. Guild names and MOTDs, party
  names, bank tab names and Wardrobe gift notes refuse `§` and control characters too; a muted player can't set a
  MOTD or add a gift note.
- Local chat tells you when no one was close enough to hear. Spectators nearby still hear it but don't count, so
  the notice never gives away that someone is spectating you.
- Only Global reaches the **Minestar Discord bridge** (it listens to Fabric's chat event, which
  Eden fires for Global only).
- Typed chat stays signed player chat (reportable, "secure chat" compatible).

**Format**: `[channel] [GUILD TAG] prefix Name suffix » message` (no guild tag in guild chat)
- **Role icons** (1.3.134): staff and Prime show a small icon — a Discord emoji, one text line tall —
  **instead of** their LuckPerms prefix, in chat, the tab list, the hub's names and above their head;
  hovering it (chat, the hub's chat panels) names the role in the reader's language (hub language, else
  the game's), and the Friends tab's hover card says it after the status. Set in `chat.json` →
  `role_icons`, a list in priority order (the first entry whose LuckPerms group the player is in wins;
  inherited groups count, so keep the highest role first):
  ```json
  "role_icons": [
    { "group": "admin", "emoji": "1483920627651051620", "name": { "uk_ua": "Адміністратор", "en_us": "Admin" } },
    { "group": "moderator", "emoji": "1483920589575159912", "name": { "uk_ua": "Модератор", "en_us": "Moderator" } },
    { "group": "helper", "emoji": "1483920544377077771", "name": { "uk_ua": "Помічник", "en_us": "Helper" } },
    { "group": "prime", "emoji": "1227381931973414963", "name": { "uk_ua": "Prime", "en_us": "Prime" } }
  ]
  ```
  `emoji` is a Discord custom emoji id (Copy Emoji ID). It doesn't have to be in `emoji.json`: an id that
  isn't listed is fetched as a guest emoji at start, kept for good and sent to every player. Until its image
  is ready (or when Discord has none) the player keeps their text prefix. The icon replaces the prefix only
  when the prefix comes from a group listed in `role_icons` (LuckPerms tells where it is inherited from); a
  prefix from any other group (e.g. a `[YT]` youtuber prefix on a Prime player) stays, after the icon. Groups
  without an icon (e.g. media) keep their text prefix; the suffix always stays. Normal players: no icon.
  Changes need a restart. Players without Eden on their client see an empty box instead of the icon.
  - **Nobody poses as staff**: a role icon's emoji (by `:name:`, its character or a pasted emoji link) works in
    chat, DMs and the hub's party/guild chat only for members of its group, and stays out of everyone else's
    picker and favorites (a refused character is dropped, a link stays a link). Discord lines never show one.
    Guild and party names, MOTDs and notes refuse role icons ("illegal characters"); DM group names drop the
    ones the creator may not use. Note: `:diamondsword:` (the Prime icon) is now Prime-only too. Text Eden
    doesn't handle (signs, books, renamed items) can still carry the raw character.
  - **Hover language**: in the reader's language for Eden's chat channels, the recent chat on join, deaths,
    advancements, joins/leaves and Discord lines, and the hub; text other mods or vanilla send (`/msg`,
    `/say`, `/me`, command feedback) shows the English hover. The hub follows a changed game language within
    a few seconds.
  - **Console and Discord bridge** read the icon as `[Admin]` (English role name) instead of the icon's
    private-use character, for chat lines, deaths, advancements and joins/leaves.
- **Name**: LuckPerms prefix and suffix around the name, drawn in its group's color. Prefixes take
  `&` codes, `&#rrggbb` and TAB-style tags — `<#ff8800>[A]</#ff8800>`, gradients
  `<#ffffff>…</#ffff00>`, `<red>`, `<b>` (see [docs/LUCKPERMS.md](docs/LUCKPERMS.md)). The same
  styled name appears wherever the server names a player — chat, deaths, join/leave,
  advancements, `/me`, `/say`. A scoreboard team color (Duels_LD matches) wins over it.
- **Per-group looks** come from LuckPerms meta (inherited by weight like prefixes); colors as
  `#69118f`, `&6` or a name like `gold`:
  - `eden_ld.name_color` — name color (default `chat.default_name_color`, `#00c8c9`);
  - `eden_ld.chat_color` — message text color;
  - `eden_ld.silent_join` — `true` hides the player's join and leave messages.

  The Styled Chat setup this replaces, as commands:
  ```
  /lp group admin meta set eden_ld.name_color #931001
  /lp group admin meta set eden_ld.chat_color gold
  /lp group admin meta set eden_ld.silent_join true
  /lp group moderator meta set eden_ld.name_color #1a39fe
  /lp group helper meta set eden_ld.name_color #00e014
  /lp group prime meta set eden_ld.name_color #69118f
  ```
- **Links** (`http(s)://…`) are clickable; **@name** of an online player is highlighted and
  pings them (`chat.mention_sound` for the server; each player sets its volume in Settings → Chat).
  **Tab** right after `@` completes a player's name (`@Le` → `@LeDok`).
- Leave messages are red (`chat.red_leave_messages`), join messages yellow.
- **Formatting** (as Styled Chat allowed, for everyone):
  - **Markdown** as on Discord: `**bold**`, `*italic*` or `_italic_`, `__underline__`,
    `~~strikethrough~~`, `||spoiler||`, `` `code` `` (nothing formatted inside). `\*` keeps a
    character as typed. A lone `*` (`2*3`) and underscores inside words (`Kiber_Kabachok`) stay
    text; links, emojis and `@names` are never cut.
  - **Tags**: colors `<red>`, `<gold>`, `<orange>`, `<#ff8800>`, `<color:aqua>`; `<b>`, `<i>`,
    `<u>`, `<st>`, `<spoiler>`, `<reset>`. Close with `</red>` or `</>` (the last one); unclosed
    tags run to the end of the message.
  - **Spoilers** show as a gray bar; hover to read.
  - Discord gets the same markdown (tags become markdown, colors are dropped), and Discord's
    markdown and spoilers show in game. Config `chat.markdown` / `chat.color_tags` turn each off.
- **Shortcuts**: `:item:` shows the item in your main hand as `[Name]` in its rarity color —
  hover it to see the item (enchantments and all), with `×count` for a stack; `:pos:` shows
  your block position (`12 64 -300`) — hover for the dimension, click to copy. Discord gets them
  as text. With an empty hand `:item:` stays as typed.
- The hub's **party and guild chat** show lines exactly as chat does: hover items, spoilers and
  emojis; click links, [GIF]s and [Sticker]s (the viewer opens over the hub) and `:pos:`;
  right-click an emoji to star it.

**Discord emojis** — the Discord server's custom emojis work in game chat, both ways:
- The list is `config/eden_ld/emoji.json`: each emoji's name and its Discord **emoji id**
  (right-click → Copy Emoji ID), or its **image link** (Copy Emoji Image Link — use that for
  animated ones: `animated=true` in the link marks them). Empty entries are skipped. Keep the
  order and add new emojis at the end. `/emojis reload` (`eden_ld.admin.emojis`; OPs by default) applies changes.
- **Discord sync (optional, recommended)**: so emojis added or deleted on Discord show up by
  themselves, give Eden a bot of your own in your Discord server:
  1. [Discord Developer Portal](https://discord.com/developers/applications) → New Application →
     Bot → Reset Token → copy it.
  2. Invite it: OAuth2 → URL Generator → scope `bot`, no permissions → open the link, pick your
     server.
  3. In `config/eden_ld/chat.json` set `discord_bot_token` (keep it secret) and `discord_guild_id`
     (right-click your server → Copy Server ID; needs Developer Mode).

  On start, on `/emojis reload`, and every `chat.emoji_sync_minutes` (60), the list follows the
  server: new emojis are added under their Discord name, deleted ones removed, animated ones
  marked — and the in-game names you set in `emoji.json` are kept (matched by id). Players only
  get the list again when something changed.
- **Animated emojis play in game**: the server turns the GIF into a strip of composed frames
  (up to 64, with their delays); the client draws each new frame over the emoji's spot in the
  font texture, so it animates everywhere it's shown at no extra cost — and pauses while it isn't
  on screen (not drawn for a second: scrolled away, chat faded), resuming in step when seen again.
- The server downloads each image once from Discord's CDN (`config/eden_ld/emoji/<id>.png`,
  32×32); the Eden client builds an emoji font from them — no resource pack. Clients **cache
  images by emoji id** (`<game dir>/eden_ld/emoji_cache/`): on join the server sends only the
  list (~3 KB), and a client downloads just the images it doesn't have — after the first join,
  nothing until emojis are added.
- **In game**: type `:KEKW:` — it shows as the image (hover for its name), in chat and in the
  hub's party/guild chat panels. In the chat input a completed `:KEKW:` turns into the emoji as
  you type (one Backspace removes it): it becomes the emoji's own character, which Eden clients
  draw as the image in any font — so it also works in `/msg`, chat history, and anywhere text shows.
- **To Discord**: Global messages reach the bridge with `:KEKW:` rewritten as `<:KEKW:id>`, so
  Discord shows the real emoji. **From Discord**: `<:KEKW:id>` (and `:KEKW:`) in bridged
  messages turn into the image.
- **Emoji groups** (optional) — extra picker tabs of the server's emojis, in `emoji.json`:
  ```json
  "groups": {
    "cats": { "name": "Cats", "icon": "catwhite", "permission": "eden_ld.emoji.cats",
              "emojis": ["catallblack", "catcalico", "catwhite"] }
  }
  ```
  `icon` is an emoji name; grouped emojis leave the Minestar tab. `permission` is optional: without
  it (LuckPerms node; OPs have it unless LuckPerms says otherwise) the player doesn't see the tab
  and typing those emojis stays plain text — though they still see others use them. Standard
  categories never need a permission. `/emojis reload` applies changes; permission edits apply live.
- **Guest emojis**: a custom emoji in a Discord message that isn't in `emoji.json` — another
  server's (Nitro, or a FakeNitro-style image link), or one not listed yet — is fetched on the spot
  and shown as the image (animated too); the line reaches the game a moment later. Guests keep
  their character across restarts (`config/eden_ld/emoji/guests.json`, up to 500; the one seen
  longest ago makes room, favorites never do). They can't be typed by name. Sent back to Discord,
  a guest goes as its image link (the bridge's bot can't show other servers' emojis). **Pasted in
  game** too: an emoji image link (`[name](https://cdn.discordapp.com/emojis/…)` or the bare link)
  in chat, `/p` `/g` `/l` or the hub panels becomes a guest the same way — the message goes out a
  moment later, once the image is fetched (that player's following messages wait their turn, so
  chat stays in order). Right-click it to favorite it.
- **Links in Discord messages** are clickable too (Minestar turns `&x` into colors across the
  whole line — inside links Eden puts the `&` back); **GIF links** (Tenor, Giphy, Klipy, `.gif` — what
  Discord's GIF picker posts) show as a short clickable **[GIF]**, in game chat as well. Clicking
  it opens a small **GIF viewer** over the chat (bottom right): the animated GIF, **↗** to open
  it in the browser, **✕** / Esc / a click elsewhere to close. The player's own game fetches it,
  only on that click (a Tenor/Giphy page is resolved to its `.gif`; up to 80 frames, shrunk to
  320 px; freed on close). Sites that refuse it — Klipy blocks automated requests — show a note
  and keep the browser button.
- **Stickers** (FakeNitro style — `[monke](https://media.discordapp.net/stickers/…)` or the bare
  link, from Discord or pasted in game) show as a clickable **[Sticker: monke]** that opens in the
  same viewer (PNG and GIF stickers; an animated PNG shows its first frame; Lottie stickers can't
  be shown and keep the browser button). Real Discord stickers aren't part of the bridged text,
  so they can't reach the game.
  - In the hub's **party and guild chat** a message's stickers also show as images under it
    (64 px, animated ones play; up to 3 a message; click to enlarge). GIFs stay a `[GIF]` to click.
  - **Saved stickers**: right-click a `[Sticker]` in chat (or a sticker image in the hub) to save
    it; the picker's **Stickers** tab (after ⭐ Favorites) shows them as images — click puts one
    in the chat field as a single character drawn as the sticker (like an emoji), sent as its
    FakeNitro link so Discord shows the image too (links that wouldn't fit the 256-character
    message limit are left out); right-click removes it. Stickers
    have their own limit: config `chat.sticker_favorites` (5), per group LuckPerms meta
    `eden_ld.sticker_favorites` (e.g. `/lp group prime meta set eden_ld.sticker_favorites 20`).
    Needs the emoji picker permission, like favorites.
- Guest emojis sent to Discord are kept apart with spaces: Discord shows each such link's text
  with its image under the message, and glued together they broke. Stickers
  and uploaded images aren't part of the bridged text (Minestar sends author + text only).
- **Favorites**: right-click an emoji in the picker — or in any chat message, guests included —
  to star it; favorites sit at the top of the picker and are saved on the server per player
  (kept across rejoins and restarts, on any computer). Limit: config `chat.emoji_favorites` (5),
  per group via LuckPerms meta, e.g. `/lp group prime meta set eden_ld.emoji_favorites 20`.
  Favorites come with the picker, so they need `eden_ld.emoji_picker` too.
- **Extra slots** (e.g. a shop item) on top of that base limit, for favorites and saved stickers
  separately — limit = base + `/emojis bonus` grants (LuckPerms can't stack two identical timed
  grants, so bonuses are Eden's own):
  - **`/emojis bonus add <players> <emojis|stickers> <amount> [duration]`** (OP or console, so a
    shop can run it; offline players who joined before work too). Duration `30d`, `12h`, `1d12h`,
    `2w`… or `permanent` (the default — until a wipe: grants live in the world's data). Grants
    **stack**: buying "+20 for 30 days" twice gives +40, each ending on its own. A negative amount
    takes slots away; `/emojis bonus clear <players> [emojis|stickers]` removes grants,
    `/emojis bonus list <players>` shows them with the time left. Online players get a message
    with their new limit.
  - When a bonus ends, favorites over the new limit stay; new ones can't be added until below it.
- **Standard emojis** (Discord's own: 😂 👍 ❤️ 🇺🇦 …, 3,944 with skin tones): typed as
  `:joy:`, `:thumbsup:`, `:flag_ua:` (Discord's names), sent from a phone or the system emoji
  keyboard, or arriving from Discord — all show as Discord's images (Twemoji) in game, and go to
  Discord as the real emoji. Minecraft draws one character at a time, so each emoji (even a
  flag or a family, several characters long) becomes one character of its own; symbols like
  ™ © ❤ become images too. List and images ship in the mod (`eden_ld_emoji/`: Twemoji at 32 px
  in 16 sheets, 3.6 MB — nothing is downloaded); a sheet is only opened when one of its emojis is
  first shown. `tools/emoji/build_emoji.py` rebuilds them when Discord adds emojis.
- **Emoji button**: players with the permission `eden_ld.emoji_picker` (e.g.
  `/lp group prime permission set eden_ld.emoji_picker true`) get a button at the right end of
  the chat input: tabs ⭐ Favorites, **Minestar** (the server's emojis, `:minestar:` icon), your
  emoji groups, then Discord's categories (People, Nature, Food, Activities, Travel, Objects,
  Symbols, Flags) — the tab row scrolls with the mouse wheel. A **search** field under the tabs
  finds any emoji by name (Enter inserts the first match). Click inserts the emoji (Shift+click: keep the grid open;
  scroll for more). Everyone else can still type `:name:` by hand. Operators get the button
  unless LuckPerms sets the node to false for them.
- The hub's **party and guild chat** have the same picker in the hub's look: a button between the
  chat field and Send opens it beside the chat (party: in place of the invites column; guild:
  right of the chat lines, only while the right panel is collapsed — opening the panel closes
  it). Same tabs, search and right-click favorites.

### Server tips

Every 15–30 minutes (1.3.153) the server posts a short tip to the **Global** chat: a server line (no sender) with a
purple `ⓘ Порада:` / `ⓘ Tip:` in front, the text in gray, and a gray *[hide]* at the end. Each player gets the tip in
their language (the hub language from Settings → Visual, else the game's), falling back to `default_language`, then to
any text the tip has. Players in the tutorial get none; nor do players who turned tips off. Each post is logged once
(`[Tips] Posted "suggestions" to 12 player(s).`).

**Config: `config/eden_ld/announcements.json`** — written with the defaults when missing, re-read on `/reload` and
`/eden announce reload`. A file that doesn't parse keeps the tips in use and is left untouched (the error is in the log
and the command's reply).

```json
{
  "enabled": true,
  "interval_min_minutes": 15,
  "interval_max_minutes": 30,
  "min_players": 1,
  "default_language": "uk_ua",
  "messages": [
    {
      "id": "suggestions",
      "enabled": true,
      "weight": 1.0,
      "texts": {
        "uk_ua": "Маєте ідеї, як покращити сервер, або щось не подобається? Пишіть у «Пропозиції»! Це можна зробити прямо в грі за 5 хв: натисніть {key:key.eden_ld.hub} → відкрийте розділ [«Звернення»](hub:reports) → натисніть «Нове звернення».",
        "en_us": "Have ideas to make the server better, or don't like something? Post them in Suggestions! It takes 5 minutes right in the game: press {key:key.eden_ld.hub} → open [Reports](hub:reports) → press New report."
      }
    }
  ]
}
```

- **Timing**: the wait before the next tip is picked at random between `interval_min_minutes` and
  `interval_max_minutes`, and only counts down while at least `min_players` players are online (an empty server pauses
  it; it doesn't fire the moment someone joins unless the wait had already run out). `enabled: false` stops the timer
  (the commands still post).
- **Picking**: at random by `weight` among the tips with `enabled: true`, a weight above 0 and some text — never the
  same `id` twice in a row while another can be picked. A tip with weight 0 is only posted by `/eden announce send`.
- **Languages**: `texts` takes any language code (`uk_ua`, `en_us`, `de_de`, …).
- **Formatting** — the chat's own ([Chat](#chat)): `**bold**`, `*italic*`, `__underline__`, `~~strike~~`,
  `||spoiler||`, color tags `<gold>…</gold>`, `<#ff8800>…</>`; plus
  - `{key:<key mapping id>}` — the reader's own key for it (`{key:key.eden_ld.hub}` shows F4, or whatever they bound);
  - `[label](hub)` / `[label](hub:<tab>)` — opens the hub on that tab (`reports` through `/report`, `profile` and
    `mail` through `/hub profile|mail`, the others through `/hub open <tab>`: home, mail, profile, wardrobe, friends,
    party, guild, waystones, activities, dailies, kits, reports, settings);
  - `[label](/command args)` — runs the command as the reader;
  - `[label](https://…)` and bare `https://…` links — open the page;
  - `{player}`, `{player_uuid}` and Placeholder API's `%…%` — filled in for each reader, as in mail and news.

  Formatting goes around a link or key, not inside its brackets (`**[label](hub:mail)**`).
- **Opt-out**: hub ⚙ Settings → Chat → **Server tips in chat** (needs a 1.3.153 client), or `/tips off` / `/tips on`,
  or the tip's *[hide]* (runs `/tips off`) — these two work with any client. Stored as the `chat_server_tips` chat
  flag. Hiding the Global channel in Settings hides tips too (they are Global lines).

| Command | Who | What |
| --- | --- | --- |
| `/eden announce list` | `eden_ld.admin.announcements`, console | The timer (on/off, interval, minimum players, time to the next tip or "paused") and every tip: id, state, weight, languages (← the last one posted). |
| `/eden announce send <id>` | `eden_ld.admin.announcements`, console | Posts that tip now to everyone who gets tips (even a disabled one; the timer runs on). |
| `/eden announce next` | `eden_ld.admin.announcements`, console | Posts a random tip now and starts a new wait. |
| `/eden announce reload` | `eden_ld.admin.announcements`, console | Re-reads `announcements.json`. |
| `/tips [on\|off]` | any player | Shows or switches your server tips. |

### Tab list

Eden also replaces **Styled Player List** (remove it — the log warns while it's installed):
- **Names** as in chat: `[GUILD TAG] prefix Name suffix` (a role icon in place of the prefix, see *Chat*) —
  the guild tag only for players who turned on Settings → Show guild tag (`tab_list.guild_tags` turns it off for
  everyone), the name in its group color (`eden_ld.name_color`).
- **Guild tag or title** (1.3.134): each player picks what the list shows beside their name — Settings →
  Privacy → **In the player list show**: *Guild tag* (default; still only with Show guild tag on) or *Title*
  (their shown [title](#titles) after the name, in its format; with no title to show, the guild tag as for *Guild
  tag*). The tab list name is one component for every viewer,
  so the server writes the title in English and marks it; each Eden client swaps it for the viewer's language.
- **Sorted by rank**, highest first, then by name (spectators stay at the bottom). The rank is
  the weight of the player's highest-weight LuckPerms group, or the meta `eden_ld.tab_weight`
  when set:
  ```
  /lp group admin setweight 100
  /lp group moderator setweight 80
  /lp group helper setweight 60
  /lp group prime setweight 20
  ```
  (`tab_list.sort_by_rank: false` keeps vanilla's by-name order.) Sorting happens on the client —
  1.21.1's player list has no order of its own — so it needs Eden on the client, as the rest
  of the hub does.
- **Header and footer**: `tab_list.header` / `tab_list.footer`, one entry per line, legacy
  colors (`&6`, `&l`, `&#00c8c9`) and `{online}`, `{max}`, `{player}`, `{ping}` (ms), `{tps}`
  (colored green/yellow/red), `{mspt}`. With Placeholder API installed its `%…%` placeholders work
  too (e.g. `%player:playtime%`).
- Everything refreshes every `tab_list.update_ticks` (20 = 1 s) and only changes are sent, so a
  new prefix, color, rank or guild shows up by itself within a second.

## Minestar integration

Active only when the Minestar platform mod is installed (server side); Eden_LD runs fine without it.

- **Shop delivery** — on join, players with pending purchases get a clickable message;
  `/shop-receive` delivers them by running each product's commands and confirms delivery back to the
  platform. Only successfully delivered products are confirmed.
- **Prime role sync** — on join, the player's platform prime status is compared with their LuckPerms
  group (`prime` by default) and the group is added or removed to match. Dedicated servers only.
- **Profile cache** — one profile fetch per join caches the player's platform nickname, group, prime
  status, and friends list for other Eden_LD features and addon mods.
- **Friends** — the hub's Friends tab reads and changes platform friendships (see
  [Friends](#friends)).

All platform calls are asynchronous; nothing blocks the server thread.

## Website prices in tooltips

Items the Minestar website shop sells show one more tooltip line, in Prime purple: "Available on the website · 200 LP",
or "· 20 LP for 8" for packs (uk_ua: «Можна придбати на сайті · 200 LP» / «… · 20 LP за 8 шт.») (1.3.34). The list
lives on the server in **`config/eden_ld/website_shop.json`**: `currency` (at most 16 characters: a longer one is cut
and the log warns; it used to kick every player) and `items`, item id → `price` per purchase and `count` items per
purchase (exact ids; an entry without a price is skipped). It's sent to players on join and
again after `/reload`, so prices change with the website without a pack update. A missing file is created empty;
a broken one shows nothing and says so in the log. Needs Eden on the client (it's a tooltip).

## Configuration

**World data** (per world, saved by the server) lives in **`<world>/data/eden_ld/`**:
`hub.dat` (per-player hub data: settings, daily quests, activity stats; owned and picked themes and backgrounds
moved to the [wardrobe folder](#wardrobe) outside the world in 1.3.134), `guilds.dat` (guilds,
their banks, XP and quest boards), and `claim_times.dat` (OPAC claim times, only with Open Parties and Claims).
Back up or move the folder as a whole, with the server stopped.

**World data files are written off the server thread** (1.3.27, `saving.json` → `async_saved_data`, default on). The
5-minute autosave used to freeze the server for 2–4 s, most of it in writing `.dat` files (every mod's saved data,
Lootr's per-chest files): gzip and a synced file write on the server thread. Now the server thread only builds each
file's data (a copy, taken at the save) and marks it saved; one writer thread compresses it into
`<world>/eden_ld_saving/` and moves it over the real file in one step, so a file is always the old or the new one, never
half-written. A file still waiting when the next save comes gets the newer data instead. `no_copy_saved_data` (1.3.128) lists saved data classes whose save builds every tag fresh (default: Lootr's `LootrSavedData`); their data goes to the writer without the defensive copy, a third of the saved-data time at the autosave on live. `/save-all flush` and the
server stop wait until everything is written; loading a file waits for its pending write; Lootr's `/lootr` refresh and
cull wait before they list and delete its files. The log says
"[Saving] World data (.dat) files are written off the server thread." at the first save. Write errors are logged with
the file name. Leftovers in `eden_ld_saving/` (a killed server) are deleted at the next start. Player data and
`level.dat` are still written by vanilla during the save.

**Player advancements** (1.3.35, `saving.json`): `skip_unchanged_advancement_saves` (default on) writes a player's
advancement file only when their progress changed (and once per session), instead of every online player's file at
every save. `skip_recipe_advancements` (default on) doesn't load recipe-unlock advancements (`<namespace>:recipes/…`),
which were 90% of those files and were checked on every inventory change; they only unlock recipes in the vanilla
recipe book (crafting doesn't need them, EMI shows every recipe), and nothing in the pack refers to them. Their old
entries leave each player's file at its next save, without a warning each.

**Player files and level.dat** (1.3.41, `saving.json`): `async_player_saves` (default on) hands each player's file, in a
save of all players (the autosave, `/save-all`, the stop), to the same writer (vanilla's `.dat_old` backup kept); a
player's own save (logout) and every read wait for their queued file first. `cache_world_gen_settings` (default on)
encodes level.dat's world generator and dimension settings once per server start instead of at every save.

Everything Eden_LD reads lives in **`config/eden_ld/`**, **one file per section**:
`minestar.json`, `liquid_mana.json`, `flight.json`, `hub.json`, `combat.json`, `dailies.json`,
`guilds.json`, `activities.json`, `chat.json`, `chat_system_only.json`, `tab_list.json`, `profile.json`,
`commands.json`, `saving.json`, `world_safety.json` ([ghost players](#ghost-players-safety-net)) — plus `moderation.json` (rules, punish presets and reply templates, see
[Moderation presets](#moderation-presets-moderationjson); read on its own, not part of the defaults below), `emoji.json`, `dimensions.json` (each dimension's own gamerules, PvP mode, difficulty and border, see
[World rules](#world-rules)), `announcements.json` (the [server tips](#server-tips); read on its own) and the
`daily_quests/`, `guild_quests/` and `lang/` folders.
Missing files and settings are created with their defaults on launch (new settings appear by
themselves after an update, also inside a block such as `combat.json`'s `roll_fast`: since 1.3.170 the file is laid over
the defaults key by key, so a block written by an older Eden gets the new keys' defaults instead of zeros; lists and
maps such as `damage_types` are taken from the file as they are). A setting written as `null` gets its default, and
`null` entries in a list (a trailing comma: `["a", ]`) are dropped. A file that can't be read (a syntax or type error,
or an empty file) runs on its defaults, says so in the log and is **not rewritten** (1.3.132), so fixing it and a
restart brings your values back. `/reload` re-reads only `commands.json`, `combat.json`, `hazards.json`,
`tutorial.json` and `chat_system_only.json` (and the files read on their own: `dimensions.json`,
`announcements.json`); the other files need a restart. The exception is `commands.json`: its defaults would unlock
every command you made op-only, so a broken one falls back to **`commands.json.last-good`**, the copy Eden keeps of
the last commands.json it read well.
The old single `eden_ld.json` is no longer read (the log warns while it's there: copy what you
changed into the new files, then delete it). Below, each top-level key is the file of that name:

```json
{
  "minestar": {
    "mode": "auto",
    "local_friend_limit": 100,
    "prime_role_sync_enabled": true,
    "prime_group": "prime",
    "shop_notify_on_join": true
  },
  "liquid_mana": {
    "heal_percent": 5.0,
    "heal_interval_ticks": 20
  },
  "flight": {
    "flight_disabled_dimensions": [],
    "boost_disabled_dimensions": ["minecraft:overworld", "minecraft:the_nether"],
    "boost_armor_threshold_enabled": true,
    "boost_armor_threshold": 20,
    "safe_landing_on_deny": true
  },
  "hub": {
    "party_max_size": 5,
    "party_offline_grace_seconds": 180,
    "party_xp_radius": 50.0,
    "party_xp_bonus_percent": 25,
    "ftb_teams_parties": false,
    "waystone_cooldown_seconds": 30,
    "guild_create_cost": 0,
    "guild_member_limit": 5,
    "guild_tab_costs": [1000, 5000, 20000, 80000, 250000, 1000000],
    "guild_member_upgrade_costs": [1000, 5000, 10000, 20000, 40000],
    "guild_member_upgrade_step": 1,
    "guild_claim_upgrade_costs": [5000, 20000, 60000, 150000],
    "guild_claim_upgrade_step": 25,
    "guild_release_newest_first": true
  },
  "dailies": {
    "quest_count": 4,
    "reset_hour": 4,
    "time_zone": "",
    "free_rerolls": 1,
    "reroll_costs": [50, 100, 200, 400],
    "bonus": { "items": ["economy_ld:silver_coin 5"], "xp": 0, "lc": 0, "commands": [] }
  },
  "activities": {
    "level_category": "",
    "unlock_check_seconds": 30
  },
  "guilds": {
    "daily_quests": 5,
    "weekly_quests": 2,
    "weekly_reset_day": "MONDAY",
    "level_xp": [800, 1200, 1700, 2200, 2700, 3200, 3700, 4100, 4600],
    "daily_quest_xp": 5,
    "tab_cap": 5,
    "member_upgrade_cap": -1,
    "claim_upgrade_cap": -1,
    "level_perks": [
      { "perk": "emoji_slots", "from": 2, "every": 0, "amount": 5, "until": 0 },
      { "perk": "claim_upgrade_discount", "from": 4, "every": 0, "amount": 25, "until": 0 },
      { "perk": "daily_quests", "from": 5, "every": 0, "amount": 1, "until": 0 },
      { "perk": "extra_tabs", "from": 6, "every": 0, "amount": 1, "until": 0 },
      { "perk": "weekly_quests", "from": 7, "every": 0, "amount": 1, "until": 0 },
      { "perk": "tab_discount", "from": 8, "every": 0, "amount": 25, "until": 0 },
      { "perk": "daily_quests", "from": 9, "every": 0, "amount": 1, "until": 0 },
      { "perk": "daily_rerolls", "from": 10, "every": 0, "amount": 5, "until": 0 }
    ]
  },
  "combat": {
    "pvp_tag_seconds": 30,
    "pvp_tag_blocks_flight": true,
    "pvp_healing_received": 0.5,
    "pvp_damage_multiplier": 0.1,
    "pvp_damage_full_dimensions": ["yggdrasil:dungeon_dim", "yggdrasil:raid_dim", "yggdrasil:pvp_dim"],
    "pvp_regen": { "enabled": true, "window_seconds": 15, "natural_regen_multiplier": 0.25 },
    "combat_regen": { "enabled": true, "window_seconds": 10, "natural_regen_multiplier": 0.1, "ignore_damage_types": ["minecraft:fall", "minecraft:starve"] },
    "stamina_enabled": true,
    "roll_gap_ticks": 10,
    "stamina_regen_pause_ticks": 10,
    "stamina_color": -1523142,
    "stamina_exhausted_color": -7697782,
    "roll_fast":   { "cost": 0.0,  "regen": 0.0,   "exhaustion_delay": 0.0, "distance": -0.25, "invulnerable_ticks": 8, "gap_ticks": 10, "push_ticks": 4, "push_decay": 0.7 },
    "roll_medium": { "cost": 6.25, "regen": 0.0,   "exhaustion_delay": 0.0, "distance": -0.5,  "invulnerable_ticks": 7, "gap_ticks": 13, "push_ticks": 6, "push_decay": 0.7 },
    "roll_heavy":  { "cost": 12.5, "regen": 0.0,   "exhaustion_delay": 0.0, "distance": -0.75, "invulnerable_ticks": 7, "gap_ticks": 14, "push_ticks": 7, "push_decay": 0.8 },
    "stamina_exhaustion_lock": false,
    "melee_range_blocks": 6.0
  },
  "chat": {
    "local_radius": 100.0,
    "default_name_color": "#00c8c9",
    "separator": " &8» ",
    "join_history": 20,
    "join_history_minutes": 120,
    "markdown": true,
    "color_tags": true,
    "ukrainian_letters": true,
    "discord_line_marker": "[Discord]",
    "link_color": "#7878ff",
    "short_links": true,
    "link_label_max": 32,
    "mention_color": "#7878ff",
    "mention_sound": true,
    "red_leave_messages": true,
    "discord_bot_token": "",
    "discord_guild_id": "",
    "emoji_sync_minutes": 60,
    "emoji_favorites": 5,
    "sticker_favorites": 5,
    "rate_limit_messages": 6,
    "rate_limit_seconds": 5,
    "role_icons": [ { "group": "admin", "emoji": "1483920627651051620", "name": { "uk_ua": "Адміністратор", "en_us": "Admin" } }, "…" ]
  },
  "chat_system_only": {
    "keys": [],
    "text": [],
    "keep": []
  },
  "tab_list": {
    "enabled": true,
    "header": ["", "&#00c8c9&lFallen&#f5c542&lEden", "&8&m            &r &8[ &f{online}&7/&f{max} &8] &8&m            ", ""],
    "footer": ["", "&7TPS: {tps} &8| &7Ping: &e{ping}", ""],
    "guild_tags": true,
    "sort_by_rank": true,
    "update_ticks": 20
  },
  "profile": {
    "refresh_minutes": 10,
    "level_perks": [
      { "perk": "emoji_slots", "from": 1, "every": 2, "amount": 1, "until": 0 },
      { "perk": "sticker_slots", "from": 2, "every": 2, "amount": 1, "until": 0 },
      { "perk": "claims", "from": 5, "every": 10, "amount": 5, "until": 0 },
      { "perk": "daily_rerolls", "from": 10, "every": 10, "amount": 1, "until": 0 }
    ]
  },
  "commands": {
    "op_only": ["structure_upgrade", "dungeon_difficulty_config_reload"],
    "busy_blocked": ["pay", "withdraw", "kit", "kits"]
  },
  "tutorial": {
    "enabled": true,
    "dimension": "yggdrasil:tutorial_dim",
    "spawn": "",
    "finish_dimension": "yggdrasil:spawn_dim",
    "finish_spot": "",
    "commands_on_start": ["realmkeys player {player} lockall", "realmkeys player {player} unlock yggdrasil:tutorial_dim"],
    "commands_on_finish": ["realmkeys player {player} unlock yggdrasil:spawn_dim", "…"],
    "always_visible": ["npcs_ld:npc"],
    "tab_tours": {"home": "config:hub/home", "mail": "config:hub/mail", "profile": "config:hub/profile",
                  "wardrobe": "config:hub/wardrobe", "friends": "config:hub/friends", "party": "config:hub/party",
                  "guild": "config:hub/guild", "guild/members": "config:hub/guild_members",
                  "guild/recruiting": "config:hub/guild_recruiting", "guild/quests": "config:hub/guild_quests",
                  "guild/level": "config:hub/guild_level", "guild/bank": "config:hub/guild_bank",
                  "waystones": "config:hub/waystones", "activities": "config:hub/activities",
                  "activities/duels": "config:hub/duels", "dailies": "config:hub/dailies", "kits": "config:hub/kits",
                  "settings": "config:hub/settings"},
    "private_blocks": ["potions_ld:alchemy_table", "minecraft:chest", "minecraft:trapped_chest", "minecraft:barrel",
                       "minecraft:furnace", "minecraft:smoker", "minecraft:blast_furnace", "minecraft:brewing_stand"],
    "locked_blocks": ["#minecraft:all_signs", "minecraft:chiseled_bookshelf", "#minecraft:trapdoors"]
  },
  "saving": {
    "async_saved_data": true,
    "no_copy_saved_data": ["noobanidus.mods.lootr.common.data.LootrSavedData"]
  }
}
```

**`commands.op_only`** — other mods' commands only ops (level 2) may use, for mods that leave an
admin command open to every player. Root names without the slash; an alias is a command of its
own (`tp` next to `teleport`). The console and command blocks keep them. Applied at start and on
`/reload`, which re-reads the file. `/eden commands dump` shows what each command needs (a listed
one shows as level 2).

**`minestar.mode`** (1.3.127) — where friends and profiles come from: `auto` (the Minestar platform when its mod is
installed, else kept on this server), `platform` (only the platform; off without the mod) or `local` (kept on this
server even with the Minestar mod; no platform calls). The website shop and prime syncing need the platform; locally,
prime is being in `prime_group`. `local_friend_limit`: most friends a player may have in local mode (0 = no limit).

**`chat.ukrainian_letters`** (1.3.167) — Russian-only letters typed in chat become their Ukrainian counterparts
(ы→і, ё→ї, э→є, and capitals): players' chat, DMs, staff chat and the hub chat panels; the Discord bridge gets what was
typed.

**Stamina and rolls** (`combat.json`, 1.3.166) — `stamina_enabled`: Combat Roll costs stamina instead of charges
(needs Combat Roll). `roll_gap_ticks`: least ticks between two rolls (a type's own `gap_ticks` above 0 replaces it).
`stamina_regen_pause_ticks`: ticks regen waits after each roll. `stamina_color` / `stamina_exhausted_color`: the bar's
ARGB colors (as signed integers). `roll_fast`, `roll_medium`, `roll_heavy`: the dodge types picked from the worn
armor's `falleneden:armor_roll/*` tags; `cost`, `regen`, `exhaustion_delay` and `distance` are added to the base
attributes (stamina 100, regen 30/s, roll cost 25, exhaustion delay 2 s) and Combat Roll's distance (3 blocks);
`invulnerable_ticks` replaces Combat Roll's; `push_ticks` spreads the push over that many ticks (1 = one push), each
tick's share `push_decay` times the one before. Re-read on `/reload` and sent to everyone online.
Defaults since 1.3.185 (decided 2026-12-23): cost 25 / 31.25 / 37.5, regen 30/s for all, no lock at zero.
`stamina_exhaustion_lock` (1.3.185, default false): true brings back the lock (no regen and no rolls for
`exhaustion_delay` seconds after stamina hits zero). `melee_range_blocks` (1.3.185): see *Player stats*.

**`commands.busy_blocked`** — other mods' commands a busy player (a duel, a dungeon run, the tutorial) can't run:
paying, taking coins out, kits. Every subcommand is covered; the command stays visible and says why. Applied at
start and on `/reload`.

**`chat_system_only`** (1.3.2) — lines that show only in the chat's System tab (the new look), on top of Eden's own
list (see [Chat](#chat) → *System-only lines*). Re-read on `/reload` and applied to everyone online at once, lines
already in their chat included. An entry no rule allows is left out, and the log says why; each list keeps at most
256 entries of up to 256 characters.
- **`keys`** — translation keys: the line's own, or a part's inside an empty wrapper (as F3's `[Debug]:` prefix).
  A trailing `*` makes a prefix (at least 3 characters before it): `"chat.waystones.*"`. Find a key with Inspector's
  `translate`, or in the mod's `en_us.json`.
- **`text`** — how a line's text starts (leading spaces and `§` codes skipped; case counts), at least 3 characters:
  `"[DataRewriter]"`; `#` stands for a number (`"[ModBeacon] # update"` matches *[ModBeacon] 8 updates available:*). Only for mods that send plain text — a translated line's text depends on the reader's language.
- **`keep`** — keys or text starts that stay where they are, over every rule: it switches off one of Eden's
  (`"gui.xaero_claims_protection_*"` brings the claim refusals back), and keeps one kind of admin echo by the echoed
  command's key (`"commands.ban.success"`).

**`tutorial`** — see [Tutorial](#tutorial). Spots are `"x y z"` or `"x y z yaw pitch"`; `{player}` in the commands
is the player's name.

## Commands

| Command | Who | What |
| --- | --- | --- |
| `/hub` | any player | Opens the Eden Hub screen (same as the F4 key). |
| `/hub theme unlock <player> <theme>` | `eden_ld.admin.themes` | Unlocks a hub theme (e.g. `eden_ld:stone_tablet`) for a player: a name (online or known here) or uuid — offline players too, never a Mojang lookup (1.3.134) — or a selector (online players). |
| `/hub theme lock <player> <theme>` | `eden_ld.admin.themes` | Removes an unlocked theme (free themes stay). |
| `/hub profile` | any player | Opens the hub on your profile. |
| `/hub mail` | any player | Opens the hub on the Mail tab (the website-purchases and unread-mail join messages link here). |
| `/hub reports` | `eden_ld.admin.reports` | Opens the Moderation window on Reports (the staff chat lines about reports link here). |
| `/hub open <tab>` | any player | Opens the hub on a tab by name (1.3.153; what tips' `[label](hub:<tab>)` links run). |
| `/tips [on\|off]` | any player | Shows or switches the [server tips](#server-tips) in your chat (1.3.153). |
| `/eden debug ghost <player> <dimension>\|status <player>\|fake add\|remove\|respawn <name>` | `eden_ld.admin.commands` | [Ghost players](#ghost-players-safety-net): leave a ghost on purpose, see where a player is registered, test players without a client (1.3.155). |
| `/eden announce list\|send <id>\|next\|reload` | `eden_ld.admin.announcements`, console | [Server tips](#server-tips): list them and the timer, post one now, post a random one and restart the timer, re-read the file. |
| `/report [player]` | everyone (`eden_ld.report.submit`, on unless set false) | Opens the hub's «Звернення» tab: bug reports, complaints, ideas. With a player: a complaint about them. |
| `/poll start <seconds> "question" [answers]` | `eden_ld.admin.poll` | Starts a poll for every online player (10-600 s; answers as `Так \| Ні \| Пізніше`, none = Так / Ні; one poll at a time). |
| `/poll stop` | `eden_ld.admin.poll` | Ends the running poll now; everyone gets the result. |
| `/poll vote <id> <n>` | everyone | What the poll's chat line's [answers] run. |
| `/s [message]` | `eden_ld.admin.staffchat` | Staff chat (1.3.140): sends a line to online staff with the node; alone, toggles your typed chat into staff chat. |
| `/duty` | anyone who can open the Moderation window | Toggles on duty (1.3.140): report notifications go to on-duty staff first. Kept across relogs. |
| `/vanish` | `eden_ld.admin.vanish` | Toggles vanish (1.3.140): hidden from players without the node. Kept across relogs. |
| `/kits` | any player | With Kits_LD: opens the hub on the Kits tab (vanilla clients: Kits_LD's chat list). |
| `/hub background unlock <player> <background>` | `eden_ld.admin.backgrounds` | Unlocks a profile background (e.g. `eden_ld:aurora`) for a player (name or uuid, offline too; or a selector). |
| `/hub background lock <player> <background>` | `eden_ld.admin.backgrounds` | Removes an unlocked background (free ones stay). |
| `/invite <player>` | any player | Invites to your party — or, when solo, starts one (created when they accept). |
| `/ignore [player]` | any player | Ignores a player (online, or anyone who has played here) — see [Ignoring players](#ignoring-players); without a name, lists who you ignore. |
| `/unignore <player>` | any player | Stops ignoring them (suggests the names on your list). |
| `/msg`, `/tell`, `/w <player> <message>` | any player | With Eden on the client (1.3.94): the line goes to your DM with them — kept, in its chat tab ([Private messages](#chat)); their privacy switches and the ignore list apply. Console, clients without Eden, several targets: Minecraft's whisper. |
| `/p <message>` | any player | Sends a message to your party's chat. |
| `/party-admin list` | `eden_ld.admin.parties` | Lists every party: tag, display name, member count. |
| `/party-admin disband <tag>` | `eden_ld.admin.parties` | Force-disbands a party by tag — works with every member offline. |
| `/activities complete <players> <id> [difficulty] [seconds]` | `eden_ld.admin.dungeons` | Records a won run (stats, the `complete_dungeon` daily objective). |
| `/activities reset <players> [id]` | `eden_ld.admin.dungeons` | Forgets activity stats (one activity, or all). |
| `/activities level <player>` | `eden_ld.admin.dungeons` | Shows the player's activity level (checks `activities.level_category`). |
| `/dailies give-rerolls <players> <amount>` | `eden_ld.admin.dailies` | Extra free daily-quest rerolls for today. |
| `/dailies reset <players>` | `eden_ld.admin.dailies` | Draws a new random set of today's daily quests (progress, claims and rerolls start over). |
| `/g <message>` | any player | Sends a message to your guild's chat. |
| `/l <message>` | any player | Sends a message to players nearby (Local chat). |
| `/emojis reload` | `eden_ld.admin.emojis` | Re-reads `config/eden_ld/emoji.json`, fetches new emoji images, resends them. |
| `/emojis bonus add <players> <emojis\|stickers> <amount> [duration]` | `eden_ld.admin.emojis`, console | Extra favorite / saved-sticker slots, permanent or for a time (`30d`, `12h`); grants stack. |
| `/emojis bonus clear <players> [emojis\|stickers]` | `eden_ld.admin.emojis`, console | Removes bonus grants. |
| `/emojis bonus list <players>` | `eden_ld.admin.emojis`, console | Lists active grants and time left. |
| `/ch <global\|local\|party\|guild>` | any player | Switches your chat channel (a click on its tab or pip in chat does the same). |
| `/guild-admin list` | `eden_ld.admin.guilds` | Lists every guild: tag, name, size, leader. |
| `/guild-admin disband <tag>` | `eden_ld.admin.guilds` | Disbands a guild by tag (works with every member offline). |
| `/guild-admin xp <tag> add\|set <amount>` | `eden_ld.admin.guilds` | Adds or sets a guild's XP (levels follow; bonuses and messages as for a real level-up). |
| `/guild-admin quests <tag> reset` | `eden_ld.admin.guilds` | Clears the guild's quest boards and draws them again (progress lost). |
| `/shop-receive` | any player | Delivers pending Minestar shop purchases (registered only when Minestar is installed). |
| `/eden gamerule <dimension> <rule> <value>\|reset` | `eden_ld.admin.world` | Sets a dimension's own value of a gamerule, or (`reset`, or the server-wide value) makes it follow the server-wide one again — see [World rules](#world-rules). |
| `/pvp [on\|off]` | any player | Shows or switches your own PvP (1 minute cooldown, not while combat-tagged) — see [PvP toggle](#pvp-toggle). |
| `/eden pvp <dimension> [off\|toggle\|on\|reset]` | `eden_ld.admin.world` | Shows or sets a dimension's PvP mode (`reset` follows `server.properties`: `pvp=true` → toggle, `false` → off) — see [World rules](#world-rules). |
| `/eden pvp player <players> [on\|off]` | `eden_ld.admin.world` | Shows or sets players' own PvP switch, skipping their cooldown and combat check. |
| `/eden difficulty <dimension> [peaceful\|easy\|normal\|hard\|reset]` | `eden_ld.admin.world` | Shows or sets a dimension's difficulty (`reset` follows the server's). |
| `/eden tutorial start <players>` | `eden_ld.admin.tutorial` | Puts players into the tutorial (again) — see [Tutorial](#tutorial). |
| `/eden tutorial finish <players>` | `eden_ld.admin.tutorial`, console | Ends their tutorial: everything back, the finish spot. The guide's cleanup runs it last. |
| `/eden tutorial status <player>` | `eden_ld.admin.tutorial` | Not started, in the tutorial, or finished. |
| `/eden gamerule <dimension> [<rule>]` | `eden_ld.admin.world` | Shows a rule's value in that dimension and where it comes from, or lists everything the dimension changes. |
| `/eden title give <player> <id>` | `eden_ld.admin.titles` | Gives a [title](#titles): a name or uuid (offline and never-seen players too; a name never seen is remembered until its next join), or a selector. |
| `/eden title take <player> <id>` | `eden_ld.admin.titles` | Takes a title away (also from the shown spot and the slots), and cancels one waiting for that name's next join. |
| `/eden title list [player]` | `eden_ld.admin.titles` | Every defined title (and grants waiting for a name), or a player's titles (★ shown, ◆ passive slot, ? not defined) and those waiting for that name. |
| `/eden title set <player> active <id\|none>` | `eden_ld.admin.titles` | Sets which owned title a player shows, or none. |
| `/eden title grants apply` | `eden_ld.admin.titles` | Applies the grant lists in `eden_ld_wardrobe/grants/` now (also done at every start). |
| `/eden prompt test` | `eden_ld.admin.commands` | Shows you a test [click prompt](#free-cursor-and-shortcuts): START counts down 5 s, then can be pressed (a chat line, then it hides). |
| `/eden prompt clear` | `eden_ld.admin.commands` | Takes all your click prompts away. |
| `/eden news export\|publish\|show\|remove <lang>` | `eden_ld.admin.news`, console | The Home tab's news through `config/eden_ld/news/` files (1.3.150) — see [Moderation window](#moderation-window) → News. |
| `/eden tutorial skip <players>` | `eden_ld.admin.tutorial` | Marks players as having skipped the tutorial (they won't be put into it). |
| `/eden rental status\|end <player>` | `eden_ld.admin.commands` | [Rental builds](#ranked-pvp): shows a player's rental session, or ends a stuck one (everything back; on a dead player at the respawn). |
| `/eden rental begin <player> <kit>` | `eden_ld.admin.commands` | Starts a rental with a kit, for testing (end it with `/eden rental end`). |
| `/eden rental own-copy <player>` | `eden_ld.admin.commands` | Gives a player copies of their own gear, as Duels tournaments do (1.3.164); `end` gives the originals back. |
| `/eden rental ban-test <player> <level> <bans> [seconds]` | `eden_ld.admin.commands` | Shows the rental picker's ban step (1.3.159); the result goes to the log and the command's source. |
| `/eden mail reward-test <player>` | `eden_ld.admin.commands` | Sends the player a test reward mail (coins and a copy of the held stack). |
| `/eden commands dump` | `eden_ld.admin.commands` | Writes every command on the server, by mod, with the op level each needs (and subcommands needing a different one) to `eden_ld-commands.md` in the server folder — for deciding what players get. |

**Admin permissions.** A command with a node in "Who" is for players with that LuckPerms node;
while it's unset (or without LuckPerms) OPs (level 2) have it, and the console always does. Grant
a staff group one (`/lp group moderator permission set eden_ld.admin.parties true`) or all
(`eden_ld.admin.*`); set it `false` to take it from an OP. Changes apply live — the player's
command list is resent. [docs/LUCKPERMS.md](docs/LUCKPERMS.md) lists every LuckPerms setting.

## Addon API

Other mods can register flight rules, read cached Minestar profiles, read players' hub settings
(`EdenSettingsApi`) and file player reports for staff (`EdenModerationApi`) — see [API.md](API.md).

## Compatibility

- **Icarus** — wings are gated by the flight rules automatically (they fly through Fabric's elytra
  events); no extra configuration needed. Icarus's own `no_flying_allowed` dimension tag and
  Flightless effect keep working independently.
- **Minestar / LuckPerms** — optional; features degrade gracefully when absent.
- **Open Parties and Claims** — optional; guilds become an OPAC party system (`eden_ld_guilds`)
  for guild-owned claims (see Guilds → Guild claims). Claims stay protected from mob griefing in a
  dimension that changes mobGriefing (see [World rules](#world-rules)).
- **Arenas_LD** (4.6.0+) — optional; its dungeons, raids and mob arenas fill the Activities tab,
  and Eden's level check (and the maintenance lock) is its entry gate (see Eden Hub → Activities). With
  Arenas_LD 4.9.0+ the Moderation window also gets its controller actions and live status (teleport, rename,
  admin screen, runs and instances, end run, warnings, forget); an older one just hides them
  (`docs/PLAN-activity-admin.md`). With Arenas_LD 4.16.0+ its lobbies also show the level a difficulty (or
  an arena) needs in green once the player has it ("Lv 25+", `message.eden_ld.activities.required_level`); below it
  they keep showing Eden's "🔒 Lv 25+" refusal. An older Arenas_LD shows only the refusal. With Arenas_LD 4.21.0+ the
  Activities tab shows a **"My lobby: <activity> (2/4)"** button at the top while the player is in a lobby; it opens
  that lobby's screen from anywhere ("In a run: <activity>" during its run). Refreshed every 2 seconds while the tab
  shows. With Arenas_LD 4.21.1+ the Moderation window's live instance list also has **Reset** on each
  instance on cooldown and **Reset all cooldowns** (same permission as ending runs), making those instances free at
  once. With 4.22.0+ each run in progress also has **Details**, which opens Arenas_LD's run details screen.
  With 4.62.1+ (`ArenasApi.runAllies`, `setAllyFramesHost`) Eden's [ally frames](#ally-frames) replace its ally sidebar,
  in runs and parties; with an older one Eden shows no frames and the sidebar stays.
- **Duels_LD** (1.4.0+) — optional; Activities → Ranked PvP (see Eden Hub → Ranked PvP). Duels uses Eden's parties
  for 2v2. With Duels_LD 1.6.0+ also Activities → Duels (wager duels; see Eden Hub → Duels); an older one just hides
  that filter.
- **Kits_LD** (0.2.0+) — optional; the Kits tab and `/kits` (see Eden Hub → Kits).
- **Realm Keys** (1.0.0) — server-only in the pack, so players' games don't have its texts: Eden's lang files carry
  its messages (`command.realm_keys.*`, `message.realm_keys.*`, `dimension.realm_keys.*`, English and Ukrainian, from
  its own files), so its "Path Opened!" title when the tutorial unlocks a dimension, and its command replies, show as
  text instead of keys. Refresh them if a new Realm Keys version adds messages.
- **Xaero's Minimap** (26.6.0, on the server too) — guild and Eden party members show on each other's minimap and world
  map at any distance (1.3.17): Eden registers a synced player tracker system with the minimap's server side, like
  its own FTB Teams support, and the minimap sends the positions every quarter second. It counts as a party system,
  so each player's Open Parties and Claims location switches ("Share location with party", "Receive locations from
  party") apply. Needed because OPAC's own parties are off when Eden's guilds are its party system. Since 1.3.29 Eden
  registers on the first server tick (and retries for 5 minutes): the minimap creates its server data in its own
  SERVER_STARTED listener, which runs after Eden's, so 1.3.17–1.3.28 never registered on a dedicated server. The log
  says "[Xaero] Guild and party members are tracked on each other's minimap and world map." once it's in place.
  **Sharing a waypoint** (1.3.20): Xaero's own *Share* (waypoint menu) posts the waypoint into the chat channel you're
  typing in — on the Guild or Party tab, only your guild or party gets it. Eden passes such a line on exactly as typed
  (no emoji, formatting or links, which could break it), and Xaero's **[Add]** on it works from Eden's chat (vanilla
  1.21.1 refuses its slash-less click; Eden hands it to Xaero).
- **HD skins** (1.3.24, all website sizes since 1.3.25, client) — every size the Minestar website accepts is kept
  instead of discarded (vanilla takes only 64×64 and 64×32): squares 128…1024 and the 2:1 legacy layout 128×64…1024×512.
  Anything wider than 512 is shrunk to 512 when it loads (256 before 1.3.136) (filtered resize; video memory), a legacy skin is made square
  the way vanilla turns 64×32 into 64×64 (right arm and leg mirrored into the left), and vanilla's transparency fixes
  run scaled to the size. Other shapes are discarded as vanilla does. Players without Eden see the default skin for HD players, as before. Entity Texture Features' skin
  features stay off for HD skins (its markers sit at 64-pixel spots); EMF, Xaero's maps, FTB and Eden's own faces
  draw by UV and just get sharper.
- **Refused clicks and breaks on two-part blocks** (1.3.26, server) — when the server refuses a click or a break on a
  door, a tall plant, a waystone or a bed (Open Parties and Claims protection, Waystones' creative-only global
  waystones, tutorial-locked blocks…), the player's game no longer keeps a ghost half (a half-open door, a vanished
  waystone half) until a relog. Vanilla re-sends only the clicked block and its neighbor on the clicked face, or only
  the hit block for a break; Eden re-sends the other half too (any block with the vanilla `half` or bed `part`
  property), to that player only, and the upper half of a refused two-tall placement. The log line
  "[Blocks] Refused clicks and breaks re-send both halves of two-part blocks." shows it's in place.
- **Refused clicks and breaks on any block** (1.3.32, server) — a click the server refused (the use didn't go through)
  and a break it kept (refused, or not broken yet) also send that block's state and its block entity data to the player
  again, once the server has answered the client's prediction (end of the next tick). A block entity the client's
  predicted break removed otherwise came back empty, and data a mod changed on the client stayed, until a relog.
  Two-part blocks get both halves; the block entity data is the block entity's own update packet, or what a chunk load
  would send. Clicks and breaks that went through send nothing extra.
- **TreeChop** (0.19.3a, 1.3.28) — optional; chopping a log only shaves it and a felled tree's logs are harvested
  without the player, so neither gives the "mined" stat that `break_blocks` daily and guild quests count. Eden counts
  each log the fall takes off once, as its original block (`minecraft:oak_log`, not `treechop:chopped_log`): the logs
  the tree drops. The stump TreeChop leaves standing counts when it's mined, like any log mined normally (chopping off,
  sneaking), through the stat. Chops before the fall drop nothing and count nothing. (1.3.28–1.3.32 also counted the
  stump at the fall: one too many per tree.)
- **More Relics** (1.4.0, 1.3.37, server) — Liandry's Torment scales with its wearer: each second each stack deals
  `combat.liandry_power_per_second` (default 10%) of the caster's `combat.liandry_spell_school` (default
  `spell_power:arcane`) as their magic damage, instead of 3% of the target's max health from nobody. Eden remembers who
  put the torment on (Spell Engine passes the caster) and their spell power at that moment; an unknown caster (after a
  restart) deals nothing. Its damage-taken bonus stays. Does nothing without More Relics.
- Any mod whose flight uses Fabric's `EntityElytraEvents` is covered by flight control.
- **ChatPatches** — not needed (Eden's chat has its duplicate counter, message copy and more) and no longer in the
  pack. Where it's installed anyway, a right-click on an emoji or sticker still stars / saves it (its own menu may
  draw under the chat lines: Eden no longer moves it).
- **Chat Heads** — Eden's chat window draws heads itself, so Chat Heads' heads don't show on Eden servers (it can
  leave the pack; elsewhere it works as usual).
- **Mods and resource packs with their own font glyphs** (Economy_LD's coin, icon fonts) — emojis
  use characters from Unicode's plane-15 private use area and never replace a glyph a font
  defines itself.
- **Stylish Effects** with **EMI** — EMI's panels (favorites on the left) flow around Stylish Effects' effect widgets
  instead of drawing over them; Stylish Effects tells only JEI and REI where they are.
- **Moved to Fixes_LD (Eden 1.3.73):** the fixes for other mods that don't need Eden now live in the separate
  Fixes_LD mod, each with its own switch in `config/fixes_ld.json`: EMI's rejoin fix and `/emireload`, Saint's Dragons'
  spawn-rule crash, Stylish Effects' widgets under Trinkets' columns, Sodium's crumbling-overlay crash, Bundle API's
  empty stacks, Create's attribute filter kick, Mine Cells' leftover border, Farmer's Delight's shift-click statistic
  and the 1.21.2 attribute ids in saved entities.

## Building

`./gradlew build` with JDK 21. The jars Eden compiles against that aren't on a Maven repository (VectorLib, BusyLib,
Minestar, Arenas_LD, Duels_LD, Economy_LD, Kits_LD, Xaero's Minimap, TreeChop and others, see `build.gradle`) are read
from `libs/` (and dev-only ones from `devlibs/`), which `.gitignore` leaves out: a fresh clone has to get those jars
first (build the LeDok mods, download the others at the versions `build.gradle` names) and put them there under the
file names `build.gradle` uses.

## Credits

- Emoji images: [Twemoji](https://github.com/jdecked/twemoji) (the art Discord uses) —
  © Twitter / X Corp and contributors, [CC-BY 4.0](https://creativecommons.org/licenses/by/4.0/).
  Shipped resized to 32 px (`eden_ld_emoji/sheets/`).
- Emoji list and categories: [emojibase-data](https://github.com/milesj/emojibase) (MIT);
  names as on Discord (JoyPixels shortcodes).

## License

MIT. Built for the Fallen Eden server.
