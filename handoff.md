# Handoff context

## Goal

Maintain **FemItems**, a **Kotlin + Java 25** Maven native **Paper 26.3 & Folia 26.3** plugin for the Femboy Hangout server:
- ItemsAdder-style **custom items** with their own textures, stats, right-click abilities, on-hit effects and soulbound, plus a generated resource pack.
- Reloadable **custom mob drops** (matched by scoreboard tag) and **crafting/smelting recipes**.
- The **jukebox** feature (NBS music, Custom Jukebox blocks, custom discs), formerly the standalone FemJukebox plugin.
- Editable chat messages (`messages.yml`).

It has unit tests, live Paper/Folia fake-player tests, and GitHub Actions CI/CD.

For mandatory coding standards, Folia rules, version bumping, and testing workflows, see [AGENTS.md](AGENTS.md). Every change bumps `<version>` in `pom.xml` and must pass `.\mvnw.cmd -B clean verify -P live-test` (about 4 minutes; both servers) before it is committed.

**Current version:** `2.12.1` (no namespaced commands). The next change should bump to `2.12.2` (fix) or `2.13.0` (feature). Commit and push only when the user asks; they usually say "commit and push" after a green build.

## Current implementation

- **Build & runtime:** Maven Wrapper (`./mvnw` / `.\mvnw.cmd`), Kotlin `2.4.21`, Java 25, Paper API 26.3, `maven-shade-plugin` (bundles `kotlin-stdlib`; `paper-api` stays `provided`). `paper-plugin.yml` declares `folia-supported: true`, `api-version: '26.3'` and filters `version: '${project.version}'`.
- **Commands:**
  - `/femitems` and `/femi`: the info panel, `reload`, `debug`, `items`, `give <player> <item> [amount]`, `gui`, `pack`, `stats`.
  - `/femjukebox`: `help`, `gui`, `songs`, `play`, `pause`, `resume`, `stop`, `shuffle`, plus admin `give`, `disc`, `map`, `reload`.
