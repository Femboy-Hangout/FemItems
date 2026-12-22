package dev.femitems.plugin

import dev.femitems.plugin.items.ContentPackException
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.InvalidConfigurationException
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File

/**
 * The content folders next to config.yml: `drops/` (mob drop rules, what config.yml's `mobs:` holds) and `recipes/`.
 * Every `.yml` file in them, sub-folders included, is read; ids must be unique across the files and config.yml.
 *
 * - **First start** (no config.yml yet): the bundled files are written once, and config.yml only holds settings.
 * - **After that** a folder is used exactly as it is, even empty: FemItems never puts drops or recipes back.
 * - **Older servers** keep `mobs:` and `recipes:` in config.yml; those are still read (and win over a folder entry
 *   with the same id), so nothing has to move.
 */
object ContentFiles {
    class Folder(val name: String, val section: String, val bundled: List<String>)

    // Nothing bundled: a new server starts with empty folders. Example files (the SMP's drops and recipes) are in the
    // repository's docs/examples/ to copy by hand.
    val DROPS = Folder("drops", "mobs", emptyList())
    val RECIPES = Folder("recipes", "recipes", emptyList())
    val ALL = listOf(DROPS, RECIPES)

    /** Writes the bundled folders on a first start ([firstStart]: config.yml didn't exist before this start). */
    fun createOnFirstStart(plugin: JavaPlugin, firstStart: Boolean) {
        if (!firstStart) return
        for (folder in ALL) {
            if (File(plugin.dataFolder, folder.name).exists()) continue
            File(plugin.dataFolder, folder.name).mkdirs()
            folder.bundled.forEach { plugin.saveResource("${folder.name}/$it", false) }
        }
    }

    /** A folder's `.yml` files, in a stable order (by path). */
    fun files(dataFolder: File, folder: Folder): List<File> {
        val dir = File(dataFolder, folder.name)
        if (!dir.isDirectory) return emptyList()
        return dir.walkTopDown().filter { it.isFile && it.extension.equals("yml", true) }
            .sortedBy { it.relativeTo(dir).invariantSeparatorsPath }.toList()
    }

    /**
     * Adds every folder file's entries to [config] under their section (`mobs.<id>`, `recipes.<id>`). [check] runs
     * on each file alone first (wrapped as if it were that section of config.yml), so a mistake is reported with its
     * own file and line as a [ContentPackException]. An id that's already there is skipped with [warn].
     */
    fun merge(dataFolder: File, config: YamlConfiguration, warn: (String) -> Unit, check: (YamlConfiguration) -> Unit) {
        for (folder in ALL) {
            for (file in files(dataFolder, folder)) {
                val relative = "${folder.name}/${file.relativeTo(File(dataFolder, folder.name)).invariantSeparatorsPath}"
                val yaml = YamlConfiguration()
                try { yaml.load(file) } catch (e: InvalidConfigurationException) { throw ContentPackException(file, e.message ?: "invalid YAML") }
                val wrapped = YamlConfiguration()
                for (id in yaml.getKeys(false)) {
                    val entry = yaml.getConfigurationSection(id)
                        ?: throw ContentPackException(file, "$relative: '$id' must be a section (its options indented below it)")
                    copy(entry, wrapped.createSection("${folder.section}.$id"))
                }
                try { check(wrapped) } catch (e: ContentPackException) { throw e } catch (e: Exception) {
                    throw ContentPackException(file, e.message ?: e.toString())
                }
                for (id in yaml.getKeys(false)) {
                    val path = "${folder.section}.$id"
                    if (config.contains(path)) { warn("$relative: '$id' is already in config.yml or an earlier file, skipped"); continue }
                    copy(yaml.getConfigurationSection(id)!!, config.createSection(path))
                }
            }
        }
    }

    /** Copies [from]'s values into [to] (sections as real sections there, so paths and error messages read `mobs.<id>...`). */
    private fun copy(from: ConfigurationSection, to: ConfigurationSection) {
        for (key in from.getKeys(false)) {
            when (val value = from.get(key)) {
                is ConfigurationSection -> copy(value, to.createSection(key))
                else -> to.set(key, value)
            }
        }
    }
}
