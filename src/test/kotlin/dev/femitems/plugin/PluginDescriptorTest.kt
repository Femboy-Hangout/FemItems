package dev.femitems.plugin

import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import org.junit.jupiter.api.Test
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PluginDescriptorTest {

    @Test
    fun `paper-plugin descriptor declares Paper 26_3 and Folia support with filtered version`() {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("paper-plugin.yml")) {
            "Filtered paper-plugin.yml should be present on classpath"
        }
        val descriptor = InputStreamReader(stream, StandardCharsets.UTF_8).use { reader ->
            YamlConfiguration.loadConfiguration(reader)
        }

        assertEquals("FemItems", descriptor.getString("name"))
        assertEquals("26.3", descriptor.getString("api-version"))
        assertTrue(descriptor.getBoolean("folia-supported"), "folia-supported must be true")

        val version = descriptor.getString("version")
        assertNotNull(version)
        assertFalse(version.contains("\${"), "Version placeholder must be filtered by Maven")
        assertTrue(Regex("""^\d+\.\d+\.\d+.*$""").matches(version), "Version '$version' must follow SemVer")

        assertEquals("op", descriptor.getString("permissions.femitems.reload.default"))
        assertEquals("op", descriptor.getString("permissions.femjukebox.admin.default"))
        assertEquals("op", descriptor.getString("permissions.femjukebox.use.admin.default"))
        // Personal music is handed out (e.g. as a tier reward), so nobody has it by default; admins pass in code.
        assertEquals("false", descriptor.getString("permissions.femjukebox.personal.default"))
        assertEquals("op", descriptor.getString("permissions.femitems.skin.default"))

        val mainClassName = checkNotNull(descriptor.getString("main"))
        val mainClass = Class.forName(mainClassName)
        assertTrue(JavaPlugin::class.java.isAssignableFrom(mainClass))

        for (optionalPlugin in listOf("Lands", "floodgate", "Geyser-Spigot", "ViaVersion")) {
            val section = checkNotNull(descriptor.getConfigurationSection("dependencies.server.$optionalPlugin")) {
                "Optional server dependency '$optionalPlugin' must be declared in paper-plugin.yml"
            }
            assertEquals("BEFORE", section.getString("load"), "$optionalPlugin must load BEFORE FemItems")
            assertFalse(section.getBoolean("required", true), "$optionalPlugin must not be a hard dependency")
            assertTrue(section.getBoolean("join-classpath"), "$optionalPlugin must join classpath when installed")
        }
    }
}
