# Development

[Back to the README](../README.md)

## Build

Build with the bundled Maven Wrapper and Java 25:

```bash
# Linux / macOS
./mvnw clean verify

# Windows (PowerShell)
.\mvnw.cmd clean verify
```

The project compiles against Paper API 26.3 (the oldest supported version) and the same jar runs on 26.4. To check a newer Paper, build with `-Dpaper.api.version=26.4.1.build.83-alpha`: it must compile, and the Paper/Bukkit methods the jar uses must keep the same signatures (where one changed type between versions, such as the equippable sound, `EquipSounds` calls whichever the server has). It declares `folia-supported: true` in `paper-plugin.yml`, bundles `kotlin-stdlib` via `maven-shade-plugin`, and registers commands through Paper's Brigadier lifecycle API. Use `/femitems reload` for configuration updates and a server restart for plugin JAR updates.

## Automated CI/CD builds

Every push to GitHub runs [`.github/workflows/build.yml`](../.github/workflows/build.yml):
1. Compiles Kotlin (Java 25 bytecode) and executes the JUnit 5 unit test suite.
2. Packages and uploads `target/femitems-<version>.jar` as a downloadable GitHub Actions workflow artifact.
3. Boots live **Paper 26.3** and **Folia 26.3** servers with headless MCProtocolLib fake players (`LiveServerFakePlayerIT`) to test permissions, player-initiated `/femitems reload`, custom shaped/shapeless recipes, `/femitems debug`, live custom-named mob kills & drop pickups, invalid-config reload resilience, and the jukebox (song reload, personal music heard only by its player and locked without `femjukebox.personal`, jukebox playback heard by nearby players, pause/resume/stop, disc insertion/ejection, and the GUI).
4. On pushes to `main` (or `v*` tags) with a new `<version>` in `pom.xml`, automatically tags `v<version>` and publishes a GitHub Release with the JAR attached.

## Testing workflow

How to write the live tests: [Testing with fake players](testing.md).

- **Unit tests (JUnit 5):**
  ```bash
  ./mvnw clean verify          # Linux / macOS
  .\mvnw.cmd clean verify      # Windows
  ```
- **Live Paper 26.3 & Folia 26.3 fake-player functional tests (required on every change):**
  ```bash
  ./mvnw -B verify -P live-test      # Linux / macOS
  .\mvnw.cmd -B verify -P live-test  # Windows
  ```
  *(Pass `"-Dlive.platform=paper"` or `"-Dlive.platform=folia"` to run a single server platform while iterating.)*
- **Interactive local dev server (Paper or Folia 26.3):**
  ```bash
  ./scripts/run-server.sh --platform paper                                # Linux / macOS
  powershell -ExecutionPolicy Bypass -File .\scripts\run-server.ps1 -Platform paper # Windows
  ```
