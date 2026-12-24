# Contributing to FemItems

Start here if you're new to the code. Read these next:

- [docs/architecture.md](docs/architecture.md): where things are in the code.
- [docs/plugin-ecosystem.md](docs/plugin-ecosystem.md): how FemItems works with FemMobs, FemQuests and the live server, and how to deploy.
- [docs/testing.md](docs/testing.md): how to write the live fake-player tests, and the pitfalls already hit.

## Setup

1. Install a **Java 25** JDK (IntelliJ: *File → Project Structure → SDK → Download JDK*, any vendor, version 25).
2. Clone the repo and open the folder in IntelliJ IDEA. It's a Maven project; IntelliJ imports `pom.xml` by itself.
3. Build from a terminal with the wrapper (no Maven install needed):

   ```bash
   ./mvnw clean verify          # Linux / macOS
   .\mvnw.cmd clean verify      # Windows
   ```

   The jar is `target/femitems-<version>.jar`.

## Running it

- **Quick dev server:** `scripts/run-server.ps1 -Platform paper` (or `scripts/run-server.sh --platform paper`) downloads Paper 26.3, installs the built jar and starts it. Use `folia` to try Folia.
- **With FemMobs and FemQuests:** the team's shared test server folder, see [plugin-ecosystem.md](docs/plugin-ecosystem.md#local-testing).

## Tests

| Command | What runs | Time |
| --- | --- | --- |
| `.\mvnw.cmd -B clean verify` | Build and unit tests | under a minute |
| `.\mvnw.cmd -B clean verify -P live-test` | Also starts real Paper and Folia servers and plays through features with fake players | about 8 minutes |
| `... -P live-test "-Dlive.platform=paper"` | The live tests on one platform, while iterating | about 4 minutes |

Every change should come with a unit test for the logic and a live fake-player check for what players see ([docs/testing.md](docs/testing.md) explains how). CI runs both on every push.

## Rules that matter most

- **Folia safety.** Never use `Bukkit.getScheduler()`, `BukkitRunnable` or `entity.teleport(...)`. Use the global, region, entity or async scheduler and `teleportAsync`. Shared state is an immutable snapshot in a `@Volatile` field, or a concurrent collection.
- **Adventure text**, not `ChatColor` or `setDisplayName`.
- **Scoreboards & tablist (bTAB / TAB only).** Never create custom Bukkit/Paper player sidebar scoreboards (`newScoreboard`, `setScoreboard`, `DisplaySlot`), custom tablist headers/footers (`sendPlayerListHeaderAndFooter`), custom tablist names (`playerListName`), or custom player nametag teams. FemboyMC uses **bTAB** (NEZNAMY's `TAB` + `VelocityScoreboardAPI` on the proxy with `TAB-Bridge` + `PlaceholderAPI` on backend servers) for everything scoreboard- and tablist-related; expose data via PlaceholderAPI placeholders (or optional `TabAPI` if programmatic control is ever needed) instead.
- **Bump the version** in `pom.xml` on every change: patch for fixes, minor for new features. `paper-plugin.yml` takes it from there.
- **Don't break server configs.** Never rewrite a user's file; new settings need a default in the bundled file, and `MissingKeys` reports them.
- **Don't break other plugins.** PDC keys (`femitems:item`, ...), message plain texts the tests match on, the `FemItemsSkins` API and the FemCore settings interface are used elsewhere. See [plugin-ecosystem.md](docs/plugin-ecosystem.md#the-hooks-between-them).
- **Docs.** Every change updates the docs in the same commit. See [Keeping the docs up to date](#keeping-the-docs-up-to-date).
- **Privacy.** No player names or UUIDs in commits, docs, release notes or test data.

## Keeping the docs up to date

**Every change that players or admins can notice updates the docs in the same commit.** A feature isn't done until it's documented, and a pull request or commit that adds or changes a command, permission, setting, message, file or behaviour without touching the docs is incomplete. CI adds a warning to the run when code changed and no documentation did.

| You changed | Update |
| --- | --- |
| A command or subcommand | README: Commands (and Permissions if it has its own) |
| A permission | README: Permissions and Commands |
| An item option (`items.yml`) | [docs/custom-items.md](docs/custom-items.md), including the "All item options" table |
| A recipe type or recipe option | [docs/recipes.md](docs/recipes.md) |
| A drop rule option, `blocked-loot`, PvP or advancement setting | [docs/mob-drops.md](docs/mob-drops.md) |
| Mob spawners | [docs/mob-spawners.md](docs/mob-spawners.md) |
| Resource pack building, hosting or checking | [docs/resource-pack.md](docs/resource-pack.md) |
| Jukebox, songs, discs | [docs/jukebox.md](docs/jukebox.md) |
| Something players see or do | README: For players |
| A new file or folder in `plugins/FemItems/` | README: Files |
| A common mistake or confusing error | README: Troubleshooting |
| Build, tests, CI | [docs/development.md](docs/development.md), [docs/testing.md](docs/testing.md) |
| Code structure | [docs/architecture.md](docs/architecture.md) |
| Hooks with FemMobs, FemQuests, FemCore or the mob-death order | [docs/plugin-ecosystem.md](docs/plugin-ecosystem.md) |

Also:

- Fix every place that mentions the old behaviour; search the docs for the command or setting name.
- Keep examples working: copy them from a real, loaded config where possible.
- Developer-facing changes (new classes, hooks between plugins, build or release steps) go in `docs/architecture.md`, this file, or [How the Fem plugins fit together](https://github.com/Femboy-Hangout/FemItems/blob/main/docs/plugin-ecosystem.md).
- The player changelog in the release notes comes from the commit messages, so say what changed for players there too.
- No player names or UUIDs anywhere in the docs.

## Workflow

1. Make the change, bump the version, add tests, update the docs.
2. Run `.\mvnw.cmd -B clean verify -P live-test` and make sure it passes.
3. Commit to `main` with a short message saying what changed for players, e.g. `Blink keeps your momentum (2.47.0)`.
4. Push. CI builds, tests on Paper and Folia, and (for a new version) publishes a GitHub Release with the jar.
5. Deploy as described in [plugin-ecosystem.md](docs/plugin-ecosystem.md#releasing-and-deploying).

## When CI fails

Open the run on GitHub (*Actions* tab) and expand the red step.

- A failed download (`wget: Failed to fetch`, Paper or Folia download errors) is GitHub's network, not the code: *Re-run jobs*.
- In the live tests, the *Upload live test logs on failure* step attaches the server logs as an artifact; the failing assertion names the platform (`[paper]` / `[folia]`).
- A version that already has a release doesn't publish again: bump the version.
