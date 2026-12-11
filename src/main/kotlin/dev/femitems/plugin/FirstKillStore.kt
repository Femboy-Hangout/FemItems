package dev.femitems.plugin

import org.bukkit.configuration.file.YamlConfiguration
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Which players already got each `first-kill-chance` drop (custom item id), so their first kill of a boss is a
 * sure drop and later ones use the normal chance. Saved to `first-kills.yml`.
 *
 * Threading: [has] and [mark] are called from any region thread (Folia) and only touch concurrent sets; [save]
 * writes a snapshot and is run on the AsyncScheduler (or on disable).
 */
class FirstKillStore(private val file: Path) {
    private val seen = ConcurrentHashMap<UUID, MutableSet<String>>()
    private val dirty = AtomicBoolean(false)

    fun load() {
        seen.clear()
        if (!Files.isRegularFile(file)) return
        val yaml = YamlConfiguration.loadConfiguration(file.toFile())
        for (key in yaml.getKeys(false)) {
            val uuid = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
            seen[uuid] = ConcurrentHashMap.newKeySet<String>().apply { addAll(yaml.getStringList(key)) }
        }
    }

    fun has(player: UUID, itemId: String): Boolean = seen[player]?.contains(itemId) == true

    /** Records that [player] got [itemId]; true when it is new (then [save] has something to write). */
    fun mark(player: UUID, itemId: String): Boolean {
        val added = seen.computeIfAbsent(player) { ConcurrentHashMap.newKeySet() }.add(itemId)
        if (added) dirty.set(true)
        return added
    }

    /** Writes the file when something changed since the last save. */
    @Synchronized
    fun save() {
        if (!dirty.getAndSet(false)) return
        val yaml = YamlConfiguration()
        for ((uuid, ids) in seen) if (ids.isNotEmpty()) yaml.set(uuid.toString(), ids.sorted())
        Files.createDirectories(file.parent)
        val temporary = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.writeString(temporary, yaml.saveToString())
        Files.move(temporary, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    fun size(): Int = seen.size
}
