# Eden_LD audit (read-only)

**Version:** Eden_LD 1.3.168, commit `2ddc550`. Duels_LD `a00a6f4` was read where noted. **Date:** 2026-12-14.
**Method:** nine partitioned read passes, an independent refutation pass on every High (all three survived, one downgraded), and my own re-read of the cited lines. No source file was changed and nothing was run.

## Fix status (2026-12-14)

- H-1: fixed in Duels_LD 1.17.1 (match end for tournament series and server stop), plus Eden 1.3.169 cleanup of
  players away over 30 minutes.
- H-2, every Medium and every Low: fixed in Eden 1.3.170 (build and 396 unit tests pass; dev server boot, `/reload`
  and stop clean; not yet played in game). Notes:
  - L-10: the vanish packet filter was left as is (vanilla never bundles player-info packets); the `mayView` cache was
    already concurrent, the real off-thread problem (LuckPerms lookups off the server thread) was fixed instead.
  - L-22: the optional-mixin summary log was not added (needs a mixin config plugin).
  - M-6: no `.dat_old` generation for non-player files (quarantine copy + kept raw guild entries instead).
  - Follow-ups outside Eden: Duels_LD `TournamentMail` should treat `EdenMailApi.PARTIAL` (-2) as mailed, and
    switch `EdenModerationApi.audit` to the overload with the mod id.

## What this is

Fabric 1.21.1 mod (loader 0.19.3, Fabric API 0.116.17, Mojang mappings in dev, intermediary in production). 585 Java files, about 117k lines. It is FallenEden's main mod: hub UI on VectorLib, guilds with a bank, mail, moderation and reports, chat (channels, DMs, emoji, tips), PvP toggle and relation matrix, stamina and rolls, rental builds, tutorial phasing, world rules and hazards, async SavedData writing, vanish (ghost players). It depends on VectorLib and BusyLib. Economy_LD, LuckPermsCompat, Minestar, Duels_LD, Arenas_LD, Combat Roll, Waystones, OPAC and others are optional.

Paths are relative to `src/main/java/net/ledok/eden_ld/` unless they start with another mod's name.

## Baseline

The 2026-11-20 review (99 findings, fixed in 1.3.130–1.3.133) and the 2026-11-27 features review were used as the baseline. Items they fixed are not repeated. An old finding is listed only when the fix is incomplete (marked **previously reported**).

## Summary

| Severity | Count | Main themes |
|---|---|---|
| Critical | 0 | None found. Every staff and admin handler traced checks its permission node on the server, and no item or currency duplication path was found. |
| High | 2 | Duels tournament players stay "in a match" for Eden's PvP until restart; an unthrottled packet runs a guild-wide sync per call. |
| Medium | 16 | Missing rate limits and list caps on client packets, durability gaps between files and the Economy database, config-load fragility, 1.3.166–1.3.168 bugs. |
| Low | 25 | Smaller leaks, edge cases, docs. |

---

## High

### H-1. Duels tournament matches never end for Eden, so participants stay "in a match" until restart
- **Where:** `Duels_LD/.../manager/DuelManager.java:375` (`fireMatchStart`), `:934-941` (tournament branch returns before any `fireMatchEnd`); `compat/duels/DuelsIntegration.java:33,53,60-61` (`IN_MATCH`); `combat/PlayerPvp.java:116-121`; `combat/PvpRelation.java:32-38`; `combat/PvpDamage.java:32`; `world/WorldRules.java:127`.
- **Problem:** Tournament duels reach `fireMatchStart` through `startTournamentDuel` → `startArenaDuel` → `startDuel`. At the end, `endDuel`'s tournament branch calls `TournamentManager.onSeriesEnd` and returns. The only `fireMatchEnd` calls in Duels_LD are at `:953`, `:965`, `:1076`, `:1180`, none of them in this path. Eden removes a player from `IN_MATCH` only on `onMatchEnd`. It has no cleanup on disconnect, death, dimension change or any sweep, and `DuelsApi` has no lookup to re-check against. The unpaired branch is there since 1.11.0 (`a9528a6`).
- **Impact:** After a tournament series, every participant (winners and eliminated players) is treated as inside a duel. `PlayerPvp.relation` returns a duel relation, so they ignore and are ignored by everyone outside their old match number in every dimension; attackers get the "in a duel" message. Former opponents sharing a stale number become enemies regardless of flags. The hub Duels tab shows "in match" with both queue buttons disabled, and the staff tutorial replay is refused for them. The state lasts until the next server restart, or until the player's next non-tournament duel ends. Duels 1.14.0 ran the first live tournament on 2026-12-13, so live is likely affected now.
- **Fix:** In Duels_LD, call `DuelsApi.fireMatchEnd(ONE_V_ONE, List.of(p1), List.of(p2), true)` in the tournament branch before the `return` (same call as the cancelled path at `:953`; `draw = true` credits nobody), and on the server-stop path at `:612`. In Eden, optionally drop `IN_MATCH` on disconnect and clear it on server stop.
- **Confidence:** Confirmed. Traced in both repos and by an independent refuter. The live jars were not inspected.

