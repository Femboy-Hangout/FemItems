package dev.femitems.plugin.jukebox

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.tree.LiteralCommandNode
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import io.papermc.paper.command.brigadier.argument.ArgumentTypes
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver
import dev.femitems.plugin.MessageTexts
import dev.femitems.plugin.bedrock.BedrockForms
import dev.femitems.plugin.bedrock.BedrockTexts
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin

/** Brigadier tree for `/femjukebox`. Admin subcommands are hidden from players without `femjukebox.admin`. */
class JukeboxCommands(private val plugin: JavaPlugin, private val feature: JukeboxFeature) {
    private val music get() = feature.music

    fun build(label: String = "femjukebox"): LiteralCommandNode<CommandSourceStack> =
        Commands.literal(label)
            .executes { ctx -> help(ctx) }
            .then(Commands.literal("help").executes { ctx -> help(ctx) })
            .then(Commands.literal("gui").executes { ctx -> ctx.asPersonalPlayer { feature.menu.open(it, null) } })
            .then(Commands.literal("songs").executes { ctx ->
                val catalog = music.catalog
                val songs = if (ctx.isAdmin()) catalog.all else catalog.noteSongs
                BedrockTexts.sendLong(plugin, ctx.source.sender, "FemJukebox", JukeboxMessages.songsByGroup(songs)) {
                    JukeboxMessages.songsByGroup(songs, bedrock = true)
                }
                Command.SINGLE_SUCCESS
            })
            .then(
                Commands.literal("play").then(
                    Commands.argument("song", StringArgumentType.string()).suggests(songSuggestions).executes { ctx ->
                        ctx.asPersonalPlayer { player ->
                            val song = music.catalog.song(StringArgumentType.getString(ctx, "song"))
                            val settings = feature.settings
                            when {
                                song == null -> player.sendMessage(JukeboxMessages.unknownSong())
                                // Personal music is note block songs only: disc tracks play in a jukebox, for admins too.
                                song.isResourcePackTrack -> player.sendMessage(JukeboxMessages.discOnlyTrack())
                                !SongLibrary.has(player, song, settings) -> player.sendMessage(JukeboxMessages.songLocked(song.title))
                                else -> music.play(player, song, null, feature.personalSongs(player).mapTo(HashSet(), Song::id))
                            }
                        }
                    },
                ),
            )
            .then(Commands.literal("pause").executes { ctx -> ctx.asPersonalPlayer(music::pause) })
            .then(Commands.literal("resume").executes { ctx -> ctx.asPersonalPlayer(music::resume) })
            .then(Commands.literal("stop").executes { ctx -> ctx.asPersonalPlayer { music.stop(it, null) } })
            .then(Commands.literal("shuffle").executes { ctx -> ctx.asPersonalPlayer(music::toggleShuffle) })
            .then(admin("give").executes { ctx -> giveJukebox(ctx, ctx.senderPlayerOrNull(), 1) }
                .then(Commands.argument("player", ArgumentTypes.player())
                    .executes { ctx -> giveJukebox(ctx, ctx.targetPlayer(), 1) }
                    .then(Commands.argument("amount", IntegerArgumentType.integer(1, 64))
                        .executes { ctx -> giveJukebox(ctx, ctx.targetPlayer(), IntegerArgumentType.getInteger(ctx, "amount")) }
                        // The kind: admin (every song, the default) or custom (the craftable one with its own songs).
                        .then(Commands.literal("admin").executes { ctx ->
                            giveJukebox(ctx, ctx.targetPlayer(), IntegerArgumentType.getInteger(ctx, "amount"), JukeboxTier.ADMIN)
                        })
                        .then(Commands.literal("custom").executes { ctx ->
                            giveJukebox(ctx, ctx.targetPlayer(), IntegerArgumentType.getInteger(ctx, "amount"), JukeboxTier.PLAYER)
                        }))))
            .then(admin("disc").then(Commands.argument("song", StringArgumentType.string()).suggests(songSuggestions)
                .executes { ctx -> giveDisc(ctx, ctx.senderPlayerOrNull()) }
                .then(Commands.argument("player", ArgumentTypes.player())
                    .executes { ctx -> giveDisc(ctx, ctx.targetPlayer()) })))
            .then(admin("map").then(Commands.argument("song", StringArgumentType.string()).suggests(songSuggestions)
                .executes { ctx -> ctx.asPlayer { player -> mapHeld(player, StringArgumentType.getString(ctx, "song")) } }))
            // A player's song library (online players; it's saved on the player).
            .then(admin("unlock").then(Commands.argument("player", ArgumentTypes.player())
                .then(Commands.argument("song", StringArgumentType.string()).suggests(earnableSuggestions)
                    .executes { ctx -> changeLibrary(ctx, unlock = true) })))
            .then(admin("lock").then(Commands.argument("player", ArgumentTypes.player())
                .then(Commands.argument("song", StringArgumentType.string()).suggests(earnableSuggestions)
                    .executes { ctx -> changeLibrary(ctx, unlock = false) })))
            .then(admin("library").then(Commands.argument("player", ArgumentTypes.player()).executes { ctx ->
                val target = ctx.targetPlayer() ?: return@executes ctx.reply(JukeboxMessages.playersOnly())
                val sender = ctx.source.sender
                target.scheduler.run(plugin, {
                    val settings = feature.settings
                    val earnable = music.catalog.noteSongs.filterNot { SongLibrary.isFree(it, settings) }
                    val owned = SongLibrary.owned(target)
                    sender.sendMessage(JukeboxMessages.library(target.name, earnable.filter { it.id.lowercase() in owned }.map(Song::title), earnable.size))
                }, null)
                Command.SINGLE_SUCCESS
            }))
            .then(admin("reload").executes { ctx ->
                val sender = ctx.source.sender
                feature.reloadAsync { result ->
                    result.onSuccess { sender.sendMessage(JukeboxMessages.reloaded(it)) }
                        .onFailure {
                            plugin.logger.warning("Jukebox reload failed: $it")
                            sender.sendMessage(JukeboxMessages.reloadFailed(it.toString()))
                        }
                }
                Command.SINGLE_SUCCESS
            })
            .build()

