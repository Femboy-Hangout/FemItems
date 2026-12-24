# How the Fem plugins fit together

[Back to the README](../README.md)

This page is for developers. It covers how FemItems, FemMobs and FemQuests work together on the server, the hooks between them, and how a change gets from a commit to the live server.

## The plugins

| Plugin | Repo | Build | Does |
| --- | --- | --- | --- |
| FemItems | [FemItems](https://github.com/Femboy-Hangout/FemItems) | Maven (`mvnw`) | Custom items, the resource pack, mob drops, recipes, jukebox |
| FemMobs | [FemMobs](https://github.com/Femboy-Hangout/FemMobs) | Gradle (`gradlew`) | Mob profiles, bosses, events, structure respawns, stacking, traders, NPCs, dialogs |
| FemQuests | [FemQuests](https://github.com/Femboy-Hangout/FemQuests) | Gradle (`gradlew`) | Questlines, the quest book, objectives, daily quests |
| FemEnchants, FemCore | separate | | Custom enchantments; `/settings`, rewards and other core features |
| FemItems-pack | [FemItems-pack](https://github.com/Femboy-Hangout/FemItems-pack) | | Hosts the built resource pack zip that players download |

All of them are Kotlin, Java 25, Paper and Folia 26.3, with a `paper-plugin.yml` and `folia-supported: true`. None has a compile-time dependency on another. They talk through scoreboard tags, persistent data (PDC) keys, Bukkit services and reflection, so each one still works when the others are missing.

## The hooks between them

```text
            scoreboard tags (forsaken.<mob>, femmobs.event.<event>, ...)
  FemMobs ───────────────────────────────────────────────────────────▶ FemItems
     │      PDC femmobs:loot_winner on the boss (who gets first-kill drops)   │
     │   ◀────────────────────────────────────────────────────────────────── │
     │      reads femitems:item on drops (which drops are boss loot)
     │
     │  reflection: femMobsOpenQuestline, femMobsNpcTalk,
     │  femMobsQuestNpcs, femMobsReadyQuestlines, femMobsQuestlines
     ▼
  FemQuests ── reflection: femQuestsNpcLocation (where the NPC stands) ──▶ FemMobs

  FemItems ── Bukkit services: FemItemsSkins (cosmetics API), FemCore /settings page
```

| Hook | From → to | How | Where in the code |
| --- | --- | --- | --- |
| Which mob is which | FemMobs → FemItems | FemMobs puts the profile's `scoreboard-tags` (e.g. `forsaken.frost_jarl`) on each mob; FemItems `mobs:` rules match on `entity-tag` | FemMobs `MobProfile.kt`; FemItems `ConfigParser.kt` / `FemItemsPlugin.onMobDeath` |
| Event-only drops | FemMobs → FemItems | Event mobs also get `femmobs.event.<event>`, structure mobs `femmobs.structure.<type>` | FemMobs `Events.kt`, `Structures.kt` |
| Boss loot winner | FemMobs → FemItems | PDC `femmobs:loot_winner` (UUID string) on the boss, set on the killing blow; FemItems gives first-kill drops, `announce` and `max-per-hour` to that player | FemMobs `BossLoot.kt` (`markWinner`); FemItems `FemItemsPlugin.onMobDeath` |
| Which drops are custom | FemItems → FemMobs | PDC `femitems:item` on every custom item stack; FemMobs hands only those to the winner | FemMobs `BossLoot.kt`, `FightReports.kt` |
| Mob spawners | FemItems ↔ FemMobs | FemItems (`spawners.yml`, `/femitems spawner`) gets the mob ids and entity types from `FemMobsPlugin.femItemsSpawnerMobs()` (reflection). The placed spawner holds the mob id in PDC `femitems:spawner_mob`; FemMobs reads it when the spawner goes off and spawns its mob instead | FemItems `items/MobSpawners.kt`; FemMobs `Spawners.kt` |
| Quest NPCs | FemMobs ↔ FemQuests | Reflection on the other plugin's main class: `QuestBridge` in FemMobs calls `femMobs*` methods on `FemQuestsPlugin`; FemQuests calls `femQuestsNpcLocation` on `FemMobsPlugin` | FemMobs `NpcFeature.kt` (`QuestBridge`); FemQuests `FemQuestsPlugin.kt` ("FemMobs NPCs"), `Npcs.kt` |
| Skins API | FemItems → any | `FemItemsSkins` interface registered in Bukkit's `ServicesManager` | FemItems `api/FemItemsSkins.kt`, `items/SkinApi.kt` |
| `/settings` Music page | FemItems → FemCore | A service FemCore finds by the interface's name (`settings/FemSettings.kt` must keep FemCore's exact names and types) | FemItems `settings/` |

**Reflection hooks are an API.** Renaming or changing the parameters of a `femMobs*` / `femQuests*` / `femItems*` method silently breaks the other plugin (it only logs a warning). Change both sides together.

## Mob death: who does what, in order

Several plugins handle the same `EntityDeathEvent`. Bukkit runs listeners by priority, and this order is what makes boss loot work:

| Priority | Plugin | What it does |
| --- | --- | --- |
| damage, `MONITOR` | FemMobs | On the lethal hit, marks the loot winner (`femmobs:loot_winner`) on the boss |
| `LOWEST` | FemMobs | Marks the winner if the damage hook missed it (e.g. `/kill`). FemItems also runs at `LOWEST` and the order between the two isn't fixed, so the damage hook is the one that matters |
| `LOWEST` | FemItems (2.46.0+) | Rolls the custom drops and adds them to `event.drops` |
| `LOW` | FemMobs | Takes the boss's custom drops out of `event.drops` and gives them to the winner (shared items split by damage) |
| `NORMAL` or later (not confirmed) | FemEnchants | Telekinesis moves the remaining drops into the killer's inventory |
| `HIGHEST` | FemMobs | Catches custom drops another plugin added late; tracks event drops for clean-up |

If FemItems rolled later than `LOW`, or Telekinesis ran before it, the killer would get everything (this was the 2.45/2.46 bug). If you add a plugin that touches drops, check where it sits in this table. The console line `Boss loot: <item> -> <player>` confirms a handout; `no custom drops` means the drops were gone before FemMobs looked.

## Player death: who does what, in order

| Priority | Plugin | What it does |
| --- | --- | --- |
| `LOWEST` | FemItems (2.51.0+) | Takes soulbound and personal items out of the drops and the inventory (saved on the player, back in the same slot on respawn); takes skins off the items that drop. Skips deaths that keep the inventory |
| `HIGHEST` | FemMobs | In an instance run with `keep-items`, keeps the inventory (its run worlds also have the `keepInventory` gamerule) |
| any | A graves plugin (GravesX) | Takes what's left. It never sees soulbound or personal items, whichever priority it uses and whether it reads the drops or the inventory |

Items a graves plugin gives back are brought up to date by FemItems as soon as they land in the inventory.

## Shared conventions

- **Folia first.** No `Bukkit.getScheduler()`; use the global, region, entity and async schedulers. Config is read into immutable snapshots held in `@Volatile` fields; anything shared between threads is `ConcurrentHashMap` or `Atomic*`. See FemItems' [CONTRIBUTING.md](../CONTRIBUTING.md#rules-that-matter-most).
- **Adventure text.** MiniMessage for config text, no `ChatColor`.
- **Scoreboards & tablist use bTAB (`TAB` / `TAB-Bridge`) only.** Never build a plugin-owned player sidebar scoreboard (`newScoreboard`, `setScoreboard`, `DisplaySlot`), tablist header/footer (`sendPlayerListHeaderAndFooter`), tablist name (`playerListName`), or player nametag team — doing so fights with **bTAB** (NEZNAMY's `TAB` + `VelocityScoreboardAPI` on Velocity and `TAB-Bridge` on every backend) and breaks roles, prefixes, sorting, and server sidebars. Expose any scoreboard or tablist values via **PlaceholderAPI** placeholders (or the optional `TabAPI` soft-depend, never shaded) so bTAB renders them centrally. *(Vanilla entity `scoreboardTags` and internal non-player mob glow teams are unrelated to player scoreboards/tablist and remain fine.)*
- **Config never gets rewritten** with the user's values lost. FemItems reports missing keys (`MissingKeys.kt`); FemMobs upgrades old configs with a `config-version` and only changes values still at an old default.
- **One version source.** `pom.xml` (FemItems) or `build.gradle.kts` (FemMobs, FemQuests). Bump it on every change; pushing a new version to `main` publishes a GitHub Release with the jar.
- **Admin permissions default to false**, even for ops (`femmobs.admin`, `femquests.admin`). Grant them with LuckPerms.
- **Docs in the same commit.** Every change players or admins can notice updates that plugin's docs; each `CONTRIBUTING.md` lists which page to update for what.
- **No player names or UUIDs** in commits, READMEs, release notes or test fixtures. Fight reports store players as "Player 1", "Player 2".

## Local testing

- **FemItems on its own:** `scripts/run-server.ps1` / `run-server.sh` starts a Paper or Folia dev server, and the live fake-player tests start their own servers (see [Development](development.md)).
- **All three together:** the team's test server folder (not in git; ask for a copy) runs Paper build 230, the same build as live, with FancyNpcs, PlaceholderAPI, LuckPerms and Lands. `start.bat -BuildPlugins` builds the three repos and copies the newest jar of each before starting. Its own README explains the permissions to give yourself.

## Releasing and deploying

1. Bump the version, commit, push to `main`. CI builds and tests; when it's green, a GitHub Release with the jar appears.
2. On the live server's panel, **back up first**: copy the plugin's `config.yml` and `messages.yml` (e.g. `config-before-2.4.yml.bak`).
3. Upload the new jar to `plugins/` and remove the old one.
4. Load it: `plm reload FemItems`, `plm reload FemMobs` or `plm reload FemQuests` loads the new jar without a restart. If something does need a restart, check with the team before doing one.
5. Watch the console: config upgrades (FemMobs lists what changed), missing keys (FemItems), errors.
6. **FemItems and textures:** if items or textures changed, upload the new `resourcepack/femitems-items.zip` to the FemItems-pack repo, wait for GitHub's raw cache (about 5 minutes), then `femitems pack` until it says the pack is verified.
7. Post the changelog for players.

Don't type commands or chat in the live console beyond what the deploy needs, and don't edit config files without a backup next to them.
