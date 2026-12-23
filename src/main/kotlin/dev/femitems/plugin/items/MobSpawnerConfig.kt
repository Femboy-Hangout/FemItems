package dev.femitems.plugin.items

import org.bukkit.configuration.InvalidConfigurationException
import org.bukkit.configuration.file.YamlConfiguration
import java.io.File
import kotlin.math.roundToInt

/** One spawner from spawners.yml. The defaults are the vanilla spawner's. */
data class MobSpawner(
    val id: String,
    /** FemMobs mob id. */
    val mob: String,
    val name: String?,
    val lore: List<String>,
    val minDelayTicks: Int,
    val maxDelayTicks: Int,
    val amount: Int,
    val maxNearby: Int,
    val playerRange: Int,
    val spawnRange: Int,
    val ignoreLight: Boolean,
)

/** Reads spawners.yml. Mistakes are a [ContentPackException] whose message starts with `spawners.<id>.<option>`. */
object MobSpawnerConfig {
    const val FILE = "spawners.yml"
    private val ID = Regex("[a-z0-9_-]+")
    private val OPTIONS = setOf("mob", "name", "lore", "delay", "amount", "max-nearby", "player-range", "spawn-range", "ignore-light")

    /** Minecraft saves the delay in a short, so about 27 minutes is the most it can hold. */
    private const val MAX_DELAY_SECONDS = 1600.0

    fun load(file: File): Map<String, MobSpawner> {
        if (!file.isFile) return emptyMap()
        val yaml = YamlConfiguration()
        try { yaml.load(file) } catch (e: InvalidConfigurationException) { throw ContentPackException(file, e.message ?: "invalid YAML") }
        return try { parse(yaml) } catch (e: IllegalArgumentException) { throw ContentPackException(file, e.message ?: e.toString()) }
    }

    fun parse(yaml: YamlConfiguration): Map<String, MobSpawner> = yaml.getKeys(false).associateWith { id ->
        val path = "spawners.$id"
        require(ID.matches(id)) { "$path: ids can only have a-z, 0-9, _ and -" }
        val section = requireNotNull(yaml.getConfigurationSection(id)) { "$path must be a section (its options indented below it)" }
        section.getKeys(false).firstOrNull { it !in OPTIONS }?.let {
            throw IllegalArgumentException("$path.$it isn't a spawner option (use ${OPTIONS.joinToString(", ")})")
        }
        fun number(option: String, default: Int, range: IntRange): Int {
            val raw = section.get(option) ?: return default
            return requireNotNull(raw.toString().trim().toIntOrNull()?.takeIf { it in range }) {
                "$path.$option must be a whole number from ${range.first} to ${range.last}, got '$raw'"
            }
        }
        val (minDelay, maxDelay) = delay(section.get("delay"), "$path.delay")
        MobSpawner(
            id = id,
            mob = requireNotNull(section.getString("mob")?.trim()?.takeIf(String::isNotEmpty)) { "$path.mob is missing: set it to a FemMobs mob id" },
            name = section.getString("name"),
            lore = if (section.isList("lore")) section.getStringList("lore") else listOfNotNull(section.getString("lore")),
            minDelayTicks = minDelay,
            maxDelayTicks = maxDelay,
            amount = number("amount", 4, 1..50),
            maxNearby = number("max-nearby", 6, 1..200),
            playerRange = number("player-range", 16, 1..128),
            spawnRange = number("spawn-range", 4, 1..32),
            ignoreLight = when (val raw = section.get("ignore-light")) {
                null -> false
                is Boolean -> raw
                else -> throw IllegalArgumentException("$path.ignore-light must be true or false, got '$raw'")
            },
        )
    }

    /** `10-40` or `15`, in seconds, as ticks. */
    private fun delay(raw: Any?, path: String): Pair<Int, Int> {
        if (raw == null) return 200 to 800
        val parts = raw.toString().split('-').map { it.trim().toDoubleOrNull() }
        val seconds = parts.filterNotNull().filter { it in 0.5..MAX_DELAY_SECONDS }
        require(parts.size in 1..2 && seconds.size == parts.size && seconds.first() <= seconds.last()) {
            "$path must be seconds like 10-40 or 15 (0.5 to ${MAX_DELAY_SECONDS.toInt()}, shortest first), got '$raw'"
        }
        return (seconds.first() * 20).roundToInt() to (seconds.last() * 20).roundToInt()
    }
}
