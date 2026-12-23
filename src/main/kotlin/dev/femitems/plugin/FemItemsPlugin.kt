package dev.femitems.plugin

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import dev.femitems.plugin.items.ContentPackException
import dev.femitems.plugin.items.CustomItemDefinition
import dev.femitems.plugin.items.CustomItemService
import dev.femitems.plugin.items.ItemBrowser
import dev.femitems.plugin.items.AbilityService
import dev.femitems.plugin.items.LoadedItems
import dev.femitems.plugin.items.ResourcePackSettings
import io.papermc.paper.command.brigadier.argument.ArgumentTypes
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver
import com.mojang.brigadier.tree.LiteralCommandNode
import dev.femitems.plugin.jukebox.JukeboxCommands
import dev.femitems.plugin.jukebox.JukeboxFeature
import dev.femitems.plugin.bedrock.BedrockForms
import dev.femitems.plugin.bedrock.BedrockTexts
import dev.femitems.plugin.crossplay.CrossplaySupport
import io.papermc.paper.ServerBuildInfo
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Keyed
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.command.CommandSender
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.event.EventPriority
import org.bukkit.persistence.PersistentDataType
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.BlastingRecipe
import org.bukkit.inventory.CampfireRecipe
import org.bukkit.inventory.FurnaceRecipe
import org.bukkit.inventory.Recipe
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.SmithingTransformRecipe
import org.bukkit.inventory.SmokingRecipe
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.inventory.ShapelessRecipe
import org.bukkit.inventory.meta.EnchantmentStorageMeta
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level

class FemItemsPlugin : JavaPlugin(), Listener {
    private val recipeLock = Any()
    /** Recipes this plugin currently has registered, with the definition each was built from. Guarded by [recipeLock]. */
    /** Recipes this plugin has registered, with the fingerprint (definition + referenced custom items) each was built from. */
    private val registeredDefinitions: MutableMap<NamespacedKey, Any> = LinkedHashMap()

    @Volatile
    private var registeredRecipeKeys: Set<NamespacedKey> = emptySet()

    @Volatile
    private var mobRules: List<MobRule> = emptyList()

    /** `blocked-loot`: an immutable snapshot, swapped on reload. */
    @Volatile
    private var blockedLoot: Set<Material> = emptySet()

    private val debugMobDeaths = AtomicBoolean(false)

    /** Damage players dealt to a mob, for the `min-player-damage` farm safeguard. */
    private val playerDamageKey = NamespacedKey(this, "player_damage")

    /** `max-per-hour` per player and drop rule. */
    private val dropLimiter = HourlyLimiter()

    /** Who already got each `first-kill-chance` drop (boss trophies). */
    private val firstKills = FirstKillStore(dataFolder.toPath().resolve("first-kills.yml"))
    private var firstKillSaver: io.papermc.paper.threadedregions.scheduler.ScheduledTask? = null

    /** Clears [dropLimiter] entries with nothing in the last hour, every few minutes. */
    private var dropLimiterPrune: io.papermc.paper.threadedregions.scheduler.ScheduledTask? = null

    private val reloadInProgress = AtomicBoolean(false)

    /** ItemsAdder-style custom items with their own textures, from `contents/<namespace>/`. */
    private val customItems = CustomItemService(this)

    /** `/femitems gui`: the custom item GUI, by category. */
    private val itemBrowser = ItemBrowser(this, customItems)

    /** Right-click item abilities (`ability:` in items.yml) and their per-player cooldowns. */
    private val abilities = AbilityService(this, customItems)

    /** Item refresh, soulbound and on-hit effects. */
    private val perks = dev.femitems.plugin.items.ItemPerkService(this, customItems)
    private val decorations = dev.femitems.plugin.items.DecorationService(this, customItems)
    /** `aura:` particles around players holding or wearing such items. */
    private val auras = dev.femitems.plugin.items.AuraService(this, customItems)
    private val advancementGuard = dev.femitems.plugin.items.AdvancementGuard(customItems)
    /** Skins for other plugins (a cosmetics menu), also behind `/femitems skin`. */
    private val skinSelections = dev.femitems.plugin.items.SkinSelectionService(this, customItems)
    private val skinApi = dev.femitems.plugin.items.SkinApi(customItems, skinSelections)

    /** Spawners for FemMobs mobs: spawners.yml and `/femitems spawner`. */
    private val mobSpawners = dev.femitems.plugin.items.MobSpawners(this)

    /** Armour set bonuses (`sets:` in items.yml). */
    private val setBonuses = dev.femitems.plugin.items.SetBonusService(this, customItems)

    /** Anvil repairs: `repair-with` items, and no repairing with a different item of the same material. */
    private val anvilRepairs = dev.femitems.plugin.items.AnvilRepairService(this, customItems)

    /** NBS music & Custom Jukebox feature (formerly the standalone FemJukebox plugin). */
    private var jukebox: JukeboxFeature? = null

    /** Hides the harmless "unrecognized recipe" console lines for FemItems recipes (see [RecipeLogFilter]). */
    private var recipeLogFilter: RecipeLogFilter? = null

    override fun onEnable() {
        val firstStart = !File(dataFolder, "config.yml").exists()
        saveDefaultConfig()
        ContentFiles.createOnFirstStart(this, firstStart)
        // Only comments in it, so servers from before spawners get it too.
        if (!File(dataFolder, dev.femitems.plugin.items.MobSpawnerConfig.FILE).exists()) saveResource(dev.femitems.plugin.items.MobSpawnerConfig.FILE, false)
        recipeLogFilter = RecipeLogFilter.install(name.lowercase())
        dropLimiterPrune = server.asyncScheduler.runAtFixedRate(this, { _ -> dropLimiter.prune() }, 10L, 10L, java.util.concurrent.TimeUnit.MINUTES)
        runCatching { firstKills.load() }.onFailure { logger.warning("first-kills.yml could not be read: ${it.message}") }
        firstKillSaver = server.asyncScheduler.runAtFixedRate(this, { _ -> saveFirstKills() }, 30L, 30L, java.util.concurrent.TimeUnit.SECONDS)
        server.pluginManager.registerEvents(this, this)
        server.pluginManager.registerEvents(customItems, this)
        server.pluginManager.registerEvents(itemBrowser, this)
        server.pluginManager.registerEvents(abilities, this)
        server.pluginManager.registerEvents(dev.femitems.plugin.items.SkinVoucherService(this, customItems, skinSelections), this)
        server.pluginManager.registerEvents(perks, this)
        server.pluginManager.registerEvents(dev.femitems.plugin.items.DeathKeeper(this, customItems), this)
        server.pluginManager.registerEvents(dev.femitems.plugin.items.PersonalItemGuard(customItems), this)
        server.servicesManager.register(dev.femitems.api.FemItemsSkins::class.java, skinApi, this, org.bukkit.plugin.ServicePriority.Normal)
        server.pluginManager.registerEvents(setBonuses, this)
        server.pluginManager.registerEvents(mobSpawners, this)
        server.pluginManager.registerEvents(anvilRepairs, this)
        server.pluginManager.registerEvents(decorations, this)
        server.pluginManager.registerEvents(auras, this)
        server.pluginManager.registerEvents(advancementGuard, this)
        server.pluginManager.registerEvents(skinSelections, this)
        auras.startOnline()
        skinSelections.startOnline()
        dev.femitems.plugin.items.LandsProtection.create(this, logger)?.let { lands ->
            decorations.protection = lands
            logger.info("Lands found: placeable items follow its claims.")
        }

        val platform = if (isFolia()) "Folia" else "Paper"
        logger.info("Initializing FemItems ${pluginMeta.version} on $platform.")
        CrossplaySupport.init(this)
        logger.info(CrossplaySupport.startupStatus())

        loadAndApplyOnStartup()
        enableJukebox()
        registerCommands()
    }

