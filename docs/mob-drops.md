# Mob drops and loot

[Back to the README](../README.md)

Mob drops live in `plugins/FemItems/drops/`: every `.yml` file there (any name, sub-folders too) holds rules by id, written without a `mobs:` line (`archer:`, `grunt:` at the left edge). A new server starts with an empty folder: FemItems ships no drops. The SMP's rules (`forsaken.yml` for the FemMobs bosses and event mobs, `vanilla.yml` for extra drops from ordinary mobs) are in [examples/drops](examples/drops) to copy in by hand. The folder is used as it is, so deleted rules stay deleted. A server from before 2.54.0 keeps its rules under `mobs:` in `config.yml`, which still works (an id in both places uses config.yml's). A mistake in a file names that file and line. Drops are rolled when the mob dies and added to its vanilla drops.

## Rules

Each `mobs` entry has an `entity` (Bukkit entity type, or `ANY`), an `entity-tag` scoreboard tag, optional `name-contains` (case-insensitive substring of the mob's custom name), and a list of `drops`. A rule with a tag only matches mobs carrying that tag, so renaming an ordinary mob cannot trigger custom drops. Add the same tag to each special mob with the summon command's `Tags` field. For example, a champion uses `entity: ANY`, `entity-tag: "forsaken.champion"`, and `name-contains: "Champion"`, while its summon NBT includes `Tags:["forsaken.champion"]`. Drops are added to vanilla drops. Each drop supports `material`, `min`, `max`, `chance` (0.0 through 1.0), and optional `name` (with `&` color codes). Numbers may be quoted (`chance: "0.05"`); non-numeric values are reported as config errors. Counts above an item's max stack size (for example 100 arrows) drop as several valid stacks.

`entity-tag` can also be a list: the mob needs one of them. A tag ending in `*` matches every tag that starts with the rest, so `femmobs.profile.*` is any FemMobs profile mob. `exclude-tags` (the same kinds of tags) keeps mobs out, for example `exclude-tags: ["femmobs.npc", "femmobs.trader"]`. A mob that matches several tagged rules gets the drops of all of them. [examples/jukebox/mystery-discs/drops.yml](examples/jukebox/mystery-discs/drops.yml) uses this for Disc Fragments from every FemMobs mob.

## Drops for ordinary mobs

 Leave out `entity-tag` (and name a specific `entity`, not `ANY`) for extra drops from ordinary mobs, such as a nautilus shell from drowned. Such a rule only applies when no tagged rule matched the mob, so FemMobs mobs keep their own drops. Farm safeguards are on by default for these rules, and each can be set per rule:

- `player-kill-only: true`: only mobs a player killed.
- `ignore-spawners: true`: not mobs from spawners or trial spawners.
- `min-player-damage: 0.5`: players must have dealt at least half the mob's max health themselves (melee or their projectiles). Fall, void and cramming farms that leave the player only the last hit get nothing.
- `max-per-hour: 20`: at most 20 kills per player per hour give this rule's drops.

These safeguards only gate the rule's extra drops: the mob's vanilla drops (Looting's extra included) and XP are never touched.

Tagged rules can use the same options; they are off for them unless set. Potions and tipped arrows take `potion: swiftness` (a potion type). `/femitems debug` names the safeguard that stopped a drop.

## Taking items out of vanilla loot

 The top-level `blocked-loot` list removes vanilla items from vanilla loot: a creeper killed by a skeleton, structure chests (and chest minecarts) when first opened, and brushing suspicious sand or gravel. Drops from `mobs` rules are not affected, and other mobs' drops are left alone, so an item a mob picked up is never deleted. It's empty by default. For example, to keep the discs the jukebox's resource pack turns into custom discs out of loot:

```yaml
blocked-loot: [MUSIC_DISC_PIGSTEP, MUSIC_DISC_WARD, MUSIC_DISC_STAL, MUSIC_DISC_RELIC]
```

## Item effects in PvP

 `item-effects.affect-players` (default `false`) decides whether the extra effects from custom weapons (`on-hit`: a potion effect or fire on the target) and armour sets (`when-hit`: a potion effect, fire or shock damage on the attacker) also land on players. When it's off, a player only sees the particles and hears the sound, so PvP stays vanilla; mobs always get the effects. Heal on hit and `heal-on-kill` heal the wearer either way.

```yaml
item-effects:
  affect-players: false
```

## Vanilla advancements

 Advancements for getting an item only check the item type, so a custom set made from iron armour would give "Suit Up", boss armour made from netherite "Cover Me in Debris", a custom elytra "Sky's the Limit", and so on. With `custom-items-count-for-advancements: false` (the default) custom items don't count toward these; a real vanilla item still does. Set it to `true` for the vanilla behaviour. Players who already got one from a custom item keep it (`/advancement revoke` takes it back).

## Enchanted drops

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

## The default config

The example files are the SMP's own: 30 mob rules (the FemMobs bosses, their minions and event mobs, and extra drops for ordinary mobs) and the recipes. Boss weapons, boss armour, platinum and all recipes use the `custom:` content pack, so without that pack they load the other drops and no recipes. A drop or recipe that names a custom item that isn't loaded (its content pack is missing, or the item was removed or commented out) is skipped: the console names it, the reloading admin is told how many were skipped (hover for the list), and everything else still loads.

## When a drop doesn't fire

If a drop does not fire, use `/femitems debug` to toggle mob-death diagnostics, kill one affected mob, then check the server console for its actual entity type, custom name, and matching rule IDs. Run `/femitems debug` again to turn diagnostics off. Check that the summon command includes the rule's configured scoreboard tag. Reload config with `/femitems reload`.

## Custom items as drops

A drop takes `item: <namespace:id>` instead of `material:`:

```yaml
mobs:
  champion:
    # ...
    drops:
      - { item: blossom_studios:raw_platinum, min: 1, max: 3, chance: 0.5 }
```

**First-kill drops.** A custom-item drop can have `first-kill-chance` (0 to 1): the chance the first time a player gets that item from these mobs; after that `chance` applies. The boss trophies use `chance: 0.10, first-kill-chance: 1.0`: sure on a player's first kill of each boss, then 10%. With FemMobs, the player is the one who gets the boss's loot (most damage), else the killer. Who already got one is saved in `first-kills.yml`.

## Boss loot with FemMobs

FemItems rolls the drops (at the earliest event priority, so other plugins see them), and FemMobs then hands a boss's custom drops to the player who did the most damage instead of whoever landed the final hit. `announce: true` items, `max-per-hour` and first-kill drops all count for that player. See FemMobs' docs on [boss loot](https://github.com/Femboy-Hangout/FemMobs/blob/main/docs/bosses.md#who-gets-the-loot).