### H-2. Ignore changes run a guild-wide synchronous sync with no rate limit
- **Where:** `hub/IgnoreList.java:50-60` (receiver, no limiter), `:160-161` (`HubServer.syncParties`, then `GuildServer.syncAll`); `hub/guild/GuildServer.java:138-150`.
- **Problem:** The `IgnoreAction` receiver has no `HubRateLimit` bucket. It accepts any UUID (unknown names become "?"), and an ignore followed by an unignore of the same UUID reports ADDED then REMOVED, so each packet counts as a change. Each change calls `GuildServer.syncAll` on the server thread: an OPAC reconcile, a full guild payload built and sent to every online player (no dirty check, no last-sent comparison), `syncNameStyles`, `ChatChannels.pushStateAll` (24 permission checks per player) and `EmojiRegistry.refreshLimits`. The party half of the same line is coalesced and the guild actions use `scheduleSync` (review finding 38); this call site was missed. Neither the baseline nor its bucket list mentions it.
- **Impact:** A modified client can make each ~45-byte packet cost several milliseconds of server-thread time (estimate for 60 players and 40 guilds: about 4–7 ms, range 2–10 ms; not measured), plus roughly 300 KB of outbound data. 1.21.1 has no per-tick packet cap and live runs `rate-limit=0`. The server force-runs queued tasks older than three ticks, so a sustained flood shows as TPS loss that scales with the packet rate (about 200 packets/s would add roughly 50 ms per tick; live already runs about 34 ms median).
- **Fix:** Add `HubRateLimit.IGNORE_ACTION` (burst about 6, about 2/s) and check it at the top of the receiver; replace the direct call with `GuildServer.scheduleSync(false)`. `/ignore` commands are already bounded by vanilla command-spam limits.
- **Confidence:** Path confirmed; cost is an estimate. Independent refuter could not break it (survives with a wording correction).

---

## Medium

### M-1. Client list codecs still have no element caps (**previously reported**, review #21, half-fixed)
- **Where:** `hub/HubPayloads.java:4411-4450` (`PRESIZE`, `listCount`, `readList`, `readStrings`); users: `MailDraftData` (`:1259-1265`), `LookRule` (`:1323`), `NewsView` (`:1290`), `WaystoneOrder` (`:2292`), `LobbyCreate.modifiers` (`:2635`), `GroupCreate.invite` (`:3457`), `EmojiRequest.ids` (`:3746`); `HubEventAction` (`:4329`) has three bare `readUtf()`.
- **Problem:** 1.3.130 capped only pre-sizing. The review also asked for per-codec limits and bounded strings. Registered serverbound payloads have no size cap besides the 8 MiB inflate limit, and decode runs on the Netty thread before any permission or handler check. One packet of about 8 KB compressed can hold millions of short entries. Caps (for example `WaystoneOrder` 256, `.limit(32)` in the DM handler) run only after the full decode.
- **Impact:** Estimated worst case per packet (not measured): about 125 MB for an `ItemStack` list (non-optional codec, about 4 bytes and 60 B each), about 220 MB for lists of 1-character strings, about 19 MB for UUID lists. Repeatable by any connected player. OOM is unlikely; expect GC pressure and pauses. The old review would likely have rated this residual Medium.
- **Fix:** Add `listCount(buf, max)` and `readList(buf, max, reader)` that throw `DecoderException` over the limit, with `readUtf(n)` for strings. Apply them through a C2S-only path, because the same readers also decode the S2C mail draft. Suggested limits: mail players 256, groups 64, texts 20, items/counts 64, wardrobe 32; look-rule groups 32; news texts 20; group invites 16; waystone order 256; emoji ids 512; lobby modifiers 32; `HubEventAction` strings 64. `rental/RentalPickerPayloads.java` already uses `ByteBufCodecs.list(MAX)`.
- **Confidence:** Confirmed gap; impact estimated. The independent refuter rated the claim PARTLY (core survives, "OOM" overstated).

### M-2. Many hub C2S receivers have no rate limit
- **Where:** `hub/mail/MailHub.java:238` (`MailAction`: OPEN, DELETE, CLAIM, WITHDRAW, DEPOSIT, CLAIM_SHOP); `hub/HubServer.java:111-140` (waystone data, favorite, forget, rename, teleport; `:935-965`); `hub/events/HubEvents.java:29` (`HubEventAction`); `hub/poll/Polls.java:83`; also `PartyDataRequest`, `FriendsDataRequest`, `SettingsDataRequest`, `GuildQuestsRequest`, `ActivitiesRequest`, `DuelsView/DuelsQueue`, non-VIEW `WagerAction`, `KitClaim`, `TourStart`, `EmojiFavorite`, `ChatChannelSelect`, `ReportsRequest`, `RentalPickerChoice` (`rental/RentalPicker.java:290`).
- **Problem:** Earlier fixes added buckets for Home, Dailies, Party, Friend, Setting, Title, Look, Wardrobe, Profile, Guild and Bank actions only. These were left out. Costs: each mail action queues Economy_LD database jobs and `CLAIM_SHOP` schedules a platform HTTP push; each waystone action rescans all waystones twice and sorts with `getString()` in the comparator; `EmojiFavorite` ends in a full list send with permission lookups; `HubEventAction` makes Duels recompute and push events to all players per call; the rental picker re-runs validation and `onPick` on every resend of a choice.
- **Impact:** Each is cheap alone. Together they let a modified client stall the server, or the Economy_LD and platform queues, with unbounded packet rates. No duplication path was found (BusyLocks, `claimMail` atomicity and `ShopClaim` locks hold).
- **Fix:** One shared request bucket (about 10 burst, 5/s) for read-only requests; per-action buckets for mail, waystones, wagers, kits, polls and events; coalesce `sendWaystones` to once per tick and cache `targets()` per tick; skip `Store.put`/`onPick` in the rental picker when the pick is unchanged.
- **Confidence:** Confirmed unthrottled; the worst per-call costs are estimates.

