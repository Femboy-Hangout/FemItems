# FemItems project handoff

## Goal

Maintain **FemItems**, a **Kotlin + Java 25** Maven native **Paper 26.3 & Folia 26.3** plugin for the Femboy Hangout server:
- ItemsAdder-style **custom items** with their own textures, stats, right-click abilities, on-hit effects and soulbound, plus a generated resource pack.
- Reloadable **custom mob drops** (matched by scoreboard tag) and **crafting/smelting recipes**.
- The **jukebox** feature (NBS music, Custom Jukebox blocks, custom discs), formerly the standalone FemJukebox plugin.
- Editable chat messages (`messages.yml`).

It has unit tests, live Paper/Folia fake-player tests, and GitHub Actions CI/CD.

For mandatory coding standards, Folia rules, version bumping, and testing workflows, see [CONTRIBUTING.md](CONTRIBUTING.md). Every change bumps `<version>` in `pom.xml` and must pass `.\mvnw.cmd -B clean verify -P live-test` (about 4 minutes; both servers) before it is committed.

**Current version:** 2.68.0 on `main` (2026-12-24); `pom.xml` is the source of truth. The sections below are the history, oldest first. The next change bumps the patch number for a fix or the minor number for a feature. Work is committed straight to `main` (the old `test-server` branch is gone).

## Current implementation

- **Build & runtime:** Maven Wrapper (`./mvnw` / `.\mvnw.cmd`), Kotlin `2.4.21`, Java 25, Paper API 26.3, `maven-shade-plugin` (bundles `kotlin-stdlib`; `paper-api` stays `provided`). `paper-plugin.yml` declares `folia-supported: true`, `api-version: '26.3'` and filters `version: '${project.version}'`.
- **Commands:**
  - `/femitems` and `/femi`: the info panel, `reload`, `debug`, `items`, `give <player> <item> [amount]`, `gui`, `pack`, `stats`.
  - `/femjukebox`: `help`, `gui`, `songs`, `play`, `pause`, `resume`, `stop`, `shuffle`, plus admin `give`, `disc`, `map`, `reload`.
- **Permissions:** `femitems.reload`, `femitems.give`, `femitems.skin`, `femjukebox.admin` and `femjukebox.use.admin`, all default `op`.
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
  - `items/SetBonusService.kt`: armour set bonuses (2.13.0), plus `immune-to`, `when-hit`, `heal-on-kill`, `with-weapon` (2.23.0).
  - `RecipeLogFilter.kt`: hides vanilla's "unrecognized recipe ... femitems:" console errors (2.23.0).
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
- **Default config** (`src/main/resources/config.yml`): since 2.25.0 it is the test server's config.yml (rollout-ready) with `resource-pack.mode: external` (empty url) and the six boss weapon drops active at 12%. 28 mob rules, 48 recipes, all recipes and the boss weapon/armour/platinum drops use `custom:` items, so a fresh install (live test startup) loads 28 mob rules and 0 recipes. The notes below are the pre-2.25.0 default:
  - 16 mob rules: the five loot tables plus the FemMobs bosses and minions. The six `custom:` boss weapon drops are commented out, because a fresh install has no `custom:` pack.
  - The 8 recipes (`soulpiercer_bow`, `emberblade`, `warlords_axe`, `aegis_shield`, `prospectors_pick`, `cloudstep_boots`, `wayfarers_saddle`, `heartwood_bow`).
  - The 18 Platinum recipes, commented out.
  - `resource-pack.mode: external` with an empty `url` (the generic default).

## The live server

- **Proxy and pack hosting:** the server is behind **Velocity**; never propose self-hosting the pack. The resource pack zip is committed to the public repo `Femboy-Hangout/FemItems-pack`. Its raw link and `resource-pack-sha1` are set in the backend's `server.properties`, with FemItems `resource-pack.mode: off`. Any texture or model change means: rebuild the zip with the exact plugin build and content the server runs, commit it to that repo, and update the sha1.
- **Content pack:** one merged pack, `plugins/FemItems/contents/custom/items.yml`, with ids `custom:<name>`. It holds:
  - the six boss weapons: `cosmic_sword`, `storm_katana`, `poison_dagger`, `frost_axe`, `molten_mace`, `reapers_scythe`;
  - the Platinum Set items.
- **Boss weapon setup (2.11.0):**
  - Stats are about 20–30% above netherite, each weapon with its own feel. They are **not** unbreakable, so they can be enchanted and repaired.
  - Each has light `on-hit` effects, `soulbound: true`, `announce: true`, gradient MiniMessage names, lore, and `category: Boss Weapons`.
  - They drop at 12% per boss kill (`config.yml` on the server).
- **FemMobs** (its own plugin and config) spawns the bosses and mobs. FemItems matches them by `entity-tag` (`forsaken.<mob>`). Boss stats live in FemMobs' config (210–270 HP, 6–10 armour).
- **Lesson from 2026-11-28:** commenting out the Platinum items while Platinum recipes were active on the server made `config.yml` fail, so the server had no recipes, drops or items at all. 2.12.0 now skips just those entries. Still, never disable an item without checking what references it, and note what else must change.

## Ideas discussed, not built

- **Boss essences (parked for now).** The plan was:
  - One essence per boss: Molten Core, Stardust Fragment, Wandering Soul, Frozen Heart, Storm Shard, Venom Gland.
  - Drops: 60% per boss kill, 2% per minion.
  - Recipe: 6 essences + 2 themed items + 1 netherite ingot (`ETE / ENE / ETE`), about 10 kills per weapon. The crafting grid takes one item per slot, so a "12 essences" recipe isn't possible.
  - The essences would need textures and a pack re-upload.
  - The recipes would be generated but disabled with `#`.
- **Other suggestions not yet requested:** bonus damage against bosses or Forsaken mobs, weapon upgrades, rarity labels or auto stat lines in lore, and a glow on rare dropped items.

## Tooling gotchas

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

Paper registers `femitems:femitems`, `femitems:femi` and `femitems:femjukebox` next to the plain commands; they aren't wanted. `registerCommands()` removes them from the Brigadier root right after registering (`removeRootCommands`: Paper's `CommandNode.removeCommand` via reflection when present, else the private `children`/`literals` maps; failure only logs). `/femi` is kept as the short alias. Live check right after the info panel: the three namespaced labels answer `command.unknown.command`.

## Smithing recipes and set bonuses (2.13.0)

- **`type: smithing`** (`SmithingRecipeDefinition`): `template` / `base` / `addition` (`none` or blank = empty slot; `base` required) → `SmithingTransformRecipe(..., copyDataComponents = true)`, so the base keeps enchantments, damage, trim and repair cost while the result's components (model, name, stats, PDC id) go on top.
- **Smithing guard** (`CustomItemService.onPrepareSmithing`): vanilla transforms never take custom items (before 2.13.0 a custom diamond item could be netherite-upgraded and keep its custom id); trims block custom items only in the template/mineral slots; FemItems recipes reject a custom item in a slot whose choice is a plain `MaterialChoice` (no re-upgrading a Reinforced piece). Crafting recipes still have that last gap (a vanilla ingredient letter accepts a custom item of that material); not fixed yet.
- **`sets:`** in content-pack yml (`SetBonusDefinition`: `name`, `pieces` ≥ 2 armour items, one per slot, cross-pack allowed, `effects` {effect: level 1-10}, `attributes` without slot). `SetBonusService`: checks on `EntityEquipmentChangedEvent` (armour slots), join, post-respawn, reload (`refreshOnline`); effects infinite/ambient/no particles, re-added after milk/totem/`effect clear` (`EntityPotionEffectEvent`, next tick); attributes are transient modifiers `femitems:set/<ns>/<set>/<i>`, added only when missing (removing max_health would clamp health); removed on quit; stale effects from a crash are removed on join by signature (infinite + ambient + no particles + same level). One bonus at a time, first match wins. Action bar `items.set-bonus-on/off`. `/femitems stats` shows `set_bonus_players`.
- Live steps C18 (smithing upgrade keeps Protection IV; re-upgrade and vanilla netherite upgrade of a custom item give no result) and C19 (set bonus on/off, cleared effect comes back, reload applies new numbers). The fake client now logs action bar texts into the chat log and effect removals into `removedEffects`.
- **Reinforced Platinum content (2026-11-29):** 4 Reinforced Platinum pieces + a `reinforced_platinum` set (+2 hearts, no effects; chosen over Regeneration), all in the one merged `items.yml`, and 4 smithing recipes (netherite piece + one `custom:platinum_ingot`, no template; plain Platinum perk lines). Stats: armour 4/9/8/4, toughness 4, KB 0.15, durability 610/890/835/720, +5 hearts across pieces. Reuses Platinum textures/equipment, but the pack still needs a rebuild + upload (new item models).
- "Unknown recipe" console lines were reported (exact text not seen yet). Likely cause: vanilla's recipe book: player data still lists `femitems:` recipes that were removed (the disabled Platinum recipes). Harmless, and logged once per player (vanilla drops them from the player's data).
- **`hide-attributes: true`** (item option, 2.13.0): sets `tooltip_display` to hide `attribute_modifiers`, for items whose lore lists their stats (the Reinforced pieces: lore starts with "N Armor · N Toughness"; knockback resistance 0.15 isn't listed). The boss weapons' lore doesn't repeat stats, so they keep the vanilla lines. Live C18 asserts the smithing result carries the hidden tooltip.

## Platinum upgrade chain (2.14.0)

- **Design (2026-11-29):** netherite gear + `custom:platinum_ingot` in a smithing table (no template) → Platinum gear; 1 Platinum Ingot + 1 Netherite Ingot (shapeless crafting) → `custom:reinforced_platinum_ingot`; Platinum gear + Reinforced Platinum Ingot in a smithing table → Reinforced Platinum gear. That covers all 9 pieces (5 tools + 4 armour). The old crafting-table recipes for Platinum gear are gone.
- **Code:** a smithing recipe with a **custom base** registers the base as a `MaterialChoice` of the base's material, and `CustomItemService.onPrepareSmithing` checks the custom id (`smithingBases`: recipe key → id, set in `replaceRegisteredRecipes`). Before this, the base was an `ExactChoice`, so an enchanted, worn or renamed Platinum piece never matched. Template and addition stay `ExactChoice`. So two recipes with the same base material must differ in their addition, or vanilla picks the first match and the guard blocks it. Live C18 now also upgrades an enchanted custom Forged Helmet + a diamond → Masterwork Helmet, and checks that a plain netherite helmet gives nothing.
- **Content on the test server** (`test-server/paper/plugins/FemItems`):
  - Platinum gear is now `NETHERITE_*` underneath, so it is fireproof and keeps netherite stats. Tools have 2200 durability; armour keeps its own numbers plus `knockback_resistance: 0.1`.
  - New items: `reinforced_platinum_ingot` (reuses the platinum ingot texture) and Reinforced sword, pickaxe, axe, shovel and hoe. These reuse the Platinum textures and have 2600 durability, +1 attack damage over netherite, and `mining_efficiency: 5` (like Efficiency II) on the diggers.
  - The default `config.yml` ships the same 28 Platinum recipes, commented out.
- The live server's pack needs a rebuild and upload to FemItems-pack, because of the new item models.
- In a vanilla smithing table, the base slot only accepts items that are a base in some recipe. That's why "platinum ingot + netherite ingot" only fit in the addition slot: that combination is a crafting recipe.

## Armour sets: Tidecaller, Berserker, Bulwark (2.14.0, content only)

- The brief: pieces or sets with small perks, nothing overpowered, and full-set bonuses with a trade-off. These three were picked from the suggestions. Everything is in the test server's `items.yml` (12 items + 3 `sets:`) and `config.yml` (12 shaped recipes). The default `config.yml` has the same recipes, commented out.
  - **Tidecaller** (iron underneath, iron stats): helmet `oxygen_bonus 1`, boots `water_movement_efficiency 0.33`. Set: Water Breathing, `submerged_mining_speed 0.8`, `water_movement_efficiency 0.33`. Recipe: prismarine shards + iron, a nautilus shell in the chestplate.
  - **Berserker** (leather underneath, 2/4/3/1 armour, chainmail durability). Set: +1 `attack_damage`, +10% `attack_speed`, `max_health -4`. Recipe: leather + iron, blaze powder in the chestplate.
  - **Bulwark** (iron underneath, iron armour + 1 toughness each, a bit more durability). Set: +4 armour, +0.2 knockback resistance, −10% movement speed. Recipe: iron + obsidian, a shield in the chestplate.
- **Textures:** 16×16 placeholder icons (original pixel art), drawn by a script into `contents/custom/textures/item/<set>_<piece>.png`. There is no `equipment:`, so worn they look like the base material (iron or undyed leather). Real art can replace the same files, plus `equipment:` layers.

## Equip sounds and captions (2.15.0)

- **The bug:** a custom armour piece with `equipment:` got a new equippable component, and that plays `item.armor.equip_generic` (caption "Gear equips", very quiet).
- **The fix:** `build()` now sets the equip sound to the equipment's `sound`, else the base material's own (`Material.getDefaultData(EQUIPPABLE).equipSound()`).
- **New equipment options:**
  - `sound:` accepts a shorthand (leather, chain, iron, gold, diamond, netherite, turtle, elytra, copper, generic) or a sound key.
  - `caption:` makes `ResourcePackBuilder` write `assets/<ns>/sounds.json` (event `item.armor.equip.<key>`, an `"type":"event"` entry pointing at the chosen sound, subtitle `subtitles.<ns>.item.armor.equip.<key>`) and `assets/<ns>/lang/en_us.json`. Paper's `equipSound(Key)` makes a direct holder for the unregistered key.
  - A `resourcepack/include/assets/<ns>/sounds.json` in the same namespace would now clash (reported as an error).
- **Refresh:** `CustomItemService.BUILD_REVISION` (now 2) is part of the fingerprint, so existing copies of every custom item refresh once and pick up the sound. Bump it whenever `build()` changes output for the same definition.
- **Test server:** `equipment.platinum` has `sound: netherite`, `caption: "Platinum armor clanks"` (Platinum + Reinforced). The live pack needs a rebuild + upload for the caption to show.
- **Tests:** CustomItemsTest has 3 new tests. In live C1 the ruby equipment has sound + caption, and the pack zip must contain the sounds.json and lang file. In C19, FakeGuest (7 blocks away) hears `livetest:item.armor.equip.ruby` when FakeOp puts the Forged Helmet on. The wearer's own client plays it locally, so the server may not send it to them.

## Anvil repairs: `repair-with` (2.16.0)

- **Item option** `repair-with:` takes a custom id (`custom:platinum_ingot`, checked after every pack loads) or a vanilla material (stored as `minecraft:<name>`). The built stack drops the `repairable` component, so the material's own repair item (netherite ingots for Platinum) no longer works.
- **`AnvilRepairService`** (`PrepareAnvilEvent`, HIGH):
  - When the right slot matches `repair-with`, it computes a vanilla-style repair: a quarter of max damage per item, 1 level each, plus 1 for a rename. Cost = both items' prior work + levels, and new prior work = max × 2 + 1. It sets `repairCost` and `repairItemCountCost`. At or above `maximumRepairCost` it shows "Too Expensive!" (creative is exempt).
  - It also blocks combining a custom item with a different item of the same material, including plain vanilla items. That closes the old "repair a Reinforced helmet with a netherite helmet" gap. Two copies of the same custom id still combine the vanilla way.
- **Test server:** the 9 Platinum pieces repair with `custom:platinum_ingot`, the 9 Reinforced pieces with `custom:reinforced_platinum_ingot`.
- **Tests:** CustomItemsTest has 2 new tests. Live C20: a test-only Ruby Dagger (`repair-with: ruby`) is worn down by hitting a pig. In an anvil, a diamond gives no result, a plain diamond sword gives no result, and a ruby gives a fully repaired dagger. (Moving worn armour into the hotbar was unreliable in the fake client: right-click swaps and inventory clicks both failed.)
- Same version, content only: Platinum items have `category: Platinum`; Reinforced armour lore names its 15% knockback resistance; Berserker attack speed uses `multiply_total` (a true 10%).

## Vanilla look: no texture, `trim:`, `color:`, `glow:` (2.17.0)

- **The idea:** the special sets are side options or kit material, and Platinum and netherite stay the main progression. So they use vanilla icons instead of custom art, with trims, glow and Berserker dye.
- **`texture:` is optional.** Without it there's no `item_model`, so the vanilla icon and model show trims and dye, and `ResourcePackBuilder` skips the item.
- **New item options:**
  - `trim: { pattern, material }` is armour only. It's checked against the registries (injectable `trimPatternExists` / `trimMaterialExists`) and set via `ArmorMeta.trim`. `onPrepareSmithing` blocks trim recipes on items with a fixed trim.
  - `color: "#rrggbb"` is leather (and wolf armour) only, set via `LeatherArmorMeta`.
  - `glow: true` sets `enchantment_glint_override`.
- **Test server sets:** the 16 pieces have no texture and `glow: true`.

  | Set | Trim | Extra |
  |---|---|---|
  | Tidecaller | tide/lapis | |
  | Berserker | rib/quartz | dyed `#7a1212` |
  | Bulwark | ward/gold | |
  | Windrunner | flow/quartz | |

  The placeholder icons were moved out of the pack.
- **Tests:**
  - 2 new CustomItemsTest tests.
  - Live C21: a no-texture Tide Helmet arrives with `trim` and `enchantment_glint_override` and no `item_model`.
  - C20 now waits for the dagger to show damage and sends the anvil name box (`FakePlayerClient.typeAnvilName`). Without it, vanilla offers a "remove custom name" result.

## Drops for ordinary mobs with farm safeguards (2.18.0)

- **Rules without `entity-tag`** need a specific `entity`. They match every mob of that type, but only when no tagged rule matched (`onMobDeath`: tagged matches win), so FemMobs mobs keep their own drops.
- **Safeguards** (`MobRule`): `player-kill-only`, `ignore-spawners` (SPAWNER, TRIAL_SPAWNER), `min-player-damage` (a share of max health) and `max-per-hour`.
  - Defaults for untagged rules: true, true, 0.5, 20. For tagged rules they're off unless set.
  - Player damage is summed in the mob's PDC (`femitems:player_damage`) by `onPlayerDamagesMob` (MONITOR, melee and player projectiles, capped at the remaining health).
  - `HourlyLimiter` (in memory) counts kills that actually rolled drops, per player per rule.
  - `/femitems debug` logs the skipped rules with the reason.
- **New drop option** `potion:` (a PotionType name) for potions and tipped arrows.
- The 12 suggested vanilla drops are active on the test server and commented out in the default config.

  | Mob | Drop |
  |---|---|
  | Drowned | nautilus shell 3% |
  | Guardian | prismarine shards 25% |
  | Zombie | leather 8% |
  | Husk | sand 15% |
  | Skeleton | bone meal 10% |
  | Spider | cobweb 3% |
  | Creeper | 12 classic discs, ~1% total |
  | Enderman | eye of ender 1% |
  | Witch | healing, swiftness or fire resistance potion, ~5% total |
  | Pillager | emeralds 10% |
  | Rabbit | rabbit's foot 10% |
  | Phantom | membrane 15% |

- **Anvil fix in the same version:** on Paper 26.3 the anvil writes its own result after `PrepareAnvilEvent`. `AnvilRepairService` now applies its outcome in the event and again one tick later on the viewer's scheduler (found with a temporary debug log; the log is removed).
- **Tests:**
  - ConfigParserTest has 3 new tests (vanilla rule defaults, bad values, the limiter).
  - Live C22, with a plain pig rule set to `max-per-hour: 1`:
    - a kill by a command gives nothing;
    - `/damage` 9 then a player hit gives nothing;
    - a real fight gives the diamond;
    - a second fight gives nothing.
- **Also 2.18.0:** recipe results and drops render `name`/`lore` like custom items (`CustomItemService.legacy`: MiniMessage when a tag is present, else `&` codes, never italic). Before, lore without a colour showed in vanilla's purple.
  - The test server's 8 default recipe items (Soulpiercer, Emberblade, Warlord's Axe, Aegis, Prospector's Pick, Cloudstep Boots, Wayfarer's Saddle, Heartwood Bow) got gradient names and grey two-line lore.
  - Crafted copies players already own keep their old look, because recipe results aren't custom items and don't refresh.
