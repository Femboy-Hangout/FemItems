package dev.femitems.plugin.settings

import dev.femitems.plugin.MessageTexts
import dev.femitems.plugin.jukebox.JukeboxFeature
import dev.femitems.plugin.jukebox.MusicService
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack

/**
 * The jukebox's own-playback options as /settings buttons: shuffle (the same as `/femjukebox shuffle`) and the
 * personal playback volume (the GUI's Volume -/+). Both last until the player leaves, like the commands. Texts are
 * under `jukebox.settings` in messages.yml. Both are for personal music, so the page is hidden without
 * `femjukebox.personal`.
 */
class MusicSettings(private val music: MusicService) : FemSettings {

    override fun category(player: Player): ItemStack? =
        if (!JukeboxFeature.mayPlayPersonal(player)) null else item(Material.JUKEBOX, "category-name", null, "category-lore", "", "open")

    override fun settings(player: Player): Map<String, ItemStack> {
        val shuffling = music.isShuffling(player.uniqueId)
        val volume = Math.round(music.personalVolume(player.uniqueId) * 100f)
        return linkedMapOf(
            SHUFFLE to item(
                Material.MUSIC_DISC_CAT, "shuffle-name", shuffling, "shuffle-lore", "",
                if (shuffling) "now-on" else "now-off", if (shuffling) "click-off" else "click-on",
            ),
            VOLUME to item(
                Material.NOTE_BLOCK, "volume-name", null, "volume-lore", "", "volume-now", "volume-click",
                volume = volume,
            ),
        )
    }

    override fun click(player: Player, id: String, right: Boolean): Boolean {
        if (!JukeboxFeature.mayPlayPersonal(player)) return false
        when (id) {
            SHUFFLE -> music.toggleShuffle(player)
            VOLUME -> music.adjustPersonalVolume(player, if (right) -STEP else STEP)
        }
        return true
    }

    /**
     * Each of [lines] is a key under `jukebox.settings`, or "" for an empty line. [on] null is a plain button; else a
     * switch: glint when on, the glint override set to false when off (FemCore's /settings shows an ON/OFF dye for it).
     */
    private fun item(material: Material, name: String, on: Boolean?, vararg lines: String, volume: Int = 0): ItemStack {
        val placeholder = Placeholder.unparsed("volume", volume.toString())
        fun text(key: String): Component =
            if (key.isEmpty()) Component.empty() else MessageTexts.render("jukebox.settings.$key", placeholder)
        val item = ItemStack(material)
        item.editMeta { meta ->
            meta.displayName(text(name).plain())
            meta.lore(lines.map { text(it).plain() })
            if (on != null) meta.setEnchantmentGlintOverride(on)
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP)
        }
        return item
    }

    private fun Component.plain(): Component = decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)

    private companion object {
        const val SHUFFLE = "shuffle"
        const val VOLUME = "volume"
        const val STEP = 0.1f
    }
}