### M-3. Entities owned by mobs count as a PvP "side" and are ignored toward players
- **Where:** `compat/CombatTeamsCompat.java:151-159` (`sideOf`), `:83-99` (`resolve`); `combat/PlayerPvp.java:99-105`; `combat/PvpRelation.java:31-49`; `hub/HubServer.java:193`; `mixin/ProjectileMixin.java:33`, `mixin/PetTargetPvpMixin.java:27`.
- **Problem:** `sideOf` returns the owner UUID of any `OwnableEntity` and `resolve` never checks that the owner is a player. For a mob-owned entity the flag lookup returns "off", so in "toggle" and "off" dimensions `PvpRelation.of` returns IGNORE and `ALLOW_DAMAGE` cancels the hit. `CombatTag.tagSides` (`combat/CombatTag.java:70-85`) already documents mob-owned entities and filters them; the PvP gate does not. `PlayerPvp.FLAGS` also caches a flag per distinct mob-owner UUID with no pruning.
- **Impact:** If any pack entity implements `OwnableEntity` with a mob owner (mob-cast Spell Engine summons, run minions), it cannot hurt or target players outside "on" dimensions. Not verified in the pack.
- **Fix:** In `sideOf`/`resolve` accept an owner only if it is an online player or a known player UUID; return null otherwise (vanilla rules apply). Do not cache flags for unknown UUIDs.
- **Confidence:** Code path confirmed; occurrence in the pack unverified (a quick in-game check settles it).

### M-4. Guild bank changes are durable only at autosave, while wallets and player files are not
- **Where:** `hub/guild/GuildBankService.java:201, 245, 302, 335` (`markChanged` only sets the dirty flag, `hub/guild/GuildManager.java:831`); LC moves at `:296, :343` (`EconomyCompat`).
- **Problem:** `guilds.dat` is written at the autosave (about every 5 minutes) or at stop. LC changes commit to the Economy_LD database at once; player inventories are saved at logout or autosave.
- **Impact:** After a hard kill (watchdog halt, OOM kill, power loss) within that window, the bank balance, items and daily-usage counters roll back while the player keeps what they took. An LC withdrawal needs no logout. The reverse direction (deposit) loses value. Bounded by the daily limits (officers have none). Needs a hard stop, not a clean one. The 2026-11-27 review accepted the same window for shop items.
- **Fix:** After a bank transaction, queue a coalesced `guilds.dat` save and wait for it (`AsyncSavedData.awaitFile`), once per tick; or write it on disconnect before the player save.
- **Confidence:** Potential (needs a crash in the window).