- **Anvil, final cause:** the server always blocked correctly. Debug logs showed result slot 2 empty after the event and on the next tick.
  - The failing live check came from `FakePlayerClient`, which skipped empty slots in `ClientboundContainerSetContentPacket`. It now records them as `SlotUpdate(item = null)`.
  - `AnvilRepairService` still re-applies its outcome one tick later and calls `player.updateInventory()`. Paper sends the whole anvil, with vanilla's result, before the event (`createResult` → `sendAllDataToRemote`), so a real client could briefly show a result it can't take.
- **Flaky J9 jukebox placement (Paper):** a stray pickup can take hotbar 0. The step now selects whichever hotbar slot the jukebox landed in.
- **Green:** 97 unit tests plus live Paper and Folia, 2.18.0 (2026-11-29).

## Crafted Gear as custom items, craft guard, saddle slot (2.19.0)

- **The 8 default recipe items are custom items** on the test server (`category: Crafted Gear`, vanilla look, no texture). Ids: `custom:soulpiercer`, `emberblade`, `warlords_axe`, `aegis`, `prospectors_pick`, `cloudstep_boots`, `wayfarers_saddle`, `heartwood_bow`.
  - Each has a gradient name, 2-line grey lore, and stronger enchants than before; the old ones were poor value.

  | Item | Enchants | Extras |
  |---|---|---|
  | Soulpiercer | Power III, Punch I, Unbreaking II | 576 durability |
  | Emberblade | Fire Aspect II | 7 damage, flame on-hit |
  | Warlord's Axe | Sharpness III, Unbreaking II | 15% chance of Slowness I for 2 s |
  | Aegis | Unbreaking III | 504 durability, +0.1 knockback resistance in hand |
  | Prospector's Pick | Efficiency III, Fortune I, Unbreaking I | |
  | Cloudstep Boots | Feather Falling III | safe fall +2 |
  | Wayfarer's Saddle | none (glow) | mount +10% speed via the `saddle` slot group |
  | Heartwood Bow | Power II, Unbreaking III | 768 durability |

  - The recipes were redone (see the test server `config.yml`), and their results are now `item: custom:<id>`.
  - Copies crafted before this stay plain vanilla items, because they never were custom items.
  - The repo's default `config.yml` still ships the old 8 recipes (main's content), on purpose.
- **Craft guard:** `onPrepareCraft` now also covers FemItems recipes. A custom item in the grid is only allowed where the recipe has an `ExactChoice` for that custom item, so a recipe wanting a plain bow won't eat a Soulpiercer. This closes the "Crafting recipes still have that last gap" note from 2.13.0. Live C23: a paper → nether star recipe refuses a ruby (paper underneath) and accepts plain paper.
- **`saddle` added to `SLOT_GROUPS`:** attributes on a saddle apply to the animal wearing it.
- **Vanilla 26.3 has its own saddle recipe** (3 leather, 1 iron), so the Wayfarer's Saddle now upgrades a saddle instead of making one.
- **Checking the real content files:** a one-off JUnit test loading the test server's `items.yml` and `config.yml` through `ContentPackLoader` and `ConfigParser` was a quick pre-check (deleted after). A permanent "real content" test isn't wanted.

## Toned-down Crafted Gear and `prior-work` (2.20.0)

- **The Crafted Gear was too strong for its cost.** New values on the test server:

  | Item | Now |
  |---|---|
  | Soulpiercer | Power III, Unbreaking II |
  | Emberblade | iron damage, Fire Aspect I, flames kept |
  | Warlord's Axe | Sharpness II, Unbreaking II, slow kept |
  | Prospector's Pick | Efficiency II, Fortune I |
  | Cloudstep Boots | Feather Falling II, safe fall +2 |
  | Heartwood Bow | Power I, Unbreaking III |
  | Aegis | unchanged |
  | Wayfarer's Saddle | unchanged (+10% mount speed) |

- **Item option `prior-work: N`** (0 to 5) sets the anvil repair cost to 2^N - 1, so further enchanting costs more. All 8 Crafted Gear items have `prior-work: 2`.
- **Tests:** CustomItemsTest covers parsing and errors. Live C21: the Tide Helmet has `prior-work: 2` and must arrive with repair cost 3.

## Armor Sets in the GUI, Reinforced glow (2.21.0)

- **`/femitems gui` main menu:**
  - Categories made only of set pieces are hidden (`ItemCategories.withoutSetOnly`); Tidecaller, Berserker, Bulwark and Windrunner have no tab of their own now.
  - One **Armor Sets** entry is added after the categories.
- **The Armor Sets menu** (`openSets`) shows one row per set, five per page:
  - an info icon: the set's chest piece, glowing, named after the set, with "Full set bonus:" and an automatic description from `ItemCategories.describeBonus`. That description gives effects with roman levels, `max_health` in hearts, multipliers and knockback resistance as %, and other values as +N.
  - then the pieces, helmet to boots.
  - For `femitems.give` holders, clicking the info icon gives the whole set (`TakeSet`) and clicking a piece gives that piece.
- **Reinforced Platinum category kept:** it also holds the tools and the ingot.
- **Test server:** the 9 Reinforced Platinum pieces and the Reinforced ingot have `glow: true`.
- **Tests:**
  - A CustomItemsTest test covers the filtering and the bonus wording.
  - Live C21b opens the gui, finds "Armor Sets", checks the Forged row (info, helmet, boots), and clicks the info icon to get both pieces.
- **C18 smithing step:** it finds items by asking the server (`execute if items entity @s hotbar.N <item>`, using `[minecraft:custom_data]` or `[!minecraft:custom_data]` to tell custom from plain) instead of assuming hotbar positions; the earlier put-back clicks could leave gaps. Green: 98 unit tests plus live Paper and Folia, 2.21.0.

## Sets inside their own category, Platinum set bonus (2.22.0)

