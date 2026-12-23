package dev.femitems.plugin.jukebox

import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.IOException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchService
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The jukebox / NBS music feature (formerly the standalone FemJukebox plugin), hosted by FemItems.
 * All of its files live in `plugins/FemItems/jukebox/`.
 */
class JukeboxFeature(
    private val plugin: JavaPlugin,
    /** FemItems' custom items: the craftable Custom Jukebox is one of them. */
    val items: JukeboxCustomItems = JukeboxCustomItems.NONE,
) {
    val folder: Path = plugin.dataFolder.toPath().resolve("jukebox")
    private val loader = SongCatalogLoader(folder, plugin.logger)
    private val reloadLock = Any()

    @Volatile
    var settings: JukeboxSettings = JukeboxSettings()
        private set

    val music = MusicService(plugin) { settings }
    private val legacyDiscs = DepositedDiscStore(folder.resolve("deposited-discs.yml").toFile(), plugin)
    val menu = JukeboxMenu(plugin, music, legacyDiscs, { settings }, items)
    val playlists = JukeboxPlaylists(plugin, music) { settings }.also { playlists ->
        menu.openPlaylist = playlists::open
        menu.dropStored = playlists::dropStored
        playlists.backToHome = { player, pos -> menu.open(player, pos) }
        playlists.releaseInserted = menu::releaseInserted
    }

    private var watcher: WatchService? = null
    private val pendingReload = AtomicReference<ScheduledTask?>()

    /** Synchronous startup (onEnable): songs exist before anyone can join. */
    fun enable() {
        importStandaloneData()
        for (resource in DEFAULT_RESOURCES) {
            if (!Files.exists(folder.resolve(resource))) plugin.saveResource("jukebox/$resource", false)
        }
        legacyDiscs.load()
        val count = reload()
        plugin.server.pluginManager.registerEvents(menu, plugin)
        plugin.server.pluginManager.registerEvents(playlists, plugin)
        plugin.server.pluginManager.registerEvents(MysteryDiscs(this), plugin)
        music.start()
        startWatcher()
        plugin.logger.info("Jukebox ready: loaded $count song(s).")
    }

    /** The note songs [player] may play as personal music (free ones and their library). Player thread. */
    fun personalSongs(player: org.bukkit.entity.Player): List<Song> =
        music.catalog.noteSongs.filter { SongLibrary.has(player, it, settings) }

    fun disable() {
        pendingReload.getAndSet(null)?.cancel()
        runCatching { watcher?.close() }
        watcher = null
        music.shutdown()
    }

    /** Reloads `config.yml` and the song catalog; thread-agnostic (file I/O only). Returns the song count. */
    fun reload(): Int = synchronized(reloadLock) {
        val yaml = YamlConfiguration.loadConfiguration(folder.resolve("config.yml").toFile())
        // Report only: JukeboxSettings falls back to the same defaults in code.
        dev.femitems.plugin.MissingKeys.check(plugin, "jukebox/config.yml", yaml, false)
        settings = JukeboxSettings.from(yaml)
        val catalog = loader.load(settings.credits)
        music.catalog = catalog
        catalog.size
    }

    /** `/femjukebox reload`: converts NBS imports and reloads songs on the AsyncScheduler. */
    fun reloadAsync(onDone: (Result<Int>) -> Unit) {
        plugin.server.asyncScheduler.runNow(plugin) {
            dev.femitems.plugin.MessageTexts.load(plugin)
            onDone(runCatching(::reload))
        }
    }

    /** One-time copy of `plugins/FemJukebox/` (songs, mappings, config) into `plugins/FemItems/jukebox/`. */
    private fun importStandaloneData() {
        val legacy = plugin.dataFolder.parentFile?.toPath()?.resolve("FemJukebox") ?: return
        if (Files.exists(folder) || !Files.isDirectory(legacy)) return
        try {
            Files.walk(legacy).use { paths ->
                for (source in paths) {
                    val target = folder.resolve(legacy.relativize(source).toString())
                    if (Files.isDirectory(source)) Files.createDirectories(target)
                    else Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES)
                }
            }
            plugin.logger.info("Imported FemJukebox data from $legacy into $folder.")
        } catch (e: IOException) {
            plugin.logger.warning("Could not import FemJukebox data from $legacy: ${e.message}")
        }
    }

    /** Watches `convert/` and `gnbs/` and reloads (debounced) when song files change. */
    private fun startWatcher() {
        val service = try {
            FileSystems.getDefault().newWatchService().also { service ->
                for (dir in listOf(loader.gnbsFolder, loader.convertFolder)) watchTree(service, dir)
            }
        } catch (e: IOException) {
            plugin.logger.warning("Song folder watching is unavailable: ${e.message}")
            return
        }
        watcher = service
        plugin.server.asyncScheduler.runNow(plugin) { watchLoop(service) }
    }

    /** Watches [root] and every folder in it (a WatchService only sees one folder level). */
    private fun watchTree(service: WatchService, root: Path) {
        try {
            Files.walk(root).use { paths ->
                paths.filter(Files::isDirectory).forEach { dir ->
                    dir.register(service, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE)
                }
            }
        } catch (e: IOException) {
            plugin.logger.warning("Could not watch ${root.fileName} for song changes: ${e.message}")
        }
    }

    private fun watchLoop(service: WatchService) {
        while (true) {
            val key = try {
                service.take()
            } catch (_: ClosedWatchServiceException) {
                return
            } catch (_: InterruptedException) {
                return
            }
            val parent = key.watchable() as? Path
            var relevant = false
            for (event in key.pollEvents()) {
                if (event.kind() == StandardWatchEventKinds.OVERFLOW) { relevant = true; continue }
                val name = event.context() as? Path ?: continue
                val full = parent?.resolve(name)
                if (full != null && event.kind() == StandardWatchEventKinds.ENTRY_CREATE && Files.isDirectory(full)) {
                    // A new group folder (maybe moved in with songs already inside).
                    watchTree(service, full)
                    relevant = true
                } else if (name.toString().lowercase(Locale.ROOT).let { it.endsWith(".nbs") || it.endsWith(".gnbs") }) {
                    relevant = true
                } else if (event.kind() == StandardWatchEventKinds.ENTRY_DELETE && '.' !in name.toString()) {
                    relevant = true // probably a folder that was removed or moved away
                }
            }
            if (!key.reset()) return
            if (relevant && plugin.isEnabled) scheduleDebouncedReload()
        }
    }

    private fun scheduleDebouncedReload() {
        val task = plugin.server.asyncScheduler.runDelayed(plugin, {
            val count = reload()
            plugin.logger.info("Reloaded song catalog: $count song(s).")
        }, 500, TimeUnit.MILLISECONDS)
        pendingReload.getAndSet(task)?.cancel()
    }

    companion object {
        const val ADMIN_PERMISSION = "femjukebox.admin"
        /** Using a placed Admin Jukebox (menu, discs). `femjukebox.admin` holders may too. */
        const val USE_ADMIN_JUKEBOX_PERMISSION = "femjukebox.use.admin"
        /**
         * Personal music: `/femjukebox play`, `gui`, `pause`, `resume`, `stop`, `shuffle` (heard only by the player).
         * Default false so a server can hand it out (e.g. as a tier reward); `femjukebox.admin` holders may too.
         */
        const val PERSONAL_PERMISSION = "femjukebox.personal"

        fun mayPlayPersonal(sender: org.bukkit.permissions.Permissible): Boolean =
            sender.hasPermission(PERSONAL_PERMISSION) || sender.hasPermission(ADMIN_PERMISSION)
        private val DEFAULT_RESOURCES = listOf("config.yml")
    }
}