- **Permissions:** `femitems.reload`, `femitems.give` and `femjukebox.admin`, all default `op`.
- **Source (`src/main/kotlin/dev/femitems/plugin/`):**
  - `FemItemsPlugin.kt`:
    - Brigadier commands.
    - Async `/femitems reload`: parse and build on the AsyncScheduler, then swap on the global region.
    - Recipe diffing and registering: see the resync gotcha below.
    - Mob-drop rolling (`onMobDeath`) and the `announce` broadcast.
  - `ConfigModels.kt` / `ConfigParser.kt`: pure parsing and validation of `config.yml` (`mobs`, `recipes`), with error line numbers and an injectable registry for tests. Missing custom items are skipped (2.12.0).
  - `MessageTexts.kt` / `Messages.kt`: `messages.yml` (2.10.0).
  - `MissingKeys.kt`: missing-settings report.
  - `items/CustomItems.kt`: the content-pack model and loader (`contents/<namespace>/*.yml`): items, equipment, stats, attributes, `ability`, `on-hit`, `soulbound`, `announce`. Misspelt options are errors with a "did you mean" hint.
  - `items/CustomItemService.kt`:
    - Builds the item stacks (PDC `femitems:item` = id, plus a version fingerprint).
    - MiniMessage or `&` names.
    - `refreshed()` for out-of-date copies.
    - The resource pack modes: `external` (verifies the uploaded zip's SHA-1 before sending), `self-host` (`PackServer.kt`) and `off`.
    - Blocks custom items from vanilla recipes.
  - `items/ResourcePackBuilder.kt`: builds `resourcepack/femitems-items.zip` from content packs plus `resourcepack/include/`.
  - `items/AbilityService.kt`: right-click abilities (teleport, leap, heal, effect, fireball, lightning, aura, freeze, drain, shockwave, volley) with per-player cooldowns.
  - `items/ItemPerkService.kt`: refresh, soulbound and on-hit (2.11.0).
  - `items/ItemBrowser.kt`: `/femitems gui`.
  - `jukebox/*`: the jukebox feature. Files are in `plugins/FemItems/jukebox/`, and it has its own `config.yml` and file watcher.
- **Testing & CI:**
  - 81 JUnit 5 unit tests: `ConfigParserTest`, `CustomItemsTest`, `MessagesTest`, `MissingKeysTest`, `PluginDescriptorTest`, `JukeboxParsingTest`, `BoundedEventBufferTest`.
  - The live suite `live/LiveServerFakePlayerIT.kt`: MCProtocolLib fake players `FakeOp` and `FakeGuest` on real Paper and Folia servers. The steps run in order:
    - 1–9: config, recipes and drops.
    - `runJukeboxSuite`: J1….
    - `runCustomItemsSuite`: C1–C17.
    - `runSoakTest`: per-player state must return to baseline.
  - The fake client auto-respawns after death (`deathCount()`).
  - `scripts/run-server.*` start a local dev server; `scripts/smoke-test.*` run smoke tests.
  - `.github/workflows/build.yml` builds the JAR on every push, runs unit and live tests, and creates a GitHub Release when a new version reaches `main`.
- **Default config** (`src/main/resources/config.yml`, 2.11.1):
  - 16 mob rules: the five loot tables plus the FemMobs bosses and minions. The six `custom:` boss weapon drops are commented out, because a fresh install has no `custom:` pack.
  - The 8 recipes (`soulpiercer_bow`, `emberblade`, `warlords_axe`, `aegis_shield`, `prospectors_pick`, `cloudstep_boots`, `wayfarers_saddle`, `heartwood_bow`).
  - The 18 Platinum recipes, commented out.
  - `resource-pack.mode: external` with an empty `url` (the generic default).

## The live server (what the user actually runs)

- **Proxy and pack hosting:** the server is behind **Velocity**; never propose self-hosting the pack. The resource pack zip is committed to the public repo `Femboy-Hangout/FemItems-pack` (local clone `C:\Users\texme\Documents\github\FemItems-pack`). Its raw link and `resource-pack-sha1` are set in the backend's `server.properties`, with FemItems `resource-pack.mode: off`. Any texture or model change means: rebuild the zip with the exact plugin build and content the server runs, commit it to that repo, and update the sha1.
- **Content pack:** one merged pack, `plugins/FemItems/contents/custom/items.yml`, with ids `custom:<name>`. It holds:
  - the six boss weapons: `cosmic_sword`, `storm_katana`, `poison_dagger`, `frost_axe`, `molten_mace`, `reapers_scythe`;
  - the Platinum Set items.
- **Boss weapon setup (2.11.0):**
  - Stats are about 20–30% above netherite, each weapon with its own feel. They are **not** unbreakable: the user wants them enchantable and repairable.
  - Each has light `on-hit` effects, `soulbound: true`, `announce: true`, gradient MiniMessage names, lore, and `category: Boss Weapons`.
  - They drop at 12% per boss kill (`config.yml` on the server).
- **The user's latest copies:**
  - `C:\Users\texme\Downloads\items.yml`: weapons styled and **Platinum enabled**.
  - `C:\Users\texme\Desktop\config.yml`: 16 mob rules, the 8 recipes, Platinum recipes commented out, boss weapon drops active, `mode: off` with the FemItems-pack link.
  - Older copies in Downloads: `items-before-2.11.0.yml`, `items-before-platinum-off.yml`, and `items-platinum-disabled.yml` (Platinum items commented out).
- **FemMobs** (`C:\Users\texme\Documents\github\FemMobs`, its own plugin and config) spawns the bosses and mobs. FemItems matches them by `entity-tag` (`forsaken.<mob>`). Boss stats live in FemMobs' config (210–270 HP, 6–10 armour).
- **Lesson from 2026-11-28:** commenting out the Platinum items while Platinum recipes were active on the server made `config.yml` fail, so the server had no recipes, drops or items at all. 2.12.0 now skips just those entries. Still, never disable an item without checking what references it, and tell the user what else must change.

## Ideas discussed, not built

- **Boss essences (parked by the user, "scrap the essence idea for now").** The plan was:
  - One essence per boss: Molten Core, Stardust Fragment, Wandering Soul, Frozen Heart, Storm Shard, Venom Gland.
  - Drops: 60% per boss kill, 2% per minion.
  - Recipe: 6 essences + 2 themed items + 1 netherite ingot (`ETE / ENE / ETE`), about 10 kills per weapon. The crafting grid takes one item per slot, so a "12 essences" recipe isn't possible.
  - The essences would need textures and a pack re-upload.
  - The user wanted the recipes generated but disabled with `#`.
- **Other suggestions not yet requested:** bonus damage against bosses or Forsaken mobs, boss armour sets with set bonuses, weapon upgrades, rarity labels or auto stat lines in lore, and a glow on rare dropped items.

## Tooling gotchas (this machine)

- In the Bash tool, `python - <<'EOF'` heredocs turned `\n` inside the Python source into real line breaks several times, which broke Kotlin string literals. Use the Edit tool for any code that contains `\n`, or write the script to a file first.
- YAML single-quoted strings need `''` for an apostrophe (`'isn''t'`). Check generated YAML with `python -c "import yaml; yaml.safe_load(...)"`. When checking commented-out blocks, only uncomment that block; the docs comments aren't valid YAML.
- Paper/Folia API notes:
  - `ItemStack.displayName()` is a translatable wrapper (`chat.square_brackets`), so plain-text tests see the key. Build `[name]` from `effectiveName()` plus `asHoverEvent()`.
  - On Folia, `server.broadcast(...)` skipped players in other regions. Send to each online player directly.
  - Vanilla resets the attack charge **before** `EntityDamageByEntityEvent`. Read `attackCooldown` on `PrePlayerAttackEntityEvent`.
  - MCProtocolLib 26.3-3's respawn command is `ClientCommand.PERFORM_RESPAWN`.

## Source archive findings

`forsaken_loot.zip` contains `archer.json`, `champion.json`, `grunt.json`, `ravager.json`, and `dreadbound.jason`. The latter is a typo and is not a valid datapack JSON table filename. The tables are stored at `data/forsaken/loot_table/`, not attached to entity loot tables, so the vanilla game will not select them for mob deaths. No recipes are present. `pack.mcmeta` declares data pack format 121.

The default plugin config preserves the listed items, random count ranges, drop probabilities, and colorized Champion's Trophy display name. Random enchantments are implemented as `random-enchantment: true` on enchanted book drops; fixed enchantments on any drop since 2.9.0.

## v1.3.0 review fixes

- A shaped recipe that defined an ingredient letter not present in `shape` passed validation, then threw inside the `GlobalRegionScheduler` task, after old recipes were removed and after the player was told "Config reloaded." The parser now rejects it, and reloads build every Bukkit recipe before changing live state.
- Quoted drop numbers (`chance: "0.05"`) used to silently fall back to defaults (a 5% drop became 100%). They are now parsed, and non-numeric values are config errors.
- Drop counts above an item's max stack size are split into valid stacks.
- Champion's Trophy is now gold **and bold** (`&6&l`), matching `champion.json`.
- `femitems.reload` is declared in `paper-plugin.yml` (default `op`). Reload failures now log the actual reason, not just the line number, and the doubled `[FemItems] [FemItems]` log prefix is gone.

## Live-test gotcha

On Folia 26.3, the console command `clear <player> <item> 0` replies `Found 1 matching item(s)` no matter how many items are actually there. Don't assert exact counts with it. The existing echo shard / gold ingot `clear` checks only prove the item is present, not how many there are. Assert stack sizes from the fake client's inventory packets instead (`FakePlayerClient.receivedItemsSnapshot()` / `awaitItemMatching`).

## Repo hygiene notes

- IDE files (`.idea/`, `*.iml`) are no longer tracked; `.gitignore` excludes them. Keep IntelliJ project config local. Pulling that change deletes previously tracked `.idea` files from a checkout, so IntelliJ may need a one-time Maven project re-import.

## Open gameplay follow-ups

1. Use `/femitems debug` on the production server to confirm entity types/custom names for arena mobs, then adjust `plugins/FemItems/config.yml` if needed.
2. Play-test the boss weapon stats and on-hit effects (2.11.0) and tune `items.yml` if any feel too strong or weak.
3. Arena mob summon commands, tags and wave design are in [arena-mobs-handoff.md](arena-mobs-handoff.md).

## Missing settings report (2026-11-25)

`MissingKeys.kt` (same behaviour as the `MissingKeys` class in FemCore, FemSkills, FemSkyblock and the other Fem plugins): `loadContent()` checks `config.yml` (own lists `mobs`, `recipes`) and `JukeboxFeature.reload()` checks `jukebox/config.yml`, against the jar's copies, on startup and every reload. Report only (`fill = false`): the code already falls back to the same defaults, and filling `resource-pack.mode` would break the 2.2.0 self-host detection. When you add a setting to either file, nothing else is needed; a NEW yml file should call `MissingKeys.check(...)` where it is loaded. Covered by `MissingKeysTest` and the live suite (fresh install reports nothing; a config without `resource-pack` and a jukebox config without `bossbar-color` are reported on reload). Released in 2.5.1.

## Recipe resync gotcha (Paper/Folia 26.3)

Every recipe-manager change ends in `RecipeManager.finalizeRecipeLoading()` → `PlayerList.reloadResources()`, which for **every online player** re-reads advancements from disk and re-sends all advancements, tags and the full recipe book. `Bukkit.addRecipe(recipe, false)` / `removeRecipe(key, false)` **ignore** the `resend` flag (they're default interface methods), so per-recipe calls cause one full resync per recipe (8 recipes → 16 resyncs per reload, visible client-side as repeated "Loaded 885 advancements"). Always use `Bukkit.addRecipes(...)` / `Bukkit.removeRecipes(...)` (one resync per call) and diff definitions so unchanged recipes aren't touched. The live test counts `ClientboundUpdateRecipesPacket`s to guard this.

## messages.yml (2.10.0)

Every chat message (FemItems and jukebox) is a MiniMessage text in `src/main/resources/messages.yml`, read by `MessageTexts.kt` (one `@Volatile` immutable map, overlaid on the jar's copy; unknown keys ignored, unreadable texts fall back to the default). Loaded in `loadContent()` (startup + `/femitems reload`) and in `JukeboxFeature.reloadAsync()` (`/femjukebox reload`), with a `MissingKeys` report. `Messages.kt` / `JukeboxMessages.kt` only pick a key and pass placeholders; values are always `Placeholder.unparsed`. When adding a message, add its key to messages.yml (with a comment listing its placeholders) instead of hard-coding text. Default texts render the same plain text as before, so live-test matches still hold. Covered by `MessagesTest` and live step 5d.

## Item perks (2.11.0)

`ItemPerkService.kt`: **refresh** (items carry `item_version` = `CustomItemService.fingerprint(definition)`, a hash of the data class `toString()`; `CustomItemService.refreshed()` rebuilds an out-of-date copy from the template, keeping amount, enchants, damage, repair cost, trim, an anvil rename (detected via `item_base_name`), and foreign PDC) on join, after reload (`refreshOnline`, per-player scheduler), held, pickup, inventory close; **soulbound** (`PlayerDeathEvent.itemsToKeep`); **on-hit** (light, capped options; full swing read on `PrePlayerAttackEntityEvent` because vanilla resets the charge before the damage event). `announce: true` broadcasts `items.rare-drop` from `onMobDeath`. Item names/lore accept MiniMessage when a line contains a tag. Fake client now auto-respawns (`deathCount()`). Live steps C13–C16.

## Missing custom items are skipped (2.12.0)

A drop or recipe naming a custom item that isn't loaded throws `MissingCustomItemException` (in `ConfigParser.customItemId`); `ConfigParser.parse` catches it per drop / per recipe and records it in `ParsedConfig.skipped` instead of failing all of config.yml (which, at startup, used to leave no recipes, drops or custom items at all). `readMobRules`/`readRecipes` called without a skip list still throw. Skips are logged and reported to the reloading sender (`items.skipped-missing`, hover lists them). Other config errors still fail the whole reload. Live step C17.

## No namespaced commands (2.12.1)

Paper registers `femitems:femitems`, `femitems:femi` and `femitems:femjukebox` next to the plain commands; the user doesn't want them. `registerCommands()` removes them from the Brigadier root right after registering (`removeRootCommands`: Paper's `CommandNode.removeCommand` via reflection when present, else the private `children`/`literals` maps; failure only logs). `/femi` is kept as the short alias. Live check right after the info panel: the three namespaced labels answer `command.unknown.command`.
