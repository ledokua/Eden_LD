# Eden_LD addon API

How another mod plugs into Eden_LD: flight rules and Minestar profile data.
Everything public lives under `net.ledok.eden_ld.api` (plus the `minestar` package for profiles).

## Setup

Put the Eden_LD jar on your compile classpath; at runtime the mod is present on the server anyway.

```gradle
repositories {
    flatDir { dirs("libs") }
}
dependencies {
    modCompileOnly "net.ledok:Eden_LD:1.1.0"
}
```

Register rules during your `ModInitializer.onInitialize()` — Eden_LD registers its own config rule
at that time too, and order between mods does not matter (priority decides, not registration order).

## Flight rules

`EdenFlightApi` gates vanilla elytra and every wing that flies through Fabric's elytra events
(Icarus included), on takeoff and on every flight tick, plus firework boosting. A rule returns one
of three verdicts:

- `DENY` — block flight/boosting.
- `ALLOW` — force-allow, overriding every lower-priority rule.
- `PASS` — no opinion; the next rule decides.

Rules run in ascending priority order and the **first non-PASS verdict wins**. Eden_LD's own
config-driven rule (dimension blacklists, armor threshold) runs at priority **1000** — register
below that to override it, above it to only act where the config allows flight.

A complete rule: no flight during an arena run, but force-allowed in the lobby even if the lobby's
dimension is blacklisted in the Eden_LD config:

```java
EdenFlightApi.register(ResourceLocation.fromNamespaceAndPath("arenas_ld", "arena"), 100, new FlightRule() {
    @Override
    public FlightVerdict testFlight(LivingEntity entity) {
        if (!(entity instanceof ServerPlayer player)) return FlightVerdict.PASS;
        if (ArenaManager.isInRun(player)) return FlightVerdict.DENY;
        if (ArenaManager.isInLobby(player)) return FlightVerdict.ALLOW;
        return FlightVerdict.PASS;
    }

    @Override
    public Component flightDenyMessage() {
        return Component.translatable("message.arenas_ld.no_flight_in_run");
    }
});
```

Notes:

- `testFlight` runs every flight tick on both sides — keep it cheap, no allocation-heavy work.
- Rules must be **stateless** (one instance serves client and server threads in singleplayer).
- `testBoost(Player)` is a separate default method for firework boosting; `boostDenyMessage()`
  supplies its message. A rule that only cares about boosting returns `PASS` from `testFlight`.
- Deny messages are shown on the action bar, throttled by Eden_LD (no per-tick spam).
- When flight is denied mid-air, Eden_LD applies Slow Falling (config `safe_landing_on_deny`) —
  your rule does not need to handle the fall.
- `EdenFlightApi.isFlightAllowed(entity)` / `isBoostAllowed(player)` evaluate the combined rules,
  for UI or command checks.
- `unregister(id)` removes a rule; re-registering the same id replaces it.

## Parties

`net.ledok.eden_ld.api.hub.EdenPartyApi` — server side, server thread. Read access plus
membership callbacks; mutations stay inside Eden_LD (players manage parties through the hub).

```java
Optional<EdenPartyApi.PartyInfo> party = EdenPartyApi.getParty(server, player.getUUID());
boolean sameParty = EdenPartyApi.sameParty(server, a, b);
boolean leader = EdenPartyApi.isLeader(server, player.getUUID());

EdenPartyApi.addMembershipListener(new EdenPartyApi.MembershipListener() {
    @Override public void onJoin(UUID partyId, UUID player) { /* server thread */ }
    @Override public void onLeave(UUID partyId, UUID player) { /* also kick/disband/succession */ }
});
```

Notes:

- `PartyInfo` is an immutable snapshot (id, name, leader, members) — re-read it rather than
  caching across ticks.
- Parties are **temporary**: they exist only while a member is online, disband below 2 members,
  and are never persisted. Membership also changes without player action — disconnected members
  are auto-kicked after a grace period and a disconnecting leader is succeeded immediately
  (both fire the membership listeners).
- Display names are **not unique**; identify a party by its `id`. (Players address parties by
  an auto-generated tag, but that is a hub-UI/admin-command concern, not part of this API.)
- Friendly fire between partymates is **off** (damage, projectiles, pets, Spell Engine and
  Better Combat targeting), enforced by Eden_LD — unless suspended for a PvP mode, below.
  With the PvP toggle (1.3.3, README "PvP toggle") partymates whose switches differ ignore each other
  (no damage, heals or buffs), and players outside any team fight only when both have PvP on where they are.
  Owned entities (tamed pets, horses) count as their owner, so partymates' pets are
  protected too.
- PvP damage that lands combat-tags both players (`combat.pvp_tag_seconds`): no hub
  teleports, and no flight via an Eden flight rule at priority 50 — register a flight rule
  below 50 if an arena must force-allow flight during combat.
- Busy players (BusyLib) cannot invite, accept, or join; leaving is never blocked — an arena
  mod must handle a member leaving mid-run itself.

### Suspending party protection (duels, PvP arenas)

A PvP mode where partymates may face each other switches Eden's protection off for its
players for the duration of the match, then decides who may hit whom itself:

```java
ResourceLocation DUEL = ResourceLocation.fromNamespaceAndPath("duels_ld", "match");

// match start — every participant
EdenPartyApi.suspendFriendlyFireProtection(player, DUEL);
// match end, forfeit, elimination — every participant
EdenPartyApi.resumeFriendlyFireProtection(player, DUEL);

boolean suspended = EdenPartyApi.isFriendlyFireProtectionSuspended(server, player.getUUID());
boolean protectedPair = EdenPartyApi.isProtected(server, a, b); // partymates, neither suspended
```

- A pair is protected only while **neither** player is suspended, so suspending both sides
  of a duel is enough; spectators and other partymates stay protected from each other.
- While suspended, Eden stops cancelling damage, lets projectiles hit, lets pets target the
  player, and stops reporting them as teammates to Spell Engine / Better Combat. The flag is
  synced, so client-side targeting agrees. (Since 1.3.3 a suspended pair counts as "no team": they fight
  when both have PvP on there — or, for Duels, when Eden sees them in the same running match, whatever
  their switches. A PvP mode of another mod needs both players' PvP on, or a dimension whose mode is `on`.)
- Reasons stack (BusyLib-style): protection returns once every reason is resumed. Always
  resume with the reason you suspended with.
- Suspensions are cleared on disconnect, so a crashed match can't leave a player
  unprotected — re-suspend if your mode lets players rejoin mid-match.
- Server thread only.

## Activities

`net.ledok.eden_ld.api.hub.EdenActivityApi` — server thread. The Activities tab reads Arenas_LD
through Arenas' own API; this is for activity-like content from anywhere else (activities defined
as datapack files, `data/<ns>/hub_activities/<path>.json`, see the README).

