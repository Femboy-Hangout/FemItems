# Jukebox and music

[Back to the README](../README.md)

The jukebox feature (formerly the standalone **FemJukebox** plugin) plays Note Block Studio music and resource-pack disc tracks. Its files live in `plugins/FemItems/jukebox/`:

## Files

| File / folder | Purpose |
| :--- | :--- |
| `config.yml` | Bossbar on/off and color, hearing `radius` (default 32 blocks), `default-volume`, `tick-interval`, `disc-storage` (disc storage and playlists, off by default), `player-jukebox` (the craftable Custom Jukebox's item, groups and songs) and `credits` (song credits set by hand). |
| `convert/` | Drop `.nbs` files here. They are converted to `.gnbs` in `gnbs/` (the originals are kept). |
| `gnbs/` | GMusic-format `.gnbs` songs (timed rows, repeats, reusable parts, note stoppers, custom instruments). Its folders are the [song groups](#song-groups-and-credits). |
| `gnbs-sounds.yml` | Maps custom-instrument sample paths (with or without `.ogg`) to resource-pack sound events. |
| `resource-pack-discs.yml` | Resource-pack disc tracks (`pack-<id>`), none on a new server; [examples/jukebox/resource-pack-discs.yml](examples/jukebox/resource-pack-discs.yml) has the SMP's four (Pigstep, Ward, Stal and Relic replaced by its resource pack). Players need the resource pack to hear them. |

## Adding songs

Drop `.nbs` files (from [Open Note Block Studio](https://opennbs.org)) into `convert/`; they are converted to `.gnbs` in `gnbs/` and show up in `/femjukebox songs`. Songs are limited to 1,000,000 notes and 5,000,000 expanded rows (repeats and nested parts), so a broken or malicious `.gnbs` file is skipped with a warning instead of exhausting server memory. New or changed files in `convert/` and `gnbs/` are picked up automatically; `/femjukebox reload` also reloads `config.yml` and the mapping files.

## Song groups and credits

Songs are sorted into groups by folder, and each group gets its own button in the jukebox menu:

| Folder | Group | Meant for |
| :--- | :--- | :--- |
| `gnbs/originals/` | **Originals** | The server's own songs. The Custom Jukebox plays this group. |
| `gnbs/covers/` | **Covers** | Note block remakes of real songs. |
| any other folder, e.g. `gnbs/anime/` | named after the folder ("Anime") | Whatever you like. |
| loose in `gnbs/` | **Other songs** | Songs not sorted yet. |
| `resource-pack-discs.yml` | **Custom discs** | Resource-pack tracks, admins only (as before). |

To sort a song, move its `.gnbs` file into a folder; the jukebox reloads by itself. The `.nbs` in `convert/` can stay where it is: a song that's converted again updates the `.gnbs` wherever you moved it. A new `.nbs` dropped in `convert/covers/` lands in `gnbs/covers/`. A song's id is still its file name, so moving it doesn't break discs, `/femjukebox play` or `player-jukebox.songs`. Two files with the same name in different folders load once (the first by path, with a warning).

**Credits** come from the `.nbs` file: Note Block Studio's song properties *Author*, *Original author* and *Description*. They're kept in the `.gnbs` as `Author`, `OriginalAuthor` and `Description`. They show on the song pages, on discs (`/femjukebox disc`) and on the now-playing bar:

- A song that names an original author, or sits in `covers/`, is a cover: "Cover of *original author*" and "Arranged by *author*" (who made the file), or "Arranger unknown" when the file doesn't say. The now-playing bar shows the title and who arranged it.
- Any other song: "By *author*".
- The description shows under it when it's 40 characters or shorter (like a genre).

For a file with wrong or empty credits, set them in `credits:` of `jukebox/config.yml`, by song id (any case); a field you leave out keeps the file's, and `""` clears it:

```yaml
credits:
  "Some Song":
    author: "Who made this version"
    original-author: "Who made the real song"
    description: "Synthwave"
```

All the wording is under `jukebox.credits` in `messages.yml` (`cover-of`, `arranged-by`, `arranger-unknown`, `by`, `description`, and the bar's `bar-cover`, `bar-cover-unknown`, `bar-by`, `bar`, `bar-paused`), and the group names are `jukebox.menu.group-originals`, `group-covers`, `group-other` and `group-custom-discs`.

## Upgrading from the standalone FemJukebox plugin

 remove `FemJukebox.jar`. On first start FemItems copies `plugins/FemJukebox/` into `plugins/FemItems/jukebox/`. Existing Custom Jukebox blocks/items, inserted discs, per-jukebox volumes, and mapped discs keep working (their data keys are unchanged). If both plugins are installed, FemItems leaves its jukebox disabled and logs an error.

## Commands

| Command | Permission | What it does |
| :--- | :--- | :--- |
| `/femjukebox` | — | Shows the command list. |
| `/femjukebox gui` | `femjukebox.personal` | Opens your personal music controls and the song list (titled "Jukebox"; not tied to a jukebox block). |
| `/femjukebox songs` | — | Lists songs, one line per group once songs are in group folders (admins also see resource-pack disc tracks). |
| `/femjukebox play <song>` | `femjukebox.personal` | Plays a note block song only you can hear (see [Personal music](#personal-music)): free songs and the covers you've unlocked. Resource-pack disc tracks only play in a jukebox. |
| `/femjukebox pause` / `resume` / `stop` / `shuffle` | `femjukebox.personal` | Controls your personal music; shuffle picks a random song when one ends. |
| `/femjukebox give [player] [amount] [admin\|custom]` | `femjukebox.admin` | Gives jukeboxes: an **Admin Jukebox** (the default; every song) or a **Custom Jukebox** (`custom`; the craftable one with its own songs). |
| `/femjukebox disc <song> [player]` | `femjukebox.admin` | Gives a disc mapped to a song. |
| `/femjukebox map <song>` | `femjukebox.admin` | Maps the item in your main hand to a song, keeping its look and other data. |
| `/femjukebox unlock <player> <song>` / `lock <player> <song>` | `femjukebox.admin` | Adds a cover to a player's library, or takes it out. Online players only. |
| `/femjukebox library <player>` | `femjukebox.admin` | Lists the covers a player has unlocked. Online players only. |
| `/femjukebox reload` | `femjukebox.admin` | Converts NBS imports and reloads songs and jukebox settings. |

`femjukebox.admin` defaults to operators. Song IDs with spaces must be quoted (`/femjukebox play "My Song"`); tab completion does this for you.

## Personal music

`/femjukebox play` and `/femjukebox gui` play music that **only you hear**. The sound comes from where you stand and follows you, and nobody near you hears it. Jukebox blocks are still shared: everyone within the `radius` hears them. Personal music is note block songs only (resource-pack disc tracks are physical discs, so they play in a jukebox, for admins too), and only the songs you have: every song outside the [earnable groups](#earning-covers) plus the covers in your library.

Personal music needs `femjukebox.personal`. Nobody has it by default (`femjukebox.admin` holders do), so a server can hand it out, for example as a tier reward:

```
lp user <player> permission set femjukebox.personal true
```

Without it, `/femjukebox play`, `gui`, `pause`, `resume`, `stop` and `shuffle` answer with `jukebox.personal-locked` from `messages.yml` ("Personal music is a tier reward. You can still use jukeboxes."), `/femjukebox help` lists only `songs`, and the `/settings` Music page is hidden. Everyone can still use vanilla and Custom Jukeboxes. The permission is checked each time, so giving or taking it works at once, without rejoining.

## Earning covers

Covers have to be earned one by one; every other song is free. Each player has a **song library** of the covers they've unlocked. It decides what they can pick in personal music and at a Custom Jukebox, whoever's jukebox it is; everyone nearby still hears what they pick. Covers you don't have show up greyed out with how to get them, and the group button says how many you've unlocked ("3 of 24 unlocked"). Admins (`femjukebox.admin`) have every cover, and the Admin Jukebox plays everything as before.

**Mystery Discs** unlock them:

1. **Disc Fragments** drop from FemMobs mobs (any profile mob: events, invasions, bosses, dungeons; and structure mobs). The example rule gives a 6% chance per kill, only for a player's own kill with at least a quarter of the damage, and at most 5 fragments per player per hour. Fragments can be traded.
2. **8 Disc Fragments around a note block** craft a Mystery Disc. It's bound to whoever crafts it (`personal: true`, its tooltip says so): it can't be dropped, stored or handed over.
3. **Right-click it** to unlock a random cover you don't have yet. It's used up, and it tells you where to play the song: with `/femjukebox play` if you have personal music, or in a Custom Jukebox. One redemption per player every 24 hours (`mystery-disc.cooldown-hours`); another disc waits in your inventory until then. Once you have every cover it refuses and you keep the disc.

The items, drop rule and recipe aren't on a new server; copy them from [examples/jukebox/mystery-discs/](examples/jukebox/mystery-discs/) (the items into a content pack, the rule into `drops/`, the recipe into `recipes/`). The example items look like a glowing Music Disc 5 and one of its fragments (no textures, so no resource-pack change); the disc has `jukebox-playable: false`, so no jukebox takes it. In `jukebox/config.yml`:

```yaml
library:
  earnable-groups:      # groups players unlock one by one; everything else is free
    - covers
mystery-disc:
  item: custom:mystery_disc   # the content-pack item that is a Mystery Disc
  cooldown-hours: 24          # 0 = no wait
```

The library is saved on the player. Staff can change it with `/femjukebox unlock` / `lock` and look at it with `/femjukebox library` (online players). Texts: `jukebox.song-locked`, `mystery-*` and `library*` in `messages.yml`.

## Music settings in FemCore's `/settings`

FemCore's `/settings` menu (FemCore 1.0-039-DEV or newer) gets a **Music** page from FemItems for players with [personal music](#personal-music): shuffle on/off, and your own playback volume (click louder, right-click quieter, 0–200%). Both last until you leave, like the commands. Its texts are `jukebox.settings` in `messages.yml`. Without FemCore nothing changes. Since 2.49.0 the shuffle button tells FemCore whether it's on (its glint override is set to `false` when off), so FemCore 1.0-040-DEV or newer shows a lime ON or gray OFF dye under it; the volume button has none.

## Admin Jukebox and Custom Jukebox

There are three kinds of jukebox:

| Jukebox | How you get it | Songs |
| :--- | :--- | :--- |
| **Vanilla jukebox** | Crafted as usual | Works exactly like vanilla, plus [disc storage and a playlist](#disc-storage-and-playlists) when that is switched on. |
| **Admin Jukebox** | `/femjukebox give [player] [amount]` | All music: every song, plain vanilla discs, mapped discs and resource-pack discs, plus the admin **Custom discs** page for admins and [disc storage and a playlist](#disc-storage-and-playlists) when that is switched on. Only players with `femjukebox.use.admin` or `femjukebox.admin` (both op by default) can use one; anyone else gets a message when right-clicking it. Jukeboxes and items from before 2.55.0 (called Custom Jukebox then) are Admin Jukeboxes. |
| **Custom Jukebox** | Crafted, once you add its recipe (see below), or `/femjukebox give [player] [amount] custom` | The groups in `player-jukebox.groups` (Originals by default), the single songs in `player-jukebox.songs` of `jukebox/config.yml`, and the covers the player picking a song has unlocked: it refuses discs of other songs (with a message), and shuffle only picks from them. |

The Custom Jukebox is a content-pack item, so it shows up in `/items` with its recipe once both are added. Add it to your `items.yml` (the id must match `player-jukebox.item`, `custom:custom_jukebox` by default) with `material: jukebox`, for example:

```yaml
items:
  custom_jukebox:
    material: jukebox
    name: "<gradient:#ff7eb6:#c084fc>Custom Jukebox</gradient>"
    lore: ["<gray>Plays the server's own songs.", "<gray>Right-click it for the controls."]
    category: Crafted Gear
```

The recipe isn't added by default: the bundled `config.yml` has it as `recipes.custom_jukebox`, commented out (amethyst shards in the corners, note blocks on the sides, a diamond in the middle). Remove the `#` in front of those lines and run `/femitems reload` to add it. Without the item, the recipe is skipped like any recipe for a missing item.

```yaml
# jukebox/config.yml
player-jukebox:
  item: custom:custom_jukebox
  groups:          # whole song groups (folders in gnbs/); without this line: originals
    - originals
  songs:           # single songs on top of those
    - Rainy Window
```

Breaking a jukebox drops the same kind again. An Admin Jukebox only drops as one for players with `femjukebox.admin`; anyone else gets a plain jukebox, so admin jukeboxes don't spread.

The menu's top row has a button for each song group the jukebox has songs in (with how many, or how many you've unlocked), then **Custom discs** for admins on an Admin Jukebox. A Custom Jukebox also lists the covers, each player's own unlocked ones playable (see [Earning covers](#earning-covers)). Each group's page has 45 songs a page, with **Previous page** / **Next page** buttons when there are more.

## Disc storage and playlists

Vanilla jukeboxes and the Admin Jukebox can store up to 18 discs and play them as a playlist (the Custom Jukebox can't; it only plays its own songs). It's **off by default**; switch it on in `jukebox/config.yml` and run `/femjukebox reload`:

```yaml
disc-storage:
  enabled: true
```

While it's off, sneak + right-click does what it does in vanilla and the Admin Jukebox has no storage button. Discs stored while it was on stay stored and still drop when the jukebox is broken.

- **Open the storage page:** sneak and right-click a vanilla jukebox with an empty hand (vanilla would pop the record out). On an Admin Jukebox, use **Disc storage & playlist** in its menu. Protection plugins (like Lands) that block using the jukebox also block this.
- **Store a disc:** click it in your inventory while the page is open. A vanilla jukebox takes music discs; the Admin Jukebox takes anything it can play.
- **Take one out:** click it on the page.
- **Play in order** plays the stored discs one after another and starts over after the last; **Shuffle** picks a random different one each time; **Stop** stops. Storing or taking out discs while it plays updates the playlist.
- The discs stay stored while they play (the sound comes from the jukebox, like a song), so a vanilla jukebox's own record slot is left alone: starting a playlist pops out a record that's in it, and putting a record in stops the playlist.
- Breaking the jukebox, or an explosion or fire destroying it, drops the stored discs. They are saved on the block, so they survive restarts; a playlist that was playing doesn't start again by itself after a restart.

## Using a jukebox

Place an Admin Jukebox or Custom Jukebox item, then right-click it while holding a mapped disc (or a configured resource-pack disc) to insert it and start playback for everyone nearby. Right-clicking a jukebox that already holds a disc opens the GUI instead of replacing the disc. The disc pops out on top of the jukebox when the song ends, playback is stopped, or another song is chosen; the GUI's **Deposited discs** page ejects it into your inventory. The GUI's **Volume -/+** buttons change that jukebox's shared volume (0–200%), saved on the block. Breaking the jukebox stops playback and drops both the jukebox item and its disc. Ordinary jukeboxes keep vanilla behaviour. Resource-pack tracks cannot seek, so resuming one restarts it.
