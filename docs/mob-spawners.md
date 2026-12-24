# Mob spawners

[Back to the README](../README.md)

You can make your own spawners that spawn FemMobs mobs, meant for the skyblock. They go in `plugins/FemItems/spawners.yml` and need FemMobs 2.7.0 or newer.

```yaml
grunt_basic:
  mob: grunt
  name: "&eGrunt Spawner"
  lore:
    - "&7Spawns Forsaken Grunts"
  delay: 10-40
  amount: 4
  max-nearby: 6
  player-range: 16
  spawn-range: 4
  ignore-light: false
```

Run `/femitems reload`, then `/femitems spawner grunt_basic [player]` (permission `femitems.give`) and place it like any other spawner.

| Option | Default | What it does |
| --- | --- | --- |
| `mob` | needed | A FemMobs mob id, the same ones `/mob` uses. Bosses can't go in a spawner |
| `name` | `<Mob> Spawner` | The item's name, with `&` colours or MiniMessage. The default text is `spawner-name` in `messages.yml` |
| `lore` | none | Lines under the name |
| `delay` | `10-40` | Seconds between spawns, shortest-longest, or one number (0.5 to 1600) |
| `amount` | `4` | How many mobs it tries to spawn each time (1 to 50). Some tries land in a wall or the air, so you often get fewer |
| `max-nearby` | `6` | It stops while this many mobs of the same type are around it (1 to 200) |
| `player-range` | `16` | It only runs while a player is this close, in blocks (1 to 128) |
| `spawn-range` | `4` | How far from the spawner mobs appear, in blocks (1 to 32) |
| `ignore-light` | `false` | `true`: mobs also spawn in daylight and lit places, on any solid block. Otherwise a mob needs the light and ground its vanilla type needs |

Good to know:

- **Changing a spawner changes the placed ones too**, right after the reload (or when their chunk loads). The name and lore of spawner items people already have stay as they were.
- If you delete a spawner from the file, placed ones keep working with their last settings, but items you still have do nothing when placed.
- `max-nearby` counts by vanilla type, so a zombie-based spawner also counts plain zombies nearby.
- The mobs count as spawner mobs: drop rules with `ignore-spawners: true` skip them. They don't stack with FemMobs' mob stacking.
- Break a placed spawner with a Silk Touch pickaxe to get it back (no XP then). Anything else destroys it, explosions included, and so does breaking one you've deleted from the file.
- If the mob is removed from FemMobs, the spawner spawns nothing. Without FemMobs it spawns the plain vanilla mob.
- A mistake in `spawners.yml` makes `/femitems reload` fail with the file and line, and the old settings keep running.