    override fun onDisable() {
        CrossplaySupport.shutdown()
        jukebox?.disable()
        jukebox = null
        customItems.shutdown()
        abilities.shutdown()
        setBonuses.shutdown()
        removeRegisteredRecipes()
        RecipeLogFilter.uninstall(recipeLogFilter)
        recipeLogFilter = null
        dropLimiterPrune?.cancel()
        dropLimiterPrune = null
        firstKillSaver?.cancel()
        firstKillSaver = null
        saveFirstKills()
    }

    private fun enableJukebox() {
        if (server.pluginManager.getPlugin("FemJukebox") != null) {
            logger.severe(
                "The standalone FemJukebox plugin is installed, but its features are now part of FemItems. " +
                    "Remove FemJukebox's JAR and restart; FemItems' jukebox stays disabled until then.",
            )
            return
        }
        jukebox = try {
            // The craftable Custom Jukebox is a content-pack item, looked up through the live custom-item service.
            val items = object : dev.femitems.plugin.jukebox.JukeboxCustomItems {
                override fun idOf(item: org.bukkit.inventory.ItemStack?): String? = customItems.idOf(item)
                override fun create(id: String, amount: Int): org.bukkit.inventory.ItemStack? = customItems.create(id, amount)
            }
            JukeboxFeature(this, items).also(JukeboxFeature::enable)
        } catch (exception: Exception) {
            logger.log(Level.SEVERE, "Could not enable the jukebox feature", exception)
            null
        }
        // A Music page in FemCore's /settings (found there by the interface's name; nothing if FemCore isn't installed).
        // Bukkit drops it again when FemItems disables.
        jukebox?.let {
            server.servicesManager.register(
                dev.femitems.plugin.settings.FemSettings::class.java,
                dev.femitems.plugin.settings.MusicSettings(it.music), this, org.bukkit.plugin.ServicePriority.Normal,
            )
        }
    }