- **Problem:** Reinforced armour showed in both its tab and Armor Sets, and normal Platinum armour nowhere as a set.
- **New rule** (`ItemCategories.setHomes`): a set is listed inside the category that holds all its pieces when that category also has other items (Platinum, Reinforced Platinum). Otherwise it goes under **Armor Sets** (Tidecaller, Berserker, Bulwark, Windrunner).
- **Category pages:** their sets come first as set rows (shared `setRow`: info icon plus the pieces, at most 4 rows), then the other items. `categoryPageCount` / `categoryPage` page the rest (page 0 has 45 − 9 × rows slots).
- **The Armor Sets entry** only appears when some set has no category home.
- **Test server:** new `sets: platinum` gives +1 heart (`max_health: 2`) for the 4 normal Platinum pieces. That sits between netherite (no bonus) and Reinforced (+5 hearts from the pieces, +2 from the set). A mixed Platinum/Reinforced outfit gives no set bonus.
- **Tests:**
  - CustomItemsTest has new tests for `setHomes` and the paging.
  - Live: the Forged test set got `category: Forged` (set pieces only), so C21b still exercises the Armor Sets menu.
- **Flaky aura step (Paper):** a right-click sent while the reload's item refresh lands can go unseen; the "Nothing in range" check retries up to 3 times (no cooldown starts on that message). Green: 99 unit tests plus live Paper and Folia, 2.22.0.

## Boss armour sets, set extras, `replaces:`, fixes (2.23.0)

- **Set options** (`sets:` in a content pack; parsed in `CustomItems.kt`, run by `SetBonusService`):
  - `immune-to: [effect, ..., freezing]`: cancels `EntityPotionEffectEvent` ADDED/CHANGED for those effects (any cause, plugins included), removes them when the set goes on. `freezing`: FREEZE damage cancelled, and a per-player task on the player's scheduler (every 2 ticks) resets freeze ticks. An immunity may not repeat one of the set's own `effects`.
  - `when-hit:` (chance, effect/level ≤3/duration ≤10, fire ≤8, damage ≤4 as THORNS from the wearer, lightning flash, particle, sound): melee `ENTITY_ATTACK` on the wearer; applied next tick on the attacker's scheduler, so it never chains (thorns isn't ENTITY_ATTACK).
  - `heal-on-kill: N` (0.5–10 health): on `EntityDeathEvent`, on the killer's scheduler.
  - `with-weapon: { item, attributes }`: transient modifiers `femitems:set/<ns>/<set>/weapon/<i>` while the set is worn and that item is in the main hand (`EntityEquipmentChangedEvent` HAND).
  - `/femitems stats` has `set_extras` (weapon bonuses plus thaw tasks); both clear on quit/death.
  - GUI `describeBonus` lists them ("Immune to Poison, Freezing", "Attackers get 20%: Slowness for 2s", "Heal 1 heart per kill", "With Frost Axe: +1 Attack Damage").
