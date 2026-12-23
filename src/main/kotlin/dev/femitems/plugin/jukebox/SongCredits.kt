package dev.femitems.plugin.jukebox

import dev.femitems.plugin.MessageTexts
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.Material

/**
 * How songs and their groups are shown: credit lines (disc tooltips and song pages), the now-playing bar, and group
 * names and icons. Every text is under `jukebox.credits` / `jukebox.menu` in messages.yml.
 */
object SongCredits {
    /** Descriptions longer than this (often a whole paragraph in uploaded .nbs files) aren't shown. */
    const val MAX_DESCRIPTION = 40

    private fun resolvers(song: Song): Array<TagResolver> = arrayOf(
        Placeholder.unparsed("title", song.title),
        Placeholder.unparsed("author", song.author),
        Placeholder.unparsed("original", song.originalAuthor),
        Placeholder.unparsed("description", song.description),
    )

    private fun line(key: String, song: Song): Component =
        MessageTexts.render("jukebox.credits.$key", *resolvers(song)).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)

    /**
     * Tooltip lines: "Cover of …" (when it names the original), who made the file ("Arranged by …", or "Arranger
     * unknown" for a cover whose file doesn't say; "By …" for other songs), and a short description.
     */
    fun lore(song: Song): List<Component> = buildList {
        if (song.originalAuthor.isNotBlank()) add(line("cover-of", song))
        when {
            song.isCover -> add(line(if (song.author.isNotBlank()) "arranged-by" else "arranger-unknown", song))
            song.author.isNotBlank() -> add(line("by", song))
        }
        if (song.description.isNotBlank() && song.description.length <= MAX_DESCRIPTION) add(line("description", song))
    }

    /** The now-playing bar's text. */
    fun bar(song: Song, paused: Boolean): Component {
        // A cover names who made the file (its title usually names the artist already).
        val key = when {
            song.isCover -> if (song.author.isNotBlank()) "bar-cover" else "bar-cover-unknown"
            song.author.isNotBlank() -> "bar-by"
            else -> "bar"
        }
        val text = MessageTexts.render("jukebox.credits.$key", *resolvers(song))
        return if (paused) text.append(MessageTexts.render("jukebox.credits.bar-paused")) else text
    }

    /** A group's name: messages.yml for originals, covers, other and custom discs; else the folder name. */
    fun groupName(group: String): String = when (group) {
        SongGroups.ORIGINALS, SongGroups.COVERS, SongGroups.OTHER, SongGroups.CUSTOM_DISCS -> MessageTexts.words("jukebox.menu.group-$group")
        else -> group.replaceFirstChar { it.titlecase() }
    }

    fun groupIcon(group: String): Material = when (group) {
        SongGroups.ORIGINALS -> Material.MUSIC_DISC_CAT
        SongGroups.COVERS -> Material.MUSIC_DISC_BLOCKS
        SongGroups.OTHER -> Material.MUSIC_DISC_13
        else -> Material.MUSIC_DISC_FAR
    }
}
