package dev.femitems.plugin.jukebox

import dev.femitems.plugin.MessageTexts
import dev.femitems.plugin.Messages
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver

/**
 * Jukebox chat messages, from the `jukebox:` part of `messages.yml`. With the default texts every message's
 * plain-text form starts with `[FemJukebox] ` and stays stable, because live fake-player tests match on it.
 */
object JukeboxMessages {
    private fun render(key: String, vararg resolvers: TagResolver): Component =
        MessageTexts.prefixed("jukebox.prefix", "jukebox.$key", *resolvers)

    private fun value(name: String, value: Any): TagResolver = Placeholder.unparsed(name, value.toString())

    fun nowPlaying(title: String): Component = render("now-playing", value("title", title))
    fun finished(title: String): Component = render("finished", value("title", title))

    fun paused(): Component = render("paused")
    fun resumed(): Component = render("resumed")
    fun resumedFromStart(): Component = render("resumed-from-start")
    fun stopped(): Component = render("stopped")
    fun nothingPlaying(): Component = render("nothing-playing")
    fun nothingPaused(): Component = render("nothing-paused")
    fun shuffle(enabled: Boolean): Component = render(if (enabled) "shuffle-on" else "shuffle-off")
    fun volume(value: Float): Component = render("volume", value("volume", Math.round(value * 100f)))

    fun unknownSong(): Component = render("unknown-song")
    fun playersOnly(): Component = render("players-only")
    fun discOnlyTrack(): Component = render("disc-only")
    fun personalLocked(): Component = render("personal-locked")

    /** A cover the player hasn't unlocked yet. */
    fun songLocked(title: String): Component = render("song-locked", value("title", title))

    /** A Mystery Disc unlocked [title]; [personal]: the player has personal music. */
    fun mysteryUnlocked(title: String, personal: Boolean): Component =
        render(if (personal) "mystery-unlocked-personal" else "mystery-unlocked-jukebox", value("title", title))

    fun mysteryAllOwned(): Component = render("mystery-all-owned")

    /** [millis] until the next redemption, as "5h 12m" / "12m" / "under a minute". */
    fun mysteryCooldown(millis: Long): Component = render("mystery-cooldown", value("time", duration(millis)))

    fun duration(millis: Long): String {
        val minutes = (millis + 59_999) / 60_000
        return when {
            minutes < 1 -> "under a minute"
            minutes < 60 -> "${minutes}m"
            else -> "${minutes / 60}h ${minutes % 60}m"
        }
    }

    /** `/femjukebox library <player>`: the unlocked songs of the earnable groups. */
    fun library(player: String, titles: List<String>, total: Int): Component = render(
        "library", value("player", player), value("count", titles.size), value("total", total),
        if (titles.isEmpty()) Placeholder.component("list", MessageTexts.render("jukebox.songs-none")) else value("list", titles.joinToString(", ")),
    )

    /** `/femjukebox unlock|lock`; [changed] false: it already was. */
    fun libraryChanged(unlock: Boolean, changed: Boolean, title: String, player: String): Component = render(
        when {
            unlock && changed -> "library-unlocked"
            unlock -> "library-already-unlocked"
            changed -> "library-locked"
            else -> "library-not-unlocked"
        },
        value("title", title), value("player", player),
    )
    fun holdItemToMap(): Component = render("hold-item")

    /** [separator]: ", " in chat; a Bedrock form lists one per line. */
    fun songs(ids: List<String>, separator: String = ", "): Component = render(
        "songs",
        value("count", ids.size),
        if (ids.isEmpty()) Placeholder.component("list", MessageTexts.render("jukebox.songs-none"))
        else value("list", (if (separator == ", ") "" else separator) + ids.joinToString(separator)),
    )

    /**
     * `/femjukebox songs`: one line per song group (`songs-group`) under the `songs` line. While every song is a
     * loose file (no group folders yet) it stays the single line it always was. [bedrock]: one song per line.
     */
    fun songsByGroup(songs: List<Song>, bedrock: Boolean = false): Component {
        val groups = SongGroups.grouped(songs)
        if (groups.size <= 1 && groups.all { it.first == SongGroups.OTHER }) {
            return songs(songs.map(Song::id), if (bedrock) "\n" else ", ")
        }
        val list = Component.text()
        for ((group, members) in groups) {
            val names = members.joinToString(if (bedrock) "\n" else ", ", prefix = if (bedrock) "\n" else "") { it.id }
            list.append(Component.newline()).append(MessageTexts.render("jukebox.songs-group",
                value("group", SongCredits.groupName(group)), value("count", members.size), value("list", names)))
        }
        return render("songs", value("count", songs.size), Placeholder.component("list", list.build()))
    }

    fun gaveJukebox(amount: Int, target: String, kind: String = JukeboxTier.ADMIN.title): Component =
        render("gave-jukebox", value("amount", amount), value("target", target), value("kind", kind))

    fun storageFull(capacity: Int): Component = render("storage-full", value("capacity", capacity))
    fun playlistEmpty(): Component = render("playlist-empty")

    /** A Custom Jukebox was asked to play a song that isn't on its list. */
    fun notOnThisJukebox(): Component = render("not-on-this-jukebox")

    /** A player without femjukebox.use.admin right-clicked an Admin Jukebox. */
    fun adminJukeboxLocked(): Component = render("admin-jukebox-locked")

    fun gaveDisc(title: String, target: String): Component =
        render("gave-disc", value("title", title), value("target", target))

    fun mapped(title: String): Component = render("mapped", value("title", title))

    fun reloaded(count: Int): Component = render("reloaded", value("count", count))

    fun reloadFailed(detail: String): Component =
        render("reload-failed").hoverEvent(HoverEvent.showText(Component.text(detail)))

    fun help(admin: Boolean, personal: Boolean = true): Component {
        val builder = Component.text().append(helpHeader())
        for ((command, key) in helpLines(admin, personal)) builder.append(Component.newline()).append(helpLine(command, key))
        return builder.build()
    }

    fun helpHeader(): Component = render("help.header")

    /** One clickable help line; clicking fills the command in (without its arguments). */
    fun helpLine(command: String, key: String): Component {
        val suggestion = command.substringBefore(" <").substringBefore(" [").substringBefore(" |")
        return Messages.commandLine(command, MessageTexts.text("jukebox.help.$key"), "$suggestion ")
    }

    /**
     * The /femjukebox help commands and their description keys (`jukebox.help.<key>`). The personal-music commands
     * are listed only for players with `femjukebox.personal` ([personal]).
     */
    fun helpLines(admin: Boolean, personal: Boolean = true): List<Pair<String, String>> =
        buildList {
            if (personal) add("/femjukebox gui" to "gui")
            add("/femjukebox songs" to "songs")
            if (personal) {
                add("/femjukebox play <song>" to "play")
                add("/femjukebox pause | resume | stop" to "controls")
                add("/femjukebox shuffle" to "shuffle")
            }
            if (admin) {
                add("/femjukebox give [player] [amount] [admin|custom]" to "give")
                add("/femjukebox disc <song> [player]" to "disc")
                add("/femjukebox map <song>" to "map")
                add("/femjukebox unlock | lock <player> <song>" to "unlock")
                add("/femjukebox library <player>" to "library")
                add("/femjukebox reload" to "reload")
            }
        }
}
