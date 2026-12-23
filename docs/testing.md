# Testing with fake players

[Back to the README](../README.md) · [Contributing](../CONTRIBUTING.md)

Every player-facing feature is tested by fake players doing exactly what a real player would do, on both Paper and Folia, in `src/test/kotlin/dev/femitems/plugin/live/LiveServerFakePlayerIT.kt`. The test servers run in offline mode, so `FakePlayerClient` (built on MCProtocolLib) logs in under any name without a Minecraft account. Unit tests and "it compiles" aren't enough for player-facing changes.

Run them with `.\mvnw.cmd -B clean verify -P live-test` (about 8 minutes). Add `"-Dlive.platform=paper"` or `folia` to run one platform while you iterate, but run both before pushing. Add `"-Dlive.femmobs.jar=<path to a FemMobs jar>"` to also run FemMobs on the test servers and check that a mob spawner really spawns its mob (CI doesn't have the jar, so it skips that part).

## Rules

1. **Act through the player, not the console.** Trigger the feature with what a real client sends: commands the player types, right-clicks on blocks, placing blocks from real items, mining, clicking menu slots. The console (or an op's vanilla commands) is only for setup and clean-up: `op`, `gamemode`, `effect`, `clear`, `give` of vanilla items, `tp`, `kill`, `setblock air`. Never fake a state the feature itself should create (place a custom block from its item, so the place listener runs).
2. **Check what the client receives:** chat (plain text), inventory items and their data, sounds, stop-sound packets, opened menu titles, and server-side checks with `/execute if block ...` when needed. Every test ends with `stopAndAssertClean()`, which fails on any plugin exception or Folia "off owning region" error.
3. **Test both permission sides:** `FakeOp` (operator) uses the feature; `FakeGuest` (not op) proves admin parts are refused or hidden.
4. **Cover every path you add or change:** each command and subcommand, each menu button and page, placing, using and breaking custom blocks, and effects on a second player nearby.
5. **Run the full suite on both platforms.** When fixing a flaky step, find the cause and run the full suite at least twice.
6. **Say what isn't tested.** Some things a headless client can't check (for example whether resource-pack audio is audible); name them in the commit or PR.

## What a fake player can do

| Action | Method |
| :--- | :--- |
| Run a command as the player | `sendCommand("femjukebox play livetest")` |
| Right-click a block's top face (use it, or place the held block on it) | `useItemOnBlock(x, y, z)` |
| Mine a block | `breakBlock(x, y, z, hold)` (survival: give Haste or hold long enough; creative breaks instantly) |
| Click a slot in a menu | `clickContainerSlot(screen, slot)`, with `screen` from `awaitScreenTitleContaining(...)` |
| Close a menu | `closeContainer(screen)` |
| Right-click with the held item in the air (equip, eat, abilities) | `useHeldItem()` |
| Accept the server resource pack (download, check SHA-1, report status) | automatic; inspect with `awaitPackOffer(...)` |

| What it records | Count / wait for it |
| :--- | :--- |
| Chat (plain text) | `chatCount()`, `awaitChatContaining(...)`, `assertNoChatContaining(...)` |
| Inventory items (with data) | `receivedItemCount()`, `awaitItemMatching(...)` |
| Sounds played or stopped | `soundCount()`, `awaitSoundContaining(name) { it.volume ... }`, `stoppedSoundCount()`, `awaitStoppedSoundContaining(...)` |
| Opened menus | `openedScreenCount()`, `awaitScreenTitleContaining(...)` |
| Single slot updates, including full resyncs | `slotUpdateCount()`, `awaitSlotUpdate(...)` |
| Equipment seen on other entities | `seenEquipmentCount()`, `awaitSeenEquipmentContaining(...)` |
| Resource pack offers | `offeredPackCount()`, `awaitPackOffer(...)` |
| Recipe resyncs | `recipeResyncCount()` |

Always take the count **before** the action and pass it as `sinceIndex`, so earlier events can't satisfy the check. To add an action or a capture, extend `FakePlayerClient` with the matching MCProtocolLib packet (test scope only; MCProtocolLib is never shaded into the jar).

## Pitfalls we've already hit

- **Example content:** a first start has no drop rules, recipes or resource-pack discs, so before booting `LiveServerHarness` copies `docs/examples/drops`, `recipes` and `jukebox/resource-pack-discs.yml` into `plugins/FemItems/` (it's still a first start, since that only depends on `config.yml`). The startup step expects their 30 mob rules and 4 tracks; step 4 empties `drops/` and `recipes/` again so only its own config counts.
- **Sounds:** `FakePlayerClient` records sounds played at a position and sounds attached to an entity (personal music is played on the player).
- **Slimes in flat worlds** kill fake players and block placing. `LiveServerHarness` turns off monster spawning at boot, deletes saved entities before every run, and gives both players Resistance.
- **Any entity blocks placing a block there**, including the other fake player. Teleport players to known spots before placing, and check the space with `assertNoEntityIn` so a failure says why.
- **The world persists between runs** (only player data and entities reset). Clear leftover blocks at the start of a step, and don't check blocks the world changes by itself (grass turns to dirt under a block).
- **Folia has no `/data` command**, and translated feedback arrives as its key only (e.g. `commands.execute.conditional.pass`). Check through gameplay or `/execute if block`.
- **Dropped items bounce.** Teleport them to the player (`tp @e[type=minecraft:item,distance=..8] @s`) instead of relying on where they land.
- **Reach:** keep targets within about 4 blocks of the player's eyes.
- **Close menus** before moving on, like a real player.
- **Leaks:** per-player state must be removed on quit, and every store must show in `/femitems stats`. Close long-lived threads and clients on disable; never keep a static `HttpClient` or thread pool (it keeps the plugin loaded after a PlugManX unload). A regression test must fail without the fix.
- **Check preconditions, then explain failures.** Before an action, assert what it depends on (e.g. the held item). When a check fails, include the state you found (held item, entities in the space, the block) in the message. A bare "expected X" on a flaky step isn't good enough.
- **Don't race the feature's timing.** Use the `await*` helpers, not fixed sleeps.
