package dev.femitems.plugin.items

import dev.femitems.plugin.ConfigParser
import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class MobSpawnersTest {
    private fun parse(text: String) = MobSpawnerConfig.parse(YamlConfiguration().apply { loadFromString(text) })

    @Test
    fun `only a mob is needed and the rest is like a vanilla spawner`() {
        assertEquals(
            MobSpawner("basic", "grunt", null, emptyList(), 200, 800, 4, 6, 16, 4, false),
            parse("basic:\n  mob: grunt\n").getValue("basic"),
        )
    }

    @Test
    fun `every option is read`() {
        val spawner = parse(
            """
            fast:
              mob: frost_jarl
              name: "&bFast"
              lore: ["&7One", "&7Two"]
              delay: 0.5-3
              amount: 2
              max-nearby: 10
              player-range: 32
              spawn-range: 6
              ignore-light: true
            """.trimIndent(),
        ).getValue("fast")
        assertEquals(MobSpawner("fast", "frost_jarl", "&bFast", listOf("&7One", "&7Two"), 10, 60, 2, 10, 32, 6, true), spawner)
        assertEquals(300, parse("a:\n  mob: b\n  delay: 15\n").getValue("a").let { assertEquals(it.minDelayTicks, it.maxDelayTicks); it.minDelayTicks })
    }

    @Test
    fun `mistakes name the option and its line`() {
        for ((line, option) in listOf(
            "delay: 40-10" to "delay", "delay: soon" to "delay", "delay: 5000" to "delay", "amount: 0" to "amount",
            "max-nearby: lots" to "max-nearby", "ignore-light: maybe" to "ignore-light", "speed: 3" to "speed",
        )) {
            val text = "slow:\n  mob: grunt\n  $line\n"
            val error = assertThrows(IllegalArgumentException::class.java) { parse(text) }
            assertTrue(error.message!!.startsWith("spawners.slow.$option"), error.message)
            assertEquals(3, ConfigParser.findSemanticErrorLine(error.message, text), line)
        }
        assertThrows(IllegalArgumentException::class.java) { parse("slow:\n  delay: 5\n") }
    }

    @Test
    fun `the bundled file has no spawners and its example works`() {
        val text = File("src/main/resources/spawners.yml").readText()
        assertTrue(parse(text).isEmpty())
        val example = text.lines().dropWhile { it != "# grunt_basic:" }.joinToString("\n") { it.removePrefix("# ") }
        val spawner = parse(example).getValue("grunt_basic")
        // The example shows the defaults.
        assertEquals(MobSpawner("grunt_basic", "grunt", spawner.name, spawner.lore, 200, 800, 4, 6, 16, 4, false), spawner)
    }

    @Test
    fun `mob ids read as names and the block key stays what FemMobs reads`() {
        assertEquals("Frost Jarl", MobSpawners.displayName("frost_jarl"))
        assertEquals("femitems:spawner_mob", MobSpawners.MOB_KEY.toString())
    }
}
