# AGENTS.md — AI & Contributor Guidelines for FemItems

Read and follow [CONTRIBUTING.md](./CONTRIBUTING.md) and [docs/plugin-ecosystem.md](./docs/plugin-ecosystem.md) before making changes.

## Key Network Rules

- **Scoreboards & Tablist — Use bTAB (`TAB` / `TAB-Bridge`) Only:**
  - **NEVER** create or assign custom Bukkit/Paper player sidebar scoreboards (`Bukkit.getScoreboardManager().newScoreboard`, `player.setScoreboard(...)`, `DisplaySlot.SIDEBAR` / `BELOW_NAME` / `PLAYER_LIST`), custom tablist headers/footers (`player.sendPlayerListHeaderAndFooter(...)`), custom player tablist names (`player.playerListName(...)`), or custom player nametag teams.
  - FemboyMC uses **bTAB** (NEZNAMY's `TAB` + `VelocityScoreboardAPI` on Velocity with `TAB-Bridge` + `PlaceholderAPI` on backend servers) as the single source of truth for all scoreboards and tablist formatting.
  - **ALWAYS** expose any scoreboard or tablist data as **PlaceholderAPI** placeholders so bTAB renders it centrally (or use the optional `me.neznamy.tab.api.TabAPI` soft-depend, never shaded, only if programmatic control is strictly needed).
- **Folia & Paper 26.3 Safety:** Never use `Bukkit.getScheduler()`, `BukkitRunnable`, or synchronous `entity.teleport(...)`. Use Folia's global/region/entity/async schedulers and `teleportAsync`.
- **Adventure Text:** Use MiniMessage / Adventure components, never legacy `ChatColor` or `§` codes.
- **Crossplay:** Keep optional ViaVersion, Geyser, Floodgate, and Cumulus hooks strictly classloader-isolated (`softdepend`, never shaded), and use Bedrock Cumulus forms for chest GUIs and large text blocks.
- **Docs & Tests:** Update the relevant docs in the same commit and run `./mvnw clean verify` (JDK 25).