    private fun registerCommands() {
        val jukeboxCommands = jukebox?.let { JukeboxCommands(this, it) }
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            val registrar = event.registrar()
            val labels = registrar.register(buildRootCommand("femitems")) +
                registrar.register(buildRootCommand("femi")) +
                registrar.register(buildItemsCommand(), "Browse the server's custom items", listOf("customitems")) +
                (jukeboxCommands?.let { registrar.register(it.build(), "Play NBS music and manage Custom Jukeboxes") } ?: emptySet())
            // Paper also registers femitems:femitems, femitems:femi and femitems:femjukebox; only the plain ones are wanted.
            val namespace = pluginMeta.name.lowercase()
            val namespaced = labels.filter { ':' in it } + listOf("femitems", "femi", "femjukebox", "items", "customitems").map { "$namespace:$it" }
            removeRootCommands(registrar.dispatcher.root, namespaced.distinct())
        }
    }

    private fun buildRootCommand(label: String): LiteralCommandNode<CommandSourceStack> =
        Commands.literal(label)
            .requires { source -> source.sender.hasPermission("femitems.reload") }
            .executes { context ->
                val sender = context.source.sender
                val platform = if (isFolia()) "Folia" else "Paper"
                if (sender is Player && infoForm(sender, platform)) return@executes Command.SINGLE_SUCCESS
                sender.sendMessage(
                    CrossplaySupport.adaptComponent(
                        sender,
                        Messages.info(
                            version = pluginMeta.version,
                            platform = platform,
                            mobRules = mobRules.size,
                            recipes = registeredRecipeKeys.size,
                            debug = debugMobDeaths.get(),
                        ),
                    ),
                )
                Command.SINGLE_SUCCESS
            }
            .then(
                Commands.literal("reload").executes { context ->
                    reloadAsync(context.source.sender)
                    Command.SINGLE_SUCCESS
                },
            )
            .then(
                Commands.literal("debug").executes { context ->
                    context.source.sender.sendMessage(Messages.debugToggled(toggleDebugMobDeaths()))
                    Command.SINGLE_SUCCESS
                },
            )
            .then(
                Commands.literal("pack").executes { context ->
                    // Re-check the uploaded pack (e.g. right after uploading a new version).
                    val sender = context.source.sender
                    if (customItems.current.resourcePack == null) {
                        sender.sendMessage(Messages.customItems(emptyList()))
                    } else if (customItems.current.settings.mode == dev.femitems.plugin.items.PackMode.EXTERNAL) {
                        sender.sendMessage(Messages.packStatus(dev.femitems.plugin.items.ExternalPackStatus.Checking, ""))
                        customItems.checkExternalPack(sender::sendMessage)
                    } else {
                        sender.sendMessage(Messages.packMode(customItems.current.settings.mode.configName))
                    }
                    Command.SINGLE_SUCCESS
                },
            )
            .then(
                Commands.literal("stats").executes { context ->
                    val sizes = (jukebox?.music?.stateSizes() ?: emptyMap()) +
                        mapOf("ability_players" to abilities.trackedPlayers(), "swing_players" to perks.trackedSwings(), "set_bonus_players" to setBonuses.trackedPlayers(), "set_extras" to setBonuses.trackedExtras(), "drop_limits" to dropLimiter.size(), "custom_items" to customItems.current.count, "recipes" to registeredRecipeKeys.size)
                    context.source.sender.sendMessage(Messages.stats(sizes))
                    Command.SINGLE_SUCCESS
                },
            )
            .then(
                Commands.literal("items").executes { context ->
                    val ids = customItems.current.definitions.keys.toList()
                    BedrockTexts.sendLong(this, context.source.sender, "FemItems", Messages.customItems(ids)) { Messages.customItems(ids, "\n") }
                    Command.SINGLE_SUCCESS
                },
            )
            .then(
                Commands.literal("gui").executes { context ->
                    val player = context.source.executor as? Player ?: context.source.sender as? Player
                    if (player == null) {
                        context.source.sender.sendMessage(Messages.playersOnly())
                        return@executes 0
                    }
                    player.scheduler.run(this, { itemBrowser.openHome(player) }, null)
                    Command.SINGLE_SUCCESS
                },
            )
            .then(
                Commands.literal("skin")
                    .requires { source -> source.sender.hasPermission("femitems.skin") }
                    .then(Commands.literal("list").executes { context ->
                        val ids = customItems.skins().map(dev.femitems.plugin.items.CustomItemDefinition::id)
                        BedrockTexts.sendLong(this, context.source.sender, "FemItems", Messages.skinList(ids.ifEmpty { listOf("-") }.joinToString(", "))) {
                            Messages.skinList("\n" + ids.ifEmpty { listOf("-") }.joinToString("\n"))
                        }
                        Command.SINGLE_SUCCESS
                    })
                    .then(
                        Commands.literal("apply").then(
                            Commands.argument("player", ArgumentTypes.player()).then(
                                Commands.argument("skin", StringArgumentType.greedyString())
                                    .suggests { _, builder ->
                                        val typed = builder.remainingLowerCase
                                        customItems.skins().map { it.id }.filter { it.startsWith(typed) }.forEach(builder::suggest)
                                        builder.buildFuture()
                                    }
                                    .executes { context ->
                                        applySkin(context.source.sender, context.getArgument("player", PlayerSelectorArgumentResolver::class.java).resolve(context.source), StringArgumentType.getString(context, "skin").trim())
                                    },
                            ),
                        ),
                    )
                    .then(
                        Commands.literal("remove").then(
                            Commands.argument("player", ArgumentTypes.player()).executes { context ->
                                removeSkin(context.source.sender, context.getArgument("player", PlayerSelectorArgumentResolver::class.java).resolve(context.source))
                            },
                        ),
                    )
                    .then(
                        Commands.literal("select").then(
                            Commands.argument("player", ArgumentTypes.players()).then(
                                Commands.argument("skin", StringArgumentType.greedyString())
                                    .suggests { _, builder ->
                                        val typed = builder.remainingLowerCase
                                        customItems.skins().map { it.id }.filter { it.startsWith(typed) }.forEach(builder::suggest)
                                        builder.buildFuture()
                                    }
                                    .executes { context ->
                                        selectSkin(context.source.sender, context.getArgument("player", PlayerSelectorArgumentResolver::class.java).resolve(context.source), StringArgumentType.getString(context, "skin").trim())
                                    },
                            ),
                        ),
                    )
                    .then(
                        Commands.literal("deselect").then(
                            Commands.argument("player", ArgumentTypes.players())
                                .executes { context ->
                                    deselectSkin(context.source.sender, context.getArgument("player", PlayerSelectorArgumentResolver::class.java).resolve(context.source), null)
                                }
                                .then(
                                    Commands.argument("skin", StringArgumentType.greedyString())
                                        .suggests { _, builder ->
                                            val typed = builder.remainingLowerCase
                                            customItems.skins().map { it.id }.filter { it.startsWith(typed) }.forEach(builder::suggest)
                                            builder.buildFuture()
                                        }
                                        .executes { context ->
                                            deselectSkin(context.source.sender, context.getArgument("player", PlayerSelectorArgumentResolver::class.java).resolve(context.source), StringArgumentType.getString(context, "skin").trim())
                                        },
                                ),
                        ),
                    ),
            )
            .then(
                Commands.literal("give")
                    .requires { source -> source.sender.hasPermission("femitems.give") }
                    .then(
                        Commands.argument("player", ArgumentTypes.player()).then(
                            Commands.argument("item", StringArgumentType.greedyString())
                                .suggests { _, builder ->
                                    val typed = builder.remainingLowerCase
                                    customItems.current.definitions.keys.filter { it.startsWith(typed) }.forEach(builder::suggest)
                                    builder.buildFuture()
                                }
                                .executes { context -> giveCustomItem(context.source.sender, context.getArgument("player", PlayerSelectorArgumentResolver::class.java).resolve(context.source), StringArgumentType.getString(context, "item")) },
                        ),
                    ),
            )
            .then(
                Commands.literal("spawner")
                    .requires { source -> source.sender.hasPermission("femitems.give") }
                    .then(
                        Commands.argument("spawner", StringArgumentType.word())
                            .suggests { _, builder ->
                                mobSpawners.spawners.keys.filter { it.startsWith(builder.remainingLowerCase) }.forEach(builder::suggest)
                                builder.buildFuture()
                            }
                            .executes { context ->
                                val player = context.source.executor as? Player ?: context.source.sender as? Player
                                giveSpawner(context.source.sender, listOfNotNull(player), StringArgumentType.getString(context, "spawner"))
                            }
                            .then(
                                Commands.argument("player", ArgumentTypes.player()).executes { context ->
                                    giveSpawner(context.source.sender, context.getArgument("player", PlayerSelectorArgumentResolver::class.java).resolve(context.source), StringArgumentType.getString(context, "spawner"))
                                },
                            ),
                    ),
            )
            .build()

    /**
     * `/items` (alias `/customitems`): the item browser for everyone, view only; `/items particles` hides item particles. Allowed unless `femitems.items` is
     * explicitly denied: the plugin.yml default (true) is only registered on a full start, so after a hot reload
     * (PlugMan) the permission would be unknown and only ops could use the command.
     */
    private fun buildItemsCommand(): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("items")
            .requires { source -> itemsAllowed(source.sender) }
            .executes { context ->
                val player = context.source.executor as? Player ?: context.source.sender as? Player
                if (player == null) {
                    context.source.sender.sendMessage(Messages.playersOnly())
                    return@executes 0
                }
                player.scheduler.run(this, { itemBrowser.openHome(player, staff = false) }, null)
                Command.SINGLE_SUCCESS
            }
            .then(
                // `/items particles`: hide or show the particles around held and worn custom items (auras), for yourself.
                Commands.literal("particles").executes { context ->
                    val player = context.source.executor as? Player ?: context.source.sender as? Player
                    if (player == null) {
                        context.source.sender.sendMessage(Messages.playersOnly())
                        return@executes 0
                    }
                    player.scheduler.run(this, { player.sendMessage(Messages.particlesToggled(auras.toggle(player))) }, null)
                    Command.SINGLE_SUCCESS
                },
            )
            .then(
                // `/items skin [skin|off]`: the skins you own, wear one (it shows on every matching item you wear or
                // hold until you change it), or take them all off. Owning one = its permission (e.g. from a voucher).
                Commands.literal("skin")
                    .executes { context -> ownSkins(context.source.executor as? Player ?: context.source.sender as? Player, context.source.sender) }
                    .then(
                        Commands.argument("skin", StringArgumentType.greedyString())
                            .suggests { context, builder ->
                                val player = context.source.executor as? Player ?: context.source.sender as? Player
                                val typed = builder.remainingLowerCase
                                (listOf("off") + customItems.skins().filter { player != null && player.hasPermission(it.skinPermission) }.map { it.id })
                                    .filter { it.startsWith(typed) || it.substringAfter(':').startsWith(typed) }.forEach(builder::suggest)
                                builder.buildFuture()
                            }
                            .executes { context ->
                                wearOwnSkin(context.source.executor as? Player ?: context.source.sender as? Player, context.source.sender, StringArgumentType.getString(context, "skin").trim())
                            },
                    ),
            )
            .build()

    /** `/items skin`: the skins this player may wear. */
    private fun ownSkins(player: Player?, sender: CommandSender): Int {
        if (player == null) { sender.sendMessage(Messages.playersOnly()); return 0 }
        player.scheduler.run(this, { _ ->
            val owned = customItems.skins().filter { player.hasPermission(it.skinPermission) }.map { it.id }
            player.sendMessage(if (owned.isEmpty()) Messages.ownSkinsNone() else Messages.ownSkins(owned.joinToString(", ")))
        }, null)
        return Command.SINGLE_SUCCESS
    }

    /** `/items skin <skin|off>`: a skin id (namespace optional) or off. */
    private fun wearOwnSkin(player: Player?, sender: CommandSender, input: String): Int {
        if (player == null) { sender.sendMessage(Messages.playersOnly()); return 0 }
        val typed = input.lowercase(Locale.ROOT)
        player.scheduler.run(this, { _ ->
            if (typed == "off") {
                player.sendMessage(if (skinSelections.deselect(player, null)) Messages.ownSkinOff() else Messages.ownSkinNoneWorn())
                return@run
            }
            val definition = customItems.skins().firstOrNull { it.id == typed || it.key == typed }
            if (definition == null || !player.hasPermission(definition.skinPermission)) {
                player.sendMessage(Messages.ownSkinNotOwned(typed))
                return@run
            }
            val name = customItems.create(definition.id)?.effectiveName() ?: Component.text(definition.id)
            player.sendMessage(
                if (skinSelections.select(player, definition.id) == dev.femitems.plugin.items.SkinSelectionService.SelectResult.SELECTED) Messages.ownSkinWorn(name)
                else Messages.ownSkinNotOwned(typed),
            )
        }, null)
        return Command.SINGLE_SUCCESS
    }

    /**
     * `/femitems` for a Bedrock player: the info lines as the form's text and the commands as buttons that run them
     * (in chat, clicking a line fills the command in). False = not a Bedrock player: the chat panel instead.
     */
    private fun infoForm(player: Player, platform: String): Boolean {
        if (!BedrockForms.canUse(player)) return false
        val content = Messages.infoStats(pluginMeta.version, platform, mobRules.size, registeredRecipeKeys.size, debugMobDeaths.get())
        val buttons = Messages.INFO_COMMANDS.map { (command, key) ->
            BedrockForms.Button(BedrockTexts.button(Component.text(command), BedrockTexts.plain(MessageTexts.render(key)))) {
                player.performCommand(command.removePrefix("/"))
            }
        }
        return BedrockForms.menu(this, player, "FemItems", BedrockForms.legacy(content), buttons, null)
    }

    /** `/items` is for everyone unless a permission plugin denies `femitems.items`. */
    private fun itemsAllowed(sender: CommandSender): Boolean =
        allowedUnlessDenied(sender.isPermissionSet(ITEMS_PERMISSION), sender.hasPermission(ITEMS_PERMISSION))

    /** `/femitems skin apply <player> <skin>`: onto the worn or held item the skin fits (see [skinApi]). */
    private fun applySkin(sender: CommandSender, targets: List<Player>, skin: String): Int {
        val id = skin.lowercase(Locale.ROOT)
        val definition = customItems.skins().firstOrNull { it.id == id }
        if (definition == null) {
            sender.sendMessage(Messages.skinUnknown(id))
            return 0
        }
        for (target in targets) {
            target.scheduler.run(this, { _ ->
                if (!customItems.canUseSkin(target, id)) {
                    sender.sendMessage(Messages.skinLocked(id, target.name, definition.skinPermission))
                } else if (skinApi.applySkin(target, id)) {
                    sender.sendMessage(Messages.skinApplied(customItems.create(id)?.effectiveName() ?: Component.text(id), target.name))
                } else {
                    sender.sendMessage(Messages.skinNoItem(id, target.name))
                }
            }, null)
        }
        return Command.SINGLE_SUCCESS
    }

    /** `/femitems skin select <player> <skin>`: shows on whatever matching item they wear, until deselected. */
    private fun selectSkin(sender: CommandSender, targets: List<Player>, skin: String): Int {
        val id = skin.lowercase(Locale.ROOT)
        val definition = customItems.skins().firstOrNull { it.id == id }
        if (definition == null) {
            sender.sendMessage(Messages.skinUnknown(id))
            return 0
        }
        val name = customItems.create(id)?.effectiveName() ?: Component.text(id)
        for (target in targets) {
            target.scheduler.run(this, { _ ->
                when (skinSelections.select(target, id)) {
                    dev.femitems.plugin.items.SkinSelectionService.SelectResult.SELECTED -> sender.sendMessage(Messages.skinSelected(name, target.name))
                    dev.femitems.plugin.items.SkinSelectionService.SelectResult.LOCKED -> sender.sendMessage(Messages.skinLocked(id, target.name, definition.skinPermission))
                    dev.femitems.plugin.items.SkinSelectionService.SelectResult.UNKNOWN_SKIN -> sender.sendMessage(Messages.skinUnknown(id))
                }
            }, null)
        }
        return Command.SINGLE_SUCCESS
    }

    /** `/femitems skin deselect <player> [skin]`: every selected skin when no skin is given. */
    private fun deselectSkin(sender: CommandSender, targets: List<Player>, skin: String?): Int {
        val id = skin?.lowercase(Locale.ROOT)
        for (target in targets) {
            target.scheduler.run(this, { _ ->
                sender.sendMessage(if (skinSelections.deselect(target, id)) Messages.skinDeselected(target.name) else Messages.skinNoneSelected(target.name))
            }, null)
        }
        return Command.SINGLE_SUCCESS
    }

    /** `/femitems skin remove <player>` */
    private fun removeSkin(sender: CommandSender, targets: List<Player>): Int {
        for (target in targets) {
            target.scheduler.run(this, { _ ->
                sender.sendMessage(if (skinApi.removeSkin(target)) Messages.skinRemoved(target.name) else Messages.skinNone(target.name))
            }, null)
        }
        return Command.SINGLE_SUCCESS
    }

    /** `/femitems give <player> <namespace:item> [amount]` — the amount is an optional trailing number. */
    private fun giveCustomItem(sender: CommandSender, targets: List<Player>, input: String): Int {
        val parts = input.trim().split(Regex("\\s+"))
        val id = parts[0].lowercase(Locale.ROOT)
        val amount = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 64 * 36) ?: 1
        val template = customItems.create(id)
        if (template == null) {
            sender.sendMessage(Messages.unknownCustomItem(id))
            return 0
        }
        if (customItems.current.definitions[id]?.displayOnly == true) {
            sender.sendMessage(Messages.displayOnlyItem(id))
            return 0
        }
        for (target in targets) {
            target.scheduler.run(this, { _ ->
                for (stackSize in ConfigParser.splitIntoStacks(amount, template.maxStackSize)) {
                    val stack = template.clone().apply { this.amount = stackSize }
                    customItems.bind(stack, target)
                    target.inventory.addItem(stack).values.forEach { target.world.dropItemNaturally(target.location, it) }
                }
                sender.sendMessage(Messages.gaveCustomItem(amount, id, target.name))
            }, null)
        }
        return Command.SINGLE_SUCCESS
    }

    private fun giveSpawner(sender: CommandSender, targets: List<Player>, input: String): Int {
        val spawner = mobSpawners.spawners[input.lowercase(Locale.ROOT)]
        if (spawner == null) {
            sender.sendMessage(Messages.unknownSpawner(input))
            return 0
        }
        val mobs = mobSpawners.mobs()
        if (mobs == null) {
            sender.sendMessage(Messages.spawnerNoFemMobs())
            return 0
        }
        if (spawner.mob !in mobs) {
            sender.sendMessage(Messages.unknownSpawnerMob(spawner.mob))
            return 0
        }
        if (targets.isEmpty()) {
            sender.sendMessage(Messages.spawnerNeedsPlayer())
            return 0
        }
        val item = mobSpawners.create(spawner)
        for (target in targets) {
            target.scheduler.run(this, { _ ->
                target.inventory.addItem(item.clone()).values.forEach { target.world.dropItemNaturally(target.location, it) }
                sender.sendMessage(Messages.gaveSpawner(spawner.id, target.name))
            }, null)
        }
        return Command.SINGLE_SUCCESS
    }

    private fun toggleDebugMobDeaths(): Boolean {
        while (true) {
            val current = debugMobDeaths.get()
            val next = !current
            if (debugMobDeaths.compareAndSet(current, next)) {
                return next
            }
        }
    }

    /** One server recipe; a smelting definition yields one per machine. [fingerprint] detects real changes. */
    private class LoadedRecipe(val definition: RecipeDefinition, val recipe: Recipe, val fingerprint: Any) {
        val key: NamespacedKey = (recipe as Keyed).key
    }

    private class LoadedContent(
        val mobRules: List<MobRule>,
        val recipes: List<LoadedRecipe>,
        val definitionCount: Int,
        val items: LoadedItems,
        /** Drops/recipes left out because they name a custom item that isn't loaded. */
        val skipped: List<String> = emptyList(),
        val blockedLoot: Set<Material> = emptySet(),
        val effectsAffectPlayers: Boolean = false,
        val customItemsCountForAdvancements: Boolean = false,
        /** "How to get" lines per custom item, for the item browser. */
        val sources: Map<String, List<String>> = emptyMap(),
        /** The recipes that make each custom item, for the item browser's recipe pages. */
        val recipesByResult: Map<String, List<RecipeDefinition>> = emptyMap(),
        val spawners: Map<String, dev.femitems.plugin.items.MobSpawner> = emptyMap(),
    )

    private class RecipeSwap(val registered: Set<NamespacedKey>, val added: Set<NamespacedKey>)

    private sealed interface LoadResult {
        class Loaded(val content: LoadedContent) : LoadResult
        data class Failure(val line: Int?, val detail: String, val source: String = "config.yml") : LoadResult
    }

    /** Startup load: synchronous in onEnable so recipes exist before any player can join. */
    private fun loadAndApplyOnStartup() {
        val result = loadContent()
        if (result is LoadResult.Loaded) {
            applyContent(result.content)
            customItems.checkExternalPack({ }) // outcome is logged; runs on the AsyncScheduler
        }
    }

    /**
     * `/femitems reload`: file I/O, YAML parsing and item/recipe building run on the AsyncScheduler,
     * so the caller's region (or Paper's main thread) never stalls. Only the final swap, which must
     * touch the server RecipeManager, hops onto the global region thread.
     */
    private fun reloadAsync(sender: CommandSender) {
        if (!reloadInProgress.compareAndSet(false, true)) {
            sender.sendMessage(Messages.reloadInProgress())
            return
        }
        try {
            server.asyncScheduler.runNow(this) { _ ->
                when (val result = loadContent()) {
                    is LoadResult.Failure -> {
                        reloadInProgress.set(false)
                        sender.sendMessage(Messages.configError(result.line, result.detail, result.source))
                    }

                    is LoadResult.Loaded -> scheduleApply(sender, result.content)
                }
            }
        } catch (exception: Exception) {
            reloadInProgress.set(false)
            throw exception
        }
    }

    private fun scheduleApply(sender: CommandSender, content: LoadedContent) {
        try {
            server.globalRegionScheduler.execute(this) {
                try {
                    applyContent(content)
                    perks.refreshOnline()
                    setBonuses.refreshOnline()
                    sender.sendMessage(Messages.reloaded(content.mobRules.size, content.definitionCount, content.items.count))
                    if (content.skipped.isNotEmpty()) sender.sendMessage(Messages.skippedMissing(content.skipped))
                    customItems.checkExternalPack(sender::sendMessage)
                } catch (exception: Exception) {
                    logger.log(Level.SEVERE, "Failed to apply reloaded config", exception)
                    sender.sendMessage(Messages.configError(null, ConfigParser.conciseError(exception)))
                } finally {
                    reloadInProgress.set(false)
                }
            }
        } catch (exception: Exception) {
            // Plugin was disabled between the async load and the hop back to the global region.
            reloadInProgress.set(false)
        }
    }

    /** Thread-agnostic: reads and validates config.yml and builds every recipe without touching live state. */
    private fun loadContent(): LoadResult {
        val configFile = File(dataFolder, "config.yml")
        // messages.yml can't fail a reload: anything wrong in it falls back to the default text.
        MessageTexts.load(this)
        return try {
            val newConfig = YamlConfiguration()
            newConfig.load(configFile)
            // Settings config.yml doesn't have yet (an update added them, or a line was deleted): console + jar default.
            // Report only - the code already falls back to the same defaults. mobs/recipes are the server's own lists.
            MissingKeys.check(this, "config.yml", newConfig, false, "mobs", "recipes")
            dev.femitems.plugin.bedrock.BedrockForms.setEnabled(newConfig.getBoolean("bedrock-forms", true))
            newConfig.getString("skin-vouchers.command")?.trim()?.removePrefix("/")?.takeIf(String::isNotEmpty)
                ?.let { dev.femitems.plugin.items.SkinVoucherService.COMMAND = it }
            // advanced: numbers that used to be built in (a missing one keeps its default).
            dev.femitems.plugin.items.Decorations.MAX_PER_CHUNK = newConfig.getInt("advanced.decorations-per-chunk", 24).coerceIn(1, 512)
            dev.femitems.plugin.items.ItemParticles.VIEW_RANGE = newConfig.getDouble("advanced.particle-view-range", 32.0).coerceIn(4.0, 128.0)
            // A bad resource-pack setting must never stop items, recipes and drops from loading.
            val settings = try {
                ResourcePackSettings.from(newConfig.getConfigurationSection("resource-pack"))
            } catch (exception: IllegalArgumentException) {
                logger.severe("config.yml resource-pack: ${exception.message}. The pack will not be sent until this is fixed; items, recipes and drops still load.")
                ResourcePackSettings(mode = dev.femitems.plugin.items.PackMode.OFF)
            }
            val spawners = dev.femitems.plugin.items.MobSpawnerConfig.load(File(dataFolder, dev.femitems.plugin.items.MobSpawnerConfig.FILE))
            val items = customItems.load(settings)
            // drops/ and recipes/ join config.yml's own mobs:/recipes: (each file is checked on its own first,
            // so a mistake names its file and line).
            ContentFiles.merge(dataFolder, newConfig, logger::warning) { wrapped ->
                ConfigParser.parse(wrapped, customItems = items.definitions.mapValues { it.value.material },
                    customStackSize = { id -> items.templates[id]?.maxStackSize ?: 64 })
            }
            val parsed = ConfigParser.parse(
                newConfig,
                customItems = items.definitions.mapValues { it.value.material },
                customStackSize = { id -> items.templates[id]?.maxStackSize ?: 64 },
            )
            // Build every Bukkit recipe before touching live state, so a bad recipe fails the whole
            // reload up front instead of leaving the server half-reloaded after reporting success.
            checkDisplayOnly(parsed, items.definitions)
            val recipes = parsed.recipes.filter { it.id !in parsed.displayOnlyRecipes }.flatMap { definition -> toBukkitRecipes(definition, items) }
            // A drop or recipe naming a missing custom item is left out; everything else still loads.
            for (entry in parsed.skipped) logger.warning("config.yml, drops/ or recipes/: $entry. Everything else still loads.")
            val vouchers = items.definitions.values.mapNotNull { d -> d.unlocksSkin?.let { d.id to it } }.toMap()
            val sources = dev.femitems.plugin.items.ItemSources.describe(parsed.recipes, parsed.mobRules, vouchers) { id ->
                items.definitions[id]?.let { definition ->
                    definition.name?.let { PlainTextComponentSerializer.plainText().serialize(CustomItemService.legacy(it)) } ?: definition.key
                }
            }
            LoadResult.Loaded(LoadedContent(parsed.mobRules, recipes, parsed.recipes.size, items, parsed.skipped, parsed.blockedLoot, parsed.effectsAffectPlayers, parsed.customItemsCountForAdvancements, sources, dev.femitems.plugin.items.RecipeLayout.byResult(parsed.recipes), spawners))
        } catch (exception: ContentPackException) {
            val line = ConfigParser.findErrorLine(exception, exception.file).takeIf { it > 0 }
            val detail = ConfigParser.conciseError(exception)
            val source = exception.file.toPath().let { dataFolder.toPath().relativize(it).toString().replace('\\', '/') }
            logger.warning("$source${if (line != null) " line $line" else ""}: $detail")
            LoadResult.Failure(line, detail, source)
        } catch (exception: Exception) {
            val line = ConfigParser.findErrorLine(exception, configFile).takeIf { it > 0 }
            val detail = ConfigParser.conciseError(exception)
            val location = if (line != null) "config.yml line $line" else "config.yml (line unavailable)"
            logger.warning("$location: $detail")
            LoadResult.Failure(line, detail)
        }
    }

    /**
     * A `display-only: true` item is never handed out, so a drop or a registered recipe that gives it would hand out
     * a fake copy. Its recipe must be `display-only: true` too (shown in /items, made by the other plugin).
     */
    private fun checkDisplayOnly(parsed: ParsedConfig, definitions: Map<String, CustomItemDefinition>) {
        fun displayOnly(id: String?) = id != null && definitions[id]?.displayOnly == true
        for (recipe in parsed.recipes) {
            if (recipe.id !in parsed.displayOnlyRecipes && displayOnly(recipe.result.customItem)) {
                throw IllegalArgumentException("recipes.${recipe.id} makes ${recipe.result.customItem}, which is display-only; add display-only: true to the recipe so it is only shown in /items")
            }
        }
        for (rule in parsed.mobRules) {
            for (drop in rule.drops) {
                if (displayOnly(drop.customItem)) {
                    throw IllegalArgumentException("mobs.${rule.id} drops ${drop.customItem}, which is display-only (another plugin makes the real item)")
                }
            }
        }
    }

    /** Must run on the global region thread (the main thread on Paper). */
    private fun applyContent(content: LoadedContent) {
        customItems.apply(content.items)
        mobRules = content.mobRules
        mobSpawners.apply(content.spawners)
        blockedLoot = content.blockedLoot
        perks.effectsAffectPlayers = content.effectsAffectPlayers
        setBonuses.effectsAffectPlayers = content.effectsAffectPlayers
        advancementGuard.customItemsCount = content.customItemsCountForAdvancements
        itemBrowser.sources = content.sources
        itemBrowser.recipes = content.recipesByResult
        val swap = replaceRegisteredRecipes(content.recipes)
        discoverRecipesForOnlinePlayers(swap.added)
        logger.info("Loaded ${content.mobRules.size} mob rules and ${content.definitionCount} recipes.")
        if (content.items.count > 0) {
            logger.info("Loaded ${content.items.count} custom items from ${content.items.packs.size} content pack(s).")
        }
    }

    private fun toBukkitRecipes(definition: RecipeDefinition, items: LoadedItems): List<LoadedRecipe> {
        val baseKey = definition.id.lowercase(Locale.ROOT)
        val result = createItemStack(definition.result, items)
        // Rebuild a recipe when its definition or any custom item it uses (ingredient or result) changes.
        val referenced = when (definition) {
            is ShapedRecipeDefinition -> definition.ingredients.values
            is ShapelessRecipeDefinition -> definition.ingredients
            is CookingRecipeDefinition -> listOf(definition.ingredient)
            is SmithingRecipeDefinition -> listOfNotNull(definition.template, definition.base, definition.addition)
        }.filterIsInstance<Ingredient.Custom>().map(Ingredient.Custom::id) + listOfNotNull(definition.result.customItem)
        val fingerprint = listOf(definition) + referenced.sorted().map { items.definitions[it] }
        fun choice(ingredient: Ingredient): RecipeChoice = when (ingredient) {
            is Ingredient.Vanilla -> RecipeChoice.MaterialChoice(ingredient.material)
            is Ingredient.Custom -> RecipeChoice.ExactChoice(items.templates.getValue(ingredient.id))
        }
        return when (definition) {
            is ShapedRecipeDefinition -> listOf(
                ShapedRecipe(NamespacedKey(this, baseKey), result).apply {
                    shape(*definition.shape.toTypedArray())
                    for ((symbol, ingredient) in definition.ingredients) setIngredient(symbol, choice(ingredient))
                },
            )

            is ShapelessRecipeDefinition -> listOf(
                ShapelessRecipe(NamespacedKey(this, baseKey), result).apply {
                    for (ingredient in definition.ingredients) addIngredient(choice(ingredient))
                },
            )

            is CookingRecipeDefinition -> definition.machines.map { machine ->
                val key = NamespacedKey(this, baseKey + machine.keySuffix)
                val input = choice(definition.ingredient)
                when (machine) {
                    CookingMachine.FURNACE -> FurnaceRecipe(key, result, input, definition.experience, definition.cookTime)
                    CookingMachine.BLAST_FURNACE -> BlastingRecipe(key, result, input, definition.experience, definition.cookTime)
                    CookingMachine.SMOKER -> SmokingRecipe(key, result, input, definition.experience, definition.cookTime)
                    CookingMachine.CAMPFIRE -> CampfireRecipe(key, result, input, definition.experience, definition.cookTime)
                }
            }

            // copyDataComponents: like the vanilla netherite upgrade, the base keeps its enchantments, damage,
            // trim and repair cost; the result's own components (model, name, stats, custom id) go on top.
            is SmithingRecipeDefinition -> listOf(
                SmithingTransformRecipe(
                    NamespacedKey(this, baseKey),
                    result,
                    definition.template?.let(::choice) ?: RecipeChoice.empty(),
                    // A custom base is matched by its material here and by its custom id in the smithing guard
                    // (CustomItemService.onPrepareSmithing): an exact-stack match would fail for an enchanted,
                    // damaged or renamed piece, which is exactly what players upgrade.
                    when (val base = definition.base) {
                        is Ingredient.Custom -> RecipeChoice.MaterialChoice(items.templates.getValue(base.id).type)
                        is Ingredient.Vanilla -> choice(base)
                    },
                    definition.addition?.let(::choice) ?: RecipeChoice.empty(),
                    true,
                ),
            )
        }.map { LoadedRecipe(definition, it, fingerprint) }
    }

    private fun createItemStack(definition: ItemDefinition, items: LoadedItems = customItems.current): ItemStack {
        definition.customItem?.let { id ->
            return items.templates.getValue(id).clone().apply { amount = definition.amount }
        }
        val item = ItemStack(definition.material, definition.amount)
        val hasMetaChanges = definition.name != null ||
            definition.lore.isNotEmpty() ||
            definition.unbreakable ||
            definition.enchants.isNotEmpty()
        if (hasMetaChanges) {
            val enchantmentRegistry = if (definition.enchants.isNotEmpty()) {
                RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT)
            } else {
                null
            }
            item.editMeta { meta ->
                if (definition.name != null) {
                    meta.displayName(parseLegacyComponent(definition.name))
                }
                if (definition.lore.isNotEmpty()) {
                    meta.lore(definition.lore.map(::parseLegacyComponent))
                }
                if (definition.unbreakable) {
                    meta.isUnbreakable = true
                }
                if (enchantmentRegistry != null) {
                    for ((enchantKey, level) in definition.enchants) {
                        val enchantment = enchantmentRegistry.get(enchantKey)
                            ?: throw IllegalArgumentException("Unknown enchantment: $enchantKey")
                        if (meta is EnchantmentStorageMeta) {
                            meta.addStoredEnchant(enchantment, level, true)
                        } else {
                            meta.addEnchant(enchantment, level, true)
                        }
                    }
                }
            }
        }
        return item
    }

    /** Recipe results and drops: `&` codes, or MiniMessage when the text has a tag (like custom items), never italic. */
    private fun parseLegacyComponent(text: String): Component = CustomItemService.legacy(text)

    /**
     * Swaps in [recipes] while touching the server's recipe manager as little as possible.
     *
     * On Paper/Folia 26.3 every recipe-manager change ends in `finalizeRecipeLoading()`, which calls
     * `PlayerList.reloadResources()`: for EVERY online player it re-reads their advancements from disk,
     * re-sends all advancements and tags, and re-sends the full recipe book. The single-recipe
     * `addRecipe`/`removeRecipe` calls do that once per recipe (their `resend` flag is ignored), which
     * made a reload with 8 recipes trigger 16 full resyncs. So:
     *  - only recipes whose definition actually changed are removed/re-added (unchanged reload = 0 resyncs);
     *  - removals and additions each go through one batch call (worst case = 2 resyncs).
     */
    private fun replaceRegisteredRecipes(recipes: List<LoadedRecipe>): RecipeSwap = synchronized(recipeLock) {
        val wanted = recipes.associateBy(LoadedRecipe::key)
        val toAdd = wanted.values.filter { registeredDefinitions[it.key] != it.fingerprint }

        val toRemove = LinkedHashSet<NamespacedKey>()
        for ((key, definition) in registeredDefinitions) {
            if (wanted[key]?.fingerprint != definition) {
                toRemove += key
            }
        }
        // A stray recipe already under one of our keys (e.g. left behind by an earlier plugin instance)
        // would make the batch add throw part-way through, so clear it in the same removal batch.
        for (entry in toAdd) {
            if (entry.key !in toRemove && Bukkit.getRecipe(entry.key) != null) {
                toRemove += entry.key
            }
        }

        if (toRemove.isNotEmpty()) {
            Bukkit.removeRecipes(toRemove)
            toRemove.forEach(registeredDefinitions::remove)
        }
        val added = LinkedHashSet<NamespacedKey>()
        if (toAdd.isNotEmpty()) {
            Bukkit.addRecipes(toAdd.map(LoadedRecipe::recipe))
            for (entry in toAdd) {
                if (Bukkit.getRecipe(entry.key) != null) {
                    registeredDefinitions[entry.key] = entry.fingerprint
                    added += entry.key
                }
            }
        }

        val snapshot = registeredDefinitions.keys.toSet()
        registeredRecipeKeys = snapshot
        customItems.smithingBases = recipes.mapNotNull { loaded ->
            val base = (loaded.definition as? SmithingRecipeDefinition)?.base as? Ingredient.Custom
            if (base != null && loaded.key in snapshot) loaded.key to base.id else null
        }.toMap()
        RecipeSwap(snapshot, added)
    }

    private fun removeRegisteredRecipes() = synchronized(recipeLock) {
        if (registeredDefinitions.isNotEmpty()) {
            // One batch call = one resync, instead of one full resync per recipe.
            Bukkit.removeRecipes(registeredDefinitions.keys.toList())
        }
        registeredDefinitions.clear()
        registeredRecipeKeys = emptySet()
        customItems.smithingBases = emptyMap()
    }

    private fun discoverRecipesForOnlinePlayers(keys: Set<NamespacedKey>) {
        if (keys.isEmpty()) return
        for (player in server.onlinePlayers) {
            player.scheduler.run(this, { _ ->
                player.discoverRecipes(keys)
            }, null)
        }
    }

    @EventHandler
    fun onPlayerJoin(event: PlayerJoinEvent) {
        val keys = registeredRecipeKeys
        if (keys.isNotEmpty()) {
            event.player.discoverRecipes(keys)
        }
    }

    /**
     * LOWEST: the drops are added before other plugins look at them, so FemMobs (LOW) can hand a boss's loot to its
     * top damage dealer before item-grabbing enchants (Telekinesis) give it all to the last hit.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onMobDeath(event: EntityDeathEvent) {
        val entity = event.entity
        val rules = mobRules
        val customNamePlain = entity.customName()?.let { PlainTextComponentSerializer.plainText().serialize(it) }

        // Tagged (custom mob) rules win; rules without a tag only cover ordinary mobs that no tagged rule matched.
        val matching = rules.filter { rule -> ConfigParser.matchesRule(rule, entity.type, customNamePlain, entity.scoreboardTags) }
        val chosen = matching.filter { it.entityTag != null }.ifEmpty { matching }
        val killer = entity.killer
        val allowed = chosen.filter { rule -> farmCheck(rule, entity, killer) == null }

        if (debugMobDeaths.get() && entity !is Player) {
            val blocked = (chosen - allowed.toSet()).map { "${it.id} (${farmCheck(it, entity, killer)})" }
            logger.info("Mob death debug: entity=${entity.type}, customName=$customNamePlain, matchingRules=${chosen.map(MobRule::id)}" +
                if (blocked.isEmpty()) "" else ", skipped=$blocked")
        }

        // blocked-loot: vanilla's only mob source of music discs is a creeper killed by a skeleton. Only creepers
        // are filtered, so an item a mob picked up (a player's own disc) is never deleted. Runs before this
        // plugin's own drops are added, so a configured drop of a blocked item still drops.
        val blocked = blockedLoot
        if (blocked.isNotEmpty() && entity.type == org.bukkit.entity.EntityType.CREEPER) {
            event.drops.removeIf { it.type in blocked }
        }

        // The player who gets the drops: FemMobs marks a boss's top damage dealer (it hands them the loot), else the killer.
        val receiver = entity.persistentDataContainer.get(LOOT_WINNER_KEY, PersistentDataType.STRING)
            ?.let { runCatching { java.util.UUID.fromString(it) }.getOrNull() } ?: killer?.uniqueId
        val drops = allowed.flatMap { rule ->
            val rolled = ConfigParser.rollDrops(listOf(rule), entity.type, customNamePlain, scoreboardTags = entity.scoreboardTags) { drop ->
                receiver != null && drop.customItem != null && !firstKills.has(receiver, drop.customItem)
            }
            // The hourly limit counts kills that actually gave this rule's drops, for the player who gets them.
            if (rolled.isNotEmpty() && rule.maxPerHour != null && receiver != null && !dropLimiter.tryTake(receiver, rule.id, rule.maxPerHour)) {
                emptyList()
            } else {
                rolled
            }
        }
        for (drop in drops) {
            if (drop.firstKill && receiver != null && drop.customItem != null) firstKills.mark(receiver, drop.customItem)
            val template = if (drop.customItem != null) {
                val item = customItems.create(drop.customItem) ?: continue
                if (drop.enchants.isNotEmpty()) addEnchants(item, drop.enchants)
                if (customItems.current.definitions[drop.customItem]?.announce == true) announceDrop(entity, item, receiver)
                item
            } else if (drop.randomEnchantment) {
                createRandomEnchantedBook(drop.name)
            } else {
                createItemStack(ItemDefinition(material = drop.material, amount = 1, name = drop.name, enchants = drop.enchants)).also { item ->
                    drop.potion?.let { potion ->
                        item.editMeta(org.bukkit.inventory.meta.PotionMeta::class.java) { it.basePotionType = org.bukkit.potion.PotionType.valueOf(potion) }
                    }
                }
            }
            for (stackSize in ConfigParser.splitIntoStacks(drop.amount, template.maxStackSize)) {
                event.drops.add(template.clone().apply { amount = stackSize })
            }
        }
    }

    private fun saveFirstKills() {
        runCatching { firstKills.save() }.onFailure { logger.warning("first-kills.yml could not be saved: ${it.message}") }
    }

    /** blocked-loot in structure chests (and chest minecarts), filled when first opened. */
    @EventHandler(ignoreCancelled = true)
    fun onLootGenerate(event: org.bukkit.event.world.LootGenerateEvent) {
        val blocked = blockedLoot
        if (blocked.isEmpty() || event.loot.none { it.type in blocked }) return
        event.setLoot(event.loot.filterNot { it.type in blocked })
    }

    /** blocked-loot from brushing suspicious sand or gravel (Paper fires BlockDropItemEvent for it). */
    @EventHandler(ignoreCancelled = true)
    fun onBrushDrop(event: org.bukkit.event.block.BlockDropItemEvent) {
        val blocked = blockedLoot
        if (blocked.isEmpty()) return
        if (event.blockState.type != Material.SUSPICIOUS_SAND && event.blockState.type != Material.SUSPICIOUS_GRAVEL) return
        event.items.removeIf { it.itemStack.type in blocked }
    }

    /** Why [rule] gives nothing for this death (a farm safeguard), or null when it applies. */
    private fun farmCheck(rule: MobRule, entity: org.bukkit.entity.LivingEntity, killer: Player?): String? {
        if (rule.playerKillOnly && killer == null) return "not killed by a player"
        if (rule.ignoreSpawners && entity.entitySpawnReason in SPAWNER_REASONS) return "from a spawner"
        if (rule.minPlayerDamage > 0.0) {
            val maxHealth = entity.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH)?.value ?: return null
            val dealt = entity.persistentDataContainer.get(playerDamageKey, PersistentDataType.DOUBLE) ?: 0.0
            if (dealt < rule.minPlayerDamage * maxHealth) return "players dealt ${"%.1f".format(dealt)} of ${"%.1f".format(maxHealth)} health"
        }
        return null
    }

    /**
     * Damage players dealt to a mob (melee or their projectiles), kept on the mob for [farmCheck]. Runs on the mob's
     * own thread (Folia: its region), as does its death.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPlayerDamagesMob(event: org.bukkit.event.entity.EntityDamageByEntityEvent) {
        val mob = event.entity as? org.bukkit.entity.LivingEntity ?: return
        if (mob is Player) return
        val attacker = event.damager
        val byPlayer = attacker is Player || (attacker as? org.bukkit.entity.Projectile)?.shooter is Player
        if (!byPlayer) return
        val dealt = minOf(event.finalDamage, mob.health)
        if (dealt <= 0.0) return
        val data = mob.persistentDataContainer
        data.set(playerDamageKey, PersistentDataType.DOUBLE, (data.get(playerDamageKey, PersistentDataType.DOUBLE) ?: 0.0) + dealt)
    }

    /**
     * `announce: true` items: tells the whole server who got it, and plays a sound for them. That's [receiver] (a
     * boss's top damage dealer, who FemMobs hands the loot to), else the killer.
     */
    private fun announceDrop(entity: org.bukkit.entity.LivingEntity, item: ItemStack, receiver: java.util.UUID?) {
        val mob = entity.customName() ?: Component.translatable(entity.type.translationKey())
        val killer = receiver?.let(server::getPlayer) ?: entity.killer
        // "[Name]" with the item on hover. Built here: ItemStack.displayName() is a translatable wrapper.
        val name = Component.text().append(Component.text("[")).append(item.effectiveName()).append(Component.text("]"))
            .hoverEvent(item.asHoverEvent()).build()
        val message = Messages.rareDrop(killer?.name, name, mob)
        // Sent to each player directly: on Folia, server.broadcast skipped players in other regions.
        for (player in server.onlinePlayers) player.sendMessage(message)
        server.consoleSender.sendMessage(message)
        killer?.scheduler?.run(this, {
            killer.playSound(killer.location, org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE, org.bukkit.SoundCategory.PLAYERS, 0.7f, 1.0f)
        }, null)
    }

    /** Adds [enchants] to [item] (as stored enchantments on enchanted books), on top of what it already has. */
    private fun addEnchants(item: ItemStack, enchants: Map<NamespacedKey, Int>) {
        val registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT)
        item.editMeta { meta ->
            for ((key, level) in enchants) {
                val enchantment = registry.get(key) ?: continue
                if (meta is EnchantmentStorageMeta) meta.addStoredEnchant(enchantment, level, true)
                else meta.addEnchant(enchantment, level, true)
            }
        }
    }

    private fun createRandomEnchantedBook(name: String?): ItemStack {
        val registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT)
        val enchantments = registry.stream().toList()
        require(enchantments.isNotEmpty()) { "No enchantments are available for random enchanted book drops" }
        val enchantment = enchantments.random()
        val level = (1..enchantment.maxLevel).random()
        val item = ItemStack(Material.ENCHANTED_BOOK)
        item.editMeta { meta ->
            if (meta is EnchantmentStorageMeta) {
                meta.addStoredEnchant(enchantment, level, true)
                if (name != null) meta.displayName(parseLegacyComponent(name))
            }
        }
        return item
    }

    /**
     * Drops [labels] from the command tree. Brigadier has no public removal, so this uses Paper's own
     * `removeCommand` when the server has it, otherwise the node's child maps. Anything unexpected only logs.
     */
    private fun removeRootCommands(root: com.mojang.brigadier.tree.CommandNode<*>, labels: Collection<String>) {
        if (labels.isEmpty()) return
        try {
            val paperRemove = runCatching { root.javaClass.getMethod("removeCommand", String::class.java) }.getOrNull()
            if (paperRemove != null) {
                labels.forEach { paperRemove.invoke(root, it) }
                return
            }
            for (field in listOf("children", "literals")) {
                val map = com.mojang.brigadier.tree.CommandNode::class.java.getDeclaredField(field).apply { isAccessible = true }.get(root)
                (map as? MutableMap<*, *>)?.let { m -> labels.forEach { m.remove(it) } }
            }
        } catch (exception: Exception) {
            logger.warning("Could not hide the namespaced commands (${labels.joinToString()}): $exception")
        }
    }

    companion object {
        const val ITEMS_PERMISSION = "femitems.items"

        /** Set by FemMobs on a dying boss: the UUID of the player with the most damage, who gets its loot. */
        val LOOT_WINNER_KEY = NamespacedKey("femmobs", "loot_winner")

        /** A permission that is on unless something sets it to false (not even registered still allows). */
        internal fun allowedUnlessDenied(isSet: Boolean, has: Boolean): Boolean = !isSet || has

        /** Spawns that farm-safe drop rules ignore by default (`ignore-spawners`). */
        private val SPAWNER_REASONS = setOf(
            org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.SPAWNER,
            org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.TRIAL_SPAWNER,
        )

        fun isFolia(): Boolean =
            ServerBuildInfo.buildInfo().isBrandCompatible(Key.key("papermc", "folia"))
    }
}