### M-5. `HubData.saveNow` is only queued, so its crash guarantee does not hold
- **Where:** `hub/HubData.java:39-44` (`data.save(...)`), `minestar/ShopClaim.java:244, 358` (`storeUnconfirmed`); `world/AsyncSavedData.java:93-113`.
- **Problem:** `data.save()` goes through `SavedDataAsyncMixin` into `AsyncSavedData.save`, which cancels vanilla's write and queues a job. The javadoc says the state "must survive a crash in between", but the write lands when the single FIFO writer reaches it, which can be seconds behind an autosave drain. Nothing waits afterwards.
- **Impact:** A hard kill in that window loses the unconfirmed-purchase ids. If the platform delete had not completed, the next claim can re-deliver a real-money product (the narrow remnant of baseline finding #1).
- **Fix:** Call `AsyncSavedData.awaitFile(file)` right after `data.save(...)`.
- **Confidence:** Path confirmed; impact potential.

### M-6. An unreadable world data file is replaced by an empty store and overwritten, with no quarantine
- **Where:** `hub/guild/GuildManager.java:874-887` (skips bad entries, logs), `hub/guild/Guild.java:179-226` (unguarded `getUUID`), `world/AsyncSavedData.java:176-181` (backup only for player files).
- **Problem:** Vanilla's `readSavedData` returns null on any load exception, so the store is created empty and dirties itself almost at once (`HubData.player()` calls `setDirty()` on every access). The next autosave overwrites the only copy. Player files get `.dat_old`; other SavedData gets nothing.
- **Impact:** One malformed guild entry, or a future change adding a mandatory read, can remove the affected guilds (members, bank items, LC) permanently within minutes; a whole-store failure resets `hub.dat`. Unlikely today, unrecoverable when it happens.
- **Fix:** Copy a file that fails to load to `<name>.dat.broken-<millis>` before the empty store is built; have `GuildManager.load` keep the raw tags of skipped entries and write them back; optionally keep one `.dat_old` generation for non-player files.
- **Confidence:** Potential.

### M-7. Config-like files are written in place or read as defaults when empty
- **Where:** `world/WorldRules.java:449-475` (in-place `Files.writeString`; a JSON typo plus `/reload` resets all dimension settings, and an empty file counts as `JsonNull`, not "broken"); `config/EdenConfig.java:1066-1067, 1107-1109` (Gson returns null for an empty file, so the section is not marked unreadable and is rewritten with defaults, also overwriting `commands.json.last-good`); `chat/emoji/EmojiRegistry.java:425, 559, 582, 682` (`emoji.json` written in place; reloads run on the common pool with no mutual exclusion, and a partial read parses as an empty list; cached images written with `Files.write` and never validated); `chat/emoji/GuestEmojis.java:119`, `hub/news/NewsCommand.java:66,70`.
- **Impact:** A crash or full disk mid-write leaves an empty or truncated `dimensions.json` or `emoji.json`; the next load silently reverts per-dimension PvP mode, difficulty, gamerules and borders (spawn PvP-off protection disappears) or drops all emoji until the next reload. A truncated cached image is never refetched.
- **Fix:** Reuse the temp-file-plus-atomic-move writer (`WardrobeFiles.write`, `EdenConfig` already does this at `:1317`), treat blank text as unreadable, and parse into a temporary object before swapping so a typo keeps the previous rules. Serialize emoji reloads on one executor.
- **Confidence:** Confirmed for the write pattern; overlap of emoji reloads is potential.

### M-8. Multi-part reward mail reports the wrong result (new in 1.3.165)
- **Where:** `hub/mail/MailHub.java:194-229` (`Economy.sendReward`, chain at `:224`, result at `:226`), contract in `api/hub/EdenMailApi.java`.
- **Problem:** Parts are chained with `thenCompose(previous -> send(draft))`, ignoring `previous`; coins ride only in part 0. If a later part fails, `exceptionally` returns -1 although earlier parts were delivered. If part 0 returns -1 and a later part succeeds, the caller sees an id and the coins are lost. A synchronous throw while building (for example a null title key) escapes as an exception, not -1.
- **Impact:** A caller that retries on -1 (tournament payouts) can deliver parts twice; a first-part failure is reported as success. Single-part rewards (at most `EconomyMail.maxItems()` items) are unaffected.
- **Fix:** Return a result with parts sent and the first id; stop at the first failure; never resend delivered parts; wrap the builder in try/catch returning -1.
- **Confidence:** Confirmed in code; Economy_LD's return on partial failure not verified.

### M-9. A reported staff member is told about, and can open, their own report
- **Where:** `hub/moderation/ReportDesk.java:345-350, 246-259, 568-574`; `hub/moderation/StaffDuty.java:104-121`; handlers around `:475` and `:1015`.
- **Problem:** `anyOnDuty` skips the reporter and the target only when deciding whether someone else is on duty. `notified()` then returns true for everyone with the reports node when nobody is on duty, and an active on-duty target passes `active()` otherwise. The chat line (its label carries the target's name) and the toast exclude only the reporter. `data()` and `act()` have no conflict-of-interest check.
- **Impact:** A complained-about staff member holding `eden_ld.admin.reports` is notified and can read the reporter's name, text and evidence, reply, close or reject the case. This breaks the "target never told" rule for staff targets.
- **Fix:** Skip `report.target` and `report.reporter` in the chat and toast loops; refuse to open or change a case whose target is the actor unless they hold an override node; hide such cases from lists and counts.
- **Confidence:** Confirmed (notification path and missing check).

### M-10. Discord emoji sync deletes list entries and shifts every later emoji
- **Where:** `chat/emoji/DiscordEmojiSync.java:57-65` (entries not on Discord are dropped), `chat/emoji/EmojiRegistry.java:442` (`character = codepoint++` by file position), `:552-559` (writes the merged list).
- **Problem:** The merge removes every entry whose id is not on the Discord server, including empty placeholders, `_` comment keys, ids from other servers and unavailable emoji. Characters are assigned by file position, so deleting an earlier entry shifts all later ones. The file's own comment promises that adding an id later never shifts the others. An empty or wrong-guild response that returns a successful empty list would wipe the list and write it.
- **Impact:** Stored guild, party, DM and chat-history lines then show the wrong emoji, and clients' cached mapping changes.
- **Fix:** Keep removed entries as empty-value placeholders; never remove placeholders, comments or non-Discord ids; skip the write when the remote result is empty.
- **Confidence:** Confirmed in code.

### M-11. `/reload` resends the old roll tuning (new in 1.3.166)
- **Where:** `combat/Stamina.java:110-112` (reload listener), `world/Hazards.java:48-51` (`reloadCombat`), registration order `EdenLD.java:81` (Stamina) before `:90` (Hazards).
- **Problem:** Fabric runs listeners in registration order, so `Stamina.sendTuning` runs before `reloadCombat()` has loaded the new `combat.json`. Clients receive the old gap and push values.
- **Impact:** After an owner edits roll values and runs `/reload`, clients keep the old gap/push until they rejoin, while the server's roll check uses the new gap, so rolls can be refused or desync.
- **Fix:** Call `reloadCombat()` in Stamina's listener before sending, or send tuning from Hazards' listener after the reload.
- **Confidence:** Confirmed.

### M-12. New defaults never reach existing nested config objects
- **Where:** `config/EdenConfig.java:1054-1110` (`load`), `:1024` (`GSON`), the `RollType` class; README (~line 2358).
- **Problem:** Gson builds a nested object through its own constructor and does not merge it with the parent's initialized default. A `combat.json` that has a `roll_fast` block gets `gap_ticks 0`, `push_ticks 1`, `push_decay 1.0` for the new 1.3.166 keys (tested on Gson 2.10.1). The README says new settings "appear by themselves after an update".
- **Impact:** Servers with an older `combat.json` (live included) silently keep the old rolls (no push spread, no per-type gap, old distance and i-frames) until the file is edited. The same applies to other fixed-schema nested sections.
- **Fix:** Deep-merge the file's JSON over the defaults for fixed-schema sections, or add a config version with a migration; at minimum log it and fix the README.
- **Confidence:** Confirmed.

### M-13. A trailing comma in a config array becomes a null element and crashes startup or reload
- **Where:** `command/OpOnlyCommands.java:71`, `command/BusyBlockedCommands.java:44`, `config/EdenConfig.java:1109, 1140` (`saveLastGoodCommands`), `chat/TabList.java:232` (potential).
- **Problem:** `"op": ["x", ]` parses to `[x, null]` even through a strict reader (tested). `apply()` runs at `SERVER_STARTED` and on reload; a null name throws an NPE, so the server fails to start or a reload aborts the listener chain. `saveLastGoodCommands()` runs first, so the null also poisons `commands.json.last-good`.
- **Impact:** Needs an owner hand-edit, but the failure is a startup crash and the fallback file is poisoned.
- **Fix:** Drop null and blank elements from every `List<String>` after parsing; validate before saving the last-good copy.
- **Confidence:** Confirmed.

### M-14. Chat GIF links load from any host with no confirmation (client)
- **Where:** `mixin/ScreenMixin.java:46-52`, `chat/ChatLinks.java:20-22`, `client/chat/MediaLoader.java:54-55`; announcements take the same path (`AnnouncementText.java:110`).
- **Problem:** Any link matching `https?://\S+\.gif` is "viewable" and opens `GifViewer` on click with none of vanilla's open-link prompt. The label hides the host; redirects are followed; there is no check for loopback, private or `.local` targets; plain `http://` is accepted.
- **Impact:** One click by any chatter makes the clicker's client send their IP and a GET to an arbitrary host or LAN address. Responses are decoded as images, so the exposure is IP disclosure and side-effecting GETs, not data theft.
- **Fix:** Allow-list the hosts for the no-prompt path (Tenor, Giphy, Klipy, Discord CDN) and show a confirmation for the rest; require https; reject private and loopback addresses and re-validate each redirect hop.
- **Confidence:** Confirmed.

### M-15. Media downloads block vanilla's shared worker pool (client)
- **Where:** `client/chat/StickerImages.java:170`, `client/hub/RemoteImages.java:111`, `client/chat/GifViewer.java:79` (all `Util.backgroundExecutor()`), `MediaLoader` (up to 45 s per call).
- **Problem:** Downloads hold workers of the pool that vanilla uses for chunk meshing. Up to 64 sticker plus 64 remote image loads can queue.
- **Impact:** On low-core machines, slow or hanging CDN responses can starve chunk meshing and stutter the world.
- **Fix:** One small dedicated daemon executor (2–3 threads) for media loads.
- **Confidence:** Blocking and shared pool confirmed; starvation depends on hardware (potential).

### M-16. `ArmorStatsMigration` may rewrite a piece every 2 seconds and keep growing its attribute list
- **Where:** `combat/ArmorStatsMigration.java:55-94` (`isSetStat` at `:91`; split at `:71-74`; the settle test compares set stats to the defaults).
- **Problem:** Only `minecraft:armor.*` ids count as set stats. If `getDefaultAttributeModifiers()` contains any entry with another id, those entries land in `added` on the next pass, the equality test fails again, and the list is rebuilt as defaults plus `added`, gaining another copy every 40 ticks. Each rewrite resyncs the slot.
- **Impact:** Per-piece attribute list growth and constant inventory updates, only for a piece whose defaults have a non-vanilla-armor entry (Spell Engine conditional attributes make that plausible; not verified for any piece).
- **Fix:** Classify `added` by "not equal to any defaults entry" instead of by id prefix, or dedupe by (attribute, id, slot) before building.
- **Confidence:** Potential.

---

## Low

Each entry: title, location, problem and impact, fix. Confirmed unless marked *potential*.

- **L-1. Third-party party listeners can leave a party half-updated.** `api/hub/EdenPartyApi.java:109,114`; `hub/party/PartyManager.java:454,470,550,574`. `LISTENERS.forEach` has no try/catch; a throwing listener in `forceDisband` leaves `memberIndex` entries, so friendly-fire protection outlives the party. Wrap each call. *Potential* (the in-repo listener is safe).
- **L-2. A bad events provider can break Home and Activities for everyone.** `hub/events/HubEvents.java:43-68`. Only `provider.events` and `RuntimeException` are guarded; null fields, over-length strings or an `Error` abort the send or disconnect the player. `PROVIDERS` is a `ConcurrentHashMap`, so "drop the newest past 12" is arbitrary. Catch `Throwable`, validate fields, use an ordered map. *Potential.*
- **L-3. Hub waystone teleport has no in-flight guard.** `hub/HubServer.java:935-965`. The cooldown is stamped in the completion callback (`:957`), so several packets can queue teleports before it. Stamp a provisional cooldown. *Potential.*
- **L-4. Daily reward LC is fire-and-forget.** `hub/daily/DailyReward.java:53`; `hub/daily/DailyProgressHooks.java:156-168`. If Economy_LD fails the slot stays claimed and the LC is only logged; `TreeChopHook.FELLING` is never cleared on disconnect or stop. Retry or mail the coins; clear on disconnect. `DailyQuests` reroll also returns silently when `REROLLING.add` fails.
- **L-5. Profile refresh fires for every player in one tick.** `minestar/ProfileService.java:165`; `minestar/LocalSocial.java:106-115`. N concurrent platform HTTP calls and a group scan per player at once. Spread across ticks.
- **L-6. `eden_ld.admin.commands` can rewrite the op-only list without validation.** `hub/moderation/AdminTools.java:560-579` → `command/OpOnlyCommands.java:43`. Up to 200 arbitrary roots with no existence check or protected set; `eden`, `msg`, `pay` or LuckPerms-gated roots can be locked behind op, and the shipped restrictions removed. Audited and admin-only, so self-inflicted. Reject `eden` roots and cap name length.
- **L-7. Value-minting admin commands are not audited, and reward-test copies tagged items.** `hub/mail/MailTestCommand.java:25-43`, `rental/RentalCommand`. `/eden mail reward-test` sends coins plus a copy of the held stack with no `StaffAudit` entry and no cooldown; a rental-tagged stack becomes a permanent attachment, and failure (id -1) still prints success. Record an audit line, strip rental tags, report failure.
- **L-8. Mute checks miss Eden-owned public text, and a join-time window.** `hub/guild/GuildManager.java:156-180` (guild name and tag), `hub/party/PartyManager.java:749` (party name) are not mute-checked while the MOTD is; `chat/ChatGuard.java:65` seeds "not muted" until the first async read lands, and two empty reads lift a known mute. Add `mutedNow` to those paths; treat "unknown" as muted for Eden channels until the first read. The join-time window is *potential*.
- **L-9. Audit integrity gaps.** `api/hub/EdenModerationApi.java:109` (`audit` has no namespace or permission check; any mod can record any action name), `hub/moderation/ReportDesk.java` (state is updated, and mails sent, before `StaffAudit.record`), `hub/moderation/StaffAudit.java:95-97` (final flush at `SERVER_STOPPING`, folder nulled at `STOPPED`, so late entries are lost). Prefix API actions with the caller's mod id, record before changing state, flush again at stop.
- **L-10. Vanish edge cases.** `mixin/vanish` shulker mixin has no recount (a box opened while vanished or un-vanished leaves a stale lid), `VoiceChatAudioVanishMixin` calls `Vanish.mayView` off the server thread (a `HashMap`-type cache), `ChatChannels.onGameMessage` falls back to showing a line to everyone if the SHOW_ENTITY hover is missing (`chat/ChatChannels.java:487`), packet filter handles only top-level player-info packets. Cosmetic or requires another mod to change names. *Potential.*
- **L-11. `ChatRecall` cost and growth.** `hub/moderation/ChatRecall.java:35,82`; `mixin/ServerPlayerChatRecallMixin`. `getString()` flattens every system component for every recipient (up to 48 KB per line), and `LINES` (50 lines of 300 characters per UUID) is never pruned for offline players. Use a truncating visitor and drop rings after players leave.
- **L-12. Grants into a possibly dead player.** `hub/guild/GuildBankService.java:232`, `hub/daily/DailyReward.java:46`. No `isAlive()` check; items added to a dying entity are lost after the bank was debited. Refuse when not alive. *Potential.*
- **L-13. Guild-quest item mail failure after members are marked paid.** `hub/guild/quest/GuildQuests.java:330-393`. `PAID` is written before `Economy.mail`; a failure is only logged. Mark paid after a successful send or log failed members for retry. *Potential.*
- **L-14. Rental restore edge cases.** `rental/RentalStash.java:704` (items with no room are dropped with a warning), `:251-257` (a reused session id after a restart restores the old snapshot instead of fresh copies). Rental items only. Overflow into the player's stash record; clear the resume entry when an id is reused.
- **L-15. Smaller delivery guards.** `minestar/ShopClaim.java:223` (`retainAll` treats "not listed" as confirmed), `:263` (`product.quantity()` looped with no cap on the server thread), `hub/mail/MailStaff.java:66, 310-378` (no per-admin in-flight guard on a draft). Cap quantity at about 64; add an in-flight guard.
- **L-16. AsyncSavedData robustness.** `world/AsyncSavedData.java:93-96` (fallback path returns false without `awaitFile`), `:77, 181-183` (temp folder on another filesystem than a target makes the atomic move fail and fall back non-atomically), `:185-191` (a failed write is dropped and not retried), `:202-206, 230-232` (300 s timeouts log no file names; pending snapshots are lost on stop), `mixin/PlayerAdvancementsSaveMixin.java:27-32` (flag cleared before vanilla writes). Write the temp beside the target, retry failed jobs, log `PENDING.keySet()` on timeout. *Potential.*
- **L-17. Staff audit log reader is fragile.** `hub/moderation/StaffAuditLog.java:426` uses strict UTF-8, so one torn multibyte character makes a month unreadable although comments claim broken lines are tolerated. Use a replacing reader.
- **L-18. DM creation needs no consent and has no per-player cap.** `chat/dm/DirectMessages.java:280-326` (`newDm` at `:319`). The target gets an empty visible conversation, expiring after 7 days. Hide it for the target until the first line; cap empty DMs per player.
- **L-19. "Ignore" is client-side for channel chat.** `chat/ChatChannels.java:341` (`deliver`) does not filter recipients by the ignore list; the client hides marked lines. Not covered: unmodded clients, `ChatHistory.sendTo`, hub panel lines (`HubServer.broadcastPartyChatLine`, `GuildServer.broadcastChatLine`), death and advancement lines. The ignore message promises their chat "won't reach you". Skip ignorers server-side for non-Eden recipients and in history and panel broadcasts.
- **L-20. Chat bridge and history items.** `chat/emoji/EmojiRegistry.java:1207` (`renderDiscord` has no size cap, about 100–200 KB for a long tagged Discord line, replayed to joiners), `chat/ChatHistory.java:28-46` (a muted or banned sender's line replays for up to 2 hours; no removal hook), `chat/DiscordNames.java:117-124, 48` (id caches without bounds or TTL; `listsLoading` check-then-set race), `chat/ChatChannels.java:487-507` (a root literal from another mod is re-rendered, losing its style and click/hover and the overlay flag), `:394-399` (raw `@everyone` forwarded; whether it pings depends on the bridge, *potential*), `chat/emoji/GuestEmojis.java` (FIFO eviction reuses codepoints).
- **L-21. `UkrainianLetters` rewrites links and code spans (new in 1.3.167).** `chat/ChatStyle.java:242`. The swap runs on the whole typed string before link, emoji and markdown parsing, so a pasted URL or `code` span containing ы, ё or э changes and the shown label and click target differ from what was typed. Apply the swap only to plain text runs outside protected ranges, or skip lines that contain a URL.
- **L-22. Static state and hot-path cost.** `combat/CombatTag.java:40` (`TAGGED_UNTIL` cleared only at stop, so death or respawn keeps the tag for `pvp_tag_seconds`), `world/ghost/GhostDebugCommand.FAKES` never cleared, `compat/duels` and `PlayerPvp.FLAGS` (see M-3, H-1), `world/Hazards` (`ResourceLocation.toString()` several times per hurt), `PhaseHopperMixin` (a stream per hopper pickup, without the `nobodyPhased` shortcut), `FlightControl`/`ConfigFlightRule` (strings built per tick for gliders). Bounded or small; cache ids and add early-outs. Optional mixins (`@Pseudo`, `require = 0`) fail silently with only two logging an applied line, and `FtbPresenceVanishMixin` builds a `KnownClientPlayer` whose constructor is not protected by `require = 0`: log an application summary per optional mixin at start.
- **L-23. Client roll code (1.3.166–1.3.168) and S2C decoders.** `client/RollPush.java:18,32` (pending pushes are not cleared on dimension change, teleport, respawn or mounting; the hook also runs while the singleplayer game is paused; a second roll within `push_ticks` truncates the first; a NaN decay would propagate), `combat/Stamina.java:275` vs `client/ClientStamina.java` (client and server measure the gap on different tick counters with 1 tick slack, so a laggy roll can be refused after the client already rolled), `hub/HubPayloads.java:4286, 4307` and `combat/Stamina.java:360` (S2C decoders size lists from an unchecked varint; hostile-server only). Clear on respawn and level change, skip while paused, widen the slack to 2–3 ticks, use `listCount`.
- **L-24. Client caches, disk and render work.** `client/hub/PlayerFace.java:32` (failed lookups cached for the whole session), `client/chat/EmojiFont.java:173-174` (sticker codepoint maps unbounded and not reset), `client/chat/MediaLoader.java:289` (up to 80 GIF frames converted pixel by pixel on the render thread), `client/chat/EmojiFont.java` `onList` (cached PNGs decoded on the main thread at join), `client/freecursor/MinimapArea` (file read about once a second on the render thread in a fallback path), `client/poll/PollOverlay.java:309` (unguarded `answers().get(myVote())` throws in a render hook on malformed data), and small per-frame allocations (`mixin/PlayerRendererMixin`, `ClientTabList`). Clear caches on join, expire failures, convert off-thread, clamp the index.
- **L-25. Config and docs housekeeping.** `config/EdenConfig.java:1024` (HTML escaping rewrites `&`, `<`, `>`, `'` in hand-edited files at every start; add `disableHtmlEscaping()`), `combat/DamageReduction.java:65` (the multiplier goes negative if `damage_reduction_pvp_share` is above 1 or the cap above 100; clamp when loading), `load()` null fix-ups are a subset of the reload ones (hand-written `null` in `stealth_effects`, `roll_*` and others), README claims `/reload` fixes an unreadable file but only commands, tutorial, combat, hazards and chat have reload paths, `chat/announce/Announcements.java:125` (a `/reload` during the last part of the countdown postpones the next tip), README and API.md lack `chat.ukrainian_letters`, `minestar.mode`, the stamina and roll keys and several commands, six dead keys in `assets/yggdrasil_ld/lang/uk_ua.json`, misplaced javadocs in `EdenConfig`, and `libs/` is gitignored so a fresh clone cannot build.

---

## Review coverage and limitations

**Covered.** Nine partitions, each read in the files named below; the reading depth was uneven by design.
- *Network:* all 71 client-to-server payload codecs and the receiver set; `HubPayloads` helpers and C2S records in full, S2C records sampled.
- *Items and economy:* guild bank, rental (all `Rental*` mixins), mail, wardrobe, daily and guild-quest rewards, salvage, tutorial inventory, website purchases (`ShopClaim`), read in full.
- *Persistence:* `AsyncSavedData` and its seven mixins, `EdenData`, `HubData` and the other stores, in full; checked against vanilla 1.21.1 and Lootr sources.
- *Permissions and moderation:* commands, `LuckPermsCompat`, `hub/moderation/*` (about 9.7k lines, `ReportDesk` read to line 1290), vanish and ghost mixins; the BanHammer mute path was checked with `javap`.
- *Chat:* `chat/*` including the new `UkrainianLetters`.
- *World, combat, mixins, compat:* `combat/*`, `world/*`, all server-side mixins, `compat/*`.
- *Client:* roll code, free cursor, media loaders, caches, client-only mixins.
- *Remaining server features and config:* `hub/daily`, `activity`, `party`, `title`, `poll`, `events`, `minestar/*`, `prompt/*`, `api/*`, `EdenConfig`, init order, metadata, lang parity (2,943 keys, no mismatches), permission nodes against `docs/LUCKPERMS.md` (24 nodes match).

**Verification.**
- The three High candidates went through an independent refutation pass; all survived (H-2 with a wording correction, M-1 downgraded from High to Medium). I traced H-1, H-2 and M-1 myself.
- I re-read the cited code for M-3, M-4, M-8, M-9, M-10, M-11, M-14 and L-21. The other Medium findings were reported with re-read lines by the partition auditors and were not independently re-traced.
- Every `file:line` was checked against the working tree at commit `2ddc550`.

**Limits.**
- Nothing was run: no server, client, gradle or in-game test. Costs and allocation sizes in H-2 and M-1 are estimates and are marked as such.
- Not read: the large client layout files (`ModerationScreen`, `ReportsSection`, `PunishSection`, `LobbyBrowser`, `HubScreen`, `GuildTab`, `GuildBankView`, `GuildsSection`, `ActivitiesSection` were grepped only), `ChatView`, `EdenCommands` lines 260-724, `WorldRulesCommand`, `CommandDump`, `ReportDesk` lines 1290-1621, `GuildServer.handle` bodies, `mana/*`, `legacy/*`, most of `compat/opac/*` and `compat/arenas/*`, and `tools/` and `dev/` (not in the jar).
- Other jars were not audited: VectorLib, BusyLib, Combat Roll, Economy_LD, Duels_LD (beyond the paths cited), Minestar and BanHammer. Wager escrow lives in Duels_LD and needs its own audit; Eden only relays wager actions. Behavior that depends on those mods (Economy_LD's return on partial mail failure, the Minestar bridge's mention handling) is marked potential.
- The live server's actual config files, jar versions and `server.properties` were not inspected; `rate-limit=0` and the 11 GB heap come from local profiler copies and the baseline review.
- Whether mob-owned `OwnableEntity` types exist in the pack (M-3) and whether any RPG armor default has a non-vanilla attribute id (M-16) were not checked in game.
