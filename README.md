# FemItems

FemItems is a Paper and Folia 26.3 and 26.4 plugin (Kotlin, Java 25) for custom items. It covers:

- **Custom items with their own textures**, like ItemsAdder or Nexo: weapons, tools, armour with its own worn look, materials, food, decorations, 3D models from Blockbench.
- **Item powers**: armour set bonuses, right-click abilities, on-hit effects, particle auras.
- **Mob drops**: custom drops for FemMobs bosses and ordinary mobs, with anti-farm safeguards.
- **Recipes**: shaped, shapeless, smelting and smithing upgrades, using vanilla or custom items.
- **A resource pack** built from your items, checked before players get it.
- **A jukebox**: Note Block Studio music and custom music discs (formerly the FemJukebox plugin).
- **Cosmetics**: personal items and skins that other plugins can hand out.

Everything is in YAML and reloads live with `/femitems reload`.

## Contents

- [Install](#install)
- [Quick start: your first custom item](#quick-start-your-first-custom-item)
- [For players](#for-players)
- [Commands](#commands)
- [Permissions](#permissions)
- [Files](#files)
- [Troubleshooting](#troubleshooting)
- Detailed guides:
  - [Custom items](docs/custom-items.md): every item option, abilities, set bonuses, skins and menus
  - [Recipes](docs/recipes.md): crafting, smelting and smithing upgrades
  - [Mob drops and loot](docs/mob-drops.md): drop rules, farm safeguards and blocked vanilla loot
  - [Mob spawners](docs/mob-spawners.md): make your own spawners for FemMobs mobs
  - [Resource pack](docs/resource-pack.md): hosting the pack and updating it
  - [Jukebox and music](docs/jukebox.md): songs, Custom Jukeboxes and discs
  - [Development](docs/development.md): building, tests and CI
  - [Testing with fake players](docs/testing.md): writing the live Paper and Folia tests
- For developers:
  - [Contributing](CONTRIBUTING.md): setup, tests, rules and workflow
  - [Architecture](docs/architecture.md): where things are in the code
  - [How the plugins fit together](docs/plugin-ecosystem.md): FemItems, FemMobs and FemQuests hooks, mob-death order, deploying

## Install

1. Get the jar: download `femitems-<version>.jar` from the [latest release](../../releases/latest), or build it (see [Development](docs/development.md)).
2. Put it in the `plugins` folder of a **Paper** or **Folia** server on **26.3 or 26.4** running **Java 25**, and start the server.
3. FemItems creates `plugins/FemItems/` with `config.yml` (settings), `drops/` (mob drops), `recipes/`, `messages.yml`, `contents/` (your items) and `jukebox/`.
4. Set up the resource pack so players see the textures: [Resource pack](docs/resource-pack.md). Behind Velocity, keep `mode: external`.
5. After editing any file, run `/femitems reload`. A config with a mistake is rejected with its line number, and the previous config stays active.

**Updating.** Replace the jar, then `plm reload FemItems` (or restart). Your files are never rewritten. If the new version added settings your files don't have, the console lists each one with its default, e.g. `[config.yml] 'resource-pack.required' is missing - the default is: false`. Copy the ones you want to change from the jar's defaults.

## Quick start: your first custom item

1. Make a content pack folder: `plugins/FemItems/contents/myserver/`.
2. Add a 16x16 texture at `plugins/FemItems/contents/myserver/textures/item/ruby_sword.png`.
3. Add `plugins/FemItems/contents/myserver/items.yml`:

   ```yaml
   items:
     ruby_sword:
       name: "<red>Ruby Sword"
       lore: ["&7Forged from deep rubies"]
       material: DIAMOND_SWORD      # behaves like a diamond sword
       texture: item/ruby_sword     # textures/item/ruby_sword.png
       attack-damage: 9             # the tooltip's total (diamond sword: 7)
   ```

4. Run `/femitems reload`, then upload the new pack (`plugins/FemItems/resourcepack/femitems-items.zip`) and run `/femitems pack` until it says the pack matches.
5. Try it: `/femitems give <you> myserver:ruby_sword`.
6. Let players get it. A recipe in any `.yml` file in `recipes/` (for example `recipes/myserver.yml`), written without the `recipes:` line:

   ```yaml
   ruby_sword:
     type: shaped
     shape: [" R ", " R ", " S "]
     ingredients: { R: REDSTONE_BLOCK, S: STICK }
     result: { item: myserver:ruby_sword }
   ```

   or a drop from a mob, in a file in `drops/`:

   ```yaml
   ruby_zombies:
     entity: ZOMBIE
     drops:
       - { item: myserver:ruby_sword, chance: 0.01 }
   ```

   Run `/femitems reload` again. Players can now look the item up in `/items`, which says how to get it.

The full list of item options is in [Custom items](docs/custom-items.md#all-item-options).

## For players

| What | How |
| --- | --- |
| See every custom item | `/items` (or `/customitems`). Opens a menu by category. Each item says how to get it: the recipe, the smithing upgrade, the furnace, or which mob drops it and how often. Items another plugin makes can be listed too, with their recipe ([`display-only`](docs/recipes.md#showing-another-plugins-item-and-recipe-display-only)). |
| Armour set bonuses | Wear all pieces of a set. The action bar says when the bonus turns on or off. `/items` shows each set's bonus. |
| Item abilities | Right-click with the item in the air or at a block. Sneak to use it on chests and doors. If it's on cooldown, you're told how long is left. |
| Hide item particles | `/items particles` hides auras, hit and ability particles for you only. Run it again to show them. It is remembered. |
| Skins you own | `/items skin` lists your skins, `/items skin <skin>` wears one on every matching item (an elytra skin on any elytra), `/items skin off` takes them off. Skin vouchers (boss drops) unlock one when right-clicked. |
| Custom Jukebox | Place one, then pick a song from its menu or right-click it with a music disc to play it for everyone nearby. Admins give the Admin Jukebox, with every song; the server can also add a craftable Custom Jukebox with its own songs, and disc storage with playlists for jukeboxes ([both off by default](docs/jukebox.md#admin-jukebox-and-custom-jukebox)). |
| Music | Songs are sorted into groups by folder (Originals, Covers, anything you like), each with its own menu button, and show their credits (who made it, and the original artist for covers). Personal music: `/femjukebox gui` or `/femjukebox play <song>` plays a song only you can hear, wherever you go. It needs `femjukebox.personal`, which nobody has by default, so a server can hand it out (for example as a tier reward); players without it get a message and can still use jukeboxes. Covers are earned one by one with Mystery Discs (crafted from Disc Fragments that FemMobs mobs drop) into each player's song library ([Earning covers](docs/jukebox.md#earning-covers)). With FemCore, `/settings` → Music sets shuffle and your own volume. |
| Soulbound and personal items | Soulbound items stay with you when you die and come back in the same slot when you respawn. They never end up in a grave from a graves plugin. Personal items are bound to you and can't be dropped, stored or given away. |

Players need the server resource pack to see the textures. Without it, custom items look like their base item.

**Bedrock and crossplay support:** Bedrock players (via **Floodgate** or standalone **Geyser-Spigot**) get native Cumulus forms instead of the chest menus (`/items`, `/femitems gui`, the jukebox controls) and instead of long chat texts (`/femitems`, `/femjukebox help`, song and item lists). An item's button shows its lore and how to get it, with Take and recipe buttons. **ViaVersion** is also supported optionally for client protocol detection (pre-1.16 RGB/hex color fallback, `item_model`, and Dialog protocol checks). All three bridges (`floodgate`, `Geyser-Spigot`, `ViaVersion`) are optional; `bedrock-forms: false` in `config.yml` gives Bedrock players the Java menus.

## Commands

`/femi` is short for `/femitems`.

| Command | Permission | What it does |
| --- | --- | --- |
| `/items` (`/customitems`) | `femitems.items` | The view-only item browser for players. |
| `/items particles` | `femitems.items` | Hides or shows item particles for yourself. |
| `/items skin [skin\|off]` | `femitems.items` | Lists the skins you own, wears one, or takes them off. |
| `/femitems` | `femitems.reload` | Info panel: version, platform, counts, clickable shortcuts. |
| `/femitems reload` | `femitems.reload` | Reloads `config.yml`, `messages.yml`, content packs and the resource pack. Errors show the line; hover for details. |
| `/femitems gui` | `femitems.reload` | The item menu for staff, with ids. Click to take an item with `femitems.give` (shift-click for a stack). |
| `/femitems items` | `femitems.reload` | Lists every custom item id. |
| `/femitems give <player> <namespace:item> [amount]` | `femitems.give` | Gives a custom item. |
| `/femitems spawner <id> [player]` | `femitems.give` | Gives a mob spawner from `spawners.yml` (needs FemMobs 2.7.0 or newer). See [Mob spawners](docs/mob-spawners.md). |
| `/femitems pack` | `femitems.reload` | Shows the resource pack status and checks the uploaded copy again. |
| `/femitems debug` | `femitems.reload` | Turns mob-death diagnostics in the console on or off. |
| `/femitems stats` | `femitems.reload` | Sizes of internal stores, to check nothing grows over time. |
| `/femitems skin list` | `femitems.skin` | Lists skins. |
| `/femitems skin apply <player> <skin>` / `remove <player>` | `femitems.skin` | Puts a skin on a player's item, or takes it off. |
| `/femitems skin select <player> <skin>` / `deselect <player> [skin]` | `femitems.skin` | Selects a skin that follows the player across items. |
| `/femjukebox ...` | see [Jukebox](docs/jukebox.md#commands) | Music playback and Custom Jukeboxes. |

## Permissions

| Permission | Default | Allows |
| --- | --- | --- |
| `femitems.items` | everyone | `/items`, `/items particles` and `/items skin` |
| `femitems.reload` | op | All `/femitems` admin commands except `give`, `spawner` and `skin` |
| `femitems.give` | op | `/femitems give`, `/femitems spawner`, and taking items from `/femitems gui` |
| `femitems.skin` | op | `/femitems skin ...` |
| `femitems.skins.<namespace>.<skin>` | op | Wearing that skin (or the skin's own `permission:`) |
| `femjukebox.admin` | op | `/femjukebox give`, `disc`, `map`, `unlock`, `lock`, `library`, `reload`, every cover, the admin disc page, using an Admin Jukebox, and keeping one when breaking it |
| `femjukebox.personal` | false | Personal music only you hear: `/femjukebox play`, `gui`, `pause`, `resume`, `stop`, `shuffle` and the `/settings` Music page. Give it with LuckPerms (e.g. as a tier reward); `femjukebox.admin` holders have it too |
| `femjukebox.use.admin` | op | Using a placed Admin Jukebox (its menu and discs) without the other admin rights |

## Files

| Path | What's in it |
| --- | --- |
| `config.yml` | Settings: `blocked-loot`, item effects in PvP, advancements, `bedrock-forms`, `advanced:` (decorations per chunk, particle range), `resource-pack:` |
| `drops/` | Mob drop rules, one per id, in any `.yml` file there (sub-folders too). Empty on a new server (FemItems ships no drops); the SMP's rules are in [docs/examples/drops](docs/examples/drops) to copy by hand. Nothing is ever put back. Older servers may still have them under `mobs:` in `config.yml`; that keeps working. |
| `recipes/` | Recipes, the same way: empty on a new server, examples in [docs/examples/recipes](docs/examples/recipes) (older servers: `recipes:` in `config.yml`). |
| `spawners.yml` | Your mob spawners ([how](docs/mob-spawners.md)). Only an example in comments at first. |
| `messages.yml` | Every chat message and the words in the `/items` and jukebox menus (`menus:`, `jukebox.menu:`), in [MiniMessage](https://docs.advntr.dev/minimessage/format.html). Set a prefix to `""` to remove it. A deleted or broken message falls back to the default. |
| `contents/<namespace>/` | Content packs: `textures/`, `models/` and any number of `.yml` files with `items:`, `sets:`, `equipment:` and `categories:`, so a big pack can be split (e.g. `boss-loot.yml`, `sets.yml`); an id can only be in one of them ([how](docs/custom-items.md#content-packs)) |
| `resourcepack/femitems-items.zip` | The built pack to upload |
| `resourcepack/include/assets/` | Extra files copied into the pack (sounds, discs, translations) |
| `jukebox/` | Jukebox settings and songs |
| `first-kills.yml` | Who already got their first-kill drops |

## Troubleshooting

| Problem | Fix |
| --- | --- |
| Items show as their vanilla item or a purple-black cube | The pack isn't verified or wasn't accepted. Run `/femitems pack`; upload the newest zip if it says "outdated". |
| A drop never happens | `/femitems debug`, kill the mob, read the console: it shows the mob's type, name, tags and which rule matched or what blocked it. Run it again to turn it off. |
| `/femitems reload` fails | The reply names the file and line; hover it for the exact error. The old config keeps running until it's fixed. |
| A recipe or drop is "skipped" after reload | It names a custom item that isn't loaded (missing pack, removed item). The reply lists them. |
| Soulbound items end up in graves (GravesX or another graves plugin) | Update FemItems: since 2.51.0 it sets them aside before any other plugin sees the death. If it still happens, the graves plugin takes items in some other way; tell us which one. |
| Console lists "missing" settings | An update added settings. The defaults apply; add them to your file only if you want other values. |
