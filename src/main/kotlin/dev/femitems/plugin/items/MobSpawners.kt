package dev.femitems.plugin.items

import com.destroystokyo.paper.event.entity.PreSpawnerSpawnEvent
import dev.femitems.plugin.Messages
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Chunk
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.CreatureSpawner
import org.bukkit.block.spawner.SpawnRule
import org.bukkit.block.spawner.SpawnerEntry
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.EntityType
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin

/**
 * Spawners for FemMobs mobs, set up in spawners.yml ([MobSpawnerConfig]) and handed out with `/femitems spawner`.
 * They're vanilla spawners with their settings filled in: the block remembers which spawner it is, and gets the
 * current settings when it's placed, when its chunk loads and on a reload. FemMobs reads the mob id on the block
 * when the spawner goes off and spawns its own mob instead of the plain one.
 */
class MobSpawners(private val plugin: Plugin) : Listener {
    @Volatile
    var spawners: Map<String, MobSpawner> = emptyMap()
        private set

    private val femMobs: Plugin? get() = plugin.server.pluginManager.getPlugin("FemMobs")?.takeIf { it.isEnabled }

    /** FemMobs' mob ids (no bosses) with their entity type; null when FemMobs is missing or too old to have the hook. */
    fun mobs(): Map<String, EntityType>? {
        val femMobs = femMobs ?: return null
        val result = try {
            femMobs.javaClass.getMethod("femItemsSpawnerMobs").invoke(femMobs) as? Map<*, *>
        } catch (_: ReflectiveOperationException) {
            null
        } ?: return null
        return result.entries.mapNotNull { (id, type) -> if (id is String && type is EntityType) id to type else null }.toMap()
    }

    /** Swaps in the settings and hands them to every spawner that's already placed in a loaded chunk. */
    fun apply(loaded: Map<String, MobSpawner>) {
        spawners = loaded
        // A tick later on a start, so FemMobs is up; each chunk on the region that owns it.
        plugin.server.globalRegionScheduler.run(plugin) { _ ->
            // Without FemMobs the type stays as it was; everything else still updates.
            val mobs = mobs().orEmpty()
            for (world in plugin.server.worlds) for (chunk in world.loadedChunks) {
                plugin.server.regionScheduler.execute(plugin, world, chunk.x, chunk.z) {
                    if (world.isChunkLoaded(chunk.x, chunk.z)) refresh(world.getChunkAt(chunk.x, chunk.z), mobs)
                }
            }
        }
    }

    fun create(spawner: MobSpawner): ItemStack = ItemStack(Material.SPAWNER).apply {
        editMeta { meta ->
            meta.displayName(
                spawner.name?.let(CustomItemService::legacy)
                    ?: Messages.spawnerName(displayName(spawner.mob)).decoration(TextDecoration.ITALIC, false),
            )
            if (spawner.lore.isNotEmpty()) meta.lore(spawner.lore.map(CustomItemService::legacy))
            meta.persistentDataContainer.set(ID_KEY, PersistentDataType.STRING, spawner.id)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        val id = event.itemInHand.persistentDataContainer.get(ID_KEY, PersistentDataType.STRING) ?: return
        val state = event.blockPlaced.state as? CreatureSpawner ?: return
        state.persistentDataContainer.set(ID_KEY, PersistentDataType.STRING, id)
        fill(state, mobs().orEmpty())
        state.update(true, false)
    }

    /**
     * A Silk Touch pickaxe gives the spawner back, without the XP (or placing and breaking it would farm XP).
     * MONITOR, so a break another plugin cancels never drops one.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        if (event.player.gameMode == GameMode.CREATIVE || !event.isDropItems) return
        val state = event.block.getState(false) as? CreatureSpawner ?: return
        val spawner = spawners[state.persistentDataContainer.get(ID_KEY, PersistentDataType.STRING)] ?: return
        val tool = event.player.inventory.itemInMainHand
        if (!tool.containsEnchantment(Enchantment.SILK_TOUCH) || !event.block.isPreferredTool(tool)) return
        event.expToDrop = 0
        event.block.world.dropItemNaturally(event.block.location, create(spawner))
    }

    @EventHandler
    fun onChunkLoad(event: ChunkLoadEvent) {
        if (event.isNewChunk || spawners.isEmpty()) return
        refresh(event.chunk, mobs().orEmpty())
    }

    /** `ignore-light` skips all of vanilla's spawn checks, so keep mobs from appearing in the air (over the void). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onSpawn(event: PreSpawnerSpawnEvent) {
        val state = event.spawnerLocation.block.getState(false) as? CreatureSpawner ?: return
        val id = state.persistentDataContainer.get(ID_KEY, PersistentDataType.STRING) ?: return
        if (spawners[id]?.ignoreLight != true) return
        if (!event.spawnLocation.block.getRelative(BlockFace.DOWN).isSolid) event.isCancelled = true
    }

    private fun refresh(chunk: Chunk, mobs: Map<String, EntityType>) {
        for (tile in chunk.getTileEntities({ block: Block -> block.type == Material.SPAWNER }, true)) {
            val state = tile as? CreatureSpawner ?: continue
            if (state.persistentDataContainer.has(ID_KEY, PersistentDataType.STRING) && fill(state, mobs)) state.update(true, false)
        }
    }

    /** Puts the spawner's current settings on [state]. False (nothing changed) when it's no longer in spawners.yml. */
    private fun fill(state: CreatureSpawner, mobs: Map<String, EntityType>): Boolean {
        val spawner = spawners[state.persistentDataContainer.get(ID_KEY, PersistentDataType.STRING)] ?: return false
        state.persistentDataContainer.set(MOB_KEY, PersistentDataType.STRING, spawner.mob)
        // The type makes the vanilla spawner run, and is what its limit on nearby mobs counts.
        mobs[spawner.mob]?.let { type ->
            val snapshot = Bukkit.getEntityFactory().createEntitySnapshot("{id:\"${type.key}\"}")
            state.setPotentialSpawns(emptyList())
            state.setSpawnedEntity(SpawnerEntry(snapshot, 1, if (spawner.ignoreLight) SpawnRule(0, 15, 0, 15) else null))
        }
        // The API refuses a shortest delay above the longest, so make room first.
        state.maxSpawnDelay = maxOf(state.minSpawnDelay, spawner.maxDelayTicks)
        state.minSpawnDelay = spawner.minDelayTicks
        state.maxSpawnDelay = spawner.maxDelayTicks
        if (state.delay > spawner.maxDelayTicks) state.delay = spawner.maxDelayTicks
        state.spawnCount = spawner.amount
        state.maxNearbyEntities = spawner.maxNearby
        state.requiredPlayerRange = spawner.playerRange
        state.spawnRange = spawner.spawnRange
        return true
    }

    companion object {
        /** On the item and the placed block: which spawner from spawners.yml it is. */
        private val ID_KEY = NamespacedKey("femitems", "spawner")

        /** On the placed block: the FemMobs mob id. FemMobs reads this key, so don't rename it. */
        val MOB_KEY = NamespacedKey("femitems", "spawner_mob")

        /** `frost_jarl` -> `Frost Jarl`. */
        fun displayName(mob: String): String =
            mob.split('_', '-').filter(String::isNotEmpty).joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    }
}