    /**
     * `/femjukebox help`. A Bedrock player gets a form: every command in its text, and the ones that need nothing
     * typed after them as buttons that run them (in chat, clicking a line fills the command in).
     */
    private fun help(ctx: CommandContext<CommandSourceStack>): Int {
        val admin = ctx.isAdmin()
        val player = ctx.source.sender as? Player
        if (player != null && BedrockForms.canUse(player)) {
            val lines = JukeboxMessages.helpLines(admin, JukeboxFeature.mayPlayPersonal(player))
            val content = listOf(JukeboxMessages.helpHeader()) + lines.map { (command, key) -> JukeboxMessages.helpLine(command, key) }
            val runnable = lines.flatMap { (command, key) ->
                when {
                    " | " in command -> command.removePrefix("/femjukebox ").split(" | ").map { "/femjukebox $it" to key }
                    '<' in command || '[' in command -> emptyList()
                    else -> listOf(command to key)
                }
            }
            val buttons = runnable.map { (command, key) ->
                BedrockForms.Button(BedrockTexts.button(Component.text(command), BedrockTexts.plain(MessageTexts.render("jukebox.help.$key")))) {
                    player.performCommand(command.removePrefix("/"))
                }
            }
            if (BedrockForms.menu(plugin, player, "FemJukebox", BedrockForms.legacy(content), buttons, null)) return Command.SINGLE_SUCCESS
        }
        return ctx.reply(JukeboxMessages.help(admin, ctx.source.sender !is Player || JukeboxFeature.mayPlayPersonal(ctx.source.sender)))
    }

    private fun admin(name: String): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(name).requires { it.sender.hasPermission(JukeboxFeature.ADMIN_PERMISSION) }

    /** The songs of the earnable groups, for `unlock` / `lock`. */
    private val earnableSuggestions = SuggestionProvider<CommandSourceStack> { _, builder ->
        val settings = feature.settings
        val typed = builder.remainingLowerCase.removePrefix("\"")
        for (song in music.catalog.noteSongs) {
            if (!SongLibrary.isFree(song, settings) && song.id.lowercase().startsWith(typed)) builder.suggest(quoteIfNeeded(song.id))
        }
        builder.buildFuture()
    }

    /** `/femjukebox unlock|lock <player> <song>`; the library is changed on the target's thread. */
    private fun changeLibrary(ctx: CommandContext<CommandSourceStack>, unlock: Boolean): Int {
        val target = ctx.targetPlayer() ?: return ctx.reply(JukeboxMessages.playersOnly())
        val song = music.catalog.song(StringArgumentType.getString(ctx, "song"))?.takeUnless(Song::isResourcePackTrack)
            ?: return ctx.reply(JukeboxMessages.unknownSong())
        val sender = ctx.source.sender
        target.scheduler.run(plugin, {
            val changed = if (unlock) SongLibrary.unlock(target, song.id) else SongLibrary.lock(target, song.id)
            sender.sendMessage(JukeboxMessages.libraryChanged(unlock, changed, song.title, target.name))
        }, null)
        return Command.SINGLE_SUCCESS
    }

