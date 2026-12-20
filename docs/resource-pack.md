# Resource pack

[Back to the README](../README.md)

At startup and on every `/femitems reload`, FemItems builds all content packs into one resource pack and writes it to `plugins/FemItems/resourcepack/femitems-items.zip`. Players receive it alongside any other server pack (such as the jukebox discs' pack), not instead of it. Unchanged content produces the same file, so players don't re-download it.

## Choosing how players get it

How players get it is set by `resource-pack.mode` in `config.yml`:

### `external` (default; use this behind Velocity/BungeeCord)

 You upload the zip to a resource-pack host and FemItems sends players that link. No port is opened and the backend's address is never shown to players.

1. Upload `plugins/FemItems/resourcepack/femitems-items.zip` at [mc-packs.net](https://mc-packs.net), or commit it to a **public** GitHub repository and use its **Raw** link (`https://raw.githubusercontent.com/<user>/<repo>/main/femitems-items.zip`). The GitHub link stays the same when you replace the file, so `url` never needs editing, but GitHub caches raw files for about 5 minutes: if `/femitems pack` still says "outdated" right after a push, wait and run it again. Any host with a direct `https://` download link works.
2. Put the download link in `config.yml`:
   ```yaml
   resource-pack:
     mode: external
     url: "https://...the link from mc-packs.net..."
   ```
3. Run `/femitems reload` (or `/femitems pack` if only the link changed).

### How the check works

FemItems then downloads the link and checks that it is byte-for-byte the pack it built (SHA-1). Only then is it sent to players, together with that SHA-1, so Minecraft also rejects any file that was swapped or corrupted. When you add or change items, the check fails with "Uploaded resource pack is outdated": upload the new zip, update `url` if the host gave a new link, and run `/femitems pack`. Until then players keep their current textures and are never sent a mismatched pack.

### `self-host`

 FemItems serves the pack from its own web server. Only use this when players connect directly to this server, because the link contains this server's address and the port must be opened:

```yaml
resource-pack:
  mode: self-host
  self-host:
    port: 8163
    public-url: ""   # blank = http://<address the player joined with>:8163/
```

A changed pack goes to everyone online straight away: after `/femitems reload`, and (since 2.52.1) after `plm reload FemItems` or a jar update too. Before 2.52.1, players online during a `plm reload` kept the old pack until they rejoined. (With `mode: external` the pack is sent to everyone online once the uploaded link checks out, as before.)

### `off`

 The pack is built but never sent.

## Other settings

`required: true` disconnects players who decline the pack; `prompt` is the message shown with the download prompt. `/femitems pack` shows the current pack status and re-checks the uploaded link.

## Bedrock players (Geyser)

Bedrock can't read a Java pack, so on the same load FemItems also builds the Bedrock side, from the same content packs:

- `plugins/FemItems/resourcepack/bedrock/femitems.mcpack`: a Bedrock resource pack with the item icons and the replaced music disc songs.
- `plugins/FemItems/resourcepack/bedrock/femitems-mappings.json`: Geyser custom item mappings (format 2) that give each custom item its Bedrock icon, matched on its `item_model`.

FemItems decides what goes in. Geyser only reads the two files. To use them, copy `femitems.mcpack` into Geyser's `packs/` folder and `femitems-mappings.json` into its `custom_mappings/` folder (on the proxy when Geyser runs there). Geyser reads both only when it starts, so they take effect after the next Geyser or proxy restart. With `force-resource-packs: true` in Geyser's config, Bedrock players must accept the pack.

What Bedrock players get:

- **Flat `texture:` items** whose base item works the same as a Bedrock custom item: weapons and tools (swords, axes, pickaxes, shovels, hoes, the mace) and plain items such as paper, feathers, ingots, shards and books. They show their own texture in the inventory and in the hand.
- **Music discs** from `resourcepack/include/`: every `music_disc.<name>` in `assets/minecraft/sounds.json` becomes Bedrock's `record.<name>`, with the disc text from `lang/en_us.json`.

Not converted yet. These keep their base item's vanilla look on Bedrock, and the log lists how many and why:

- Blockbench (`model-file:`) items.
- Armour and elytra, which Bedrock draws on the body through a 3D attachable.
- Bows, crossbows, shields, fishing rods, spears, food, saddles and other items with their own use.

The pack's manifest version comes from its content, so Bedrock players download it again only when something changed.

## Adding other files (music discs, sounds, translations)

 Anything in `plugins/FemItems/resourcepack/include/` that is under an `assets/` folder is copied into the built pack unchanged. That way one pack carries both the custom items and, for example, replaced music disc songs:

```
plugins/FemItems/resourcepack/include/
  assets/minecraft/sounds.json                  # "music_disc.pigstep": { "sounds": [ { "name": "records/pigstep", "stream": true } ] }
  assets/minecraft/sounds/records/pigstep.ogg   # the song (Ogg Vorbis)
  assets/minecraft/lang/en_us.json              # "item.minecraft.music_disc_pigstep.desc": "Artist - Song"
```

Copy the `assets` folder of an existing pack (for example one made with a music disc pack generator) in as-is. Its `pack.mcmeta`, `pack.png` and other top-level files are ignored, and FemItems names them in the log. Paths must be lowercase, the same rule Minecraft itself follows. A file that would replace one FemItems generates for a custom item is reported as an error. After changing these files, run `/femitems reload` and upload the new `femitems-items.zip` as above. Keep the whole pack under 100 MB if it's hosted on GitHub, which rejects larger files.

## Updating the pack after a change

1. Change items or textures, then run `/femitems reload`. The console says whether the pack changed.
2. Upload the new `plugins/FemItems/resourcepack/femitems-items.zip` to the same place as before.
3. Run `/femitems pack`. It should say the uploaded pack matches. On GitHub raw links, wait about 5 minutes if it still says "outdated".
4. Players online get the new pack on their next join (or straight away when `/femitems pack` verifies it).
