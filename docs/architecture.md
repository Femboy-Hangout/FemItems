# FemItems architecture

[Back to the README](../README.md) · [Contributing](../CONTRIBUTING.md) · [How the plugins fit together](plugin-ecosystem.md)

A map of the code for developers. All source is in `src/main/kotlin/dev/femitems/`.

## The big picture

```text
config.yml ──▶ ConfigParser (pure) ──▶ ParsedConfig ──▶ FemItemsPlugin
                                        mob rules, recipes   │  @Volatile snapshots,
                                                             │  recipe registration,
contents/<ns>/*.yml ──▶ ContentPackLoader (pure) ──▶ CustomItemService
textures, models                                       │   │   item stacks, keeping old copies up to date
                                                       │   └─▶ ResourcePackBuilder (pure) ──▶ zip + SHA-1
                                                       │           └─▶ PackServer / ExternalPackVerifier ──▶ players
                                                       └─▶ feature services (perks, sets, abilities, skins, menus, ...)
jukebox/ ──▶ SongCatalog, NbsReader, GnbsReader ──▶ MusicService, JukeboxMenu, JukeboxCommands
```

Parsing and building are **pure** (no server needed), so they're unit-tested directly. Everything that touches the world lives in the services, which hold the last good snapshot in a `@Volatile` field. A reload builds a complete new snapshot and swaps it in only when everything parsed, so a broken file never leaves the plugin half-loaded.

## Entry point: `plugin/FemItemsPlugin.kt`

- `onEnable`: saves default files, loads config and content packs, registers listeners, services (`FemItemsSkins`, FemCore settings page) and the Brigadier commands (`/femitems`, `/femi`, `/items`, `/femjukebox`).
- `reload`: `/femitems reload`. Parses everything first, then swaps snapshots and re-registers recipes on the global region scheduler.
- `onMobDeath` (`LOWEST`): matches `mobs:` rules, applies farm safeguards (`farmCheck`), removes `blocked-loot`, rolls drops (`ConfigParser.rollDrops`), handles first-kill drops (`FirstKillStore`), the hourly limit (`HourlyLimiter`) and announcements. The receiver is the FemMobs loot winner when the boss carries `femmobs:loot_winner`, else the killer.
- `onPlayerDamagesMob`: records how much damage players dealt (PDC `player_damage` on the mob) for `min-player-damage`.

## Config: drops and recipes

