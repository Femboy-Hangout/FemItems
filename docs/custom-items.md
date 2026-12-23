# Custom items

[Back to the README](../README.md)

FemItems can add fully custom items with their own textures, like ItemsAdder or Nexo. Each custom item is a vanilla base item (for its behaviour: a sword still attacks, a helmet still protects, paper does nothing) with its own model and texture, delivered to players through a resource pack that FemItems generates and sends automatically.

Custom items are defined in content packs (folders of YAML plus textures). This page covers every item option.

- [Content packs](#content-packs)
- [Stats and behaviour](#stats-and-behaviour)
- [Looks and models](#looks-and-models)
- [Effects and abilities](#effects-and-abilities)
- [Armour set bonuses](#armour-set-bonuses)
- [Skins and cosmetics](#skins-and-cosmetics)
- [Item menus](#item-menus)
- [Updating items players already have](#updating-items-players-already-have)
- [Converting ItemsAdder packs](#converting-itemsadder-packs)

## Content packs

Each set of items is a folder in `plugins/FemItems/contents/<namespace>/`. The folder name is the namespace, so items get IDs like `blossom_studios:platinum_sword`. Any `.yml` file in it is read; textures go in its `textures/` folder.

```
plugins/FemItems/contents/blossom_studios/
  items.yml
  textures/item/platinum_sword.png        (16x16 item icons; any size works)
  textures/armor/platinum_layer_1.png     (64x32 worn armour: helmet, chestplate, boots)
  textures/armor/platinum_layer_2.png     (64x32 worn armour: leggings)
```

A big pack is easier to edit split over several files: `items:`, `sets:`, `equipment:` and `categories:` can be in any of them, and FemItems puts them together. For example:

```
plugins/FemItems/contents/custom/
  categories.yml     the /items tabs: order, icons, colours
  equipment.yml      worn-armour textures
  crafted-gear.yml   items:
  platinum.yml       items:
  boss-loot.yml      items:
  sets.yml           sets: (the set bonuses)
```

The files are read in alphabetical order, which is also the order items show up in a tab when one tab's items are spread over several files. An item, set or equipment id can only be in one file of a pack; the same id in two files is an error that names both files (since 2.54.1). Error messages name the file a mistake is in.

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

### All item options

| Option | What it does | Section |
| --- | --- | --- |
| `name`, `lore` | Display name and lore lines (`&` codes or MiniMessage) | [Names and lore](#names-and-lore) |
| `material` | The vanilla base item; decides behaviour and default stats (required) | [Content packs](#content-packs) |
| `texture`, `model`, `model-file` | Flat texture, `handheld`/`generated` model, or a Blockbench model | [Looks and models](#looks-and-models) |
| `equipment`, `slot` | Worn armour texture; slot for wearables that aren't armour | [Content packs](#content-packs) |
| `attack-damage`, `attack-speed`, `armor`, `armor-toughness`, `knockback-resistance` | Base stats as the tooltip shows them | [Stats](#stats) |
| `attributes` | Extra vanilla attributes while held or worn | [Attributes](#attributes) |
| `max-durability`, `unbreakable`, `max-stack-size`, `enchants` | Durability, stacking and fixed enchantments | [Other options](#other-options) |
| `category`, `player-menu`, `menu-row` | Menu tab, whether `/items` lists it, and which row of its page it sits on | [Item menus](#item-menus) |
| `display-only` | Only shown in `/items` with its recipe, never handed out (another plugin makes the real item) | [Showing another plugin's item](recipes.md#showing-another-plugins-item-and-recipe-display-only) |
| `soulbound`, `announce` | Kept on death; server-wide drop announcement | [Soulbound and drop announcements](#soulbound-and-drop-announcements) |
| `repair-with`, `prior-work` | Anvil repair item; starting anvil cost | [Repair item](#repair-item), [Prior work](#prior-work) |
| `consume-effects` | What eating or drinking it gives | [Food effects](#food-effects-consume-effects) |
| `placeable` | Places its model as a decoration | [Placeable decorations](#placeable-decorations-placeable-true) |
| `hide-attributes` | Hides Minecraft's attribute lines | [Hiding the attribute lines](#hiding-the-attribute-lines) |
| `jukebox-playable` | `false`: a music disc that no jukebox plays | [Hiding the attribute lines](#hiding-the-attribute-lines) |
| `trim`, `color`, `glow` | Fixed armour trim, leather dye, enchantment shimmer | [Vanilla look](#vanilla-look-trims-dye-and-glow) |
| `held-scale` | Draws it bigger in the hand | [Bigger in the hand](#bigger-in-the-hand-held-scale) |
| `aura`, `on-hit`, `ability` | Particles while held, hit effects, right-click power | [Effects and abilities](#effects-and-abilities) |
| `personal`, `skin`, `permission` | Bound to one player; a skin for other items | [Skins and cosmetics](#skins-and-cosmetics) |
| `replaces` | Turns old plain copies into this item | [Replacing old plain copies](#replacing-old-plain-copies) |

A misspelt option is reported on `/femitems reload` with a suggestion. After editing, run `/femitems reload`; if textures or models changed, upload the new pack (see [Resource pack](resource-pack.md)).

## Stats and behaviour

### Stats

`attack-damage`, `attack-speed`, `armor`, `armor-toughness` and `knockback-resistance` set the total the item's tooltip shows and replace the base item's own value. Stats you leave out keep the base item's value, so a `DIAMOND_SWORD` with only `attack-damage: 12` still swings at 1.6.

### Attributes

`attributes` adds any vanilla attribute (`max_health`, `movement_speed`, `luck`, `attack_knockback`, `block_interaction_range`, `scale`, ...) on top of the base item's stats. The short form `max_health: 4` adds 4 while the item is held, or worn for armour. The long form `{ amount: 0.1, operation: multiply_base, slot: any }` chooses the operation:

- `add`: the default
- `multiply_base`: +10% of the base value for 0.1
- `multiply_total`

It also chooses the slot: `mainhand`, `offhand`, `hand`, `head`, `chest`, `legs`, `feet`, `armor`, `body` or `any`. Changing stats or attributes doesn't touch the resource pack, so there's nothing to re-upload. Run `/femitems reload`; items people already have update too (see below).

### Other options

Other item options: `unbreakable: true`, `max-stack-size: 1-99` (not with durability), `slot: head|chest|legs|feet` for wearables that are not armour, and `category: <name>` to group the item in `/femitems gui`. Without `category`, items are sorted into Weapons, Tools, Armor or Other by their material. Weapons and Tools always have a menu entry, even when every item has a category of its own. The main menu has a gray glass border. To arrange a page yourself, give items `menu-row: <1-99>`: items with the same number share a row (centred, up to 7 per row), lowest number first, after the set icons and before the items without one. The bundled boss page uses it to put each boss's elytra skin under its armour set. Inside a category, each armour set is one glowing icon (named after the set, with its bonus) listed before the other items, which start on the next row. The set lives in the category that holds its pieces and something else, such as a `Boss Loot` category with the boss armour sets and their weapons. Sets with a category to themselves are listed under one Armor Sets entry. Clicking a set opens its own page, laid out like someone wearing it: helmet, chestplate, leggings and boots in a column, the set's `with-weapon` item beside the chestplate (when it's in the same category; it isn't listed again in the category), the bonus on the right and, for `femitems.give` holders, a Take the whole set button. A misspelt option (for example `damage:` instead of `attack-damage:`) is reported on reload with a suggestion, rather than silently ignored.

### Names and lore

Names and lore take `&` colour codes or [MiniMessage](https://docs.advntr.dev/minimessage/format.html) (`'<gradient:#c77dff:#48cae4><bold>Cosmic Sword</bold></gradient>'`); a line with a MiniMessage tag is read as MiniMessage.

### Soulbound and drop announcements

`soulbound: true` keeps the item on death instead of dropping it: FemItems takes it out of the drops and the inventory at the very start of the death, before any other plugin (a graves plugin like GravesX) sees it, and puts it back in the same slot when the player respawns. `personal: true` items are kept the same way. A skin comes off items that drop (also before a graves plugin sees them). Any custom item that comes back into an inventory some other way, like from a grave, is brought up to date at once. `announce: true` tells the whole server when a mob drops it (text: `rare-drop` in `messages.yml`; hover the item name to see it), and plays a toast sound for the player who gets it. That's the killer, or for a FemMobs boss the top damage dealer that FemMobs hands the loot to (not whoever landed the last hit); `max-per-hour` counts for that player too.

### Repair item

`repair-with: custom:platinum_ingot` (a custom item; a bare name like `platinum_ingot` means one from the same pack) or a material such as `iron_ingot` makes that the only item that repairs it in an anvil. It works like a vanilla repair: each one restores a quarter of the durability and costs a level, and only as many as needed are used up. The material's own repair item no longer works, so Platinum gear (netherite underneath) can't be repaired with netherite ingots. A custom item also can't be repaired by combining it with a different item of the same material (a Reinforced helmet with a plain netherite helmet); two copies of the same custom item still combine.

### Prior work

`prior-work: 2` makes the item come as if it had been through an anvil twice (repair cost 3), so adding enchantments or repairing it later costs more levels. Useful for crafted gear that already comes enchanted, so it doesn't become a cheap shortcut to maxed gear. 0 to 5.

### Food effects (`consume-effects:`)

For an item you can eat or drink, this replaces what eating it gives (an enchanted golden apple's own effects are gone): each effect with `level` (1-10, default 1) and `duration` in seconds.

```yaml
  radiant_apple:
    material: ENCHANTED_GOLDEN_APPLE
    texture: item/radiant_apple
    consume-effects:
      absorption: { level: 5, duration: 120 }
      regeneration: { level: 2, duration: 30 }
```

### Placeable decorations (`placeable: true`)

Right-clicking the top of a block places the item's model there (a `model-file:` model fills the block space like a block model, facing the player); hitting it picks it back up, like breaking a block. The material must not be a block (use `PAPER`). With [Lands](https://www.spigotmc.org/resources/53313/) installed, placing needs the land's block-place permission and picking up needs block-break; in the wilderness anyone can. At most 24 per chunk. Placed ones are saved with the world. Used for the boss trophies.

### Hiding the attribute lines

`hide-attributes: true` hides Minecraft's own "When on Body / When in Main Hand" lines (armour, max health in half-hearts, step height...) for an item whose lore already explains its stats in plain words, so the tooltip doesn't say the same thing twice in different units. The stats still apply.

`jukebox-playable: false` on an item whose base is a music disc keeps the disc's look but takes away what makes it a record: no jukebox (vanilla, Custom or Admin, or disc storage) takes it, and its tooltip loses the song line ("C418 - 13"). The example Mystery Disc uses it with `material: music_disc_5`.

## Looks and models

### Vanilla look, trims, dye and glow

Leave out `texture:` and the item keeps its material's vanilla icon and model (nothing is added to the resource pack). Armour can then show a fixed trim, `trim: { pattern: tide, material: lapis }`, on the icon and when worn. The trim can't be changed at a smithing table. Leather armour can be dyed with `color: "#7a1212"`, and `glow: true` gives the enchantment shimmer without an enchantment.

### 3D models from Blockbench

Instead of a flat `texture:`, an item can use a 3D model made in [Blockbench](https://www.blockbench.net/). Export it with *File > Export > Export Java Block/Item Model* (the `.json`, not the `.bbmodel` project file), put the `.json` and its texture PNGs in the content pack's `models/` folder (subfolders are fine), and point the item at it:

```yaml
items:
  molten_staff:
    name: "Molten Staff"
    material: STICK
    model-file: staffs/molten_staff    # contents/<namespace>/models/staffs/molten_staff.json
```

FemItems puts the model in the resource pack as that item's model and copies its textures next to it. It doesn't matter where Blockbench thought the PNGs were saved: each texture is looked up by name next to the model, in `models/` and in `textures/`, and the model is pointed at the copy. Animated textures bring their `.png.mcmeta` along. Everything else in the export is kept, including the display settings for how it's held, shown in the inventory and worn on the head. Vanilla textures (`block/stone`, `minecraft:block/stone`) can be used too, but block and item textures can't be mixed in one model (Minecraft draws such a model as a missing texture); a model that uses block textures gets its own textures copied to the block atlas automatically. `model-file` replaces `texture` and `model` (use one or the other). A missing model, a texture it can't find, or a `.bbmodel` project instead of an export is reported on load.

Worn armour can't be 3D: Minecraft only draws flat armour layers on the body. A hat or mask can be, though: an item that isn't armour (like `STICK` or `PAPER`) with `slot: head` is drawn on the head using the model's `head` display settings.

### Bows and shields

A textured `BOW` keeps its draw animation when its three draw frames sit next to the texture: for `texture: item/soulpiercer`, add `item/soulpiercer_pulling_0.png`, `_pulling_1.png` and `_pulling_2.png` (vanilla's frames, from slightly to fully drawn). Without them the bow keeps one icon; only some of them is a load error. A textured `SHIELD` takes a 64x64 sheet in vanilla's shield layout (copy `assets/minecraft/textures/entity/shield/base.png` from the game jar and paint over it): the front is the 12x22 area at the top left, the back next to it, the handle to the right. FemItems builds the shield as a 3D model with vanilla's held and blocking poses.

### Crossbows, spears and fishing rods

A textured `CROSSBOW` keeps vanilla's loading and loaded looks when five frames sit next to its texture: `_pulling_0`, `_pulling_1`, `_pulling_2` (loading), `_arrow` and `_firework` (loaded); only some of them is a load error. A spear (`IRON_SPEAR` and so on) with a `<texture>_in_hand.png` (vanilla's 32x32 long held texture) shows that when held and the flat icon in menus, on the ground and in frames. A `FISHING_ROD` with a `<texture>_cast.png` shows it while the line is out.

### Bigger in the hand (`held-scale:`)

`held-scale: 1.25` draws a flat-textured item that much bigger when held (first and third person, 1 to 2), for a greatsword or a big hammer; the grip stays in the hand and its icon in menus, frames and on the ground keeps the normal size. Not for bows, crossbows, shields, fishing rods or spears (they have their own held models); for a `model-file:` model, set its size in Blockbench.

## Effects and abilities

### Auras (`aura:`)

Faint particles around a player while they hold the item (in either hand), or wear it for armour, so crafted gear stands out in use and not just by its texture: `particle` (any particle without extra data), `particles` (1-10, default 2) and `every` (seconds, 0.5-10, default 1), or just `aura: end_rod`. A full set with the same aura on each piece shows it once. Invisible players and spectators show nothing. Players who find item particles distracting can hide them for themselves with `/items particles` (run it again to show them): that hides auras, `on-hit` particles and ability particles, and is remembered.

```yaml
    aura: { particle: wax_off, particles: 2 }
```

### On-hit effects

`on-hit:` adds a light touch to every fully charged melee hit (spam-clicking adds nothing), and on a bow or crossbow to every arrow or bolt it shoots (bows: fully drawn only): `particle` (any particle without extra data), `particles` (count), `sound`, and with `chance` (percent) a small extra: `effect` on the target (`level` max 5, `duration` max 10 s), `fire` seconds, or `heal` for the attacker (max 4). The limits keep it a style touch rather than a big boost. So players can see when the extra lands, it can also have its own look, shown only then: `proc-particle`, `proc-particles` (count, default 20), `proc-sound`, and `lightning: true` (a harmless flash on the target). Against a player with `item-effects.affect-players` off, nothing lands, so only the normal particle and sound show.

```yaml
    on-hit: { particle: electric_spark, sound: item.trident.hit, chance: 20, effect: weakness, duration: 2,
              proc-particle: firework, proc-sound: item.trident.thunder, lightning: true }
```

### Abilities

`ability:` gives an item a right-click power with a per-player cooldown:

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

## Armour set bonuses

A `sets:` section (in any content pack yml) gives a bonus while a player wears every piece of a set. It turns on and off by itself as pieces go on and come off, and the player sees `set-bonus-on` / `set-bonus-off` from `messages.yml` in the action bar:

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

## Skins and cosmetics

### Personal items

`personal: true` binds an item to the first player who gets it (from `/femitems give`, the item menu, a pickup, crafting or a drop), and adds a `Personal: <name>` line (`personal-lore` in `messages.yml`). After that it stays theirs: they can't drop it, put it in chests, shulker boxes, hoppers, furnaces, trades, horse or minecart inventories, bundles, item frames, allays, armour stands, decorated pots or shelves, and they keep it on death. Nobody else (and no mob) can pick it up. Their own ender chest, crafting, anvil, smithing, grindstone and enchanting tables still work. Creative mode is not limited. Good for skins you give to one player, like a custom elytra:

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

### Skins

An item with `skin: true` is a skin, not an item to hand out: its look (`texture:` or `model-file:`, and `equipment:` for the worn look) goes onto a player's own item of the same material, keeping its enchantments, durability and name. An elytra skin is a `material: ELYTRA` item with an `equipment:` that has `wings:`. Skins are hidden from `/items` unless they have `player-menu: true`: then players see them there as a preview (they can't take them), and "How to get" names the voucher that unlocks the skin and where that voucher drops (`menus.source-voucher` in messages.yml).

- `/femitems skin list`, `/femitems skin apply <player> <skin>` (onto the elytra or other matching item they wear in the chest slot, else hold), `/femitems skin remove <player>`. Permission `femitems.skin` (op). A cosmetics plugin can run these from the console.
- Or from code: `Bukkit.getServicesManager().load(FemItemsSkins.class)` (`dev.femitems.api.FemItemsSkins`: `skinIds()`, `skinIcon(id)` for menu icons, `skinMaterial(id)`, `applySkin(player, id)`, `removeSkin(player)`, `skinOf(item)`). On Folia call `applySkin`/`removeSkin` on the player's own scheduler.

### Who may wear a skin

Wearing a skin is a permission, so a cosmetics plugin, a shop or LuckPerms decides: `femitems.skins.<namespace>.<key>` (for `custom:heart_wings`: `femitems.skins.custom.heart_wings`), or the skin's own node with `permission: cosmetics.elytra.hearts`. Ops have every skin. FemItems registers each node with the server (so permission plugins list them), refuses to apply a skin without it (`skin-locked` in `messages.yml`), and takes a skin off when the player joins without its permission any more. The API has `skinPermission(id)`, `canUse(player, id)` and `usableSkinIds(player)` for a cosmetics menu.

While an item wears a skin it is bound to that player like a `personal: true` item (it can't be dropped, stored or handed over) and shows `Skin: <name>` (`skin-lore` in `messages.yml`). If they die with it, the skin comes off and the item drops as usual. Removing a skin from items.yml takes it off players' items when they next join.

### Skin vouchers and `/items skin`

A **skin voucher** is an ordinary item with `unlocks-skin: <skin id>` (a key from the same pack, or `namespace:key`). It can drop from mobs, be traded or sold like any item. Right-clicking it runs `skin-vouchers.command` from `config.yml` as the console, by default `lp user {player} permission set {permission} true` (LuckPerms; `{player}`, `{uuid}` and `{permission}` are filled in), uses one voucher up, and a moment later selects the skin for the player so it shows straight away. A player who already has the skin keeps the voucher (`voucher-already`); if the command fails, they keep it too (`voucher-failed`). A voucher whose skin doesn't exist, or names an item that isn't a skin, is a content-pack error. Vouchers are listed in `/items` like other items; give the skin itself `player-menu: true` to show it there too.

```yaml
items:
  stormcaller_wings_voucher:
    name: "<aqua>Stormcaller Wings</aqua> <gray>Skin Voucher</gray>"
    material: PAPER
    texture: item/stormcaller_wings
    glow: true
    unlocks-skin: stormcaller_wings
```

Players manage the skins they own with **`/items skin`** (lists them), **`/items skin <skin>`** (wears it: selected as below, so it shows on every matching item they wear or hold) and **`/items skin off`**. Owning a skin means having its permission, however they got it.

### Selected skins (what a cosmetics menu usually wants)

Instead of putting a skin on one item, a player can *select* it: it then shows on whatever matching item they wear (an elytra skin on any elytra in the chest slot; skins for other items on the item in hand) until it is deselected. Swapping elytras, dying or getting a new one doesn't matter. The choice is saved on the player, so it stays across relogs and restarts.

- `/femitems skin select <player> <skin>` and `/femitems skin deselect <player> [skin]` (all selected skins when no skin is given), or from code `selectSkin(player, id)`, `deselectSkin(player, id)` and `selectedSkins(player)`. On Folia call `selectSkin`/`deselectSkin` on the player's own scheduler. Selecting a skin replaces their selected skin for the same item type.
- The item itself stays free: the skin is only on it while it sits in that slot, and comes off as soon as it is moved, dropped, stored, put on an armour stand or item frame, or the player dies or leaves. So nobody else ends up with a skinned item and spare elytras aren't bound.
- The same permission applies. If it is taken away the skin stops showing, and it comes back if the permission is given again (the selection is kept).

## Item menus

### Menu tabs (`categories:`)

The item menus (`/items` and `/femitems gui`) list one tab per category, centred inside a border; each tab page has its icon at the top and its items in centred rows. An optional top-level `categories:` section in items.yml sets the tab order (the order listed; tabs not listed follow in their default order) and their look. `Armor Sets` is the entry for sets that have no category of their own.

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

Players don't see empty tabs; staff still see the Weapons and Tools entries. An item with `player-menu: false` is left out of `/items` (for example ores players can't get), but staff still see it in `/femitems gui`. An item with `display-only: true` is the other way round: it's listed with its recipe, but nobody can take it, not even staff, because another plugin makes the real one (see [Showing another plugin's item and recipe](recipes.md#showing-another-plugins-item-and-recipe-display-only)).

## Updating items players already have

### Automatic updates

After you change an item in `items.yml`, copies players already own get the new stats, name, lore and ability on join, after `/femitems reload`, when held, picked up, or when they close a chest. That includes worn armour, the off hand, the ender chest, and shulker boxes and bundles in them. Copies stored in a chest, barrel, shulker box, minecart or other container update when it's opened. Nobody has to swap or re-craft anything. Each copy keeps its own enchantments, wear, anvil cost, armour trim, anvil rename, and other plugins' data.

### Replacing old plain copies

`replaces:` turns plain (non-custom) items of the same material into this custom item, for example Crafted Gear crafted before its recipe result became a custom item. They match when their name and lore read exactly like one of the listed looks (colours don't matter). Lore is required, so an anvil rename alone can't forge one. The new copy keeps its amount, wear, anvil cost and the higher level of each enchantment. It happens at the same moments as the update of out-of-date items (join, reload, holding it, picking it up, closing an inventory):

```yaml
    replaces:
      - { name: "&5Soulpiercer Bow", lore: ["A bow attuned to lost souls."] }
```

## Converting ItemsAdder packs

Most marketplace packs ship an ItemsAdder version. `import-itemsadder.py` (kept outside this repository, with the converted Platinum Set and Weapons Pack as templates) converts an ItemsAdder `contents/<namespace>` folder into a FemItems content pack plus a `recipes.yml` to paste into `config.yml`. Placeable custom blocks and ore generation are not supported yet; such blocks are imported as plain items.
