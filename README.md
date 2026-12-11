# FemItems

A native **Paper & Folia** plugin for **Minecraft 26.3** written in **Kotlin** targeting **Java 25**. It adds **fully custom items with their own textures** (ItemsAdder-style: weapons, tools, armour with worn textures, materials), armour set bonuses, configurable, reloadable custom mob drops, and shaped, shapeless, smelting or smithing recipes, and can be reloaded live with `/femitems reload` (or `/femi reload`). FemItems builds the resource pack for custom items and verifies the uploaded copy (or hosts it itself). See [Custom items](#custom-items). It also includes the **jukebox** feature (formerly the standalone FemJukebox plugin): `.nbs`/`.gnbs` note-block music, Custom Jukebox blocks, and custom music discs. See [Jukebox and music](#jukebox-and-music).

## Build and install

Build with the bundled Maven Wrapper and Java 25:

```bash
# Linux / macOS
./mvnw clean verify

# Windows (PowerShell)
.\mvnw.cmd clean verify
```

Copy the shaded JAR `target/femitems-<version>.jar` into the `plugins` directory of a **Paper 26.3** or **Folia 26.3** server (running Java 25) and start it. On first startup, edit `plugins/FemItems/config.yml`, then run `/femitems reload` (or `/femi reload`). The command requires `femitems.reload` (operators by default).

**Every chat message can be changed** in `plugins/FemItems/messages.yml` (saved on first start), in [MiniMessage](https://docs.advntr.dev/minimessage/format.html) format: the `[FemItems]` and `[FemJukebox]` prefixes (set either to `""` to drop it), command replies, reload and error messages, the resource pack check, the `/femitems` info panel, and the `/femjukebox` help. Placeholders such as `<amount>`, `<target>` and `<title>` are listed above each message. Run `/femitems reload` or `/femjukebox reload` after editing. A message you delete, or one MiniMessage can't read, uses the default text. Item ability and cooldown texts stay per item in `items.yml`.

**Missing settings are reported.** On startup and on every `/femitems reload` / `/femjukebox reload`, any setting the jar's copy of `config.yml`, `messages.yml` or `jukebox/config.yml` has and your file doesn't (an update added it, or a line was deleted) is named in the console, e.g. `[config.yml] 'resource-pack.required' is missing - the default is: false`, followed by a count line. Your file is never rewritten and the default applies. Your own `mobs:` and `recipes:` are never reported, so a default mob or recipe you deleted stays deleted.

## Commands

All commands require `femitems.reload` (operators by default). `/femi` is an alias for `/femitems`.

| Command | What it does |
| :--- | :--- |
| `/femitems` | Shows an info panel: plugin version, platform (Paper/Folia), loaded mob rules & recipes, debug state, and clickable command shortcuts. |
| `/femitems reload` | Reloads `config.yml` and `messages.yml`. On success it reports the loaded counts; on failure it reports the line number, and hovering the message shows the exact error. A failed reload leaves the previous config fully active. |
| `/femitems debug` | Toggles mob-death diagnostics in the console. |
| `/femitems items` | Lists all custom item IDs. |
| `/femitems gui` | Opens a GUI of all custom items by category. With `femitems.give`, click an item to take one (shift-click for a stack). |
| `/items` (or `/customitems`) | For every player (allowed unless `femitems.items` is set to false, so it also works right after a PlugMan reload): the same menus, view only and without item ids. Each item lists how to get it, from config.yml: "Crafting table", "Smithing table: Netherite Sword + Platinum Ingot", "Furnace: smelt Stone Platinum Ore" or "Dropped by Molten Warden (12%)". Staff see these lines in `/femitems gui` too. |
| `/items particles` | For every player: hides custom item particles (auras, on-hit and ability particles) for them, or shows them again. Remembered across relogs. |
| `/femitems stats` | Shows the sizes of FemItems' internal per-player stores (playbacks, bossbars, volumes, shuffle, listeners) plus custom item and recipe counts; useful to confirm nothing grows over time. |
| `/femitems pack` | Shows the custom item resource pack status and re-checks the uploaded copy (after uploading a new version). |
| `/femitems give <player> <namespace:item> [amount]` | Gives a custom item. Requires `femitems.give` (operators by default). |

The project compiles against Paper API 26.3, declares `folia-supported: true` in `paper-plugin.yml`, bundles `kotlin-stdlib` via `maven-shade-plugin`, and registers commands through Paper's Brigadier lifecycle API. Use `/femitems reload` for configuration updates and a server restart for plugin JAR updates.

## Automated CI/CD builds

Every push to GitHub runs [`.github/workflows/build.yml`](.github/workflows/build.yml):
1. Compiles Kotlin (Java 25 bytecode) and executes the JUnit 5 unit test suite.
2. Packages and uploads `target/femitems-<version>.jar` as a downloadable GitHub Actions workflow artifact.
3. Boots live **Paper 26.3** and **Folia 26.3** servers with headless MCProtocolLib fake players (`LiveServerFakePlayerIT`) to test permissions, player-initiated `/femitems reload`, custom shaped/shapeless recipes, `/femitems debug`, live custom-named mob kills & drop pickups, invalid-config reload resilience, and the jukebox (song reload, playback heard by nearby players, pause/resume/stop, disc insertion/ejection, and the GUI).
4. On pushes to `main` (or `v*` tags) with a new `<version>` in `pom.xml`, automatically tags `v<version>` and publishes a GitHub Release with the JAR attached.

## Testing workflow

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

## Custom items

FemItems can add fully custom items with their own textures, like ItemsAdder or Nexo. Each custom item is a vanilla base item (for its behaviour: a sword still attacks, a helmet still protects, paper does nothing) with its own model and texture, delivered to players through a resource pack that FemItems generates and sends automatically.

### Content packs

Each set of items is a folder in `plugins/FemItems/contents/<namespace>/`. The folder name is the namespace, so items get IDs like `blossom_studios:platinum_sword`. Any `.yml` file in it is read; textures go in its `textures/` folder.

```
plugins/FemItems/contents/blossom_studios/
  items.yml
  textures/item/platinum_sword.png        (16x16 item icons; any size works)
  textures/armor/platinum_layer_1.png     (64x32 worn armour: helmet, chestplate, boots)
  textures/armor/platinum_layer_2.png     (64x32 worn armour: leggings)
```

```yaml
equipment:                       # worn-armour textures, referenced by armour items
  platinum:
    layer-1: armor/platinum_layer_1
    layer-2: armor/platinum_layer_2
    sound: netherite             # optional equip sound: leather, chain, iron, gold, diamond, netherite, turtle,
                                 # elytra, copper, generic or a sound key (default: the material's own)
    caption: "Platinum armor clanks"   # optional closed caption; the pack gets its own sound event for it

items:
  platinum_ingot:
    name: "Platinum Ingot"       # & colour codes allowed
    lore: ["&7A rare metal"]     # optional
    material: PAPER              # base item: decides behaviour and default stats
    texture: item/platinum_ingot # textures/item/platinum_ingot.png

  platinum_sword:
    name: "&fPlatinum Sword"
    material: DIAMOND_SWORD
    texture: item/platinum_sword
    max-durability: 1800         # optional: custom durability
    enchants: { sharpness: 2 }   # optional
    attack-damage: 12            # optional: total damage, as the tooltip shows it (diamond sword: 7)
    attack-speed: 1.8            # optional: attacks per second (diamond sword: 1.6)
    attributes:                  # optional: extra bonuses while held, on top of the stats above
      max_health: 4              # +2 hearts
      movement_speed: { amount: 0.1, operation: multiply_base }   # +10% speed
    # model: handheld            # optional: handheld (tools/weapons, the default for them) or generated

  platinum_helmet:
    name: "Platinum Helmet"
    material: DIAMOND_HELMET
    texture: item/platinum_helmet
    max-durability: 468
    equipment: platinum          # worn texture; the slot comes from the material (or set slot: head)
    armor: 4                     # optional: armour points (diamond helmet: 3)
    armor-toughness: 3           # optional (diamond: 2)
    knockback-resistance: 0.1    # optional: 0 to 1
```

**Stats.** `attack-damage`, `attack-speed`, `armor`, `armor-toughness` and `knockback-resistance` set the total the item's tooltip shows and replace the base item's own value. Stats you leave out keep the base item's value, so a `DIAMOND_SWORD` with only `attack-damage: 12` still swings at 1.6.

**Attributes.** `attributes` adds any vanilla attribute (`max_health`, `movement_speed`, `luck`, `attack_knockback`, `block_interaction_range`, `scale`, ...) on top of the base item's stats. The short form `max_health: 4` adds 4 while the item is held, or worn for armour. The long form `{ amount: 0.1, operation: multiply_base, slot: any }` chooses the operation:

- `add`: the default
- `multiply_base`: +10% of the base value for 0.1
- `multiply_total`

It also chooses the slot: `mainhand`, `offhand`, `hand`, `head`, `chest`, `legs`, `feet`, `armor`, `body` or `any`. Changing stats or attributes doesn't touch the resource pack, so there's nothing to re-upload. Run `/femitems reload`; items people already have update too (see below).

Other item options: `unbreakable: true`, `max-stack-size: 1-99` (not with durability), `slot: head|chest|legs|feet` for wearables that are not armour, and `category: <name>` to group the item in `/femitems gui`. Without `category`, items are sorted into Weapons, Tools, Armor or Other by their material. Weapons and Tools always have a menu entry, even when every item has a category of its own. The main menu has a gray glass border. Inside a category, each armour set is one glowing icon (named after the set, with its bonus) listed before the other items, which start on the next row. The set lives in the category that holds its pieces and something else, such as a `Boss Loot` category with the boss armour sets and their weapons. Sets with a category to themselves are listed under one Armor Sets entry. Clicking a set opens its own page, laid out like someone wearing it: helmet, chestplate, leggings and boots in a column, the set's `with-weapon` item beside the chestplate (when it's in the same category; it isn't listed again in the category), the bonus on the right and, for `femitems.give` holders, a Take the whole set button. A misspelt option (for example `damage:` instead of `attack-damage:`) is reported on reload with a suggestion, rather than silently ignored.

**Names and lore** take `&` colour codes or [MiniMessage](https://docs.advntr.dev/minimessage/format.html) (`'<gradient:#c77dff:#48cae4><bold>Cosmic Sword</bold></gradient>'`); a line with a MiniMessage tag is read as MiniMessage.

**Items people already have stay up to date.** After you change an item in `items.yml`, copies players already own get the new stats, name, lore and ability on join, after `/femitems reload`, when held, picked up, or when they close a chest. That includes worn armour, the off hand, the ender chest, and shulker boxes and bundles in them. Copies stored in a chest, barrel, shulker box, minecart or other container update when it's opened. Nobody has to swap or re-craft anything. Each copy keeps its own enchantments, wear, anvil cost, armour trim, anvil rename, and other plugins' data.

**Soulbound and announcements.** `soulbound: true` keeps the item on death instead of dropping it. `announce: true` tells the whole server when a mob drops it (text: `rare-drop` in `messages.yml`; hover the item name to see it), and plays a toast sound for the player who gets it. That's the killer, or for a FemMobs boss the top damage dealer that FemMobs hands the loot to (not whoever landed the last hit); `max-per-hour` counts for that player too.

**Personal items (cosmetics).** `personal: true` binds an item to the first player who gets it (from `/femitems give`, the item menu, a pickup, crafting or a drop), and adds a `Personal: <name>` line (`personal-lore` in `messages.yml`). After that it stays theirs: they can't drop it, put it in chests, shulker boxes, hoppers, furnaces, trades, horse or minecart inventories, bundles, item frames, allays, armour stands, decorated pots or shelves, and they keep it on death. Nobody else (and no mob) can pick it up. Their own ender chest, crafting, anvil, smithing, grindstone and enchanting tables still work. Creative mode is not limited. Good for skins you give to one player, like a custom elytra:

```yaml
equipment:
  star_wings:
    wings: armor/star_wings      # textures/armor/star_wings.png, 64x32 like vanilla's entity/equipment/wings/elytra.png
items:
  star_elytra:
    name: "<gradient:#ffd24a:#ff7eb6>Star Wings</gradient>"
    material: ELYTRA             # still flies like an elytra
    texture: item/star_elytra    # the inventory icon
    equipment: star_wings        # the wings on the player's back
    personal: true
    player-menu: false
```

**Hiding the attribute lines.** `hide-attributes: true` hides Minecraft's own "When on Body / When in Main Hand" lines (armour, max health in half-hearts, step height...) for an item whose lore already explains its stats in plain words, so the tooltip doesn't say the same thing twice in different units. The stats still apply.

**Repair item.** `repair-with: custom:platinum_ingot` (a custom item; a bare name like `platinum_ingot` means one from the same pack) or a material such as `iron_ingot` makes that the only item that repairs it in an anvil. It works like a vanilla repair: each one restores a quarter of the durability and costs a level, and only as many as needed are used up. The material's own repair item no longer works, so Platinum gear (netherite underneath) can't be repaired with netherite ingots. A custom item also can't be repaired by combining it with a different item of the same material (a Reinforced helmet with a plain netherite helmet); two copies of the same custom item still combine.

**3D models from Blockbench.** Instead of a flat `texture:`, an item can use a 3D model made in [Blockbench](https://www.blockbench.net/). Export it with *File > Export > Export Java Block/Item Model* (the `.json`, not the `.bbmodel` project file), put the `.json` and its texture PNGs in the content pack's `models/` folder (subfolders are fine), and point the item at it:

```yaml
items:
  molten_staff:
    name: "Molten Staff"
    material: STICK
    model-file: staffs/molten_staff    # contents/<namespace>/models/staffs/molten_staff.json
```

FemItems puts the model in the resource pack as that item's model and copies its textures next to it. It doesn't matter where Blockbench thought the PNGs were saved: each texture is looked up by name next to the model, in `models/` and in `textures/`, and the model is pointed at the copy. Animated textures bring their `.png.mcmeta` along. Everything else in the export is kept, including the display settings for how it's held, shown in the inventory and worn on the head. Vanilla textures (`block/stone`, `minecraft:block/stone`) can be used too, but block and item textures can't be mixed in one model (Minecraft draws such a model as a missing texture); a model that uses block textures gets its own textures copied to the block atlas automatically. `model-file` replaces `texture` and `model` (use one or the other). A missing model, a texture it can't find, or a `.bbmodel` project instead of an export is reported on load.

Worn armour can't be 3D: Minecraft only draws flat armour layers on the body. A hat or mask can be, though: an item that isn't armour (like `STICK` or `PAPER`) with `slot: head` is drawn on the head using the model's `head` display settings.

**Bows and shields.** A textured `BOW` keeps its draw animation when its three draw frames sit next to the texture: for `texture: item/soulpiercer`, add `item/soulpiercer_pulling_0.png`, `_pulling_1.png` and `_pulling_2.png` (vanilla's frames, from slightly to fully drawn). Without them the bow keeps one icon; only some of them is a load error. A textured `SHIELD` takes a 64x64 sheet in vanilla's shield layout (copy `assets/minecraft/textures/entity/shield/base.png` from the game jar and paint over it): the front is the 12x22 area at the top left, the back next to it, the handle to the right. FemItems builds the shield as a 3D model with vanilla's held and blocking poses.

**Bigger in the hand (`held-scale:`).** `held-scale: 1.25` draws a flat-textured item that much bigger when held (first and third person, 1 to 2), for a greatsword or a big hammer; the grip stays in the hand and its icon in menus, frames and on the ground keeps the normal size. Not for bows, crossbows, shields, fishing rods or spears (they have their own held models); for a `model-file:` model, set its size in Blockbench.

**Crossbows, spears and fishing rods.** A textured `CROSSBOW` keeps vanilla's loading and loaded looks when five frames sit next to its texture: `_pulling_0`, `_pulling_1`, `_pulling_2` (loading), `_arrow` and `_firework` (loaded); only some of them is a load error. A spear (`IRON_SPEAR` and so on) with a `<texture>_in_hand.png` (vanilla's 32x32 long held texture) shows that when held and the flat icon in menus, on the ground and in frames. A `FISHING_ROD` with a `<texture>_cast.png` shows it while the line is out.

**Food effects (`consume-effects:`).** For an item you can eat or drink, this replaces what eating it gives (an enchanted golden apple's own effects are gone): each effect with `level` (1-10, default 1) and `duration` in seconds.

```yaml
  radiant_apple:
    material: ENCHANTED_GOLDEN_APPLE
    texture: item/radiant_apple
    consume-effects:
      absorption: { level: 5, duration: 120 }
      regeneration: { level: 2, duration: 30 }
```

**Placeable decorations (`placeable: true`).** Right-clicking the top of a block places the item's model there (a `model-file:` model fills the block space like a block model, facing the player); hitting it picks it back up, like breaking a block. The material must not be a block (use `PAPER`). With [Lands](https://www.spigotmc.org/resources/53313/) installed, placing needs the land's block-place permission and picking up needs block-break; in the wilderness anyone can. At most 24 per chunk. Placed ones are saved with the world. Used for the boss trophies.

**Auras (`aura:`).** Faint particles around a player while they hold the item (in either hand), or wear it for armour, so crafted gear stands out in use and not just by its texture: `particle` (any particle without extra data), `particles` (1-10, default 2) and `every` (seconds, 0.5-10, default 1), or just `aura: end_rod`. A full set with the same aura on each piece shows it once. Invisible players and spectators show nothing. Players who find item particles distracting can hide them for themselves with `/items particles` (run it again to show them): that hides auras, `on-hit` particles and ability particles, and is remembered.

```yaml
    aura: { particle: wax_off, particles: 2 }
```

**Skins for other plugins (cosmetics).** An item with `skin: true` is a skin, not an item to hand out: its look (`texture:` or `model-file:`, and `equipment:` for the worn look) goes onto a player's own item of the same material, keeping its enchantments, durability and name. An elytra skin is a `material: ELYTRA` item with an `equipment:` that has `wings:`. Skins never show in `/items`.

- `/femitems skin list`, `/femitems skin apply <player> <skin>` (onto the elytra or other matching item they wear in the chest slot, else hold), `/femitems skin remove <player>`. Permission `femitems.skin` (op). A cosmetics plugin can run these from the console.
- Or from code: `Bukkit.getServicesManager().load(FemItemsSkins.class)` (`dev.femitems.api.FemItemsSkins`: `skinIds()`, `skinIcon(id)` for menu icons, `skinMaterial(id)`, `applySkin(player, id)`, `removeSkin(player)`, `skinOf(item)`). On Folia call `applySkin`/`removeSkin` on the player's own scheduler.

**Who may wear a skin** is a permission, so a cosmetics plugin, a shop or LuckPerms decides: `femitems.skins.<namespace>.<key>` (for `custom:heart_wings`: `femitems.skins.custom.heart_wings`), or the skin's own node with `permission: cosmetics.elytra.hearts`. Ops have every skin. FemItems registers each node with the server (so permission plugins list them), refuses to apply a skin without it (`skin-locked` in `messages.yml`), and takes a skin off when the player joins without its permission any more. The API has `skinPermission(id)`, `canUse(player, id)` and `usableSkinIds(player)` for a cosmetics menu.

While an item wears a skin it is bound to that player like a `personal: true` item (it can't be dropped, stored or handed over) and shows `Skin: <name>` (`skin-lore` in `messages.yml`). If they die with it, the skin comes off and the item drops as usual. Removing a skin from items.yml takes it off players' items when they next join.

**Selected skins (what a cosmetics menu usually wants).** Instead of putting a skin on one item, a player can *select* it: it then shows on whatever matching item they wear (an elytra skin on any elytra in the chest slot; skins for other items on the item in hand) until it is deselected. Swapping elytras, dying or getting a new one doesn't matter. The choice is saved on the player, so it stays across relogs and restarts.

- `/femitems skin select <player> <skin>` and `/femitems skin deselect <player> [skin]` (all selected skins when no skin is given), or from code `selectSkin(player, id)`, `deselectSkin(player, id)` and `selectedSkins(player)`. On Folia call `selectSkin`/`deselectSkin` on the player's own scheduler. Selecting a skin replaces their selected skin for the same item type.
- The item itself stays free: the skin is only on it while it sits in that slot, and comes off as soon as it is moved, dropped, stored, put on an armour stand or item frame, or the player dies or leaves. So nobody else ends up with a skinned item and spare elytras aren't bound.
- The same permission applies. If it is taken away the skin stops showing, and it comes back if the permission is given again (the selection is kept).

**Vanilla look, trims, dye and glow.** Leave out `texture:` and the item keeps its material's vanilla icon and model (nothing is added to the resource pack). Armour can then show a fixed trim, `trim: { pattern: tide, material: lapis }`, on the icon and when worn. The trim can't be changed at a smithing table. Leather armour can be dyed with `color: "#7a1212"`, and `glow: true` gives the enchantment shimmer without an enchantment.

**Replacing old plain copies.** `replaces:` turns plain (non-custom) items of the same material into this custom item, for example Crafted Gear crafted before its recipe result became a custom item. They match when their name and lore read exactly like one of the listed looks (colours don't matter). Lore is required, so an anvil rename alone can't forge one. The new copy keeps its amount, wear, anvil cost and the higher level of each enchantment. It happens at the same moments as the update of out-of-date items (join, reload, holding it, picking it up, closing an inventory):

```yaml
    replaces:
      - { name: "&5Soulpiercer Bow", lore: ["A bow attuned to lost souls."] }
```

**Prior work.** `prior-work: 2` makes the item come as if it had been through an anvil twice (repair cost 3), so adding enchantments or repairing it later costs more levels. Useful for crafted gear that already comes enchanted, so it doesn't become a cheap shortcut to maxed gear. 0 to 5.

**Armour set bonuses.** A `sets:` section (in any content pack yml) gives a bonus while a player wears every piece of a set. It turns on and off by itself as pieces go on and come off, and the player sees `set-bonus-on` / `set-bonus-off` from `messages.yml` in the action bar:

```yaml
sets:
  reinforced_platinum:
    name: "<gradient:#e8e8ff:#8a7fff>Reinforced Platinum</gradient>"   # shown in the action bar
    pieces: [reinforced_platinum_helmet, reinforced_platinum_chestplate, reinforced_platinum_leggings, reinforced_platinum_boots]
    effects:                  # potion effects while worn: effect -> level (1 = I, max 10)
      regeneration: 1
    attributes:               # like an item's attributes, but without slot
      max_health: 4           # +2 hearts on top of the pieces' own
```

Pieces must be armour, one per slot (at least 2), from this pack (`helmet_id`) or another (`namespace:id`). Effects are infinite and hidden (no particles); milk or a totem can't remove them while the set is worn, and a stronger potion of the same type is never taken away. A player can have one set bonus at a time; the first matching set wins. The number of players with an active bonus shows in `/femitems stats`.

A set can also give these (any mix; the boss armour sets use them):

```yaml
    immune-to: [poison, freezing]   # these effects never land (and are removed when the set goes on);
                                    # freezing = powder snow and frost attacks can't freeze or hurt the wearer
    when-hit:                       # when a mob or player hits the wearer in melee, to the attacker:
      chance: 20                    #   how often the extra below happens (percent, default 100)
      effect: slowness              #   a potion effect (level max 3, duration max 10 s)
      level: 1
      duration: 2
      fire: 3                       #   seconds of fire (max 8)
      damage: 2                     #   thorns-like damage (max 4)
      lightning: false              #   a harmless lightning flash (loud: heard far away)
      particle: snowflake           #   particle and sound always play
      particles: 10
      sound: item.firecharge.use
    heal-on-kill: 2                 # health back for every kill (2 = one heart, max 10)
    with-weapon:                    # extra attributes while the full set is worn and this item is held
      item: custom:frost_axe        #   one id or a list
      attributes: { attack_damage: 1 }
```

The `/femitems gui` set row describes all of these in plain words. Players with a weapon bonus or freezing immunity are counted as `set_extras` in `/femitems stats`.

**On-hit effects.** `on-hit:` adds a light touch to every fully charged melee hit (spam-clicking adds nothing), and on a bow or crossbow to every arrow or bolt it shoots (bows: fully drawn only): `particle` (any particle without extra data), `particles` (count), `sound`, and with `chance` (percent) a small extra: `effect` on the target (`level` max 5, `duration` max 10 s), `fire` seconds, or `heal` for the attacker (max 4). The limits keep it a style touch rather than a big boost. So players can see when the extra lands, it can also have its own look, shown only then: `proc-particle`, `proc-particles` (count, default 20), `proc-sound`, and `lightning: true` (a harmless flash on the target). Against a player with `item-effects.affect-players` off, nothing lands, so only the normal particle and sound show.

```yaml
    on-hit: { particle: electric_spark, sound: item.trident.hit, chance: 20, effect: weakness, duration: 2,
              proc-particle: firework, proc-sound: item.trident.thunder, lightning: true }
```

**Menu tabs (`categories:`).** The item menus (`/items` and `/femitems gui`) list one tab per category, centred inside a border; each tab page has its icon at the top and its items in centred rows. An optional top-level `categories:` section in items.yml sets the tab order (the order listed; tabs not listed follow in their default order) and their look. `Armor Sets` is the entry for sets that have no category of their own.

```yaml
categories:
  Crafted Gear: { icon: ns:emberblade, color: "#f59e0b", pane: orange, description: "Made at a crafting table" }
  Armor Sets:   { icon: diamond_chestplate, description: "Wear all 4 pieces for a bonus" }
  Boss Loot:
    icon: ns:molten_mace          # a custom item or a vanilla item; default: the tab's first item
    color: "#ff8c42"              # the tab's name colour; default pink
    pane: red                     # the tab page's border, a dye colour; default gray
    description: ["Dropped by bosses", "Soulbound"]
```

Players don't see empty tabs; staff still see the Weapons and Tools entries. An item with `player-menu: false` is left out of `/items` (for example ores players can't get), but staff still see it in `/femitems gui`.

**Abilities.** `ability:` gives an item a right-click power with a per-player cooldown:

```yaml
  cosmic_sword:
    material: DIAMOND_SWORD
    texture: item/cosmic_sword
    ability:
      type: teleport
      distance: 5
      cooldown: 15                              # seconds (default 10, 0 = none)
      cooldown-message: '&cWait {seconds} seconds'   # the default
```

| `type` | What it does | Options (default) |
|---|---|---|
| `teleport` | Blink to where you look: onto the top of the block you aim at within `distance`, if there's room to stand and it's at most 3 blocks up (onto a ledge, not up a wall). The look ray stops at the first block and a block's underside never counts, so it can't go through walls or ceilings. Aiming at open air, or at a wall too tall to stand on, dashes straight ahead instead; the whole path is checked, so that stops in front of walls. | `distance` (5, max 32) |
| `leap` | Launch forward and up the way you look. | `power` (1.5, 0.1–4) |
| `heal` | Restore health instantly. | `amount` (6; 2 = one heart) |
| `effect` | Give yourself a potion effect. | `effect` (required, e.g. `speed`), `level` (1), `duration` (10 s) |
| `fireball` | Shoot a blaze fireball. | `incendiary` (false; true also sets blocks on fire) |
| `lightning` | Strike the block you look at. Never hurts or burns its caster, and never hurts players where PvP is off. | `distance` (20, max 32), `damage` (true; false = visual only), `fire` (false) |
| `aura` | Give nearby mobs a potion effect. | `effect` (required, e.g. `poison`), `level` (1), `duration` (5 s), `radius` (5) |
| `freeze` | Freeze nearby mobs like powder snow, plus Slowness. | `level` (2), `duration` (5 s), `radius` (5) |
| `drain` | Damage nearby mobs and heal yourself for a share of it. | `damage` (4), `heal-percent` (50), `radius` (5) |
| `shockwave` | Knock nearby mobs away. | `power` (1.2), `damage` (0), `radius` (5) |
| `volley` | Shoot a fan of arrows that can't be picked up. | `count` (5, max 15) |

Every ability can also have `particle` (shown around the user), `particles` (how many, 1-100, default 30) and `sound` (played at the user) when it's used, e.g. `particle: crit, particles: 60, sound: entity.ravager.roar`.

Area abilities (`aura`, `freeze`, `drain`, `shockwave`) never affect the user or their own pets. They only affect other players with `players: true` and only where PvP is on. With nothing in range they report it and start no cooldown.

Abilities trigger on right-click in the air or on an ordinary block. Doors, chests and other usable blocks keep working, and sneaking uses the ability on them instead. When an ability can't work (no room, full health, nothing in range), the player is told why and the cooldown doesn't start. Cooldowns are per player and per item, are cleared when a player leaves, and their count shows in `/femitems stats`. On Folia, an ability only touches the blocks of the region it runs in.

### Using custom items in recipes and drops

Anywhere `config.yml` takes a material, a custom item works too:

```yaml
recipes:
  platinum_sword:
    type: shaped
    shape: ["I", "I", "S"]
    ingredients:
      I: blossom_studios:platinum_ingot   # custom ingredient
      S: STICK
    result:
      item: blossom_studios:platinum_sword  # custom result (instead of material:)

  raw_platinum_smelt:
    type: smelting                         # new: furnace / blast furnace / smoker / campfire
    ingredient: blossom_studios:raw_platinum
    machines: [furnace, blast_furnace]     # default: [furnace]
    experience: 0.7
    cook-time: 200                         # ticks (200 = 10 s)
    result:
      item: blossom_studios:platinum_ingot

mobs:
  champion:
    # ...
    drops:
      - { item: blossom_studios:raw_platinum, min: 1, max: 3, chance: 0.5 }
```

A **smithing** recipe upgrades an item at the smithing table, like vanilla's diamond-to-netherite upgrade. The upgraded item keeps its enchantments, wear, armour trim and repair cost:

```yaml
recipes:
  reinforced_platinum_chestplate:
    type: smithing
    template: none                                  # or e.g. netherite_upgrade_smithing_template
    base: NETHERITE_CHESTPLATE                      # the item that gets upgraded
    addition: custom:platinum_block                 # one item; 'none' leaves the slot empty
    result:
      item: custom:reinforced_platinum_chestplate
```

**First-kill drops.** A custom-item drop can have `first-kill-chance` (0 to 1): the chance the first time a player gets that item from these mobs; after that `chance` applies. The boss trophies use `chance: 0.10, first-kill-chance: 1.0`: sure on a player's first kill of each boss, then 10%. With FemMobs, the player is the one who gets the boss's loot (most damage), else the killer. Who already got one is saved in `first-kills.yml`.

The base can be a custom item too (`base: custom:platinum_chestplate`), for upgrade chains like netherite → Platinum → Reinforced Platinum. Any copy of that item fits, enchanted, worn or renamed. Two recipes with the same base material need different additions, or the first one found wins.

A slot that takes a vanilla item never takes a custom item made from it, so a Reinforced chestplate (a netherite chestplate underneath) can't be upgraded again. Vanilla smithing upgrades never take custom items either: a custom diamond item can't be turned into netherite and keep its custom stats. Trimming custom armour still works.

Custom items never work as their base item in vanilla recipes or furnaces (a platinum ingot is paper underneath, but cannot be crafted into a book).

### The resource pack

At startup and on every `/femitems reload`, FemItems builds all content packs into one resource pack and writes it to `plugins/FemItems/resourcepack/femitems-items.zip`. Players receive it alongside any other server pack (such as the jukebox discs' pack), not instead of it. Unchanged content produces the same file, so players don't re-download it.

How players get it is set by `resource-pack.mode` in `config.yml`:

**`external` (default; use this behind Velocity/BungeeCord).** You upload the zip to a resource-pack host and FemItems sends players that link. No port is opened and the backend's address is never shown to players.

1. Upload `plugins/FemItems/resourcepack/femitems-items.zip` at [mc-packs.net](https://mc-packs.net), or commit it to a **public** GitHub repository and use its **Raw** link (`https://raw.githubusercontent.com/<user>/<repo>/main/femitems-items.zip`). The GitHub link stays the same when you replace the file, so `url` never needs editing, but GitHub caches raw files for about 5 minutes: if `/femitems pack` still says "outdated" right after a push, wait and run it again. Any host with a direct `https://` download link works.
2. Put the download link in `config.yml`:
   ```yaml
   resource-pack:
     mode: external
     url: "https://...the link from mc-packs.net..."
   ```
3. Run `/femitems reload` (or `/femitems pack` if only the link changed).

FemItems then downloads the link and checks that it is byte-for-byte the pack it built (SHA-1). Only then is it sent to players, together with that SHA-1, so Minecraft also rejects any file that was swapped or corrupted. When you add or change items, the check fails with "Uploaded resource pack is outdated": upload the new zip, update `url` if the host gave a new link, and run `/femitems pack`. Until then players keep their current textures and are never sent a mismatched pack.

**`self-host`.** FemItems serves the pack from its own web server. Only use this when players connect directly to this server, because the link contains this server's address and the port must be opened:

```yaml
resource-pack:
  mode: self-host
  self-host:
    port: 8163
    public-url: ""   # blank = http://<address the player joined with>:8163/
```

**`off`.** The pack is built but never sent.

`required: true` disconnects players who decline the pack; `prompt` is the message shown with the download prompt. `/femitems pack` shows the current pack status and re-checks the uploaded link.

**Adding other files (music discs, sounds, translations).** Anything in `plugins/FemItems/resourcepack/include/` that is under an `assets/` folder is copied into the built pack unchanged. That way one pack carries both the custom items and, for example, replaced music disc songs:

```
plugins/FemItems/resourcepack/include/
  assets/minecraft/sounds.json                  # "music_disc.pigstep": { "sounds": [ { "name": "records/pigstep", "stream": true } ] }
  assets/minecraft/sounds/records/pigstep.ogg   # the song (Ogg Vorbis)
  assets/minecraft/lang/en_us.json              # "item.minecraft.music_disc_pigstep.desc": "Artist - Song"
```

Copy the `assets` folder of an existing pack (for example one made with a music disc pack generator) in as-is. Its `pack.mcmeta`, `pack.png` and other top-level files are ignored, and FemItems names them in the log. Paths must be lowercase, the same rule Minecraft itself follows. A file that would replace one FemItems generates for a custom item is reported as an error. After changing these files, run `/femitems reload` and upload the new `femitems-items.zip` as above. Keep the whole pack under 100 MB if it's hosted on GitHub, which rejects larger files.

### Converting ItemsAdder packs

Most marketplace packs ship an ItemsAdder version. `import-itemsadder.py` (kept outside this repository, with the converted Platinum Set and Weapons Pack as templates) converts an ItemsAdder `contents/<namespace>` folder into a FemItems content pack plus a `recipes.yml` to paste into `config.yml`. Placeable custom blocks and ore generation are not supported yet; such blocks are imported as plain items.

## Jukebox and music

The jukebox feature (formerly the standalone **FemJukebox** plugin) plays Note Block Studio music and resource-pack disc tracks. Its files live in `plugins/FemItems/jukebox/`:

| File / folder | Purpose |
| :--- | :--- |
| `config.yml` | Bossbar on/off and color, hearing `radius` (default 32 blocks), `default-volume`, and `tick-interval`. |
| `convert/` | Drop `.nbs` files here. They are converted to `.gnbs` in `gnbs/` (the originals are kept). |
| `gnbs/` | GMusic-format `.gnbs` songs (timed rows, repeats, reusable parts, note stoppers, custom instruments). |
| `gnbs-sounds.yml` | Maps custom-instrument sample paths (with or without `.ogg`) to resource-pack sound events. |
| `resource-pack-discs.yml` | Resource-pack disc tracks (`pack-<id>`), for example the bundled Lucy's Mixtape Pigstep, Ward, Stal, and Relic. Players need the resource pack to hear them. |

Songs are limited to 1,000,000 notes and 5,000,000 expanded rows (repeats and nested parts), so a broken or malicious `.gnbs` file is skipped with a warning instead of exhausting server memory. New or changed files in `convert/` and `gnbs/` are picked up automatically; `/femjukebox reload` also reloads `config.yml` and the mapping files.

**Upgrading from the standalone FemJukebox plugin:** remove `FemJukebox.jar`. On first start FemItems copies `plugins/FemJukebox/` into `plugins/FemItems/jukebox/`. Existing Custom Jukebox blocks/items, inserted discs, per-jukebox volumes, and mapped discs keep working (their data keys are unchanged). If both plugins are installed, FemItems leaves its jukebox disabled and logs an error.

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

**FemCore's `/settings` menu** (FemCore 1.0-039-DEV or newer) gets a **Music** page from FemItems: shuffle on/off, and your own playback volume (click louder, right-click quieter, 0–200%). Both last until you leave, like the commands. Its texts are `jukebox.settings` in `messages.yml`. Without FemCore nothing changes.

Place a Custom Jukebox item, then right-click it while holding a mapped disc (or a configured resource-pack disc) to insert it and start playback for everyone nearby. Right-clicking a jukebox that already holds a disc opens the GUI instead of replacing the disc. The disc pops out on top of the jukebox when the song ends, playback is stopped, or another song is chosen; the GUI's **Deposited discs** page ejects it into your inventory. The GUI's **Volume -/+** buttons change that jukebox's shared volume (0–200%), saved on the block. Breaking the jukebox stops playback and drops both the jukebox item and its disc. Ordinary jukeboxes keep vanilla behaviour. Resource-pack tracks cannot seek, so resuming one restarts it.

## Mob drop configuration

Each `mobs` entry has an `entity` (Bukkit entity type, or `ANY`), an `entity-tag` scoreboard tag, optional `name-contains` (case-insensitive substring of the mob's custom name), and a list of `drops`. A rule with a tag only matches mobs carrying that tag, so renaming an ordinary mob cannot trigger custom drops. Add the same tag to each special mob with the summon command's `Tags` field. For example, a champion uses `entity: ANY`, `entity-tag: "forsaken.champion"`, and `name-contains: "Champion"`, while its summon NBT includes `Tags:["forsaken.champion"]`. Drops are added to vanilla drops. Each drop supports `material`, `min`, `max`, `chance` (0.0 through 1.0), and optional `name` (with `&` color codes). Numbers may be quoted (`chance: "0.05"`); non-numeric values are reported as config errors. Counts above an item's max stack size (for example 100 arrows) drop as several valid stacks.

**Drops for ordinary mobs.** Leave out `entity-tag` (and name a specific `entity`, not `ANY`) for extra drops from ordinary mobs, such as a nautilus shell from drowned. Such a rule only applies when no tagged rule matched the mob, so FemMobs mobs keep their own drops. Farm safeguards are on by default for these rules, and each can be set per rule:

- `player-kill-only: true`: only mobs a player killed.
- `ignore-spawners: true`: not mobs from spawners or trial spawners.
- `min-player-damage: 0.5`: players must have dealt at least half the mob's max health themselves (melee or their projectiles). Fall, void and cramming farms that leave the player only the last hit get nothing.
- `max-per-hour: 20`: at most 20 kills per player per hour give this rule's drops.

These safeguards only gate the rule's extra drops: the mob's vanilla drops (Looting's extra included) and XP are never touched.

Tagged rules can use the same options; they are off for them unless set. Potions and tipped arrows take `potion: swiftness` (a potion type). `/femitems debug` names the safeguard that stopped a drop.

**Taking items out of vanilla loot.** The top-level `blocked-loot` list removes vanilla items from vanilla loot: a creeper killed by a skeleton, structure chests (and chest minecarts) when first opened, and brushing suspicious sand or gravel. Drops from `mobs` rules are not affected, and other mobs' drops are left alone, so an item a mob picked up is never deleted. For example, to keep the discs the jukebox's resource pack turns into custom discs out of loot:

```yaml
blocked-loot: [MUSIC_DISC_PIGSTEP, MUSIC_DISC_WARD, MUSIC_DISC_STAL, MUSIC_DISC_RELIC]
```

**Item effects in PvP.** `item-effects.affect-players` (default `false`) decides whether the extra effects from custom weapons (`on-hit`: a potion effect or fire on the target) and armour sets (`when-hit`: a potion effect, fire or shock damage on the attacker) also land on players. When it's off, a player only sees the particles and hears the sound, so PvP stays vanilla; mobs always get the effects. Heal on hit and `heal-on-kill` heal the wearer either way.

```yaml
item-effects:
  affect-players: false
```

**Vanilla advancements.** Advancements for getting an item only check the item type, so a custom set made from iron armour would give "Suit Up", boss armour made from netherite "Cover Me in Debris", a custom elytra "Sky's the Limit", and so on. With `custom-items-count-for-advancements: false` (the default) custom items don't count toward these; a real vanilla item still does. Set it to `true` for the vanilla behaviour. Players who already got one from a custom item keep it (`/advancement revoke` takes it back).

Drops can also carry fixed enchantments with `enchants`, in the same format recipe results use. Levels above the vanilla maximum are allowed. On an `ENCHANTED_BOOK` they're stored in the book, and on a custom `item` they're added to its own enchantments:

```yaml
mobs:
  champion:
    entity: ANY
    entity-tag: "forsaken.champion"
    drops:
      - { material: DIAMOND_SWORD, min: 1, max: 1, chance: 0.12, name: "&6Champion's Blade",
          enchants: { sharpness: 4, unbreaking: 3, looting: 2 } }
      - { material: ENCHANTED_BOOK, chance: 0.05, enchants: { mending: 1 } }
```

Unknown enchantments and levels below 1 are reported on reload. `enchants` and `random-enchantment` (one random enchantment on a book) can't be combined on the same drop.

The default config is the Femboy Hangout server's own (since 2.25.0): 28 mob rules (the five loot tables from the supplied archive, the FemMobs bosses (Molten Warden, Cosmic Wraith, Hollow Reaper, Frost Jarl, Storm Ronin, Venom Stalker, Champion) and their minions, and extra drops for ordinary mobs), the Crafted Gear, Platinum and armour-set recipes, and `blocked-loot`. Its boss weapons (15%), boss armour (8% per piece) and platinum drops (50%, 25% from the Dreadbound) and all of its recipes use the `custom:` content pack, so a fresh install without that pack loads the mob rules' other drops and no recipes. A drop or recipe that names a custom item that isn't loaded (its content pack is missing, or the item was removed or commented out) is skipped: the console names it, the reloading admin is told how many were skipped (hover for the list), and everything else in `config.yml` still loads. The supplied archive's five loot tables are the first five. The assumed entity mappings are Skeleton/Archer and Zombie/Grunt; Champion, Dreadbound, and Ravager use `ANY` plus their custom-name substring because their base entity types were not specified. Change these matches to fit the arena's actual mobs. The archive did not specify those mappings.

If a drop does not fire, use `/femitems debug` to toggle mob-death diagnostics, kill one affected mob, then check the server console for its actual entity type, custom name, and matching rule IDs. Run `/femitems debug` again to turn diagnostics off. Check that the summon command includes the rule's configured scoreboard tag. Reload config with `/femitems reload`.

## Crafting recipe configuration

The datapack archive contains no crafting recipes. FemItems' default config now includes Soulpiercer Bow, Emberblade, Warlord's Axe, Aegis Shield, Prospector's Pick, Cloudstep Boots, Wayfarer's Saddle, and Heartwood Bow. You can add other recipes in this form:

```yaml
recipes:
  iron_sword:
    type: shaped
    shape:
      - " I "
      - " I "
      - " S "
    ingredients:
      I: IRON_INGOT
      S: STICK
    result:
      material: IRON_SWORD
      amount: 1
      name: "Tempered Blade"
```

Each string in `shape` is one crafting-grid row, read left to right. Every character is one slot. Here, `I` is an iron ingot, `S` is a stick, and a space means the slot is empty:

```text
 I
 I
 S
```

The `ingredients` section tells the plugin which material each letter represents. Every letter in `shape` must be defined in `ingredients`, and every letter in `ingredients` must appear in `shape`. The `result` section tells it what item to craft. For a normal iron sword, the three rows are ingot, ingot, stick; the centered spaces make that pattern line up like a sword in the 3×3 crafting grid.

Recipe results can also have `lore` (a list of text lines), `enchants` (enchantment IDs mapped to levels), and `unbreakable: true`. Use Minecraft color codes with `&` in names and lore, such as `&5` for purple or `&l` for bold. Enchantment IDs use Minecraft names such as `power`, or fully namespaced IDs such as `minecraft:power`. Levels are applied as configured, including levels above the normal maximum. Enchanted book results store the configured enchantments as book enchantments.

The default config uses a shaped recipe for Soulpiercer Bow. It takes an existing bow, two echo shards, two sticks, and four string, then crafts a named bow with lore and Power II:

```yaml
recipes:
  soulpiercer_bow:
    type: shaped
    shape:
      - "ETS"
      - "TBT"
      - "STE"
    ingredients:
      E: ECHO_SHARD
      T: STRING
      S: STICK
      B: BOW
    result:
      material: BOW
      amount: 1
      name: "Soulpiercer Bow"
      lore:
        - "A bow attuned to lost souls."
      enchants:
        power: 2
```

For a shapeless recipe, use `type: shapeless` and make `ingredients` a list of material names. Repeated names represent separate crafting-grid slots; a recipe can use up to nine ingredients:

```yaml
  example_mix:
    type: shapeless
    ingredients: [DIAMOND, EMERALD]
    result:
      material: ECHO_SHARD
      amount: 1
```

Recipe IDs should be unique and use lowercase letters, digits, underscores, or hyphens. Ingredients and results currently use vanilla Bukkit materials; custom plugin items are not implemented.

FemItems automatically unlocks its configured recipes in each player's recipe book when they join. Players already online see new or reloaded recipes unlocked immediately. When a recipe is renamed or removed, vanilla drops it from each player's recipe book the next time they join; FemItems hides the console error vanilla prints for that ("Tried to load unrecognized recipe ... femitems:..."), since nothing is wrong.