```java
int level = EdenActivityApi.level(player);   // the configured Pufferfish Skills tree level
Component refused = EdenActivityApi.check(player, activityId, "hard");   // null = may enter
// When a run ends (wave = how far an arena run got, 0 otherwise):
EdenActivityApi.reportRun(server, activityId, "hard", won, runMillis, 0, participantUuids);
```

- `check(player, id, null)` asks about the activity itself (its first difficulty's level). Since 1.3.5 it
  also refuses with "Closed for maintenance" while staff have the activity closed (Moderation →
  Activities); staff with `eden_ld.admin.dungeons` pass, to test.
- `reportRun` keeps each player's clears and best time per difficulty (best wave for arenas), and
  a win counts for the `complete_dungeon` daily objective. Since 1.3.5 it also writes one entry to the
  server's run history (Moderation → Activities: runs, win rate, median and best per difficulty), so
  call it **once per run with every participant** — not once per player, which would count the run
  that many times.

## Guilds

`net.ledok.eden_ld.api.hub.EdenGuildApi` — server side, server thread. Guilds are persistent;
members may be offline.

```java
Optional<EdenGuildApi.GuildInfo> guild = EdenGuildApi.getGuild(server, player.getUUID());
// GuildInfo: id, name, tag (≤ 5 symbols), color (RGB), leader, members (uuid → Rank, join order)
boolean together = EdenGuildApi.sameGuild(server, a, b);

EdenGuildApi.addMembershipListener(new EdenGuildApi.MembershipListener() {
    @Override public void onJoin(UUID guildId, UUID player) { }
    @Override public void onLeave(UUID guildId, UUID player) { /* also kicks and disbanding */ }
});
```

Guildmates get the same friendly-fire protection as partymates: `EdenPartyApi.isProtected`
covers both, and `suspendFriendlyFireProtection` switches it off for either.

## Daily quests

`net.ledok.eden_ld.api.hub.EdenDailyApi` — server thread. A daily quest's `objective` is a
progress type; Eden counts kills, crafting, and Spell Engine casts itself. Report everything
else:

```java
// Your own objective type — quests use "objective": "arenas_ld:win_run":
EdenDailyApi.reportProgress(player, ResourceLocation.parse("arenas_ld:win_run"), null, 1);

// Extra free rerolls for today (quest rewards, shop items); works for offline players:
EdenDailyApi.grantExtraRerolls(server, player.getUUID(), 2);
```

- `subject` is matched against a quest's `target` by exact id; quests without a target
  accept any subject, including null. (`#tag` targets only work for Eden's own kill/craft.)
- Won activity runs (Arenas_LD, `EdenActivityApi.reportRun`) already report `COMPLETE_DUNGEON` with the activity id.
- The same report also feeds the player's **guild quests** (same objectives and targets), so a
  custom objective works for both boards with one call.
- Progress only counts toward today's unclaimed quests of that type; completions notify the
  player and refresh their hub.

## Player settings

`net.ledok.eden_ld.api.hub.EdenSettingsApi` — server thread; works for offline players. A mod's
per-player switches can live on the hub's Settings tab: Eden shows them, stores them with the
player's other hub settings, and the mod reads them here.

```java
boolean skipWarning = EdenSettingsApi.getBoolean(server, player.getUUID(),
        EdenSettingsApi.DUELS_SKIP_LOSS_WARNING, false);
boolean challengeable = EdenSettingsApi.getBoolean(server, target.getUUID(),
        EdenSettingsApi.DUELS_PERSONAL_CHALLENGES, true);
```

- `def` is returned while the player never changed the setting — pass the same default the
  Settings tab shows (above).
- Keys today (Settings → Privacy → **Duels**, shown when Duels_LD is installed on the client):
  `duels_ld:wager.skip_loss_warning` (default off — skip the "you can lose your stake" popup;
  Duels' ready check always stays) and `duels_ld:wager.personal_challenges` (default on — others
  may challenge the player with `/duel <name>`). A new key needs an Eden release: the Settings tab
  only sends keys Eden knows, and the server refuses others.
- Cheap (an NBT lookup); fine to call per check, no need to cache.
- `setBoolean(server, player, key, value)` (1.3.12+) changes one of these keys, as the Settings
  tab would — for a mod's own "Don't ask again" box — and refreshes an open Settings tab. False for
  any other key.

## Wardrobe titles

`net.ledok.eden_ld.api.hub.EdenWardrobeApi` (1.3.134+) — server thread; works for offline players and uuids the
server has never seen. Gives or takes a title defined in `eden_ld_wardrobe/titles/` (README → Titles), e.g. as an
event reward:

```java
if (!EdenWardrobeApi.giveTitle(server, player.getUUID(), "base_contest_winter_2026_1",
        isNew -> LOGGER.info("title given: {}", isNew))) {
    LOGGER.warn("no such title");
}
EdenWardrobeApi.takeTitle(server, uuid, "base_contest_winter_2026_1", null);
boolean defined = EdenWardrobeApi.titleExists("beta_autumn_2026");
```

- `giveTitle` returns false for an id that isn't defined (nothing happens); the callback (may be null) gets true when
  the title was new to the player. An online player gets the chat line and toast at once, others at their next join.
- `takeTitle` also clears it from the shown spot and the passive slots; the callback gets whether they had it.
- Titles have no "for sale" yet; the shown title and the slots are the player's own pick (Wardrobe → Titles).

**By mail (1.3.135+, with Economy_LD 1.0.8+).** `EdenWardrobeApi.mailExtra(kind, id)` builds an Economy_LD mail extra
(`MailExtra`) that unlocks a hub theme, a profile background or a title when the player claims the mail in the hub's
Mail tab — e.g. a contest prize sent together with its items and LC:

```java
EconomyMail.send(MailDraft.builder(MailKind.REWARD, MailContent.translated("mymod.mail.title", "mymod.mail.body", List.of()))
        .sender("mymod.mail.sender", null)
        .extra(EdenWardrobeApi.mailExtra("title", "base_contest_winter_2026_1"))
        .extra(EdenWardrobeApi.mailExtra("theme", "eden_ld:stone_tablet"))
        .expiresInDays(30).to(uuid).build());
```

- `kind` is `theme`, `background` or `title`. `IllegalArgumentException` for another kind, a look id without its
  namespace (`dark` instead of `eden_ld:dark`) or with characters a resource id can't have, and a title that isn't
  defined right now — so a typo can't use up a reward. Look ids can't be checked further on the server (looks are
  client resources). Any thread.
- Claiming checks first and is all or nothing (Economy_LD): refused, with the mail kept, while the player's wardrobe
  can't be saved; something they already own counts as claimed (a look only open to them through a group rule is
  still recorded as theirs). A title deleted after the mail was sent can never be claimed: it doesn't hold up the
  mail's other parts, and a mail holding only such unlocks can be deleted by the player. Themes and
  backgrounds go through the same unlock as a purchase or a staff grant, titles through `giveTitle`'s code.
- The data is stored as type `eden_ld:wardrobe` with `theme:<id>`, `background:<id>` or `title:<id>`; mods without an
  Eden dependency can build the same `new MailExtra("eden_ld:wardrobe", "title:<id>")`. Without Eden on the server,
  such a mail can't be claimed and waits until it expires.

## Moderation reports

`net.ledok.eden_ld.api.hub.EdenModerationApi` — server thread. A player's complaint about something
your mod saw (a disputed wager, a griefing claim) goes to staff: it lands in the Moderation window's
**Reports** section, and online staff with `eden_ld.admin.reports` get a chat line with **[Open]**
at once (and on join while any report is open).

```java
// Duels_LD: the player disputes wager #1042 from its result screen.
long id = EdenModerationApi.report(server, player.getUUID(), "duels_ld:wager", "#1042",
        "He logged out right before losing and kept his stake.",
        List.of("12:03:11 Alex staked 50 LC, Bob staked 50 LC",
                "12:04:40 Bob disconnected (match running)",
                "12:04:40 result: draw, stakes returned"));
if (id < 0) {
    player.sendSystemMessage(Component.translatable("message.duels_ld.report.refused"));
}
```

- `category` names what it's about — your mod id and a kind (`duels_ld:wager`); `reference` is
  your own id of the thing (`#1042`, "" for none). Staff see "New report #12 (duels_ld:wager #1042)
  from Alex", and both in the list.
- Returns the new report's id, or **-1 when refused**: blank text, the reporter already filed
  5 reports in the last 10 minutes (across every mod), or (1.3.133) too many reports are open: 2000 open ones
  (`ReportRules.MAX_OPEN`) and staff get an alert. Tell the player — Eden says nothing to them.
- Caps are **cut, not refused**: text 500 characters, the log's first 200 lines of up to 300
  characters each (trailing spaces trimmed), category and reference 64 each. The constants are on
  `EdenModerationApi`.
- The reporter may be offline (their name comes from the server's profile cache).
- Reports are kept in the world (`data/eden_ld/reports.dat`), the newest 2000 — past that, handled ones older than
  90 days go first, then the oldest handled ones. **Open reports are never dropped** (1.3.133): new filings are
  refused (-1) instead while too many are open.
- Since 1.3.83 every report has a **status** (New, Under review, Accepted, Rejected) and an optional **staff reply**;
  the reporter sees both in their hub tab «Звернення» (Reports) and gets Eden mail when either changes. Name your
  category in the player's language with the lang keys `gui.eden_ld.hub.reports.category.<namespace>.<path>`
  (e.g. `...category.duels_ld.wager`); without one the tab shows the raw category.

### Suggestions (1.3.83+)

The same queue takes **suggestions**: a player proposes content your mod owns (a Codex entry, a recipe), staff
review it in your own screen, and you report back the verdict.

```java
// Codex_LD: register the review screen once (server start).
EdenModerationApi.registerSuggestionEditor("codex_ld:entry",
        (staff, id, author, authorName, reference, text, payload) ->
                CodexReview.open(staff, id, reference, payload));   // your own screen

// A player submits a proposal from your editor.
long id = EdenModerationApi.suggest(server, player.getUUID(), "codex_ld:entry", "codex_ld:nether",
        "Added the soul sand valley drops.", proposalJson, List.of());
if (id < 0) { /* refused: tell the player */ }

// Staff decided in your screen.
EdenModerationApi.resolve(server, id, true, "Thanks, added!", staff.getGameProfile().getName());
```

- `payload` is opaque to Eden: your proposed content, up to `EdenModerationApi.MAX_PAYLOAD` (30,000) characters
  (longer is cut). It's stored with the suggestion and handed back to your editor.
- `suggest` returns **-1** when refused: blank text, the rate limit, this player already has an **open**
  suggestion of the same category and reference, or (1.3.133) too many reports are open (as for `report`).
- In Moderation → Reports a suggestion of a category with an editor shows **[Open in editor]**, which calls your
  `SuggestionEditor` on the server thread for that staff member. Open your screen from there.
- `resolve` sets Accepted or Rejected, shows `reason` to the author in their tab and mails them. Staff can also set
  the status and reply by hand in the Reports section.

### Starting a suggestion from the «Звернення» form (client, 1.3.84+)

`net.ledok.eden_ld.api.hub.EdenReportsClientApi` — client thread. Plain JDK + Minecraft types, so a mod that doesn't
compile against Eden can call it by reflection.

```java
// DataRewriter's client init: a «Рецепт» choice in the form, opening its editor in suggest mode.
EdenReportsClientApi.registerSuggestionStarter("datarewriter:recipe", "gui.datarewriter.suggest.eden_kind",
        () -> DatarewriterClient.maySuggest(),
        hub -> RecipeEditor.openSuggest(hub));   // hub: the screen to return to on Close

// By reflection:
Class.forName("net.ledok.eden_ld.api.hub.EdenReportsClientApi")
        .getMethod("registerSuggestionStarter", String.class, String.class, BooleanSupplier.class, Consumer.class)
        .invoke(null, "datarewriter:recipe", "gui.datarewriter.suggest.eden_kind", available, opener);
```

- The form lists one extra choice per starter after Eden's four kinds, labelled with your `labelKey` (ship the key).
- `available` is checked each time the form builds; false (or an exception) hides the choice.
- Picking it shows a short hint and **Відкрити редактор**, which calls `open` with the hub screen. Your editor then
  files with `EdenModerationApi.suggest` on the server, and the suggestion appears in the player's list.
- Registering the same category again replaces the earlier starter.

### Your own section in the Moderation window (1.3.162+)

Server, `EdenModerationApi` (server thread):

```java
// Once at init: the section id and who may use it (the node when LuckPerms has it set, else op level 2).
EdenModerationApi.registerSection("duels_ld:tournaments", "duels_ld.tournament.admin");

// A confirmed staff action into Eden's staff log (Moderation → Staff log, eden_ld_staff_audit/).
EdenModerationApi.audit("duels_ld", server, staffOrNull, "tournament.start", targetUuidOrNull, "t1 r2s1: started by hand");
```

- A staff member with a registered node sees the section; the node alone opens the window (the hub's Moderation tab
  appears). Your payload handlers still check rights themselves.
- `audit`: `staff` null = the console. The part of `action` before the first dot is the Staff log's section filter;
  `tournament` is one (labelled Tournaments / Турніри). Other heads show as written but can't be picked in the filter.
- Since 1.3.170 the action is stored as `<modid>:<action>` (the section filter reads the part after the namespace). The
  old overload without the mod id still works but is deprecated: Eden then guesses the mod id from the calling class.

Client, `net.ledok.eden_ld.api.client.EdenModerationSections` (client thread; needs VectorLib for the node type):

```java
EdenModerationSections.register("duels_ld:tournaments", Component.translatable("gui.duels_ld.mod.tournaments"),
        EdenModerationSections.GROUP_WORLD, new EdenModerationSections.Section() {
            public CanvasNode build(EdenModerationSections.Host host) { return TournamentPanel.build(host); }
            public void opened(EdenModerationSections.Host host) { /* send your "subscribe" payload */ }
            public void closed() { /* unsubscribe */ }
            public void tick(EdenModerationSections.Host host) { }
        });
// Build-only: a lambda is a Section too.
EdenModerationSections.register(id, title, EdenModerationSections.GROUP_SERVER, host -> buildNode(host));
```

- Groups: `GROUP_CASES`, `GROUP_COMMUNICATION`, `GROUP_WORLD` (Activities, World, Guilds, Parties), `GROUP_SERVER`;
  any other string goes with the world group. Your button comes after Eden's own in that group. Keep the title short
  (about 80 px).
- The section shows only when the server sent this staff member's id (payload `eden_ld:mod_sections`, just before the
  window's info). An older server never sends it, so nothing shows.
- `Host`: `width()`/`height()` of the content area (fixed, 424 × 288 now: the window scales as a whole, so nothing
  reflows on resize); `compact()` (a small window; optional to follow); `rebuild()` (builds your node again when your
  section shows; call it when your data arrives); `isOpen()`; `toast(message, ok)`; `screen()` (to return to from a
  screen of your own).
- `opened` comes when the section is picked or the window opens on it (once the server's info is in); `closed` when
  another section is picked or the window closes. `tick` every frame while shown. Exceptions are caught and logged.
- `EdenModerationSections.open(id)` opens the window on your section (e.g. from your own chat line's button).

## Reward mail (1.3.165+)

`net.ledok.eden_ld.api.hub.EdenMailApi` (server thread): items and LC into a player's Eden mail (Mail tab), online or
not. Stored by Economy_LD.

```java
if (EdenMailApi.available()) {
    EdenMailApi.sendReward(new EdenMailApi.Reward(winner,
            "Турніри",                                    // sender shown ("" = none)
            "duels_ld.mail.place.title", "duels_ld.mail.place.body",
            List.of("7", "1", "Bob"),                      // %s values for the keys
            List.of(trophy, new ItemStack(Items.DIAMOND, 128)),
            500,                                           // LC (0 = none)
            0,                                             // expiry days (0 = server default for automatic mail)
            "duels_ld:tournament t7 place 1"))             // note in the staff mail log
        .thenAccept(id -> { if (id < 0) { /* not sent: fall back */ } });
}
```

- Title and body are lang keys your mod ships; each reader's game translates them.
- Kind REWARD (the reward icon and filter in the Mail tab). Counts may exceed a stack.
- More items than the per-mail limit go out as several mails, with the coins in the first.
- An id above 0 means every part arrived (the first mail's id). `-1` means nothing was sent: no Economy_LD, database
  down, or nobody reached. `EdenMailApi.PARTIAL` (`-2`, since 1.3.170) means some parts arrived and a later one failed:
  don't resend the whole reward. The future completes off the server thread.
- The Mail tab and its badge update for an online player. A chat line is yours to send.
- Test: `/eden mail reward-test <player>` mails a copy of your held item and 10 LC.

## Minestar profiles

Server side, and only meaningful when the Minestar platform mod is installed. Gate every access
on `MinestarHook.LOADED` **before** touching `ProfileCache` — the cache exposes Minestar's own
types (`UserProfile`, `UserFriend`, `UserGroup`), so you also need the minestar jar on your
compile classpath to use it.

```java
if (MinestarHook.LOADED) {
    ProfileCache.get(player.getUUID()).ifPresent(profile -> {
        Optional<UserGroup> group = profile.group();   // name, weight, color
        boolean prime = profile.primeStatus()
                .map(status -> status.expiresAt().isAfter(Instant.now()))
                .orElse(false);

        for (UserFriend friend : profile.friends()) {  // accepted friends only
            boolean online = friend.online();          // launcher-reported, ~90s window
            Optional<Instant> lastSeen = friend.lastSeenAt();
            List<PackSummary> playing = friend.playing(); // modpacks, empty when offline
        }
    });
}
```

Profiles are fetched once per join and evicted on disconnect. `ProfileCache.get` never blocks —
an empty Optional means the fetch has not landed (or failed); do not treat it as "player has no
profile" during the first seconds after join. Friend `online()`/`playing()` values are a snapshot
from that join-time fetch — stale within minutes; features that show live status must re-fetch
the profile instead of trusting the cache.

`minestar.json` `mode` (1.3.127) decides where friends and profiles come from: `auto` (the platform when the Minestar
mod is installed, else this server), `platform` or `local` (this server only, even with the mod). `ProfileCache` holds
platform profiles; in local mode `MinestarHook`'s calls below (`fetchProfile`, the friend calls) answer from this
server's own records instead (`MinestarHook.platform()` / `local()` tell which).

Friend data without the Minestar types (safe to call without the jar on your classpath —
`MinestarHook` has no Minestar imports):

```java
FriendSnapshot cached = MinestarHook.cachedFriends(player.getUUID()); // null without Minestar
MinestarHook.fetchFriends(player, false, snapshot -> {                // server thread; null if unreachable
    for (FriendSnapshot.Friend friend : snapshot.friends()) { /* uuid, nickname, online, lastSeenMillis, playing */ }
});
```

`fetchFriends` re-fetches from the platform (throttled to one fetch per player per 15 s unless
`force` is true) and refreshes the cache for everyone reading it.

## Rental builds

`net.ledok.eden_ld.api.rental.EdenRentalApi` (1.3.52+), server thread. Duels_LD (ranked) and Arenas_LD (runs) swap a
player onto a loadout and back (design: `Balance/RENTAL-BUILDS.md`).

```java
boolean begin(ServerPlayer player, String session, ResourceLocation kit)        // a Kits_LD 0.3.0+ (hidden) kit
boolean begin(ServerPlayer player, String session, Consumer<ServerPlayer> give) // any loadout; may throw to refuse
// 1.3.159+: the same with a per-session skill-tree choice (overrides rental.json keep_skill_tree for this session)
boolean begin(ServerPlayer player, String session, ResourceLocation kit, boolean keepSkillTree)
boolean begin(ServerPlayer player, String session, Consumer<ServerPlayer> give, boolean keepSkillTree)
boolean end(ServerPlayer player)
boolean end(ServerPlayer player, float health)    // 1.3.133: and their health then, see below
boolean end(MinecraftServer server, UUID player)  // offline: done at their next login
boolean isRenting(Player player)
@Nullable String sessionOf(Player player)
boolean reequip(ServerPlayer player)              // after a death in a run: the items as they were at the death
boolean stashItem(ServerPlayer player, ItemStack stack) // a reward kept for the end, safe from the cleanup
boolean isRentalItem(ItemStack stack)             // custom_data {eden_rental: <session>}
```

- `begin` puts aside the inventory, armor, offhand, Trinkets, cursor and 2x2 crafting grid, then gives the loadout and
  marks every item it gave. It returns false, with nothing changed, if the player already rents, is dead, or the kit is
  missing.
- **Skill tree:** kept by default (1.3.97+, `rental.json` `keep_skill_tree: true`): the tree gives max health and class
  stats, and spending or resetting points works as usual while renting. With `keep_skill_tree: false`, `begin` also
  resets and locks every Pufferfish Skills tree (experience, level and points are untouched) and `end` unlocks it again.
- **Per session (1.3.159+):** the `begin` overloads with `boolean keepSkillTree` (also `begin(…, Pick, boolean)` below)
  override `keep_skill_tree` for that session only: `false` resets and locks the tree exactly as the global `false`
  does, `true` keeps it. The overloads without it use `rental.json`. The stash records the choice
  (`keep_skill_tree`) and, when put aside, the tree itself, so `end` (also after a restart or relog) gives the tree back
  whichever way it was chosen. Detect the overloads by reflection when you support older Eden versions.
- `end` removes every rental item (also inside shulker boxes and bundles) and gives their items back to the same slots.
  A tree that was put aside is given back even if the option changed meanwhile. Anything else they got meanwhile is kept
  (overflow is dropped at their feet).
- **Health after `end`:** a few ticks later, once their own gear's max health is in, `end(player)` sets their health to
  the share of max they had during the session. To set it yourself use `end(player, health)` (1.3.133): those ticks
  later their health becomes exactly `health`, capped at their own max then (set right after `end`, the loadout's max
  health would still cap it, and the share would overwrite it). `Float.NaN` leaves health untouched. A player who is
  dead at `end` gets it at the respawn, with their items.
- While renting:
  - Rental items can't be dropped (they go back to the hand) or put in any container slot: chests, ender chest,
    crafting, anvils, trades, shops, modded storage screens.
  - Rental items can't go into item frames, armor stands, allays, display blocks or bundles.
  - The player picks nothing up from the ground.
- **Death** drops nothing and makes no grave. Rental items are taken off the player (their slots are remembered); the
  player's other items are kept for `end`. The session continues: call `end`, or `reequip` after the respawn.
  `reequip` (1.3.121) gives back the exact rental items from the death: same stacks, same slots, used consumables stay
  used. Only without such a snapshot does it hand out a fresh kit, and (1.3.122) only when the player holds none of the
  session's items: an Arenas run's "downed" is no death (nothing is taken), so `reequip` then leaves the inventory
  exactly as it is.
- **Sessions are not ended on disconnect**, so a player who reconnects is still renting; the owner ends the session.
  After a restart or crash, the next login ends it, and the rental items as they were are remembered (1.3.121). A
  `begin` with the **same session id** then gives those back instead of a fresh kit; a `begin` for any other session
  forgets them.
- Once a second, rental items found anywhere outside their own session are removed. A dropped rental item is removed
  as soon as it spawns.
- Staff: `/eden rental status|end <player>`, `/eden rental begin <player> <kit>` (testing).

### Own gear as copies (1.3.164+)

`EdenRentalApi.beginOwnCopy(ServerPlayer player, String session, boolean keepSkillTree)`: like `begin`, everything is
stashed (and the tree put aside unless `keepSkillTree`); then the player gets copies of their own inventory, armor,
offhand and Trinkets in the same slots, marked as the session's rental items. `end` removes the copies and gives the
untouched originals back, so durability and used consumables don't count and a crash can't duplicate anything. Cursor
and crafting-grid items stay stashed. For fresh copies each round: `end(player, Float.NaN)`, then `beginOwnCopy` with a
new session id. Caveat: a container whose contents live outside the stack (a backpack's storage id) shares that storage
with its original. Test: `/eden rental own-copy <player>`, then `/eden rental end <player>`.

### The rental picker (1.3.120+)

One picker for every mod that lends rental builds (ranked Duels_LD, Arenas_LD runs). Presets are Kits_LD's hidden kits
`falleneden:rental/<level>/<preset>`; a preset's class is its name up to the first `_`.

```java
record Pick(String kitId, List<String> spells)   // spells for the kit's book, may be empty
record PickerRequest(int level, Component title, @Nullable Component subtitle, @Nullable Pick current,
                     long deadlineMs, Consumer<Pick> onPick, @Nullable Runnable onClose,
                     @Nullable List<String> allowed)          // 1.3.159+; the 7-argument constructor stays (allowed = null)
PickerRequest withAllowed(@Nullable List<String> allowed)     // 1.3.159+
record BanRequest(int level, Component title, @Nullable Component subtitle, int bans,   // 1.3.159+
                  @Nullable List<String> allowed, long deadlineMs, Consumer<List<String>> onBans,
                  @Nullable Runnable onClose)

boolean openPicker(ServerPlayer player, PickerRequest request)
boolean openBanPicker(ServerPlayer player, BanRequest request) // 1.3.159+: false = client too old / no kits
boolean canBan(ServerPlayer player)                          // 1.3.159+: the client can show the ban step
void closePicker(ServerPlayer player)
boolean hasPicker(ServerPlayer player)
List<String> presets(int level)                          // RentalPresets.forLevel
@Nullable Pick recommended(ServerPlayer player, int level)
@Nullable Pick validate(ServerPlayer player, int level, Pick pick)
boolean begin(ServerPlayer player, String session, Pick pick)
boolean begin(ServerPlayer player, String session, Pick pick, boolean keepSkillTree)   // 1.3.159+
String classOf(String kitId)                             // "paladin" from ".../25/paladin_holy"
int kitLevel(String kitId)                               // 25 from ".../25/paladin_holy", -1 when none
```

- **What the player sees:** every preset of the level, the one for their skill-tree class first with a "Recommended"
  tag, and the `current` pick highlighted. Each preset shows its items (vanilla tooltips) and its spell book's choice:
  one spell per tier as radio rows (`spell_tiers`), or a free choice with a counter. With a deadline, a bar and
  "Closes in N s" drain on the client. At 0 it stays at 0: closing is the caller's job.
- **`allowed` (1.3.159+):** the preset ids this call shows (null or empty: every preset at the level). The filter
  runs on the server, on the list it already sends, so older clients see the same open payload. Ids the level doesn't
  offer are ignored; nothing left means `openPicker` returns false. A pick outside the shown list is ignored.
- **Where it opens:** as its own screen, or as a modal on a host's canvas when a client host is registered
  (`client.rental.RentalPickerClient.registerHost(Supplier<@Nullable VectorCanvas>)`, so a menu stays open).
- **`openPicker`** replaces an open picker without calling its `onClose`. It returns false, with nothing sent, when the
  level has no preset or the client lacks Eden's payload.
- **One request per player.** The client's answers carry the request id; answers for an older request are ignored. A
  pick must be a kit that picker showed, and its spells are validated, before `onPick` runs (server thread).
- **A pick keeps the request.** The client closes its picker after a pick; call `openPicker` again (with the pick as
  `current`) to let the player change it. `onClose` runs only when the player closes it without picking (Esc, Close).
  `closePicker`, a disconnect (no callback) and the server stop drop the request.
- **`recommended`:** the first preset whose class is the player's class, else the first preset. The class is the
  branch with the most unlocked nodes in the `class_tree` (Pufferfish Skills), mapped through `class_presets`. Spells
  are prefilled: the player's saved pick for that preset, else their own book's spells when it has the same pool, else
  the kit's own.
- **`validate`:** null when the level doesn't offer the kit. Spells are cut to what the book allows, and per-tier rows
  are filled. With no spells picked, the prefill.
- **`begin(…, Pick)`:** `begin(player, session, kit)`, then the spells go into the lent book a second later, retried
  once a second until Spell Engine reads them back. After 10 tries, or once the rental ended, it gives up (with a WARN).
  `reequip` puts them in again. It doesn't check the level: `validate` first.
- **Spell picks are saved** per player and preset (SavedData `eden_ld_rental_spells`) on each pick and on `begin`.
- **Config (`rental.json`):**
  - `class_tree`: default `"falleneden:classes"`; empty means nothing is recommended.
  - `class_presets`: skill-tree class → preset class, where the names differ (`"earth": "terra"`).
  - `spell_max_tier`: kit level folder → highest spell tier; empty means the whole pool.
  - `spell_tiers`: default `[2, 3, 4]`; empty means a free choice up to the book's size.
  - These replace Arenas_LD's `rental_class_presets`, `rental_spell_max_tier` and `rental_spell_tiers`.
- **Payloads:** S2C `eden_ld:rental_picker_open` and `eden_ld:rental_picker_close`; C2S `eden_ld:rental_picker_choice`
  and `eden_ld:rental_picker_closed`. 1.3.159+: S2C `eden_ld:rental_picker_ban_open`, C2S `eden_ld:rental_picker_bans`
  (the existing four are unchanged).

#### The ban step (1.3.159+)

Tournament rounds (Duels_LD): both players ban kits at the same time, blind, then pick blind from what's left.

- **Screen:** the same picker: the kits shown (`allowed`, as above) with their items and the spells their book can
  hold (shown, not picked), a "Ban up to N kits" header, a Ban/Unban toggle per kit (banned kits turn red; the toggle
  is off while N are marked), and **Confirm bans** ("Ban nothing" with none marked). Confirming with none is allowed
  and means no bans. With a deadline the same "Closes in N s" bar drains.
- **`bans`:** capped at the shown kits and 16. The caller checks its own rules (Duels: `bans_per_player × 2 ≤ kits − 1`).
- **Server check:** ids the step didn't show are dropped, the same id twice counts once, only the first `bans` are
  kept. `onBans` then runs **once** with that list (possibly empty) and the request ends (`hasPicker` false).
- **Close / timeout:** Esc or Close runs `onClose` (no bans sent). Since 1.3.160 Eden enforces the deadline itself:
  when it passes, the screen closes and `onBans` gets an empty list (a timeout skips the ban). Calling `closePicker`
  at your own deadline still works (no callback). A disconnect drops the request with no callback.
- **Fallback:** a client older than 1.3.159 can't receive `eden_ld:rental_picker_ban_open`. Then `openBanPicker`
  returns false with nothing sent (`canBan` tells beforehand); skip the ban step for that player. It also returns
  false when no kit is shown.
- One picker per player: a ban step replaces an open picker (and the other way round) without calling `onClose`.
- After the bans, open the pick with what's left: `openPicker(player, request.withAllowed(remaining))`.
- Staff test: `/eden rental ban-test <player> <level> <bans> [seconds]` (result in the log and to the sender).

```java
List<String> kits = EdenRentalApi.presets(25);
boolean shown = EdenRentalApi.openBanPicker(player, new EdenRentalApi.BanRequest(25,
        Component.literal("Round 1: ban"), null, 2, kits, 20_000L,
        bans -> series.ban(player, bans),          // once; empty = no bans
        () -> series.ban(player, List.of())));     // closed without confirming
if (!shown) {
    series.ban(player, List.of());                // old client: no ban step
}
// 1.3.160+: at 20 s Eden closes it and calls onBans(List.of()) itself; an older Eden needs:
// at 20 s: if (EdenRentalApi.hasPicker(player)) { EdenRentalApi.closePicker(player); series.ban(player, List.of()); }
```

## Hub events (1.3.163+)

`net.ledok.eden_ld.api.hub.EdenEventsApi` (server thread): timed events such as Duels_LD tournaments. Eden shows a card
per event at the top of the Activities tab (the All filter, and the lobby browser) and, while you give it `home` text,
a card in Home's "needs attention" row.

```java
EdenEventsApi.register("duels_ld", new EdenEventsApi.Provider() {
    public List<EdenEventsApi.Event> events(ServerPlayer viewer) {
        return List.of(new EdenEventsApi.Event("t7",
                Component.translatable("duels_ld.event.title", 7),          // «Турнір дуелей #7»
                Component.translatable("duels_ld.event.status.open"),       // one status line
                startsAtEpochMs, registered, minPlayers, maxPlayers, joined,
                joined ? null : Component.translatable("duels_ld.event.home"), // Home card text, or null
                "register",                                                 // Home button's action (null: open Activities)
                List.of(new EdenEventsApi.Action(joined ? "leave" : "register", label, tooltip),
                        new EdenEventsApi.Action("bracket", bracketLabel, null))));
    }
    public void action(ServerPlayer player, String event, String action) { /* check again, then act */ }
});
EdenEventsApi.changed(server);   // after any change: everyone's list is sent again
```

- Eden asks `events(viewer)` whenever it sends that player's Home or Activities data, and on `changed`. Keep it
  cheap. At most 12 events per player are sent.
- `startsAt` is epoch ms on the server clock (0: not timed); the card shows «почнеться за 2 год 10 хв», relative, so
  the client's clock doesn't matter. The text is fixed between sends: call `changed` when something visible changes.
- `minPlayers`/`maxPlayers` 0 hide those facts. `joined` marks the card (green frame, ✔).
- The Home card's button runs `homeAction` (its label is that action's label), or opens the Activities tab.
- Components are sent as they are: use lang keys your mod ships (it is on the client too).
- Payloads `eden_ld:hub_events` (S2C) and `eden_ld:hub_event_action` (C2S), sent only to clients that know them.

**Rules (1.3.171+).** `Event` has a 12th component, `List<EdenEventsApi.Rule> rules`; the 11-argument constructor
still exists (no rules). With rules, the card gets a «Правила ▾» button that folds them out under it:

```java
List<EdenEventsApi.Rule> rules = List.of(
        new EdenEventsApi.Rule(Component.translatable("duels_ld.rules.head.character"), null),   // heading
        new EdenEventsApi.Rule(Component.translatable("duels_ld.rules.level"), Component.literal("25")),
        new EdenEventsApi.Rule(Component.translatable("duels_ld.rules.skill_tree"),
                Component.translatable("duels_ld.rules.off")));
new EdenEventsApi.Event("t7", title, status, startsAt, registered, min, max, joined, home, homeAction, actions, rules);
```

- A rule is `label` · `value`; a null or empty `value` makes it a heading for the lines after it. At most 32 per event.
- Rules travel in their own payload (`eden_ld:hub_event_rules`), sent only to clients that know it, so older Eden
  clients just don't show them. Before 1.3.171, check for the class `net.ledok.eden_ld.api.hub.EdenEventsApi$Rule`.

## Stamina attributes

Other mods change stamina and rolls through these player attributes (all synced to the client), no code dependency:

- `eden_ld:max_stamina` (base 100), `eden_ld:stamina_regen` (30 per second, max 1000), `eden_ld:roll_cost` (25,
  min 1), `eden_ld:exhaustion_delay` (2 s). The dodge type adds its own modifier (`eden_ld:roll_type`) on top.
- `eden_ld:roll_weight` (1.3.168+, base 1, 0–10): multiplies the armor weight that picks the dodge type (heavy piece
  3, medium 2, other 1; 10+ heavy, 7–9 medium, else fast). `add_multiplied_total −1` (×0) always gives the fast roll;
  the type follows within 0.5 s.

The per-type numbers (cost, regen, exhaustion delay, distance, i-frames, gap and push spread) and the stamina switches
are `combat.json` settings (`stamina_enabled`, `roll_gap_ticks`, `stamina_regen_pause_ticks`, `roll_fast`,
`roll_medium`, `roll_heavy`), described in the README under Configuration → *Stamina and rolls*; they are re-read on
`/reload` and sent to clients.

## Stability

The `api.flight` package and `MinestarHook`/`ProfileCache` are kept source-stable; internals
(`flight`, `legacy`, `minestar` implementation classes) may change without notice. Legacy
`yggdrasil_ld:` registry ids are permanent.

## Hub theme (client)

`net.ledok.eden_ld.api.client.EdenHubThemeApi` (1.3.13+) — client only, render thread. Another mod's screen can
look like the hub in whatever theme the player picked:

```java
Theme theme = EdenHubThemeApi.theme();                    // VectorLib palette tokens + widget skins
Function<Rect, CanvasNode> shell = EdenHubThemeApi.panel(); // the themed panel background (~8 px border art)
ResourceLocation id = EdenHubThemeApi.id();                // rebuild your screen when this changes
int hairlineHi = EdenHubThemeApi.hairlineHi();             // 1.3.101+: the stronger hairline
int track = EdenHubThemeApi.barTrack();                    // 1.3.101+: progress/HP bar track
int fill = EdenHubThemeApi.barFill();                      // 1.3.101+: progress/HP bar fill
```

Duels_LD's stake screens use it in their "Hub theme" mode (looked up by reflection, so Duels runs without it).

## Gear level badge (client, 1.3.182+)

`net.ledok.eden_ld.api.client.EdenGearLevelBadgeApi` is client only and runs on the render thread. It draws the badge
that container slots show ("Lv. 80" in the gear tier's color) over an item another mod draws itself, such as
Economy_LD's shop and auction (player suggestion #75). It follows the player's Settings → Appearance switch.

```java
// right after the item icon (x, y = its top-left corner, size = 16 for a normal slot or the ItemStackNode's size)
EdenGearLevelBadgeApi.draw(graphics, stack, x, y, size);
boolean on = EdenGearLevelBadgeApi.enabled();            // the player's switch
```

It draws nothing for items without a power level, for stacks of more than one, or when the badge is switched off.
The badge is flushed at once, so a tooltip drawn later covers it.

Economy_LD 1.0.13 calls this class first. When it is missing (Eden older than 1.3.182), Economy falls back to the internal
`net.ledok.eden_ld.client.GearLevelBadge.draw(GuiGraphics, Font, ItemStack, int x,
int y)` by name, which has existed since 1.3.134, so its badge works with older Eden versions too. That method
draws in a 16×16 cell at (x, y) in the current pose and doesn't flush. Both methods keep their names and signatures.

Without a compile dependency, look it up once by reflection:
`Class.forName("net.ledok.eden_ld.api.client.EdenGearLevelBadgeApi").getMethod("draw", GuiGraphics.class, ItemStack.class, float.class, float.class, float.class)`.

## Free cursor and click layer (client, 1.3.147+)

`net.ledok.eden_ld.api.client.FreeCursor` and `ClickLayer` — client only, render thread. While the player holds the
free-cursor key (Left Alt by default) the mouse is released in the game with no screen open; every mouse button press
goes to the click layer instead of the game (no attack, use, pick, spell cast), the scroll wheel is untouched. Eden's
shortcut bar is one click target; a mod can add its own, e.g. a big START button over a dungeon room.

```java
boolean free = FreeCursor.isActive();          // the cursor is free right now
boolean on = FreeCursor.isEnabled();           // the player has the feature on (⚙ Settings → Shortcuts)
double x = FreeCursor.mouseX(), y = FreeCursor.mouseY();   // GUI-scaled cursor position

ClickLayer.Registration reg = ClickLayer.register(new ClickLayer.Target() {
    @Override public ClickLayer.Box box() {    // GUI-scaled; null while not shown (no clicks then)
        return shown ? new ClickLayer.Box(x0, y0, 120, 24) : null;
    }
    @Override public boolean click(double x, double y, int button) {   // true = used: you also get the release
        return button == 0;
    }
    @Override public void release(double x, double y, int button) { /* act here (mouse-up inside, like a button) */ }
    @Override public int priority() { return 10; }                       // overlapping targets: higher first
    @Override public List<Component> tooltip(double x, double y) { return List.of(Component.literal("Start")); }
});
reg.remove();                                  // off the layer
ClickLayer.Target hovered = ClickLayer.hovered();   // under the free cursor, for a hover look
```

- The target **draws itself** (a `HudRenderCallback` or a VectorLib overlay); the layer only routes clicks and draws the
  hovered target's tooltip. Draw it while `FreeCursor.isActive()` (or dimmed otherwise, and return a null box then if it
  must not be clicked — clicks only arrive while the cursor is free anyway).
- A press over no target is swallowed. A press a target didn't use (`click` returned false) gets no release.
- Register once at client init and hide with a null box; registrations stay until `remove()`.
- Eden's own bar sits at the top right by default (1.3.152: a row from just left of Xaero's minimap / the potion-effect
  icons toward the boss-bar area, top ≈ 4 GUI px, more rows below when it wraps) or on the left edge (player's choice).
  Keep your targets out of the top-right corner, or give them a higher `priority()` if they must overlap it.
- A server-driven big button (Arenas' START) is built on this layer: see "Click prompts" below.
- Eden's server tells its client whether the player is in the tutorial (S2C `eden_ld:tutorial_state`, a boolean);
  the free cursor and the bar are off there.

## Click prompts (server, 1.3.148+)

Arenas_LD 4.58.0+ prompts (e.g. a dungeon room's START) come through this API since 1.3.149: Eden registers an
`ArenasApi.PromptProvider` that maps Arenas' mirrored `Prompt` onto `EdenClickPrompts`, and hands presses of
`arenas_ld:` ids to `ArenasApi.promptPressed`. An older Arenas_LD is detected and skipped.

`net.ledok.eden_ld.api.prompt.EdenClickPrompts` — server thread, source-stable. A big themed button the server shows
on a player's screen (first user: Arenas_LD's START for a dungeon room; later raids). Eden owns the look and the
transport; the calling mod decides when, to whom and what a press does.

```java
ResourceLocation id = ResourceLocation.fromNamespaceAndPath("arenas_ld", "start/" + roomId);

EdenClickPrompts.onPressed("arenas_ld", (player, promptId) -> {   // once, at init; one handler per namespace
    // after Eden's checks (shown to this player, enabled, ≤ 1 press per 500 ms); re-check your own rules here
    startRoom(player, promptId);
    EdenClickPrompts.hide(player, promptId);                          // the prompt stays until you hide or update it
});

if (EdenClickPrompts.isSupported(player)) {                          // the client has Eden 1.3.148+
    EdenClickPrompts.show(player, EdenClickPrompts.Prompt.of(id, Component.literal("START"))
            .withSubtitle(Component.literal("Waiting for 2 players…"))
            .asDisabled(Component.literal("Everyone must be in the room")));
} else {
    player.sendSystemMessage(clickableChatLine);                     // fallback: show() would return false
}
// later, at most once a second: the same id updates in place (no flicker, no re-animation)
EdenClickPrompts.show(player, prompt.withSubtitle(Component.literal("Starting in 3…")).asEnabled());
EdenClickPrompts.hide(player, id);  EdenClickPrompts.hideAll(player);
boolean up = EdenClickPrompts.isShown(player, id);  Prompt last = EdenClickPrompts.shown(player, id);
```

- **Types** (nested in `EdenClickPrompts`):
  - `record Prompt(ResourceLocation id, Component title, @Nullable Component subtitle, Style style, Anchor anchor,
    boolean enabled, @Nullable Component disabledReason)`; `Prompt.of(id, title)` = enabled PRIMARY at
    `Anchor.HUD_CENTER_LOW`; withers `withTitle`, `withSubtitle`, `withStyle`, `withAnchor`, `asEnabled()`,
    `asDisabled(reason)`. A null style/anchor becomes PRIMARY / HUD_CENTER_LOW.
  - `enum Style { PRIMARY, DANGER, NEUTRAL }`: the hub theme's accent, red, the theme's plain button.
  - `record Anchor(Anchor.Kind kind, @Nullable Vec3 pos, double maxDistance)`, `enum Anchor.Kind { HUD_CENTER_LOW,
    WORLD }`; `Anchor.HUD_CENTER_LOW` (constant), `Anchor.world(pos, maxDistance)`. **WORLD is reserved**: 1.3.148
    clients don't draw it in the world yet; they show it like HUD_CENTER_LOW while the player is within `maxDistance`
    blocks of `pos` (0 = any distance), and the server takes presses only within `maxDistance` + 2 blocks.
- **Methods:** `isSupported(ServerPlayer)`, `show(ServerPlayer, Prompt)` → boolean, `hide(ServerPlayer,
  ResourceLocation)`, `hideAll(ServerPlayer)` (every mod's prompts), `isShown(ServerPlayer, ResourceLocation)`,
  `shown(ServerPlayer, ResourceLocation)` → Prompt or null, `onPressed(String namespace, BiConsumer<ServerPlayer,
  ResourceLocation>)` (a second call for a namespace replaces the handler, with a WARN).
- **show():** an id already shown is updated in place and keeps its place in the stack; an unchanged prompt
  (`equals`) isn't resent. On a client that can't receive the packets it does nothing and returns false.
- **Presses:** the player clicks with the free cursor (hold Left Alt), or presses the «Press on-screen prompt» key
  (`key.eden_ld.press_prompt`, unbound by default: the top enabled prompt, without freeing the cursor). Eden checks
  that the id is shown to that player, enabled, the player alive (and a WORLD anchor's distance), and the rate limit
  (one press per 500 ms per player); then calls the namespace's handler on the server thread. Handler exceptions are
  caught and logged.
- **Lifecycle:** Eden takes all of a player's prompts away (server state + a hide-all packet) on dimension change,
  death and respawn, and forgets them on logout; the client also clears them on disconnect/join. Show them again
  afterwards if they still apply. The client hides them (keeps them) with F1, while any screen is open and in Eden's
  tutorial.
- **Look:** centered, low on the screen (above the hotbar, its bars and the action bar text, never over the
  crosshair); title 1.5× size, subtitle small; disabled = dimmed with `disabledReason` under it; several prompts stack
  top-down in show order. While the cursor isn't free a hint line names the keys ("Hold [Left Alt] to click, or press
  [P]"; with the free cursor off it says how to turn it on or bind the key). A new prompt fades in; updates don't.
- **Payloads:** S2C `eden_ld:click_prompt_show` (the whole prompt; components with `ComponentSerialization.STREAM_CODEC`),
  S2C `eden_ld:click_prompt_hide` (an optional id; empty = all), C2S `eden_ld:click_prompt_pressed` (the id). Sent only
  when the receiver can take them (`canSend`).
- **Test:** `/eden prompt test` (a PRIMARY START counting down 5 s, then enabled; pressing it sends a chat line and
  hides it) and `/eden prompt clear` — node `eden_ld.admin.commands`.
