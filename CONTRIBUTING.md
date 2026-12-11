# Contributing to FemItems

Start here if you're new to the code. Read these next:

- [docs/architecture.md](docs/architecture.md): where things are in the code.
- [docs/plugin-ecosystem.md](docs/plugin-ecosystem.md): how FemItems works with FemMobs, FemQuests and the live server, and how to deploy.
- [AGENTS.md](AGENTS.md): the full engineering rules (Folia safety, testing procedure). It's written for AI agents, but humans follow the same rules.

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

Every change should come with a unit test for the logic and a live fake-player check for what players see (AGENTS.md section 5 explains how). CI runs both on every push.

## Rules that matter most

- **Folia safety.** Never use `Bukkit.getScheduler()`, `BukkitRunnable` or `entity.teleport(...)`. Use the global, region, entity or async scheduler and `teleportAsync`. Shared state is an immutable snapshot in a `@Volatile` field, or a concurrent collection.
- **Adventure text**, not `ChatColor` or `setDisplayName`.
- **Bump the version** in `pom.xml` on every change: patch for fixes, minor for new features. `paper-plugin.yml` takes it from there.
- **Don't break server configs.** Never rewrite a user's file; new settings need a default in the bundled file, and `MissingKeys` reports them.
- **Don't break other plugins.** PDC keys (`femitems:item`, ...), message plain texts the tests match on, the `FemItemsSkins` API and the FemCore settings interface are used elsewhere. See [plugin-ecosystem.md](docs/plugin-ecosystem.md#the-hooks-between-them).
- **Docs.** New options and commands go in the README or the matching page in `docs/`.
- **Privacy.** No player names or UUIDs in commits, docs, release notes or test data.

## Workflow

1. Make the change, bump the version, add tests, update docs.
2. Run `.\mvnw.cmd -B clean verify -P live-test` and make sure it passes.
3. Commit to `main` with a short message saying what changed for players, e.g. `Blink keeps your momentum (2.47.0)`.
4. Push. CI builds, tests on Paper and Folia, and (for a new version) publishes a GitHub Release with the jar.
5. Deploy as described in [plugin-ecosystem.md](docs/plugin-ecosystem.md#releasing-and-deploying).

## When CI fails

Open the run on GitHub (*Actions* tab) and expand the red step.

- A failed download (`wget: Failed to fetch`, Paper or Folia download errors) is GitHub's network, not the code: *Re-run jobs*.
- In the live tests, the *Upload live test logs on failure* step attaches the server logs as an artifact; the failing assertion names the platform (`[paper]` / `[folia]`).
- A version that already has a release doesn't publish again: bump the version.
