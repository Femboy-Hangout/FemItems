package dev.femitems.plugin.jukebox

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Jukebox
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

/**
 * Persistent-data keys. They intentionally keep the original `femjukebox:` namespace so Custom Jukebox
 * blocks, items, and mapped discs created by the standalone FemJukebox plugin keep working.
 */
object JukeboxKeys {
    private fun key(path: String): NamespacedKey = checkNotNull(NamespacedKey.fromString("femjukebox:$path"))

    val CUSTOM_JUKEBOX = key("custom_jukebox")
    val SONG_ID = key("song_id")
    val INSERTED_DISC = key("inserted_disc")
    val INSERTED_TRACK = key("inserted_track")
    val INSERTED_TOKEN = key("inserted_token")
    val VOLUME = key("jukebox_volume")
    /** The discs stored in a jukebox for its playlist (a serialized item list). */
    val STORED_DISCS = key("stored_discs")
}

/**
 * The two kinds of jukebox, stored as the `femjukebox:custom_jukebox` byte on the item and the placed block.
 * [ADMIN] (1, what every jukebox made before 2.52.0 has) plays every song; [PLAYER] (2) is the craftable
 * Custom Jukebox, which only plays the songs in `player-jukebox.songs` of `jukebox/config.yml`.
 */
enum class JukeboxTier(val code: Byte, private val key: String) {
    ADMIN(1, "jukebox.menu.admin-jukebox"),
    PLAYER(2, "jukebox.menu.custom-jukebox");

    /** Its name, from messages.yml. */
    val title: String get() = dev.femitems.plugin.MessageTexts.words(key)

    companion object {
        fun of(code: Byte?): JukeboxTier? = when (code) {
            null -> null
            PLAYER.code -> PLAYER
            else -> ADMIN // any other value: jukeboxes from before tiers existed
        }
    }
}

/** The custom-item lookups the jukebox needs (the craftable Custom Jukebox is a content-pack item). */
interface JukeboxCustomItems {
    fun idOf(item: ItemStack?): String?
    fun create(id: String, amount: Int): ItemStack?

    companion object {
        val NONE = object : JukeboxCustomItems {
            override fun idOf(item: ItemStack?): String? = null
            override fun create(id: String, amount: Int): ItemStack? = null
        }
    }
}

object JukeboxItems {
    fun plain(text: String, color: NamedTextColor = NamedTextColor.WHITE): Component =
        Component.text(text, color).decoration(TextDecoration.ITALIC, false)

    /** The Admin Jukebox: plays every song. Only given by `/femjukebox give`. */
    fun createJukebox(amount: Int = 1): ItemStack = ItemStack(Material.JUKEBOX, amount).apply {
        editMeta { meta ->
            meta.displayName(plain(JukeboxTier.ADMIN.title, NamedTextColor.LIGHT_PURPLE))
            meta.lore(listOf(plain(dev.femitems.plugin.MessageTexts.words("jukebox.menu.admin-lore"), NamedTextColor.GRAY),
                plain(dev.femitems.plugin.MessageTexts.words("jukebox.menu.right-click"), NamedTextColor.GRAY)))
            meta.persistentDataContainer.set(JukeboxKeys.CUSTOM_JUKEBOX, PersistentDataType.BYTE, JukeboxTier.ADMIN.code)
        }
    }

    /**
     * The Custom Jukebox players craft: the content-pack item named by `player-jukebox.item`, or (when that item
     * doesn't exist) a plain jukebox item tagged as one, so a broken jukebox never turns into an admin one.
     */
    fun createPlayerJukebox(items: JukeboxCustomItems, itemId: String, amount: Int = 1): ItemStack =
        items.create(itemId, amount) ?: ItemStack(Material.JUKEBOX, amount).apply {
            editMeta { meta ->
                meta.displayName(plain(JukeboxTier.PLAYER.title, NamedTextColor.LIGHT_PURPLE))
                meta.lore(listOf(plain(dev.femitems.plugin.MessageTexts.words("jukebox.menu.right-click"), NamedTextColor.GRAY)))
                meta.persistentDataContainer.set(JukeboxKeys.CUSTOM_JUKEBOX, PersistentDataType.BYTE, JukeboxTier.PLAYER.code)
            }
        }