- **Item option `replaces:`** (list of `{ name, lore }`, lore required against anvil forgeries): a plain item of the same material whose plain-text name and lore match becomes the custom item in `CustomItemService.refreshed()` (so on join, reload, held, pickup, inventory close). Keeps amount, damage, higher repair cost, max of each enchantment, foreign PDC. Adding the field changed every definition's fingerprint, so all custom items refresh once.
- **The "unknown recipe" lines** were vanilla's `Tried to load unrecognized recipe: ResourceKey[minecraft:recipe / femitems:...] removed now.` (ERROR, on join, for recipes renamed/removed since the player's last visit; vanilla drops them from the player data right then). `RecipeLogFilter` (log4j-core 2.26.0 `provided`, root LoggerConfig filter, removed on disable) hides only `femitems:` ones.
- **Anvil:** Paper 26.3's `AnvilMenu.createResult` sets vanilla's result and calls `sendAllDataToRemote()` *before* `PrepareAnvilEvent` (fired from `slotsChanged` → `callPrepareResultEvent`, checked with javap). `AnvilRepairService` now writes its result into slot 2 and calls `player.updateInventory()` inside the event, so the correction arrives in the same flush; the next-tick re-apply stays.
- **Test server content:**
  - Six boss sets, 24 pieces with no texture, glowing, trimmed like the boss's own outfit, soulbound, announced, `repair-with: minecraft:netherite_ingot`, netherite durability, `category: <Set>` (so they show under Armor Sets):

    | Set | Boss | Base | Armour | Bonus | Trade-off | Weapon bonus |
    |---|---|---|---|---|---|---|
    | Magmaforged | Molten Warden | leather #3b2622, rib/gold | 3/8/6/3, T3 | Fire Resistance, 50% explosion KB res, attackers 20% fire 3 s | 5% slower | Molten Mace +1 dmg |
    | Voidwoven | Cosmic Wraith | leather #2a0a4a, spire/amethyst | 3/6/5/2, T3 | Night Vision, gravity −20%, safe fall +4, immune Blindness | lower armour | Cosmic Sword +10% speed |
    | Gravebound | Hollow Reaper | leather #141414, silence/netherite | 3/8/6/3, T3 | heal 1 heart per kill, sneak +30%, immune Wither | −2 hearts | Reaper's Scythe +1 dmg |
    | Jarlsplate | Frost Jarl | iron, ward/diamond | 3/8/6/3, T3 | +0.3 KB res, immune freezing, attackers 20% Slowness 2 s, Frost Walker I boots | burns 50% longer | Frost Axe +1 dmg |
    | Stormcaller | Storm Ronin | chainmail, bolt/copper | 3/7/5/2, T0 | +15% attack speed, +0.5 reach, attackers 15% 2 dmg + sparks | no toughness | Storm Katana +10% move |
    | Venomweave | Venom Stalker | leather #1f4d1f, eye/emerald | 2/5/4/2, T2 | sneak +40%, fall damage −30%, immune Poison, attackers 20% Poison 3 s | lowest armour | Poison Dagger +10% speed |

  - Drops: each boss rule drops each of its 4 pieces at 6% (2.24.1; 4% in 2.23.0, 12% in 2.23.1 felt far too generous: 40% of kills gave a piece). At 6%: a piece on 22% of kills, 2+ pieces 2%, a full set about 34 kills. Nuggets: see the 2.26.1 section.
  - Crafted Gear (7 items; Heartwood Bow isn't a custom item on the test server) has `replaces:` with main's old recipe look (the live server's), e.g. `{ name: "&5Soulpiercer Bow", lore: ["A bow attuned to lost souls."] }`. Copies crafted on the test server during 2.18.0 testing had other texts and are not matched.
  - Nothing was given a texture, so the pack doesn't change for these.
- **Boss drops into the inventory?** FemMobs' `boss-loot` (top-damage by default) already reserves all boss drops for one player, but on the ground (glowing, owner-only for 60 s). Sending them straight into the winner's inventory would be a FemMobs change (`BossLoot.kt`); not done yet.
- **Tests:** CustomItemsTest +4 (set options, their errors, GUI wording, `replaces`), `RecipeLogFilterTest`. Live C24 (Hunter test set): Poison and freeze damage don't land, FakeGuest punching FakeOp gets Slowness II, a kill heals 4 at once, Ruby Dagger attack damage 10 with the set / 7 without, an old-look bow becomes `livetest:relic_bow` when held and a name-only one doesn't.
- **GUI (same version), reworked because the set rows were confusing:**
  - Main menu: a gray glass pane border, entries in the inner slots (`innerSlots`, 7 per row, from slot 10). Weapons and Tools always have an entry (`withFixedEntries`; empty ones show an iron sword / pickaxe and open an empty page). Category icons say how many items and armour sets they hold.
  - Category pages and Armor Sets: each set is one icon (its chest piece, glowing, set name, bonus lore, "Click to see the set"), first; the other items start on the next fresh row (`categoryLayout`, `Cell.SetIcon` / `Cell.Item`, paged by 45; bottom row is gray panes plus Back / Previous / Next).
  - Set page (`openSet`, black panes): helmet 11, chestplate 20, leggings 29, boots 38, the set's `with-weapon` items in the same category at 21/22 (`rowWeapons`; not listed again in the category), a nether star with the bonus at 24, "Take the whole set" at 33 (give permission), Back at 45 to the page it was opened from (`Action.OpenSet(setId, back)`).
  - Test server: the 6 boss weapons and 24 boss pieces have `category: Boss Loot` (6 set icons, each page with its weapon). The live server's styled weapons use `category: Boss Weapons`; change that to `Boss Loot` when the boss armour goes live.
  - Menu icons (category, Armor Sets, set icons) are copies of a custom item with a `tooltip_display` hiding every component except name/lore (`hideVanillaTooltip`, plus prototype attributes/enchantments/dye/trim), so only the picture, name and count show (2.23.1). Item cells inside a category keep their full tooltip.
  - Live C9 checks the border offset and that the empty Tools entry opens; C21b checks the Armor Sets icon, the Forged page slots and Take, Back, and that the Hunter Gear tab shows only the set icon while its page has the Ruby Dagger at 21.

## Creeper discs and the hourly limit (2.23.2)

- Players got custom-looking discs from creepers: `jukebox/resource-pack-discs.yml` maps vanilla `MUSIC_DISC_PIGSTEP`, `WARD`, `STAL` and `RELIC` to the custom mixtape tracks, and the pack retextures them, so a plain vanilla Stal/Ward *is* the custom disc. The `vanilla_creeper` rule (test server and the commented default) now drops only the other 10 classic discs at 0.1% each (about 1% total). Vanilla's own sources (a skeleton killing a creeper, structure chests: Pigstep in bastions, Relic in trail ruins) still exist; FemItems doesn't touch them.
- `max-per-hour` only gates the rule's own extra drops (`onMobDeath` adds to `event.drops`, never clears it), so vanilla drops and XP are never affected by the limit.

## `blocked-loot` (2.24.0)

- Top-level `blocked-loot: [MATERIAL, ...]` in config.yml (`ConfigParser.readBlockedLoot`; unknown names and a non-list are config errors). A `@Volatile` set in `FemItemsPlugin`, swapped on reload.
- Removed from: creeper deaths (`onMobDeath`, before the rules' own drops are added, so a configured drop of a blocked item still drops; only creepers, so items mobs picked up are never deleted), `LootGenerateEvent` (structure chests and chest minecarts, when first opened), and `BlockDropItemEvent` from `SUSPICIOUS_SAND`/`SUSPICIOUS_GRAVEL` (Paper 26.3's `BrushableBlockEntity.dropContent` fires it with the block still suspicious; checked with javap).
- Not covered: vanilla trial-chamber vaults (no Pigstep/Ward/Stal/Relic there), discs already in the world.
- Test server: `blocked-loot: [MUSIC_DISC_PIGSTEP, MUSIC_DISC_WARD, MUSIC_DISC_STAL, MUSIC_DISC_RELIC]` (the four the custom mixtape discs). Since 2.25.0 the default config has it active too, so a config without it gets a "blocked-loot is missing" line on reload.
- Tests: `ConfigParserTest` blocked-loot; live C25: a `spawn_bonus_chest` chest opened by FakeOp has a pickaxe but no stone/wooden axe, six killed creepers leave no gunpowder.
- Seen once in 2.24.1 (Paper): the jukebox suite's "Expected no entity in [x=2,y=-60,z=2 ...]" check failed (something in the way of the placement spot); the rerun passed with no change.

## Rollout config (2.25.0)

- The config is now ready to roll out. `src/main/resources/config.yml` = the test server's `config.yml`, except `resource-pack.mode: external` (url empty) and the boss weapon lines uncommented (12%). Heartwood Bow's recipe is gone (the test server dropped it; it isn't a custom item there).
- An existing server keeps its own `config.yml`: to roll out, copy the new default (or the test server's file) over the live one and put the live pack `url:` back.
- Tests: `ConfigParserTest` bundled-config test rewritten (28 rules, no skips with the pack's ids, skips without, 6%/12%, blocked-loot); live startup expects `28 mob rules and 0 recipes`; the join-unlock check moved to the soak test (Soak0 has `femitems:ruby_sword`).

## Gear balance (2.25.1, content only)

- Reinforced Platinum was far too strong (+7 hearts: +5 from the pieces and +2 from the set, about 2.4× netherite effective health) and the boss sets weaker yet harder to get.
- Test server `items.yml`:
  - Reinforced pieces no longer give `max_health`; only the set's +2 hearts. Their lores were updated to match.
  - Every boss set gets `max_health: 2` (+1 heart). Gravebound is -1 heart net (-2 + its own -2 trade-off... written as `max_health: -2`). The piece lores say "Full set: +1 heart, ...".
- config.yml (test server and default):
  - `reinforced_platinum_ingot_craft` = 2 Platinum Ingots + 1 Netherite Ingot.
  - Boss platinum: no ingot drop. Nuggets 15% per kill, 1–3 (2–4 from Champion and Hollow Reaper), so about 30 kills per ingot: slightly better odds than the boss loot, in small amounts (boss weapon 12%).

## Live item updates and Looting (2.26.0)

- `CustomItemService.refreshedDeep`: `refreshed` plus the custom items inside a shulker box (`BlockStateMeta` snapshot inventory) or bundle. `refreshAll` and pickup use it, so reload/join/close also update copies stored in shulkers and bundles in the inventory and ender chest. Worn armour and the off hand were already covered (PlayerInventory size 41).
- `ItemPerkService.onOpen`: an opened block container (`Container`, `DoubleChest`) or entity inventory (minecart, chest boat, donkey; not players) refreshes its contents. Menus have no such holder, so GUI icons (custom item copies) are never touched.
- Looting: `max-per-hour` only holds back the rule's own drops; vanilla drops, Looting's extra and XP always drop. Rule drops don't scale with Looting.
- Tests: live C13 gives a stale helmet (id only, no version) inside a shulker box (`/give`) and in a chest (`/setblock` NBT), then checks FakeOp's client gets "Ruby Helmet" for the shulker after reload and for the chest's slot 0 when opened. Folia has no `/item` or `/data`, so neither is used. C22 d) checks that porkchops still drop with a Looting III sword at the hourly limit.

## Boss armour worth it (2.26.1, content only)

- Boss armour should feel worth getting, more than the crafted sets (Tidecaller, Berserker, Bulwark, Windrunner), without touching Platinum's power. Before: Venomweave/Stormcaller/Voidwoven were below the crafted Bulwark and every boss set was below Platinum.
- Test server `items.yml`, armour per piece (helmet/chest/legs/boots), toughness per piece, effective health vs a 10 / 20 damage hit:
  - Magmaforged, Jarlsplate: 3/8/7/4, T3 → 110 / 79 (= Platinum). Gravebound the same → 90 / 64 (its -1 heart).
  - Voidwoven 3/8/6/3 T3 → 79 / 61. Stormcaller 3/8/6/3 T2 (had none; lore now says "less toughness") → 73 / 55. Venomweave 3/7/6/3 T2 → 65 / 50.
  - Durability on all 24 pieces = Platinum's 468/680/638/494. Lore stat lines updated.
  - Reference: netherite 71 / 56, Bulwark 54, Platinum 110 / 79, Reinforced 120 / 120.
- config.yml (both): platinum nuggets 15% at 3–6 (4–7 from Champion and Hollow Reaper). About 55 kills for Platinum armour, 160 for Reinforced, vs about 34 for a boss set at 6% per piece.
- Tests: `ConfigParserTest` checks the nugget amounts.

## Boss armour at netherite level (2.26.2, content only)

- Boss armour is better at about netherite's stats, with the set perks as the reward. This replaces the 2.26.1 armour numbers.
- All 24 pieces: 3/8/6/3 armour, netherite durability 407/592/555/481. Toughness 3 per piece (Magmaforged, Jarlsplate, Gravebound, Voidwoven) or 2 (Stormcaller, Venomweave; these two also have no knockback resistance). Lore stat lines match.
- Effective health vs a 10 / 20 damage hit, with the set's hearts: Magmaforged/Jarlsplate/Voidwoven 79 / 61, Stormcaller/Venomweave 73 / 55, Gravebound 64 / 50; netherite 71 / 56, Platinum 110 / 79.
- The nugget change from 2.26.1 (15%, 3–6) stands. A 25% chance was suggested to shorten the Platinum grind but not yet approved.
- 2.26.2's first live run failed on Folia at the Champion's Trophy step (no items at all); the rerun with no changes passed, so it's another flaky step.

## Hit effects only on mobs: `item-effects.affect-players` (2.27.0)

- Effects like poisoning an attacker should only apply to mobs, not players, with a toggle.
- New config.yml section `item-effects:` with `affect-players` (default `false`; must be true/false). `ConfigParser.readEffectsAffectPlayers` → `ParsedConfig.effectsAffectPlayers` → `LoadedContent` → `applyContent` sets `@Volatile effectsAffectPlayers` on `ItemPerkService` and `SetBonusService`.
- `effectLands(isPlayer, affectPlayers)` (ItemPerkService.kt) gates: weapon `on-hit` potion effect and fire on the target; set `when-hit` potion effect, fire and shock damage on the attacker. Particles, sound and the cosmetic lightning still play. On-hit heal and `heal-on-kill` are untouched (they heal the wearer).
- Added to the default config.yml and the test server's config.yml (after `blocked-loot`). README documents it.
- Tests: ConfigParserTest (default off, true/false, bad value, `effectLands`, bundled default is off). Live step 5 now expects 'item-effects' missing and 3 settings missing. Live C24: FakeGuest's punch on the Hunter set wearer lands but gives no Slowness with the setting off; after `affect-players: true` and a reload it gives Slowness II.

## Boss loot and Platinum take about as long (2.27.1, content + config)

- Platinum and boss loot have similar stats, so their drops should match; same for the boss weapons.
- Nuggets: 25% (was 15%) at 3–6, 4–7 from Champion and Hollow Reaper, in both config.yml files. About 1.1 nuggets per kill: a Platinum sword (9 nuggets) ≈ 8 kills, the same as a boss weapon at 12%; Platinum armour (36) ≈ 32 kills vs ≈ 34 for a boss set at 6% per piece; Reinforced ≈ 95 kills in total.
- Test server items.yml: the boss weapons were plain diamond (mace) items. Cosmic Sword, Storm Katana, Poison Dagger, Reaper's Scythe: `attack-damage: 8`, `max-durability: 2200`; Frost Axe: `attack-damage: 10`, 2200; Molten Mace: 2200 only (keeps the mace's damage and smash). That is the Platinum sword/axe (netherite damage, 2200 durability). Repairs unchanged (vanilla materials).
- (2.28.1: the test server's boss weapon drops are now active too.)
- Tests: ConfigParserTest checks 25% / 3–6 / 4–7.

## Blockbench models: `model-file:` (2.28.0)

- Blockbench support. Item option `model-file: <path>` = a Blockbench *Export Java Block/Item Model* `.json` in `contents/<ns>/models/` (subfolders ok, `.json` and a leading `models/` optional). Not with `texture:` or `model:`; a `.bbmodel` path gets a hint to export.
- `BlockbenchModel.convert(pack, item)` (Gson, from paper-api): the model must be a JSON object with `elements` or `parent`. Each `textures` entry: `#slot` refs and other namespaces kept; otherwise looked up (path as written, then file name) next to the model, in `models/`, in `textures/`; found → copied to `assets/<ns>/textures/item/models/<id>/<clean name>.png` (+ `.png.mcmeta`) and rewritten to `<ns>:item/models/<id>/<name>`. Not found: a path with `/` and no namespace is kept as vanilla; a bare name is an error. Everything else (display, elements, gui_light, texture_size) is kept.
- ContentPackLoader.validate runs the conversion on load so errors are reported then. `CustomItemDefinition.hasOwnModel` (texture or model-file) decides the `item_model` component. ResourcePackBuilder writes the item definition + converted model + textures.
- Worn armour can't be 3D (flat equipment layers only). README says a non-armour item with `slot: head` shows its model on the head; not checked in a real client.
- Tests: CustomItemsTest (conversion with spaces/capitals in names, mcmeta, vanilla and `#` refs kept, display kept; errors: both texture and model-file, model + model-file, missing file, .bbmodel, ../ path, bad JSON, non-model JSON, missing texture, `blockbench:` hint). Live C26: a `models.yml` Ruby Staff with `models/staffs/ruby_staff.json` + `Ruby Staff Tex.png`; after reload the built zip has the model (re-pointed texture, elements, display) and texture, and `/femitems give` gives a stick with `item_model` livetest:ruby_staff.

## Review fixes (2.28.1)

- Main was fast-forwarded to test-server at 2.28.0 (2026-12-02), followed by a bug review that fixed everything found.
- `HourlyLimiter`: per-key updates now go through `ConcurrentHashMap.compute`; entries with nothing in the last hour are dropped (in `tryTake` and by `prune()`, run every 10 minutes on the AsyncScheduler, cancelled in onDisable). `/femitems stats` shows `drop_limits`. Relogging does not reset a limit (entries are kept for the hour).
- `refreshedDeep(item, depth)` is recursive (bundles in bundles, up to 8 deep). Live C13 also gives a bundle in a bundle holding a stale helmet and waits for the "Ruby Helmet" update.
- config.yml (default and test server): the boss nugget comments said 15%; now 25%. The test server's boss weapon drops are active and its boss comment matches the default, so the two files differ only in `resource-pack.mode`.
- Test server items.yml: boss weapons now match the boss armour: gradient names in the set's colours, lore (stats line, two flavour lines, the with-weapon bonus, "Dropped by"), `glow`, `soulbound`, `announce`, `hide-attributes`, `repair-with: minecraft:netherite_ingot`, durability 2200; damage 8 (swords), 10 (Frost Axe), Molten Mace keeps the mace's.
- Not changed: Stormcaller and Venomweave have no knockback resistance (the light sets).

## Flaky live steps fixed (2.28.2, tests only)

- Champion's Trophy (Folia: no item ever arrived): the drops are now teleported to FakeOp every second until the trophy is received (`FakePlayerClient.receivedItemsSince`), instead of one tp 500 ms after the death log.
- Jukebox J9 (Paper: "Expected no entity in [x=2,y=-60,z=2...]"): the space is cleared up to 10 times until it stays empty, then asserted.
- Jukebox J11 (Paper: "Hold the disc you want to map"): new `holdItem(player, item)` waits for the paper to reach the hotbar and holds that slot before `/femjukebox map`.
- Smithing (Paper: "netherite upgrade template in container slot 32"): a console `give` can run before the player's put-back clicks, so the vanilla-upgrade check now finds each given item with `smithyHotbarSlot` (moved up) instead of assuming hotbar 1/3/4.

## Weapon hit effects (2.29.0)

- 2.28.2 was merged to main on 2026-12-04 (fast-forward). The test server's FemItems folder was reset the same day; items.yml/config.yml were rebuilt from backups into an update bundle for the main server.
- The boss weapons had no effects of their own ("Smash attack" is just the vanilla mace). Each now has an `on-hit` in the set's theme, plus a lore line: Molten Mace fire 20%, Cosmic Sword levitation 15%, Reaper's Scythe wither 20%, Frost Axe slowness II 20%, Storm Katana weakness 20% + lightning flash, Poison Dagger poison 25%.
- New on-hit options, only when the extra lands: `proc-particle`, `proc-particles` (1-60, default 20), `proc-sound`, `lightning` (strikeLightningEffect). Not shown against a protected player (affect-players off), unless heal happened.
- Live C14: the Ruby Sword's on-hit has proc-sound blaze.shoot + lightning; one full hit = one blaze.shoot and one LIGHTNING_BOLT spawn, the spam-click adds none.

## Player item browser (2.30.0)

- Main was at 2.29.0 and the FemItems `test-server` branch was deleted (2026-12-04); this work starts a fresh `test-server` from main.
- `/items` (alias `/customitems`, permission `femitems.items`, default true): the same ItemBrowser menus as `/femitems gui`, titled "Items", view only (no take actions, no ids). `ItemBrowser.Holder(staff)` carries the mode through every page; Take actions are ignored when not staff.
- `ItemSources.describe(recipes, mobRules, nameOf)` builds "How to get" lines (Crafting table / Smithing table: base + addition / Furnace: smelt X / Dropped by A, B, C and N more (25%)); computed on load, set on `itemBrowser.sources` in applyContent. Both menus show them.
- Live C9: staff ruby shows the smelting line; C9b FakeGuest runs `/items`, sees Items • Gems with How to get, no take hint, and a click gives nothing.

- 2.30.1: 2.30.0 was hot-reloaded on the main server with PlugMan; players got "unknown or incomplete command" for /items while ops could use it. PlugMan never registers paper-plugin.yml permission defaults, so `femitems.items` was unknown (= ops only). `/items` now uses `allowedUnlessDenied(isSet, has)`. Advise a full restart instead of PlugMan.

## Nicer item menus (2.31.0)

- Work is committed straight to main now (no test-server branch).
- Home: entries centred in rows of 7 (`ItemCategories.centredSlots`), bold coloured names, description, counts and "» Click to open"; players don't see empty tabs (staff keep Weapons/Tools).
- Tab pages (`openGrid`, shared by categories and Armor Sets): border in the tab's pane colour, header icon at slot 4, set rows then item rows centred in the 7x4 grid (`categoryLayout`), page counter at 49.
- items.yml `categories:` (`CategoryStyle`: icon, color, pane, description); listing order = menu order via `ItemCategories.ordered`. Custom icons are validated after all packs load.

- 2.32.0: `player-menu: false` (CustomItemDefinition.playerMenu, default true) keeps an item out of /items; ItemBrowser.shown(staff) filters before grouping. Set on stone_platinum_ore and deepslate_platinum_ore. Live: C9b reloads with it on the raw ruby and checks the Gems page shows only the ruby.

## More boss luck (2.32.1, content only)

- A player reported getting nothing from boss kills. FemMobs 2.1.12's `Boss loot: <boss> -> no custom drops` only means no FemItems custom item (`femitems:item` tag) rolled; vanilla drops (diamonds, copper) don't count, and the line didn't exist before 2.1.12. No plugin bug was found (FemItems adds drops at NORMAL, FemMobs takes them at HIGHEST; tags and names match). It was bad luck: about 51% of Forsaken boss kills gave no custom item, and the Dreadbound had none at all.
- The chances were raised (both config.yml files): platinum nuggets 50% at 4–6 on every Forsaken boss (the test server already had this since 12-04), boss armour 8% per piece (was 6%), boss weapons 15% (was 12%), and the Dreadbound now drops nuggets at 25%, 2–4 ("less than the normal bosses"). A kill with no custom item is now about 30%.

## Crafted textures, bows and shields (2.33.0)

- Textures for the 7 Crafted Gear items and the 4 crafted armour sets (Tidecaller, Berserker, Bulwark, Windrunner). Generated in Python by recolouring vanilla 26.3 textures (from the 26.3 client jar); the sets keep their trims baked into the icons and worn layers (the `trim:` lines stay, so the real trim draws over the same pixels). Scripts: `make_textures.py`, `make_armor.py` (not in this repo).
- Test server items.yml: `texture:` on all 23 items, `equipment:` tidecaller/berserker/bulwark/windrunner (layer-1 + layer-2) and cloudstep (layer-1, boots only). Wayfarer's Saddle has a new icon only (the saddle on a horse is a different texture FemItems doesn't generate).
- `ResourcePackBuilder`: a textured `BOW` with `<texture>_pulling_0..2` gets vanilla's using_item/use_duration definition (models parent `minecraft:item/bow`); some frames but not all is a load error. A textured `SHIELD` takes a 64x64 vanilla-layout sheet and gets a board + handle model in the shield model's own coordinates with the item definition's `scale [1,-1,-1]` transformation (as vanilla's), plus `<key>_blocking` with vanilla's blocking display. Not checked in a real client yet.
- Live: C2h adds a `livegear` pack (bow with frames, shield), checks the built zip and that FakeOp's given shield carries `livegear:aegis`, then removes it.

- Boss armour textures (6 sets, content only): same generator (`tools/make_armor.py ... boss`), vanilla base recoloured to the set colours with its trim baked in; leather overlay bits recoloured too. Test server items.yml has texture/equipment on all 24 pieces. Pushed to FemItems-pack and live since 2026-12-06 16:50 (sha1 4f298e2487dd4e49cde5aac0836c46b45c22d619 in server.properties; live backup plugins/FemItems/items-before-boss-textures.yml.bak). Live is only restarted when the owner asks.

- FemMobs 2.2.0 mob looks (FemMobs commit c36b7e9): femmobs content pack (34 hidden items: 3D masks, worn armour, weapons, bows with frames) in FemMobs tools/looks/femmobs, copied to test server and live plugins/FemItems/contents/femmobs. Live has FemMobs-2.2.0.jar (2.1.12 deleted). Pack with femmobs: committed locally in FemItems-pack (sha1 86e538b44b111518f0a005fede91278851b1279b) but NOT pushed: on the next approved restart, push it, wait for raw GitHub to serve it, set live server.properties sha1, set live FemMobs config `mob-looks.enabled: true` (the v35 upgrade keeps an existing value), then announce + restart.

## Recipes in /items (2.37.0)

- "Click for recipe" in the /items GUI. Items made by a FemItems recipe get "» Click to see the recipe" (players) or "Right-click: see the recipe" (staff with `femitems.give`, where a left click still takes). The recipe page (`ItemBrowser.openRecipe`, title "Recipe • <name>") shows the station on top (slot 4), a 3x3 crafting grid / furnace input (20) / smithing template-base-addition (19-21), an arrow and the result (25), Back (45) to the page it came from, and previous/next when several recipes make the item. A custom ingredient with its own recipe opens that one on a click.
- Pure layout: `RecipeLayout` (`inputs`, `byResult`, `seconds`), tested in `RecipeLayoutTest`. Recipes per result go through `LoadedContent.recipesByResult` → `itemBrowser.recipes` on reload.
- Live C9b: FakeGuest clicks the ruby in /items, sees the furnace, raw ruby at 20, ruby at 25, and Back returns to Items • Gems.

## New items, trophies and options (2.38.0)

- **The plan (2026-12-07):** craftable items in tiers, from basic (like the Prospector's Pick: a small head start) to special (Blink Shard: a real ability with a hard recipe); nothing too strong unless the recipe is really hard; no platinum in recipes. Existing Crafted Gear left as is (it already fits the tiers). Blossom set dropped.
- **Content** (test server `contents/custom/items.yml`; both config.yml files):
  - Basic: Harvester's Sickle (iron hoe, Fortune I, Unbreaking II), Excavator's Spade (iron shovel + copper block at a smithing table, Efficiency III, Unbreaking II), Angler's Lucky Rod (Luck of the Sea I, Lure I, Unbreaking II, +1 luck held).
  - Middle: Sunsteel Glaive (iron spear, +1 damage, 15% fire 3s), Thornwhip Crossbow (Quick Charge I, Unbreaking II, bolts 25% Poison I 3s), Deepdweller set (iron armour; set: Night Vision, +10% block_break_speed, -1 heart).
  - Special: Blink Shard (5-block dash, 30s, needs chorus fruit), Radiant Apple (enchanted golden apple + 4 gold blocks + 4 ghast tears; Absorption V 2min, Regen II 30s, Resistance + Fire Res 5min).
  - Boss loot: Champion's Greatsword (replaces the Champion's old vanilla "Champion's Blade" drop and its echo-shard "Champion's Trophy"; 15%; 10 dmg, 1.4 speed, +10% KB res held, 20% Weakness, War Cry right-click Strength I 5s/60s), Phoenix Feather (3% from cinder_thrall and ember_blaze; Regen II 5s/90s).
  - 7 boss trophies (Dreadbound isn't a boss: no boss section): `placeable: true`, `model-file: trophies/<boss>_trophy` (the FemMobs mask scaled 0.55 on a blackstone + gold stand, face north), category Trophies, drop `chance: 0.10, first-kill-chance: 1.0`.
  - Textures: `make_new_items.py` (not in this repo) (recolours vanilla 26.3), trophies `tools/make_trophies.py` (from FemMobs masks).
- **Code:** `consume-effects:` (replaces the food's CONSUMABLE effects; food only, `isFood` injectable), `placeable:` + `DecorationService` (ItemDisplay NONE transform at block centre + Interaction hitbox, linked by `femitems:decoration_link`; top face only; 24 per chunk; place = Lands BLOCK_PLACE, take = BLOCK_BREAK through `LandsProtection` by reflection, `dependencies.server.Lands` optional in paper-plugin.yml; display yaw = player yaw snapped to 45, which turns the model's north face to the player - not checked in a real client yet), ability `particle`/`sound`, on-hit through arrows/bolts (`femitems:shot_by` PDC set in EntityShootBowEvent; bows only fully drawn; heal on the shooter's scheduler), crossbow frames (`_pulling_0-2`, `_arrow`, `_firework`, all or none), spear `_in_hand`, fishing rod `_cast`, drop `first-kill-chance` + `FirstKillStore` (`first-kills.yml`, saved every 30 s and on disable; receiver = FemMobs' `femmobs:loot_winner` PDC on the boss, else the killer).
- **FemMobs 2.3.0:** marks `femmobs:loot_winner` at LOWEST on EntityDeathEvent; the Champion holds `custom:champion_greatsword` (config v36 upgrade changes `femmobs:champion_blade`); champion_blade removed from the femmobs content pack (test server copy updated).
- **Tests:** NewItemOptionsTest; live C27 (first-kill trophy then none, first-kills.yml, place/occupied/hit-to-take, Sun Apple Absorption III without Regeneration, ability sound, bow on-hit through an arrow).
- **Not done yet:** live server rollout (pack rebuild + push with the femmobs looks, both jars, content upload, `mob-looks.enabled: true`), checking the trophies' facing and the spear's charge attack in a real client.

## Trophy models fixed (2.38.1)

- The trophies showed as purple/black squares. The client log said `Unable to bake item model ... Multiple atlases used in model`: since 26.x block and item textures sit on separate atlases (`atlases/blocks.json` = `block/`, `items.json` = `item/`) and one item model may only use one. The stands use `minecraft:block/...`, but `BlockbenchModel` copied the mask texture to `textures/item/models/<id>/`.
- Fix: `BlockbenchModel` first sorts textures into own (in the pack) and kept (vanilla/other); when a kept one is `block/...` the own textures go to `textures/block/models/<id>/` instead. Kept `block/` + `item/` together is a load error ("mixes the two atlases"). Live C2 staff model now uses `minecraft:block/redstone_block` as particle.
- A reload does send a changed pack to online players: `CustomItemService.apply` re-sends on a changed sha1 in self-host, and external re-sends when the new upload verifies. The textures "not loading" was a server-list entry with resource packs disabled.

## Item auras, ability bursts, particles toggle (2.39.0, 2.40.0)

- The war cry needed visible particles, and every craftable item gets a slight effect besides its texture. Wax particles were too faint: the greatsword's ability is now `particle: crit, particles: 60` (abilities take `particles`, 1-100, default 30).
- New item option `aura:` (`{ particle, particles 1-10 = 2, every 0.5-10 s = 1 }` or `aura: end_rod`): faint particles around a player holding it (hands; armour only counts when worn). `AuraService`: one repeating task per player on their own scheduler (10 ticks); `Auras.active` merges the same particle (a full set shows once); invisible players and spectators show nothing.
- Test server items.yml: auras on the 14 Crafted Gear items (2 particles) and every piece of Tidecaller, Berserker, Bulwark, Windrunner, Deepdweller, Platinum and Reinforced Platinum (1 particle): soulpiercer soul, emberblade small_flame, warlords_axe crimson_spore, aegis end_rod, prospectors_pick wax_off, cloudstep_boots cloud, wayfarers_saddle happy_villager, harvesters_sickle composter, excavators_spade scrape, anglers_rod splash, sunsteel_glaive wax_on, thornwhip_crossbow item_slime, blink_shard reverse_portal, radiant_apple totem_of_undying; sets: dripping_water, dripping_lava, white_ash, small_gust, glow, firework, witch. Boss loot has no auras. The auras are on the items; they aren't craftable items themselves.
- 2.40.0: `/items particles` toggles, per player, whether they see item particles: auras, on-hit (normal + proc), ability `particle`, and set `when-hit` particles, all through `ItemParticles.spawn` (sent only to nearby players not in `ItemParticles.hidden`). Saved as `femitems:hide_auras` on the player's PDC, mirrored into the set on join. Sounds and the built-in area ability visuals (freeze, shockwave, ...) still show. Messages `items.particles-off` / `particles-on`.
- Tests: NewItemOptionsTest (aura parsing, `Auras.active`/`due`, ability particles); FakePlayerClient captures particle packets (`awaitParticle`); live C27 checks the END_ROD aura (3), the CRIT burst (60), and hide/show with `/items particles`. Live C19 and C27 needed 700 ms after console `clear` (race).
- Test server: PlugManX 3.2.1 (Modrinth, sha512 checked) is in `test-server\extra-plugins` so start.bat copies it. It's there so jar updates need no restart: copy the jar into `paper\plugins` (start.bat only copies on start), remove the old one, `/plugman reload FemItems` (Paper plugin reload is "experimental" per PlugManX). Content changes only need `/femitems reload`.
- **Not done yet:** everything from 2.38.0's list, plus the 2.39/2.40 items.yml changes (auras, war cry) on live.

## Custom items don't earn vanilla item advancements (2.41.0)

- Deepdweller (IRON_* base) gave "Suit Up". `AdvancementGuard` cancels `PlayerAdvancementCriterionGrantEvent` for item-type advancements (`RULES`: obtain_armor, shiny_gear, netherite_armor (all 4), obtain_netherite_hoe, elytra, iron_tools, upgrade_tools, mine_diamond, smelt_iron) when custom items are what complete it; a vanilla item still counts; no matching items at all = left alone (so `/advancement grant` works).
- config.yml `custom-items-count-for-advancements: false` (true = vanilla behaviour). Players who already got one keep it.
- Tests: AdvancementGuardTest; live C27 revokes Suit Up, gives livetest:tide_helmet (no advancement), then vanilla iron boots (advancement).

## Selected skins (2.42.0), aura trim, texture touch-ups (in review)

- 2.42.0: `SkinSelectionService`. `/femitems skin select|deselect <player> [skin]` and API `selectSkin/deselectSkin/selectedSkins`: saved on the player (PDC `femitems:selected_skins`); shown on whatever matching item sits in the skin's slot (elytra: chest; non-wearables: hands); marked `femitems:skin_auto`, not bound (isPersonal excludes it); stripped on click, drop, container open/close, armour stand/frame/shelf, quit, death; a 10-tick per-player check re-applies. The server's cosmetic plugin will call it. Live C2k: equip by right-click (console and player `item replace` don't apply on Folia), swap elytras, drop, deselect.
- Test server items.yml: auras kept only on soulpiercer, emberblade, warlords_axe, sunsteel_glaive, thornwhip_crossbow, blink_shard (36 removed).
- Texture touch-ups for the crafted gear, the sets and the boss sets' worn layers were reviewed item by item before being applied (see below).

## held-scale (2.43.0), aimed blink (2.44.0), live rollout staged (2026-12-08)

- 2.43.0 `held-scale: 1-2` (HeldScale in ResourcePackBuilder: vanilla handheld/generated hand poses scaled, translation corrected so texture pixel (2,13) stays put; left-hand poses are mirrored by the client). Champion's Greatsword has `held-scale: 1.25` (test server line is commented out until the test server runs 2.43+; the deploy copy has it on).
- 2.44.0 teleport ability = blink where you look: ray to the first solid block within distance, land on top (x/z clamped 0.3 inside), max 3 up, not via a DOWN face, needs room; else the old horizontal dash. Blink Shard lore now "blink where you look, up to 5 blocks". Test server still runs 2.42.0 (jar not swapped: console input was refused by the permission check).
- Texture touch-ups approved and copied into test server contents/custom/textures (item + armor). The test server needs a `/femitems reload` to pick them up.
- **Live rollout (no restart: replace jars, edit config, `plm reload`):** live had femitems-2.37.0, FemMobs-2.2.1. Live items.yml == pre-2.38 backup; live config.yml == test config except `mode: external` + `url:` lines (merge done in-browser: test config with those two lines). Staged: femitems-2.44.0.jar, FemMobs-2.3.0.jar (== test server), custom.zip (test custom + held-scale on), femmobs.zip (== FemMobs repo tools/looks/femmobs), femitems-config-new.yml, femitems-items.zip (sha1 0f1216831d2ce2db3415ce684896075ad9628924; custom+femmobs generated, assets/minecraft music copied from the current pack; femmobs part byte-identical to the old pack except champion_blade removed). Already on the live server root: custom.zip (old lore, re-upload) and femitems-config-new.yml.
- FemItems-pack: c016a23 pushed a 2.43 pack, then 8def6aa restored the current pack (so a restart with old content keeps its pack). Push the new zip only right before the jar swap, wait for raw GitHub, then swap: back up configs, replace both jars, write config, unzip custom + femmobs, delete femmobs/textures/item/champion_blade.png, `plm reload FemMobs`, `plm reload FemItems`, check the logged sha1 == 0f121683..., `/femitems pack`.
- The hosting panel went down mid-rollout, so everything was prepared up to the jar swap.
- **Rollout done (2026-12-08, no restart):** FemItems-pack 3b820b3 = the 2.44 pack (sha1 0f121683...). Live now runs femitems-2.44.0 + FemMobs-2.3.0 via `plm reload` (FemMobs config v36: the Champion holds custom:champion_greatsword). Live built the pack with the same sha1; 131 items, 59 recipes, 30 mob rules. Backups on live: FemItems `config-before-2.44.yml.bak`, `messages-before-2.44.yml.bak`, `contents/custom/items-before-2.44.yml.bak`, FemMobs `*-before-2.3.yml.bak`. Added the missing particles/skin-select messages and `custom-items-count-for-advancements: false` to live (and the particles messages to the test server's messages.yml). Raw GitHub caches ~5 min, so the first check after the push still saw the old zip.

- 2.48.0 (2026-12-11; first committed as 7790bb2 still labelled 2.47.0, which was already the Music page release) blink keeps momentum: teleportAsync with TeleportFlag.Relative VELOCITY_X/Y/Z (client keeps its velocity, an elytra flight carries on) and re-sets gliding if the teleport stopped it. Folia's teleportAsync drops relative flags (live test saw none), so on Folia the pre-blink velocity is set again after the teleport; the relatives assertion is Paper-only. Live test C10 asserts the dash position packet has DELTA_X/Y/Z relatives (FakePlayerClient.lastTeleportRelatives).

## Weapon/tool texture touch-ups rolled out (2026-12-12)

- Test server textures tweaked (Prospector's Pick wider head, no gem lump; Soulpiercer slimmer limbs, string 1 px out, vanilla-style sliding arrow; Thornwhip string behind the stock in every frame, arrow in the groove during loading; Sunsteel Glaive blade mirrored; Warlord's Axe head smaller/lower so it isn't clipped; Excavator's Spade pointed; Harvester's Sickle thinner crescent). Emberblade kept its old look. Generator: `craft.py`, kept with the test server's texture backups.
- Live: only the 20 custom item PNGs replaced (no items.yml/config, no femmobs keys); old copies on live in `plugins/FemItems/texture-backup-2026-12-12/item/`. Reloaded once; FemItems-pack 366ebbf, sha1 4eccdba813d0f73b76df7d0053d6fab696ee7477 (matches the live log). Pack zips can be rebuilt byte-exact from the previous pack with a small script that copies Java's ZipOutputStream layout.

## 2.51.0 on main and live (2026-12-14)

- f0c57bb = 2.51.0: GravesX hook (DeathKeeper, from the unreleased 2.50.0 work) + `display-only: true` for items and recipes (shown in /items with the recipe; never taken/given; recipe never registered; a registered recipe or mob drop giving a display-only item is a load error). The 2.50.0 pack re-send on `plm reload` fix was left out on purpose (only these two were wanted); it can come back later.
- Live: femitems-2.51.0.jar (old one renamed `femitems-2.49.0.jar.old`), `plm reload FemItems`: 132 items, 60 recipes, pack sha1 unchanged (4eccdba8...). Backups `*-before-2.51.yml.bak` for config.yml, messages.yml, contents/custom/items.yml.
- Content: `custom:curse_remover` (FemEnchants' Curse Remover: ENCHANTED_BOOK, its name/lore from FemEnchants config.yml, category Crafted Gear, display-only) + display-only shaped recipe D I D / I N I / D I D (diamond, iron ingot, netherite ingot: "Netherite" in FemEnchants' comment, assumed ingot). Not on the test server yet (it still runs 2.50.0).

## Skyblock-ready configs (2026-12-19, branch `skyblock-config`, 2.54.0)
FemItems is reused on a skyblock server, so its configs had to work for a different setup. Bundled config.yml is settings only; drops in `drops/` (forsaken.yml, vanilla.yml), recipes in `recipes/` (gear, platinum, armor-sets), via ContentFiles.kt (written on a true first start only; config.yml's own mobs:/recipes: still read and win on duplicate ids; per-file check gives `Error in drops/x.yml at line N`). Menu words in messages.yml (`menus:`, `jukebox.menu:`; MessageTexts.words), decoration action bar `items.decorations-full`. `advanced:` decorations-per-chunk / particle-view-range (6 missing settings in the live MissingKeys step now). The branch sits on local main's unpushed 2.53.0 jukebox commit.

Released (2026-12-19): 2.54.0 is on origin/main (commit 45b3093, cherry-picked onto e7e2cc4 WITHOUT the jukebox commit; jukebox menu words not moved there). The jukebox work (commit d38085a, labelled 2.53.0: Admin Jukebox, Custom Jukebox, disc storage, all switched off) was kept off `main` at first; it came to `main` in 2.55.0, still switched off (see below).

## Content packs over several files (2.54.1)

- A content pack folder already read every .yml file; now an item, set or equipment id in two of them is refused, naming both files (before, the second silently replaced the first).
- Mistakes found after loading (missing textures, unknown set pieces, `repair-with`, category icons) name the file they are in instead of always saying items.yml.
- Docs: how to split a big pack (categories.yml, boss-loot.yml, sets.yml, ...).
- Tested: unit test for a pack over several files (file names in errors, an id in two files refused) and a live Paper + Folia step (C2h2) that loads an item from a second file and checks the duplicate error.
- The server's `custom` pack is now split this way on both the test and the live server: categories.yml, equipment.yml, crafted-gear.yml, armor-sets.yml, platinum.yml, boss-loot.yml, trophies.yml, skins.yml, sets.yml (and jukebox.yml on the test server). Same items, sets and order as the old items.yml, which is kept as `plugins/FemItems/items-before-split.yml.bak` outside the content folder.

## Jukeboxes in, switched off (2.55.0)

- The jukebox work from branch `skyblock-config` (d38085a + its jukebox.menu text moves in 3914433) is now on `main`: Admin Jukebox (`/femjukebox give ... admin`, every song, admin-only drop), Custom Jukebox (`... custom`, only `player-jukebox.songs`), disc storage and playlists, the personal `/femjukebox gui` menu called "Jukebox", 45 songs a page, and the jukebox menu words in messages.yml (`jukebox.menu:`).
- Players see none of it yet: disc storage is off (`disc-storage.enabled: false` in jukebox/config.yml), the Custom Jukebox recipe is only a comment in the bundled `recipes/gear.yml` (existing servers never get those files), and the Custom Jukebox item is only listed in /items if a content pack defines `custom:custom_jukebox`.
- Old Custom Jukebox blocks and items (from before this version) are Admin Jukeboxes now; broken by a player without `femjukebox.admin` they drop a plain jukebox.
- Tested: unit tests (settings, recipe not in the bundled files) and the live Paper + Folia jukebox steps (J1-J15; J14 checks that sneak + right-click stays vanilla until `disc-storage.enabled: true`).
- To turn things on later: `disc-storage.enabled: true` + `/femjukebox reload`; for the Custom Jukebox, add the `custom:custom_jukebox` item to the content pack and the recipe to a `recipes/` file (or config.yml `recipes:`).

## Admin Jukebox needs a permission (2.56.0)

- Using a placed Admin Jukebox (right-click: its menu, putting a disc in) now needs `femjukebox.use.admin` or `femjukebox.admin`, both default `op`. Anyone else gets `jukebox.admin-jukebox-locked` from messages.yml and nothing else happens (no menu, no vanilla disc insert). Before this, anyone who could reach one could play every song on it.
- The check comes after the protection-plugin check, so a Lands claim that blocks the click still wins. Custom Jukeboxes and vanilla jukeboxes are unchanged; breaking an Admin Jukebox works as before.
- Admin Jukeboxes from before 2.55.0 (the old Custom Jukeboxes) are locked too; give `femjukebox.use.admin` to a group if players should keep using them.
- Tested: `PluginDescriptorTest` (the new permission is `op`) and live step J8b on Paper + Folia (FakeGuest right-clicks the Admin Jukebox: gets the message, no menu opens).

## Bedrock pack for Geyser (2.53.0 work, released as 2.57.0)

- FemItems builds the Bedrock side of its pack itself (FemItems leads, Geyser only reads the files). On every load, from the same `contents/` and `resourcepack/include/` as the Java zip, it writes `resourcepack/bedrock/femitems.mcpack` (item icons + the replaced disc songs as Bedrock `record.<name>`, disc text as `item.record_<name>.desc`) and `resourcepack/bedrock/femitems-mappings.json` (Geyser custom item mappings, format 2, matched on each item's `item_model`). Code: `items/BedrockPackBuilder.kt`, called from `CustomItemService.load`. Docs: `docs/resource-pack.md` "Bedrock players (Geyser)".
- Mapped: flat `texture:` items on swords, axes, pickaxes, shovels, hoes, the mace and plain items (paper, feathers, ingots, shards, books...). Left vanilla on Bedrock on purpose: armour and elytra (would need 3D attachables), bows, crossbows, shields, rods, spears, food, saddles and `model-file:` items. The log says how many were skipped and why.
- No SHA-1 check like the Java pack: Geyser sends the pack itself and Bedrock caches it by uuid + version. The uuids are fixed and the manifest version comes from a hash of the content, so players download it again only after a change.
- Delivery is manual for now: copy the two files to Geyser's `packs/` and `custom_mappings/` on the proxy, then restart the proxy (Geyser reads them only at startup). Nothing warns when the proxy's copy is outdated.
- Idea, not built: FemItems' Bedrock files go into the FemItems-pack repo next to the Java zip, and FemProxy downloads them at proxy start and hands them to Geyser through its API (`GeyserDefineResourcePacksEvent`, `GeyserDefineCustomItemsEvent` with v2 `CustomItemDefinition`). FemItems' external-pack check could then also warn when they are outdated.
- Tested: `BedrockPackBuilderTest`; a scratch Paper + Geyser-Spigot 2.12.1 loaded a sample (2 custom items registered, the mcpack accepted while a junk one was rejected); full `verify -P live-test` on Paper + Folia after merging 2.56.0. Not tested with a real Bedrock client yet: tool mining speed, right-click abilities on mapped items, the disc text key, disc hearing distance.

## Skin vouchers and /items skin (2.58.0)

- New item option `unlocks-skin: <skin id>` (`CustomItemDefinition.unlocksSkin`, checked across packs by `validateSkinVouchers`): a skin voucher. `SkinVoucherService`: right-click runs `skin-vouchers.command` (config.yml, default `lp user {player} permission set {permission} true`) as the console on the global region, then on the player's thread takes one voucher and, once the permission has arrived (checked every second, 10 times), selects the skin. Already owned = message, voucher kept; command failed = message, voucher kept; one redeem at a time per player.
- `/items skin [skin|off]` (permission `femitems.items`, everyone): list own skins, wear one (selected skins), take them off. Before this, only staff could select skins.
- Messages: `items.voucher-redeemed`, `voucher-already`, `voucher-failed`, `own-skins`, `own-skins-none`, `own-skin-worn`, `own-skin-off`, `own-skin-none-worn`, `own-skin-not-owned`.
- Why: the boss elytra skins drop as vouchers (2.5% per boss kill) on the server; FemCore's own vouchers can't hand out FemItems skin permissions and can't be dropped by mobs.
- Tested: `CustomItemsTest` (voucher parsing and errors), live step C2j on Paper + Folia (an op keeps the voucher, a non-op uses it up and the command runs, `/items skin` list/wear/off), the MissingKeys step now expects `skin-vouchers` (7 missing settings).

## Skins can be shown in /items (2.59.0)

- A skin with `player-menu: true` is listed in `/items` as a preview (default still hidden). `ItemSources.describe` takes the vouchers (voucher id -> skin id): the skin's How to get is "Unlocked with a <voucher>" (`menus.source-voucher`) followed by the voucher's own lines ("Dropped by Storm Ronin (2.5%)").
- Why: players can see every other boss drop in `/items`, and the skins were only visible as voucher icons.
- Tested: `CustomItemsTest` (hidden by default, shown with player-menu: true), `ItemSourcesTest` (voucher lines), live step C9d2 on Paper + Folia (a player finds the skin on its page with both lines).

## menu-row: arranging a category page (2.60.0)

- Item option `menu-row: <1-99>` (`CustomItemDefinition.menuRow`): `ItemCategories.gridRows` puts the set icons first, then one group of rows per number (lowest first, each chunked by 7 and centred), then the items without a number. Paging counts those rows.
- Why: the Boss Loot page shows the six boss armour sets on row 1, each boss's elytra skin right under its set on row 2 (a row of 6 is centred like the sets, so they line up), the Champion's Greatsword alone in the middle of row 3 and the Champion's Banner under it. The Phoenix Feather moves to its own Event Loot tab on the server (content only).
- The skin's How to get now reads "Unlocked with the <voucher>" (was "with a", which read "a Emberwing").
- Tested: `CustomItemsTest` (the boss layout from menu-row, paging, bad values), live step C9d2 (a menu-row 1 skin sits alone in the middle of row 1) on Paper + Folia.

## Paper 26.4 and 26.4.1 support (2.60.1)

- Leeroy plans to move to Paper 26.4.1. In 26.4 `Equippable.equipSound()` / `Builder.equipSound(...)` take and return an
  `org.bukkit.Sound` instead of a `Key` (the Key methods are gone), so 2.60.0 (built against 26.3) would throw
  NoSuchMethodError on 26.4 when it gives armour its equip sound (`CustomItemService.build`). New `items/EquipSounds.kt`
  picks the method the running server has: a Key on 26.3; on 26.4+ the registered sound for a vanilla key, else
  `Sound.create(key, null)` (resource-pack sounds such as captioned equip sounds). Still built against 26.3.
- Checked: a scan of every Paper/Adventure method, field and class the jar uses against the 26.3 (build 277), 26.4 (build 71)
  and 26.4.1 (build 81) API: 0 missing in all three (2.60.0 had exactly these two missing on 26.4). The source also builds
  against 26.4 and 26.4.1 with all 166 unit tests passing. `EquipSoundsTest`; `verify -P live-test` on Paper + Folia 26.3.
  Real servers (2026-12-21, later): 2.60.1 enabled without errors on Paper 26.4 (build 71) and 26.4.1 (build 81) together
  with the other Fem plugins (`C:\Users\leero\Documents\Paper-26.4-test\`); live on fem-smp since 23:20. Full results:
  FemSkills' docs/HANDOFF.md, "Session log (2026-12-21, late: Paper 26.4 / 26.4.1 support ...)".

## Keeping this file current

This file is the project's running notes for developers. Update it in the same commit as every change: what changed, why, how it was tested and what's still open. No player names, UUIDs, IPs or secrets.

## Season reset day (2026-12-21, no FemItems code changed)
- Live runs 2.60.0. Its pack grew to 146 items (sha1 71497e742201e872e04c347ba62ee73f464424a0), so the link was "outdated" and
  no pack was sent; the new zip was pushed to FemItems-pack (`7086cc5`) from a fresh clone - the local `GitHub\FemItems-pack`
  clone has old pre-rewrite commits (5 ahead, 15 behind): re-clone it rather than merge.
- The Bedrock pack (47 item icons) was copied to the proxy's Geyser folders (`Fem-live\calagopus\bedrock-to-proxy.sh`); it
  takes effect at the next proxy restart.
- Missing settings added to the live messages.yml, config.yml and jukebox/config.yml (add-only, the jar's defaults).
- Full day log (wipes, new worlds, other plugins, LuckPerms): FemSkills' docs/HANDOFF.md, "Session log (2026-12-21: season reset day ...)".

## Clean first start and Paper 26.4 (2.61.0, 2026-12-22)

- A new server gets empty `drops/` and `recipes/` folders, no `jukebox/resource-pack-discs.yml` and `blocked-loot: []`. The SMP's drop rules, recipes and the four resource-pack disc tracks moved to `docs/examples/` (drops/, recipes/, jukebox/) to copy by hand; the Maven test resources include `docs/examples` so the tests still parse them. Existing servers keep their files (all of these are only written on a first start).
- Why: FemItems is reused on the skyblock, which should start clean.
- Paper 26.4 (on top of 2.60.1's `EquipSounds`): 26.4 removed `Particle.ITEM_SNOWBALL`, which the live `custom` pack uses (Frost Axe `proc-particle`); on 26.4 that made the whole content pack fail, so `ParticleNames` maps it to the `ITEM` particle with a snowball (`ParticleNames.data`, passed in `ItemParticles.spawn`), which looks the same; on 26.3 ITEM_SNOWBALL is used directly (2.61.1; 2.61.0 used SNOWFLAKE). The only other name 26.4 removed is `Sound.INTENTIONALLY_EMPTY`, which nothing uses.
- Why the particle wasn't caught by 2.60.1's API scan: it's a name in the content pack, not a method the code calls. Compared every enum/registry constant 26.3 vs 26.4.1: only `Particle.ITEM_SNOWBALL` and `Sound.INTENTIONALLY_EMPTY` were removed.
- Tested: unit tests; `-Dpaper.api.version=26.4.1.build.83-alpha` compiles with identical Paper method references; boot tests on Paper 26.3 build 277 and 26.4.1 build 83, fresh (nothing loaded, no errors) and with the 12-20 rehearsal copy of the live configs (132 custom items, 32 drop rules, 59 recipes, 4 songs on both). The live-test (fake player) suite wasn't run.
- Live (2026-12-22): femitems-2.61.0.jar (2.60.1 kept as `femitems-2.60.1.jar.old`), one `plm reload FemItems`: 146 custom items, 30 drop rules, 60 recipes, 36 songs, pack verified. The only warning is the Lands API one that was already there before.

## Personal music is private and a permission (2.62.0, 2026-12-23)

- First part of finishing the jukebox. `/femjukebox play` and `/femjukebox gui` (personal music, no block) are now heard only by the player who started them, played on the player entity so they follow them. Before, everyone within 32 blocks heard them, so one player could push music onto everyone nearby. Jukebox blocks are unchanged: everyone in `radius` hears them.
- Personal music needs the new `femjukebox.personal` (default `false`; `femjukebox.admin` passes too), meant to be handed out as an economy tier reward (`lp user {player} permission set femjukebox.personal true`). Without it, `play`, `gui`, `pause`, `resume`, `stop` and `shuffle` answer with `jukebox.personal-locked` (messages.yml), the help lists only `songs`, and the FemCore `/settings` Music page is hidden (`category` returns null). The check runs when the command runs (not a Brigadier `requires`), so a grant works at once and players see why they can't use it.
- Help texts in messages.yml: `jukebox.help.play` / `controls` now say "only you".
- Tested: unit tests (`PluginDescriptorTest`: the permission is `false`; `MessagesTest`: help with and without it, the locked message) and `verify -P live-test` on Paper + Folia: J2 FakeGuest (no permission) gets the locked message for play/gui/shuffle, no menu opens, help has no play line; J3 FakeOp's personal music is heard by FakeOp and not by FakeGuest 6.5 blocks away; J6 FakeGuest hears the Admin Jukebox block; the soak players are opped for their personal music (there is no permission plugin on the test servers, so a non-admin holder of `femjukebox.personal` isn't covered live). 166 unit tests and both live servers green.
- The live suite was broken since 2.61.0 (not run for that release): it expected the 30 drop rules and 4 disc tracks a first start no longer writes. `LiveServerHarness` now copies `docs/examples` into the server before it boots, step 4 empties every file in `drops/` and `recipes/` (it only deleted the bundled names, now none), and `FakePlayerClient` also records entity-attached sounds (`ClientboundSoundEntityPacket`), which personal music now uses.
- Still open for the jukebox: song groups (Originals / Covers / Custom discs) with author and original-artist credit (the `.nbs` header has both; the converter drops them now), earning cover discs, song names, then switching on the Custom Jukebox recipe and disc storage.

## Song groups and credits (2.63.0, 2026-12-23)

- Second part of finishing the jukebox. Songs are grouped by folder: `gnbs/originals/`, `gnbs/covers/`, any other folder (named after it), loose files ("Other songs"); resource-pack tracks are the admin "Custom discs" group. Why: the server's own songs and the player-made covers were one mixed list.
- The menu's home page has a button per group on the top row (centred, every other slot; Custom discs last for admins), replacing "Browse songs" (slot 11) and the Custom discs button (slot 15). Each opens a song page titled with the group. `/femjukebox songs` lists one line per group, but stays the old single line while every song is loose.
- Credits: `NbsReader` now keeps the header's author, original author and description; the converter writes them to the `.gnbs` (`Author`, `OriginalAuthor`, `Description`) and `GnbsReader` reads them. Since the converter rewrites a `.gnbs` whenever its output changes, every song that still has its `.nbs` in `convert/` gets its credits on the first load of this version. `credits:` in jukebox/config.yml overrides them per song id. Shown on song pages, `/femjukebox disc` discs (lore, with the vanilla "C418 - 13" line hidden) and the now-playing bar (rendered once per song/pause state, not per tick). All wording is in messages.yml (`jukebox.credits.*`, `jukebox.menu.group-*`, `jukebox.songs-group`) so it can be tuned.
- Sorting: moving a `.gnbs` is enough; converting `x.nbs` updates an existing `x.gnbs` in whatever folder it is in, and a new `convert/covers/x.nbs` goes to `gnbs/covers/`. The file watcher now watches every subfolder, including new ones.
- Custom Jukebox: `player-jukebox.groups` (default `[originals]`, also when the key is missing) plus `player-jukebox.songs` for single songs (bundled list now empty). `playerMayPlay` takes a `Song`.
- Also fixed: the `radius` comment in the bundled jukebox config still said personal playback is heard nearby.
- Rollout: live's songs are all loose, so they show as "Other songs" until the files are moved into `originals/` / `covers/` (on live, move the `.gnbs` files). Existing jukebox configs get no `groups:` line, which means originals; MissingKeys will report `player-jukebox.groups` and `credits`.
- Tested: 170 unit tests (group from path and order, catalog sorting and moved-song conversion, credits from .nbs to .gnbs, overrides, Custom Jukebox groups, grouped song list, tooltip and bar texts) and `verify -P live-test` on Paper + Folia: J1 songs in originals/ and covers/ with credits; J2 the guest's song list by group; J5 the disc carries its credits; J10 Covers button (slot 4) opens "Admin Jukebox • Covers" with the cover credits on slot 0, Custom discs on slot 6; J13 the Custom Jukebox shows only Originals (slot 4) and still refuses the cover's disc.
- Open: tune the credit texts; earning cover discs; song names; switching on the Custom Jukebox recipe and disc storage.


## Live: covers renamed to "Song - Artist" (2026-12-23, no code change)

- How names work: a song's id is its file name; the name shown is the title in the `.nbs` header, or the file name when that's empty (16 of the 24 covers had empty headers, so they showed names like "gettinjiggywithit"). The `.gnbs` is regenerated from the `.nbs` on every load, so titles have to be changed in the `.nbs`, not the `.gnbs`.
- On live, every cover's `.nbs` header title was set to "Song - Artist" and the file saved under that name; the artist went into the header's original-author field where it was empty (arranger credits already in the files were kept). The server converted them itself, the old `.nbs`/`.gnbs` were deleted, and the catalog reloaded with the same 36 songs. Originals untouched.
- Originals of all 32 `.nbs` files: `plugins/FemItems/jukebox-backup-2026-12-23/convert/` on live (outside the jukebox folder, not loaded).
- Guessed names worth a check: "Can We Fix It - Bob the Builder", "Looney Tunes Theme - Warner Bros.", "Astronomia (Coffin Dance) - Vicetone & Tony Igy", "Nyan Cat - daniwell", "We Are Number One - LazyTown".
- Song ids changed, so a disc mapped to an old cover id (admin-only `/femjukebox disc`/`map`) no longer plays.
- Later the same day: femitems-2.63.0.jar went on live (one `plm reload FemItems`: 36 songs, pack verified; the old FemItems jars were deleted, none kept), then the 8 originals were moved to `gnbs/originals/` and the 24 covers to `gnbs/covers/` (no loose files left, 36 songs, no warnings). The reload re-converted every `.nbs`, so the `.gnbs` files now carry their credits. `player-jukebox.groups: [originals]` was added to live's jukebox/config.yml (add-only, the jar's default; the old file is in the backup folder).
- Players now need `femjukebox.personal` for `/femjukebox play` and `gui` (2.62.0); economy tier III hands it out (live since 2026-12-23).

## Covers credit their arranger (2.63.1, 2026-12-23)

- Covers always say who made the file: the now-playing bar shows "<title> · arranged by <author>" (was "· cover of <original>", which repeated the artist now in every cover title), and a cover whose file has no author shows "Arranger unknown" in its tooltip and bar (`jukebox.credits.arranger-unknown`, `bar-cover-unknown`). Tooltips still start with "Cover of <original>".
- Live: 7 of the 24 covers name their arranger (Kruga, Cranium, Petraller). The other 17 come from the public nickg2/NBSsongs collection on GitHub (same file names, typos included), which credits nobody and leaves the author fields empty, so they show "Arranger unknown"; fill one in with `credits:` in jukebox/config.yml if its maker turns up.
- Tested: `JukeboxParsingTest` (cover with and without an arranger, tooltip and bar) and `verify -P live-test` on Paper + Folia.

## Earning covers: song library and Mystery Discs (2.64.0, 2026-12-23)

- Covers (`library.earnable-groups`, default `[covers]`) are earned one by one into each player's song library; every other song is free and `femjukebox.admin` has them all. The library and the last redemption time are player persistent data (`femjukebox:library`, `femjukebox:last_redeem`), read and written only on the player's thread (`SongLibrary`). Why: covers should be something to collect, not a list everyone has.
- Personal music (`play`, `gui`, shuffle) offers only free songs plus the player's library, and is note block songs only: resource-pack disc tracks are refused for everyone, admins included (they're physical discs, so they play in a jukebox). The personal menu no longer has the Custom discs button. Personal shuffle passes the player's songs as `allowed` (before, it could pick any note song).
- Custom Jukebox: lists its own songs plus the earnable ones; whoever picks a song uses their own library (read on the player's thread before hopping to the block's region). Locked covers show as grey dye with "Locked: …" and no action; a group with locked songs shows "x of y unlocked". A disc of a locked cover is refused. Admin Jukebox unchanged.
- Mystery Discs (`MysteryDiscs`): right-clicking the content-pack item `mystery-disc.item` (default `custom:mystery_disc`, meant to be `personal: true`) unlocks a random cover the player doesn't own, uses one disc, plays a toast, and says where to play it (`mystery-unlocked-personal` with personal music, `mystery-unlocked-jukebox` without). One per `mystery-disc.cooldown-hours` (24). Owning every cover: refused, disc kept.
- Disc Fragments: drop rules now take `entity-tag` as a list with `prefix*` wildcards, plus `exclude-tags`. The example rule (`docs/examples/jukebox/mystery-discs/drops.yml`) covers every FemMobs mob: `femmobs.profile.*` (all profile mobs: events, invasions, bosses, minions, dungeons, /mob), `femmobs.structure`, `femmobs.instance`; excludes `femmobs.simulation` (balance tests), `femmobs.npc`, `femmobs.trader`, `femmobs.body`. 6% per kill, `player-kill-only`, `min-player-damage: 0.25` (so group fights still pay), `max-per-hour: 5` (counts only kills that dropped one). Recipe: 8 fragments around a note block. Fragments are tradeable.
- Admin: `/femjukebox unlock|lock <player> <song>`, `/femjukebox library <player>` (online players).
- Nothing changes on a server until the items, rule and recipe are copied in (`docs/examples/jukebox/mystery-discs/`; the example items have no textures, so they keep the icons of their base items and the resource pack doesn't change). Live doesn't have them yet; the Custom Jukebox recipe is still off there too, so the "play it in a Custom Jukebox" message needs that switched on first.
- Tested: unit tests (tag lists, wildcards and excludes on the example rule, library defaults, redeemable pool, cooldown, messages) and `verify -P live-test` on Paper + Folia: J3b disc track refused for FakeOp; J13 FakeOp sees Originals (3) and Covers (5) on a Custom Jukebox, FakeGuest sees "0 of 1 unlocked", the cover greyed out and not playable, and its disc refused; C9f fragment from a `femmobs.profile.*` zombie but not one with `femmobs.npc`, FakeGuest redeems a player-bound disc (jukebox message), the second hits the cooldown, it can't be dropped, `library`/`lock` work.


## Live: jukebox switched on (2026-12-23, 2.64.0)

- femitems-2.64.0.jar on live (2.63.0 deleted, none kept), one `plm reload FemItems`: 149 custom items (+3), 31 mob rules (+1), 62 recipes (+2), 36 songs. The resource pack's sha1 didn't change (71497e74...), since the new items have no textures, so nothing was pushed to FemItems-pack.
- Added (new files, nothing else edited): `contents/custom/jukebox.yml` (Custom Jukebox, Disc Fragment, Mystery Disc; category Music), `drops/disc-fragments.yml` (the example rule: every FemMobs mob, 6%, max 5/h), `recipes/jukebox.yml` (Custom Jukebox and Mystery Disc). Live had no `drops/` or `recipes/` folder before; its own rules and recipes are still in config.yml.
- jukebox/config.yml: `disc-storage.enabled: true`, plus `credits: {}`, `library` and `mystery-disc` with the jar's defaults (old file in `jukebox-backup-2026-12-23/config-before-2.64.yml`).
- The reload reported 22 messages.yml texts missing (the jukebox texts since 2.62.0); the jar's defaults are used until they're added.
- The bundled jukebox/config.yml still ships `disc-storage.enabled: false` for new servers.
- After that reload the startup pack check never logged a result (no verified / outdated / unreachable within minutes; the 2.63.0 reload earlier the same day verified within a second), so players may not have been sent the pack. One `/femitems pack` verified it right away. Open: `checkExternalPack` returns silently when `current !== loaded` (a newer content load replaced the one being checked); if something reloads content right after a `plm reload`, the check is dropped and nothing is sent. Worth logging that case, or re-checking for the newer load.

## Mystery Disc looks like Music Disc 5 (2.65.0, 2026-12-23)

- New content-pack item option `jukebox-playable: false`: the item loses its `jukebox_playable` data component, so a music-disc base keeps its look but no jukebox takes it (vanilla, Custom/Admin Jukebox and disc storage all go by that component; `JukeboxItems.discSong` reads it) and the tooltip has no song line. Applied in `CustomItemService` when the item is made.
- The example Mystery Disc is now `material: music_disc_5` + `jukebox-playable: false` + `max-stack-size: 16` (records stack to 1), so it and the Disc Fragment (`disc_fragment_5`) look like the vanilla disc and its fragment. Why: the disc should look like a disc, the fragment like a piece of it.
- Tested: `CustomItemsTest` (the option and its error) and `verify -P live-test` on Paper + Folia: C9f gives two stacked discs (`jukebox_playable` removed on the client), redeems, and a vanilla jukebox right-clicked with the disc stays empty.
- Live messages.yml: the 22 jukebox texts missing since 2.62.0 were added from the jar's copy (add-only, next to the same keys as in the jar's file; old file `messages-before-2.64-texts.yml.bak`).
- `femjukebox.personal` is a tier III reward (ƒ7,500), next to "no /home warmup" (quality of life, mid-ladder). Live since 2026-12-23.

## Jukebox menu buttons without lore (2.65.1, 2026-12-23)

- Every jukebox menu and playlist button shows only its name: no gray lore lines, and `HIDE_ADDITIONAL_TOOLTIP` hides the base item's own lines (a disc icon's "C418 - 13"). The shuffle button glows while shuffle is on (its "Currently on/off" lore is gone); group buttons no longer show a song count or "x of y unlocked"; page buttons no longer show "page x/y". Song items keep their credits, locked covers keep "Locked: ...". Removed the unused texts `jukebox.menu.view-discs`, `shuffle-on`, `shuffle-off`, `storage-about`, `group-songs`, `group-unlocked` from messages.yml (old copies in a server's file are ignored).
- Tested: `verify -P live-test` on Paper + Folia (J13 checks the Covers button has no lore).

## 2.66.0: merge of the crossplay work and the jukebox work (2026-12-23)

- PR #3 (standalone Geyser-Spigot fallback and native ViaVersion crossplay support, `crossplay/CrossplaySupport.kt`, `ViaVersionBridge.kt`, `GeyserForms`/`FloodgateForms`) was labelled 2.65.0 while the jukebox line had also reached 2.65.0/2.65.1, so the merge is released as 2.66.0. It merged without conflicts.
- Tested: `verify -P live-test` on Paper + Folia on the merged code.

- Live (2026-12-23 19:32): femitems-2.66.0.jar (2.65.0 deleted, none kept), one `plm reload FemItems`: 149 items, 31 mob rules, 62 recipes, 36 songs, pack verified at once (sha1 unchanged), no missing settings (the 22 jukebox texts were added before), Floodgate crossplay hooks active. The live Mystery Disc in `contents/custom/jukebox.yml` is now `music_disc_5` + `jukebox-playable: false` + `max-stack-size: 16`.

## Pack check can't hang any more (2.66.1, 2026-12-23)

- Cause of the silent pack check after the 2.64.0 reload: `ExternalPackVerifier`'s 30 s request timeout only covers the response headers; reading the 10 MB body had no limit, so a download that stalled halfway hung forever, `externalStatus` stayed `Checking` and players weren't sent the pack until `/femitems pack`.
- Fix: `verify` has an overall deadline (60 s, `DEADLINE`): a watchdog shuts the HttpClient down, which aborts the read, and the result is `Unreachable("no complete download within 60 s")`; runtime exceptions also end as `Unreachable` instead of killing the task. An unreachable check (startup, reload or `/femitems pack`) is retried once after 30 s (`checkExternalPack(report, retry)`), skipped if a newer load replaced it.
- Also: `jukebox.disc-only` said disc tracks play "in a Custom Jukebox", which refuses them; it now says "in a jukebox".
- Tested: `CustomItemsTest` "a pack download that stalls halfway reports instead of hanging" (local server sends half the file and stalls; a 1 s deadline returns Unreachable quickly) and `verify -P live-test` on Paper + Folia.

- Live (2026-12-23 20:35): femitems-2.66.1.jar (2.66.0 deleted), one `plm reload FemItems`: 149 items, 31 rules, 62 recipes, 36 songs, pack verified within a second. Live messages.yml `jukebox.disc-only` changed to the new text (it had the old default).
- 2026-12-23: the economy tiers went live with `femjukebox.personal` in tier III's commands. Nobody was above tier I before, so no one needed it by hand.

## Plainer messages (2.66.2, 2026-12-23)
- Reworded the stiff default messages so they read like someone talking: "Paused." / "Resumed." / "Stopped." instead of "Playback paused.", "Shuffle is on.", "Volume: 50%", the disc-only, personal-locked ("comes with a higher /tier"), song-locked, Mystery Disc and song-reload texts, the reload-in-progress and mob debug texts, the `/settings` Music lore and two help lines. Keys and placeholders are unchanged.
- Servers keep whatever their own `messages.yml` says; only missing keys use the new defaults.
- Tests: MessagesTest, JukeboxParsingTest and the live fake-player assertions follow the new texts; `./mvnw -B clean verify -P live-test` on Paper and Folia.
- 2.66.3: the live test's "Nothing in range." step now clears every mob within 20 blocks, not just pigs. On Folia a mob left from an earlier step took the aura hit and started its 60 s cooldown, which failed the 2.66.2 run. Test-only change.

## Mob spawners (2.67.0, 2026-12-23)
- `spawners.yml` + `/femitems spawner <id> [player]` (`femitems.give`): spawners for FemMobs mobs, for the skyblock. Options: mob, name, lore, delay, amount, max-nearby, player-range, spawn-range, ignore-light. Read with the rest of the config, so a mistake fails the reload with its line.
- How: they're vanilla spawners with their settings filled in (`MobSpawners.kt`). The block holds its spawner id (PDC `femitems:spawner`) and the mob id (`femitems:spawner_mob`); FemMobs 2.7.0 cancels the vanilla spawn on that second key and spawns its own mob. Mob ids and entity types come from FemMobs' `femItemsSpawnerMobs()` by reflection.
- Placed spawners get the current settings on place, on chunk load and on a reload, so tuning one doesn't mean replacing it.
- `ignore-light` uses a spawn rule that skips all of vanilla's checks, the ground included, so FemItems cancels spawns with no solid block under them (nothing falls into the void).
- `-Dlive.femmobs.jar=<jar>` puts FemMobs on the live test servers and runs the whole way from the command to the mob. CI has no FemMobs jar and skips that part.
- Tested: unit tests for the file, and the live fake-player suite four ways: Paper and Folia, each with and without FemMobs. With FemMobs: get one with the command, place it, the FemMobs mob spawns at night with `ignore-light` on, and a reload changes the placed spawner.
- Two live test steps fixed on the way. The sword step's pig suffocated in a spawner left by an earlier failed run (the test worlds are kept between runs), so the suite clears that spot at the start. The smithing step could lose an item when a console give landed before a put-back click; it now waits for the put-back.
- Open: how players get one (shop, recipe, drops), stacking of spawner mobs, a limit on how many someone places, and spawn eggs (one used on a placed spawner changes its type until the next reload or chunk load). Not on live.

## Silk Touch for mob spawners, no bosses (2.68.0, 2026-12-24)
- Breaking a placed spawner with a Silk Touch pickaxe gives its item back, with no XP so it can't be farmed. Without Silk Touch, in an explosion, or when the spawner is gone from `spawners.yml`, it's still destroyed.
- The drop happens at MONITOR priority, so a break that a protection plugin cancels never drops one.
- Bosses can't go in spawners: FemMobs 2.7.1 leaves them out of `femItemsSpawnerMobs()` and won't spawn one from a spawner either. The unknown-mob message says so.
- Players don't see any of this: `/femitems` is op-only and `spawners.yml` is all comments until someone adds one.
- Tested: the live fake-player suite on Paper and Folia, with and without FemMobs: mined with Silk Touch (item back, no XP), placed again with its settings, mined without (nothing drops). With FemMobs: a boss is refused.
- Also merged the Lands 9.6.0 fix (placeable items follow claims again), which live has been running since 2026-12-24 as `femitems-2.67.0-lands1.jar`.
- The smithing live step had one more spot where a console give could land before a put-back click (it failed a Paper run); it now waits there too.

## Mob spawners taken out for now (2.69.0, 2026-12-26)
- `/femitems spawner`, `spawners.yml`, their messages and the FemMobs hook are gone, in FemMobs 2.11.0 too. They were staff-only and no spawner was ever set up on live. A `spawners.yml` left on a server does nothing. A spawner made with it would go back to a plain vanilla one.
- To bring them back, revert this commit (code from 2.67.0 and 2.68.0) and FemMobs' matching one. The sections above still describe how they worked.
- `ignore-spawners` in drop rules is older and still works.
- Kept from those versions: the Lands 9.6.0 fix and the steadier live test steps.
