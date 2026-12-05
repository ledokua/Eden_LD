# Handoff: tutorial finish teleport doesn't happen (from the NPCs_LD tutorial session, 2026-10-31)

The owner asked to hand this to Eden_LD. Nothing in Eden_LD was changed; this note is untracked.

## Symptom (live, Eden 1.3.15)
`/eden tutorial finish LeDok` (run by the guide's `tutorial_cleanup`) at 21:38:00 logged
`[Tutorial] LeDok finished the tutorial.` and ran every `commands_on_finish` line (Realm Keys unlocks landed, origin,
orb, survival). But the player was **not** teleported to `finish_dimension` `yggdrasil:spawn_dim` / `finish_spot`
`-37.5 91 92.5 90 0`. He first entered spawn_dim at 21:41:21 (Realm Keys first-discoverer broadcast), next to the
global waystone, so by waystone. His 20:50 run was the same. Tend1tnuy's 21:00 finish did land in spawn_dim; they had
all 16 dimensions unlocked beforehand, LeDok had a fresh per-player list.
Log 21:36–21:43: no "Command failed", no error or warning, no death or respawn, nothing from the teleport. (Log lines
from MCP eden.)

## What is ruled out
- Order: `Tutorial.finish()` runs `commands_on_finish` (performPrefixedCommand, synchronous) and then
  `teleport(...)` → `player.teleportTo(level, ...)` in the same call.
- Realm Keys (realm-keys 1.0.0): `RealmKeysData.unlockForPlayer` adds to the in-memory `playerUnlockedDimensions` map
  at once, and `hasAccess` (exempt list → global set → per-player map) reads the same map. Its
  `PlayerTeleportMixin.onBeforeChangeDimension` cancels `changeDimension` when `RealmKeysAccess.isBlocked` and calls
  `applyBlockFeedback` (a message to the player). Its tick handler only flushes data; it never moves players.
- BusyLib and NPCs_LD have no teleport or dimension-change blocks.

## Leads
1. Make the failure visible: `teleportTo` across dimensions goes through `changeDimension`, which returns null when a
   mixin cancels it. Check whether the player's level is `level` after the call and log a warning with the reason
   (target dimension, Realm Keys `hasAccess`, player state) when it isn't.
2. Ask the owner whether a Realm Keys "sealed/locked" message showed at the finish (`applyBlockFeedback`). If so,
   Realm Keys refused despite the unlock: check `isBlocked`'s other branch (`isChunkUnlocked` with the player's
   current chunk) and whether `getServerState` returns the same `RealmKeysData` instance the command wrote to.
3. Reproduce locally (Prism Server has Realm Keys + Eden): fresh player, Realm Keys `GlobalDimensions` without
   spawn_dim, perPlayerProgression true, `/eden tutorial start` then `/eden tutorial finish`.

## Current workaround on live
MCP eden ran `realmkeys global unlock yggdrasil:spawn_dim` (21:43:06, owner's OK): GlobalDimensions is
`[yggdrasil:tutorial_dim, yggdrasil:spawn_dim]`, so the finish target can't be blocked by Realm Keys anymore. If the
teleport still fails for new players after that, Realm Keys isn't the cause, so look at lead 1 first.