    /** Which jukebox [item] places, or null for anything else. */
    fun tierOf(item: ItemStack?, items: JukeboxCustomItems, playerItemId: String): JukeboxTier? {
        if (item == null || item.isEmpty) return null
        JukeboxTier.of(item.persistentDataContainer.get(JukeboxKeys.CUSTOM_JUKEBOX, PersistentDataType.BYTE))?.let { return it }
        return if (item.type == Material.JUKEBOX && items.idOf(item)?.equals(playerItemId, ignoreCase = true) == true) JukeboxTier.PLAYER else null
    }

    /** Which jukebox a placed block is, or null for an ordinary jukebox. */
    fun tierOf(state: Jukebox): JukeboxTier? =
        JukeboxTier.of(state.persistentDataContainer.get(JukeboxKeys.CUSTOM_JUKEBOX, PersistentDataType.BYTE))

    fun discMaterial(song: Song): Material =
        song.discMaterial?.let(Material::matchMaterial) ?: Material.MUSIC_DISC_13

    fun createDisc(song: Song): ItemStack = ItemStack(discMaterial(song)).apply {
        editMeta { meta ->
            meta.displayName(plain("♫ ${song.title}"))
            // Credits instead of the vanilla disc's own "C418 - 13" line.
            meta.lore(SongCredits.lore(song))
            meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ADDITIONAL_TOOLTIP)
            meta.persistentDataContainer.set(JukeboxKeys.SONG_ID, PersistentDataType.STRING, song.id)
        }
    }

    fun isCustomJukeboxItem(item: ItemStack?): Boolean =
        item != null && !item.isEmpty && item.persistentDataContainer.has(JukeboxKeys.CUSTOM_JUKEBOX, PersistentDataType.BYTE)

    fun songId(item: ItemStack?): String? =
        if (item == null || item.isEmpty) null else item.persistentDataContainer.get(JukeboxKeys.SONG_ID, PersistentDataType.STRING)

    /**
     * The song an item plays when inserted: an explicit mapping, else a configured resource-pack disc material,
     * else the vanilla disc's own song ([discSong]).
     */
    fun trackFor(item: ItemStack?, catalog: SongCatalog): Song? {
        if (item == null || item.isEmpty) return null
        catalog.song(songId(item))?.let { return it }
        return catalog.resourcePackTrackForMaterial(item.type.name) ?: discSong(item)
    }

    /**
     * A vanilla music disc as a track: its own sound event and length, from the item's jukebox-playable data
     * (so new vanilla discs work without changes). Null for anything a jukebox can't play.
     */
    @Suppress("UnstableApiUsage")
    fun discSong(item: ItemStack?): Song? {
        if (item == null || item.isEmpty) return null
        val song = item.getData(io.papermc.paper.datacomponent.DataComponentTypes.JUKEBOX_PLAYABLE)?.jukeboxSong() ?: return null
        val key = song.key.key
        val title = key.split('_').joinToString(" ") { part -> part.replaceFirstChar(Char::uppercaseChar) }
        return Song(
            id = "disc-$key",
            title = title,
            tempo = 20f,
            lengthTicks = kotlin.math.ceil(song.lengthInSeconds * 20.0).toInt().coerceAtLeast(20),
            notes = emptyList(),
            soundEvent = song.sound.key().asString(),
            discMaterial = item.type.name,
        )
    }

    fun isCustomJukebox(state: Any?): Boolean =
        state is Jukebox && state.persistentDataContainer.has(JukeboxKeys.CUSTOM_JUKEBOX, PersistentDataType.BYTE)
}