    private val songSuggestions = SuggestionProvider<CommandSourceStack> { ctx, builder ->
        val admin = ctx.source.sender.hasPermission(JukeboxFeature.ADMIN_PERMISSION)
        // /femjukebox play takes note block songs only; disc and map also take resource-pack tracks.
        val songs = if (admin && !ctx.input.trimStart('/').startsWith("femjukebox play")) music.catalog.all else music.catalog.noteSongs
        val typed = builder.remainingLowerCase.removePrefix("\"")
        for (song in songs) {
            if (song.id.lowercase().startsWith(typed)) builder.suggest(quoteIfNeeded(song.id))
        }
        builder.buildFuture()
    }

    private fun giveJukebox(ctx: CommandContext<CommandSourceStack>, target: Player?, amount: Int, tier: JukeboxTier = JukeboxTier.ADMIN): Int {
        if (target == null) return ctx.reply(JukeboxMessages.playersOnly())
        val sender = ctx.source.sender
        target.scheduler.run(plugin, {
            val item = when (tier) {
                JukeboxTier.ADMIN -> JukeboxItems.createJukebox(amount)
                JukeboxTier.PLAYER -> JukeboxItems.createPlayerJukebox(feature.items, feature.settings.playerJukeboxItem, amount)
            }
            giveTo(target, item)
            sender.sendMessage(JukeboxMessages.gaveJukebox(amount, target.name, tier.title))
        }, null)
        return Command.SINGLE_SUCCESS
    }

    private fun giveDisc(ctx: CommandContext<CommandSourceStack>, target: Player?): Int {
        if (target == null) return ctx.reply(JukeboxMessages.playersOnly())
        val song = music.catalog.song(StringArgumentType.getString(ctx, "song"))
            ?: return ctx.reply(JukeboxMessages.unknownSong())
        val sender = ctx.source.sender
        target.scheduler.run(plugin, {
            giveTo(target, JukeboxItems.createDisc(song))
            sender.sendMessage(JukeboxMessages.gaveDisc(song.title, target.name))
        }, null)
        return Command.SINGLE_SUCCESS
    }

    /** Runs on the player's thread (Brigadier executes player commands there). */
    private fun mapHeld(player: Player, songId: String) {
        val song = music.catalog.song(songId) ?: return player.sendMessage(JukeboxMessages.unknownSong())
        val held = player.inventory.itemInMainHand
        if (held.isEmpty) return player.sendMessage(JukeboxMessages.holdItemToMap())
        held.editMeta { it.persistentDataContainer.set(JukeboxKeys.SONG_ID, PersistentDataType.STRING, song.id) }
        player.sendMessage(JukeboxMessages.mapped(song.title))
    }

    private fun giveTo(player: Player, item: ItemStack) {
        player.inventory.addItem(item).values.forEach { player.world.dropItemNaturally(player.location, it) }
    }

    private fun CommandContext<CommandSourceStack>.isAdmin(): Boolean =
        source.sender.hasPermission(JukeboxFeature.ADMIN_PERMISSION)

    private fun CommandContext<CommandSourceStack>.reply(message: Component): Int {
        source.sender.sendMessage(message)
        return Command.SINGLE_SUCCESS
    }

    private fun CommandContext<CommandSourceStack>.asPlayer(action: (Player) -> Unit): Int {
        val player = source.sender as? Player ?: return reply(JukeboxMessages.playersOnly())
        action(player)
        return Command.SINGLE_SUCCESS
    }

    /**
     * Personal music (only the player hears it) needs `femjukebox.personal`; checked when run rather than hiding the
     * command, so a player without it learns how to get it. The check is live, so granting it needs no rejoin.
     */
    private fun CommandContext<CommandSourceStack>.asPersonalPlayer(action: (Player) -> Unit): Int = asPlayer { player ->
        if (JukeboxFeature.mayPlayPersonal(player)) action(player) else player.sendMessage(JukeboxMessages.personalLocked())
    }

    private fun CommandContext<CommandSourceStack>.senderPlayerOrNull(): Player? = source.sender as? Player

    private fun CommandContext<CommandSourceStack>.targetPlayer(): Player? =
        getArgument("player", PlayerSelectorArgumentResolver::class.java).resolve(source).firstOrNull()

    companion object {
        /** Brigadier's unquoted-string alphabet; anything else needs quotes. */
        fun quoteIfNeeded(value: String): String =
            if (value.isNotEmpty() && value.all { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' || it in "_-.+" }) {
                value
            } else {
                "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            }
    }
}