`ContentFiles.kt` reads `drops/` and `recipes/`: each file is checked alone (wrapped as `mobs:`/`recipes:` and parsed) so an error is a `ContentPackException` with its file and line, then its entries are merged into the config under `mobs.<id>` / `recipes.<id>` (config.yml's own entries first; a duplicate id is skipped with a warning). The bundled folders are written only on a true first start (no config.yml before), so a server that removed its drops never gets them back. Every menu word is a key in `messages.yml` (`menus:`, `jukebox.menu:`), read with `MessageTexts.words`. `advanced:` holds `Decorations.MAX_PER_CHUNK` and `ItemParticles.VIEW_RANGE`, set on each load.

| File | What |
| --- | --- |
| `ConfigModels.kt` | Immutable data classes: `MobRule`, `DropRule`, the recipe definitions, `ParsedConfig`, `RolledDrop` |
| `ConfigParser.kt` | YAML → `ParsedConfig`, with line numbers in errors and suggestions for misspelt keys; also `matchesRule` and `rollDrops` |
| `MissingKeys.kt` | Reports settings the jar's defaults have and the server's file doesn't |
| `Messages.kt`, `MessageTexts.kt` | All chat output. Keep each message's plain text stable: tests match on it |
| `FirstKillStore.kt`, `HourlyLimiter.kt` | `first-kills.yml`; per-player per-rule hourly counters |
| `RecipeLogFilter.kt` | Hides vanilla's harmless "unrecognized recipe" error for removed recipes |

## Custom items: `plugin/items/`

| File | What |
| --- | --- |
| `CustomItems.kt` | The item model (`CustomItemDefinition`, sets, abilities, auras, equipment) and `ContentPackLoader`, which reads every `.yml` file in `contents/<namespace>/` and checks textures and models. `ContentPack.sources` remembers which file each item, set, equipment and category came from, for error messages and to refuse an id in two files |
| `CustomItemService.kt` | Holds `LoadedItems`; builds item stacks (`item_model`, equippable, attributes, PDC `femitems:item`), updates players' existing copies, sends the pack on join and on change, blocks custom items in vanilla recipes |
| `ResourcePackBuilder.kt`, `BlockbenchModel.kt` | Builds the deterministic pack zip and SHA-1; Blockbench model import |
| `PackServer.kt` | `ResourcePackSettings` (external, self-host, off), `ExternalPackVerifier` (downloads the uploaded pack off-thread and compares SHA-1), the optional built-in HTTP host |
| `ItemPerkService.kt`, `AuraService.kt` | On-hit effects and auras; keeping players' copies of custom items up to date (join, held, pickup, inventory close, any slot change) |
| `DeathKeeper.kt` | Death: sets soulbound and personal items aside at `LOWEST` (out of the drops and inventory, saved on the player) and gives them back on respawn; takes skins off items that drop |
| `AbilityService.kt` | Right-click abilities; pure helpers (target finding, blink path) are unit-tested |
| `SetBonusService.kt` | Armour set bonuses: effects, immunities, when-hit, heal-on-kill, weapon bonus |
| `AnvilRepairService.kt` | `repair-with` |
| `PersonalItemGuard.kt`, `SkinSelectionService.kt`, `SkinApi.kt` | Personal items, skins, selected skins, and the public API in `dev/femitems/api/FemItemsSkins.kt` |
| `MobSpawners.kt`, `MobSpawnerConfig.kt` | Spawners for FemMobs mobs: `spawners.yml` and `/femitems spawner` |
| `DecorationService.kt` | `placeable: true` items (boss trophies), with Lands checks |
| `ItemBrowser.kt`, `ItemSources.kt`, `RecipeLayout.kt` | `/items` and `/femitems gui` menus, and the "how to get it" lines |
| `AdvancementGuard.kt` | Keeps custom items from granting vanilla item advancements |

## Jukebox: `plugin/jukebox/`

Formerly the FemJukebox plugin; its PDC keys keep the `femjukebox:` namespace so old blocks and discs still work.

| File | What |
| --- | --- |
| `NbsReader.kt`, `GnbsReader.kt`, `NbsToGnbsConverter.kt`, `SongCatalog.kt`, `Songs.kt` | Pure song reading and the song list. A song's `group` is the first folder it sits in under `gnbs/` (`SongGroups`); credits come from the `.nbs` header (kept in the `.gnbs`) with `credits:` overrides |
| `SongLibrary.kt`, `MysteryDiscs.kt` | Each player's unlocked covers and last redemption (player persistent data, player thread only), what's free (`library.earnable-groups`), and redeeming a Mystery Disc (right-click, cooldown, random locked cover) |
| `SongCredits.kt` | Tooltip credit lines, the now-playing bar text and group names/icons, from messages.yml |
| `MusicService.kt` | Playback state (changed only on the global region thread); sounds and boss bars through each player's entity scheduler. A jukebox playback reaches everyone within `radius` of the block; a personal one (no block) only its `owner`, played on the player entity so it follows them. Personal commands, `/femjukebox gui` and the `/settings` Music page check `JukeboxFeature.mayPlayPersonal` (`femjukebox.personal` or `femjukebox.admin`) |
| `JukeboxMenu.kt`, `JukeboxItems.kt` | Admin and Custom Jukebox blocks (`JukeboxTier`, stored as the `femjukebox:custom_jukebox` byte: 1 admin, 2 custom) and the GUI (block data through the region scheduler). The craftable Custom Jukebox is a content-pack item found through `JukeboxCustomItems` |
| `JukeboxPlaylists.kt` | Disc storage (`femjukebox:stored_discs` on the block, vanilla jukeboxes and the Admin Jukebox) and playlists: a view-only page, deposits/withdrawals checked on the block's region thread, songs played through `MusicService` with a `Playlist` (in `Songs.kt`) so discs never leave storage. Off unless `disc-storage.enabled` (`JukeboxSettings.discStorage`); stored discs drop on break either way |
| `JukeboxCommands.kt`, `JukeboxSettings.kt`, `JukeboxMessages.kt`, `JukeboxFeature.kt` | `/femjukebox`, settings, messages, wiring |

## Other

- `plugin/settings/`: the Music page in FemCore's `/settings`. The interface shape must match FemCore's exactly.
- `plugin/bedrock/` (in `src/main/java/` and `src/main/kotlin/`): Bedrock forms through Floodgate (preferred) or standalone Geyser-Spigot, using Cumulus. `BedrockForms.java` is the public entry point; `Cumulus.java`, `FloodgateForms.java`, and `GeyserForms.java` keep Cumulus/Floodgate/Geyser API classes isolated behind enabled-plugin guards so either or both can be absent without a `NoClassDefFoundError`. `BedrockTexts.kt` has FemItems' button and long-text helpers. The menus build their chest first and turn it into a form for Bedrock players (`ItemBrowser.bedrockMenu`, `JukeboxMenu.showForm`), so both stay in step.
- `plugin/crossplay/`: `CrossplaySupport.kt` and classloader-isolated `ViaVersionBridge.kt` provide optional `ViaVersion` client protocol detection, pre-1.16 RGB/hex color downgrade helpers, Dialog (`>= 771`) / `item_model` (`>= 769`) capability checks, and startup diagnostics logging. `floodgate`, `Geyser-Spigot`, and `ViaVersion` are all optional (`paper-plugin.yml`, `provided` in the pom, never shaded).
- `src/main/resources/`: `paper-plugin.yml` (version filtered from `pom.xml`), default `config.yml`, `messages.yml`, `jukebox/`.

## Tests

| Where | What |
| --- | --- |
| `src/test/kotlin/dev/femitems/plugin/` (and `items/`, `jukebox/`) | JUnit 5 unit tests for the pure parts: config parsing, pack building, abilities, song readers, messages |
| `src/test/kotlin/dev/femitems/plugin/live/` | `LiveServerFakePlayerIT`: boots real Paper and Folia 26.3 servers and drives them with MCProtocolLib fake players (`FakePlayerClient`, `LiveServerHarness`) |

How to add a live test, and the pitfalls already hit, are in [Testing with fake players](testing.md).

## Adding a new item option (typical change)

1. Add the field to `CustomItemDefinition` (`CustomItems.kt`) and parse it in `ContentPackLoader.readItem`. Add the key to `ITEM_OPTIONS`, or the loader rejects it as an unknown option (`OPTION_HINTS` maps common misspellings to a "did you mean").
2. Apply it where the stack is built (`CustomItemService`) or in the service that handles the behaviour.
3. If it changes the pack (models, textures), do it in `ResourcePackBuilder` and keep the output deterministic.
4. Unit test the parsing; add a live fake-player check for what players see.
5. Document it in [Custom items](custom-items.md) (including the options table) and bump the version.
