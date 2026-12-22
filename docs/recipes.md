# Recipes

[Back to the README](../README.md)

Recipes live in `plugins/FemItems/recipes/`: every `.yml` file there (any name, sub-folders too) holds recipes by id, written without a `recipes:` line. A new server starts with an empty folder; the SMP's recipes (`gear.yml`: Crafted Gear and the special items, `platinum.yml`, `armor-sets.yml`) are in [examples/recipes](examples/recipes) to copy in by hand. The folder is used as it is. A server from before 2.54.0 keeps `recipes:` in `config.yml`, which still works. The examples below show the `recipes:` line so they also fit there. Run `/femitems reload` after editing; a recipe with a mistake is reported with its line number and the rest still load.

Four types exist: `shaped`, `shapeless`, `smelting` and `smithing`. A shaped recipe looks like this:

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

Recipe IDs should be unique and use lowercase letters, digits, underscores, or hyphens. Ingredients and results can be vanilla materials or custom items, see [Custom items in recipes](#custom-items-in-recipes).

FemItems automatically unlocks its configured recipes in each player's recipe book when they join. Players already online see new or reloaded recipes unlocked immediately. When a recipe is renamed or removed, vanilla drops it from each player's recipe book the next time they join; FemItems hides the console error vanilla prints for that ("Tried to load unrecognized recipe ... femitems:..."), since nothing is wrong.

## Custom items in recipes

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
    type: smelting                         # furnace / blast furnace / smoker / campfire
    ingredient: blossom_studios:raw_platinum
    machines: [furnace, blast_furnace]     # default: [furnace]
    experience: 0.7
    cook-time: 200                         # ticks (200 = 10 s)
    result:
      item: blossom_studios:platinum_ingot
```

## Showing another plugin's item and recipe (`display-only`)

Some items are made by another plugin, for example an item that goes with a FemEnchants enchantment. That plugin keeps making the real item, but players can't see its recipe anywhere. To show it in `/items`, add a look-alike item with `display-only: true` and give its recipe `display-only: true` too:

```yaml
# contents/custom/items.yml: what the menu shows (copy the real item's name, lore and texture)
items:
  ember_tome:
    name: "&6Ember Tome"
    lore: ["Made with FemEnchants"]
    material: BOOK
    category: Enchanting
    display-only: true
```

```yaml
# config.yml
recipes:
  ember_tome:
    type: shapeless
    ingredients: [BOOK, BLAZE_POWDER]
    result:
      item: custom:ember_tome
    display-only: true      # shown in /items, never registered
```

The item shows in its tab with "How to get" and its recipe, like any other item, but:

- FemItems never registers the recipe, so crafting still goes through the other plugin and its real item.
- Nobody can take a display-only item from the menu or `/femitems give` it (`display-only-item` in `messages.yml`).
- A recipe without `display-only: true` or a mob drop that would give a display-only item is a config error on `/femitems reload`, because it would hand out a fake copy.

Keep the recipe in config.yml the same as the other plugin's, or `/items` shows the wrong one.

## Smithing upgrades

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

The base can be a custom item too (`base: custom:platinum_chestplate`), for upgrade chains like netherite → Platinum → Reinforced Platinum. Any copy of that item fits, enchanted, worn or renamed. Two recipes with the same base material need different additions, or the first one found wins.

A slot that takes a vanilla item never takes a custom item made from it, so a Reinforced chestplate (a netherite chestplate underneath) can't be upgraded again. Vanilla smithing upgrades never take custom items either: a custom diamond item can't be turned into netherite and keep its custom stats. Trimming custom armour still works.

Custom items never work as their base item in vanilla recipes or furnaces (a platinum ingot is paper underneath, but cannot be crafted into a book).
