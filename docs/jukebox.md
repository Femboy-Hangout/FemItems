# Jukebox and music

[Back to the README](../README.md)

The jukebox feature (formerly the standalone **FemJukebox** plugin) plays Note Block Studio music and resource-pack disc tracks. Its files live in `plugins/FemItems/jukebox/`:

## Files

| File / folder | Purpose |
| :--- | :--- |
| `config.yml` | Bossbar on/off and color, hearing `radius` (default 32 blocks), `default-volume`, and `tick-interval`. |
| `convert/` | Drop `.nbs` files here. They are converted to `.gnbs` in `gnbs/` (the originals are kept). |
| `gnbs/` | GMusic-format `.gnbs` songs (timed rows, repeats, reusable parts, note stoppers, custom instruments). |
| `gnbs-sounds.yml` | Maps custom-instrument sample paths (with or without `.ogg`) to resource-pack sound events. |
| `resource-pack-discs.yml` | Resource-pack disc tracks (`pack-<id>`), for example the bundled Lucy's Mixtape Pigstep, Ward, Stal, and Relic. Players need the resource pack to hear them. |

## Adding songs

Drop `.nbs` files (from [Open Note Block Studio](https://opennbs.org)) into `convert/`; they are converted to `.gnbs` in `gnbs/` and show up in `/femjukebox songs`. Songs are limited to 1,000,000 notes and 5,000,000 expanded rows (repeats and nested parts), so a broken or malicious `.gnbs` file is skipped with a warning instead of exhausting server memory. New or changed files in `convert/` and `gnbs/` are picked up automatically; `/femjukebox reload` also reloads `config.yml` and the mapping files.

## Upgrading from the standalone FemJukebox plugin

 remove `FemJukebox.jar`. On first start FemItems copies `plugins/FemJukebox/` into `plugins/FemItems/jukebox/`. Existing Custom Jukebox blocks/items, inserted discs, per-jukebox volumes, and mapped discs keep working (their data keys are unchanged). If both plugins are installed, FemItems leaves its jukebox disabled and logs an error.

## Commands

| Command | Permission | What it does |
| :--- | :--- | :--- |
| `/femjukebox` | — | Shows the command list. |
| `/femjukebox gui` | — | Opens playback controls and the song list. |
| `/femjukebox songs` | — | Lists songs (admins also see resource-pack disc tracks). |
| `/femjukebox play <song>` | — | Plays a song to you and players within the radius. Disc-only tracks require `femjukebox.admin`. |
| `/femjukebox pause` / `resume` / `stop` / `shuffle` | — | Controls your playback; shuffle picks a random song when one ends. |
| `/femjukebox give [player] [amount]` | `femjukebox.admin` | Gives Custom Jukebox items. |
| `/femjukebox disc <song> [player]` | `femjukebox.admin` | Gives a disc mapped to a song. |
| `/femjukebox map <song>` | `femjukebox.admin` | Maps the item in your main hand to a song, keeping its look and other data. |
| `/femjukebox reload` | `femjukebox.admin` | Converts NBS imports and reloads songs and jukebox settings. |

`femjukebox.admin` defaults to operators. Song IDs with spaces must be quoted (`/femjukebox play "My Song"`); tab completion does this for you.

## Music settings in FemCore's `/settings`

FemCore's `/settings` menu (FemCore 1.0-039-DEV or newer) gets a **Music** page from FemItems: shuffle on/off, and your own playback volume (click louder, right-click quieter, 0–200%). Both last until you leave, like the commands. Its texts are `jukebox.settings` in `messages.yml`. Without FemCore nothing changes. Since 2.49.0 the shuffle button tells FemCore whether it's on (its glint override is set to `false` when off), so FemCore 1.0-040-DEV or newer shows a lime ON or gray OFF dye under it; the volume button has none.

## Using a Custom Jukebox

Place a Custom Jukebox item, then right-click it while holding a mapped disc (or a configured resource-pack disc) to insert it and start playback for everyone nearby. Right-clicking a jukebox that already holds a disc opens the GUI instead of replacing the disc. The disc pops out on top of the jukebox when the song ends, playback is stopped, or another song is chosen; the GUI's **Deposited discs** page ejects it into your inventory. The GUI's **Volume -/+** buttons change that jukebox's shared volume (0–200%), saved on the block. Breaking the jukebox stops playback and drops both the jukebox item and its disc. Ordinary jukeboxes keep vanilla behaviour. Resource-pack tracks cannot seek, so resuming one restarts it.
