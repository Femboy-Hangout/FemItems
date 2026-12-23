package dev.femitems.plugin.items

import dev.femitems.plugin.Messages
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect
import io.papermc.paper.datacomponent.item.TooltipDisplay
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import net.kyori.adventure.resource.ResourcePackInfo
import net.kyori.adventure.resource.ResourcePackRequest
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Keyed
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.attribute.AttributeModifier
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.FurnaceSmeltEvent
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.event.inventory.PrepareSmithingEvent
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.inventory.ShapelessRecipe
import org.bukkit.inventory.SmithingTransformRecipe
import org.bukkit.inventory.SmithingTrimRecipe
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.EquipmentSlotGroup
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ArmorMeta
import org.bukkit.inventory.meta.LeatherArmorMeta
import org.bukkit.inventory.meta.trim.ArmorTrim
import org.bukkit.Color
import org.bukkit.inventory.meta.Damageable
import org.bukkit.inventory.meta.Repairable
import org.bukkit.inventory.meta.EnchantmentStorageMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/** Everything loaded from `contents/`: definitions, ready-made item stacks, and the built resource pack. */
class LoadedItems(
    val packs: List<ContentPack>,
    val definitions: Map<String, CustomItemDefinition>,
    val templates: Map<String, ItemStack>,
    val resourcePack: BuiltResourcePack?,
    val settings: ResourcePackSettings,
    val included: IncludedFiles = IncludedFiles.EMPTY,
    /** The Bedrock pack + Geyser mappings built from the same content (null when there is nothing to build). */
    val bedrockPack: BuiltBedrockPack? = null,
) {
    val count: Int get() = definitions.size

    /** Armour set bonuses from every content pack. */
    val sets: List<SetBonusDefinition> = packs.flatMap(ContentPack::sets)
    /** The item browser's tab styles, in menu order (first listing of a name wins). */
    val categories: List<CategoryStyle> = packs.flatMap(ContentPack::categories).distinctBy { it.name.lowercase(java.util.Locale.ROOT) }

    /** `replaces:` looks, by material: the plain-text name and lore lines -> the custom item id they become. */
    val replacements: Map<Material, Map<List<String>, String>> = definitions.values
        .filter { it.replaces.isNotEmpty() }
        .groupBy(CustomItemDefinition::material)
        .mapValues { (_, items) ->
            items.flatMap { item -> item.replaces.map { look -> CustomItemService.plainLook(look) to item.id } }.toMap()
        }

    companion object {
        val EMPTY = LoadedItems(emptyList(), emptyMap(), emptyMap(), null, ResourcePackSettings())

        /**
         * Whether players online must be sent the pack again after loading [loaded] over [previous]: the pack or its
         * settings changed. That includes right after enabling ([previous] is [EMPTY]): after `plm reload FemItems`
         * the players still online would otherwise keep the old pack until they rejoin. On a normal startup nobody
         * is online yet, so it sends nothing.
         */
        fun packChanged(previous: LoadedItems, loaded: LoadedItems): Boolean =
            loaded.resourcePack?.sha1 != previous.resourcePack?.sha1 || loaded.settings != previous.settings
    }
}

/**
 * Custom items (ItemsAdder-style): loads content packs, builds item stacks with their own `item_model`,
 * hosts and sends the generated resource pack, and keeps custom items out of vanilla recipes.
 *
 * Threading: [load] is thread-agnostic (runs on the AsyncScheduler during reloads); [apply] runs on the global
 * region thread; packs are sent from each player's own thread.
 */
class CustomItemService(private val plugin: JavaPlugin) : Listener {
    val itemKey = NamespacedKey(plugin, "item")
    /** Fingerprint of the definition an item was built from; a different one means it is out of date. */
    private val versionKey = NamespacedKey(plugin, "item_version")
    /** The `name:` text it was built with, to tell an anvil rename apart from the default name. */
    private val baseNameKey = NamespacedKey(plugin, "item_base_name")
    /** A `personal: true` item's owner (UUID) and their name when it was bound (for the lore line). */
    private val ownerKey = NamespacedKey(plugin, "owner")
    private val ownerNameKey = NamespacedKey(plugin, "owner_name")
    /** The skin applied to a player's own item (a `skin: true` item id), and the lore line it added. */
    private val skinKey = NamespacedKey(plugin, "skin")
    private val skinLineKey = NamespacedKey(plugin, "skin_line")

    /** On an item wearing a player's selected skin ([SkinSelectionService]): not bound, comes off when it leaves them. */
    private val skinAutoKey = NamespacedKey(plugin, "skin_auto")
    private val packServer = PackServer(plugin.logger)

    @Volatile
    var current: LoadedItems = LoadedItems.EMPTY
        private set

    /**
     * FemItems smithing recipes whose base is a custom item -> that item's id. Those recipes take any item of
     * the base's material (so an enchanted or worn piece still fits), and [onPrepareSmithing] checks the id.
     */
    @Volatile
    var smithingBases: Map<NamespacedKey, String> = emptyMap()

    val contentsFolder: Path get() = plugin.dataFolder.toPath().resolve("contents")

    /** Loads content packs and builds item stacks plus the resource pack. Throws [ContentPackException]. */
    fun load(settings: ResourcePackSettings): LoadedItems {
        val packs = ContentPackLoader(
            contentsFolder, ::enchantmentExists, ::attributeExists, ::effectExists, ::particleExists,
            trimPatternExists = { RegistryAccess.registryAccess().getRegistry(RegistryKey.TRIM_PATTERN).get(it) != null },
            trimMaterialExists = { RegistryAccess.registryAccess().getRegistry(RegistryKey.TRIM_MATERIAL).get(it) != null },
        ).load()
        val definitions = LinkedHashMap<String, CustomItemDefinition>()
        for (pack in packs) {
            for (item in pack.items) definitions[item.id] = item
        }
        val templates = definitions.mapValues { (_, definition) -> build(definition) }
        val included = IncludedFiles.load(includeFolder)
        val resourcePack = if (packs.isNotEmpty() || included.files.isNotEmpty()) {
            ResourcePackBuilder.build(packs, extra = included)
        } else {
            null
        }
        // Always keep the current pack on disk: this is the file to upload for mode: external.
        Files.createDirectories(packFile.parent)
        if (resourcePack != null) Files.write(packFile, resourcePack.bytes) else Files.deleteIfExists(packFile)
        // The Bedrock side (for Geyser), from the same content: written next to the Java pack on every load.
        val bedrockPack = if (resourcePack != null) BedrockPackBuilder.build(packs, included) { plain(legacy(it)) } else null
        Files.createDirectories(bedrockFolder)
        if (bedrockPack != null) {
            Files.write(bedrockPackFile, bedrockPack.pack)
            Files.write(bedrockMappingsFile, bedrockPack.mappings)
        } else {
            Files.deleteIfExists(bedrockPackFile)
            Files.deleteIfExists(bedrockMappingsFile)
        }
        return LoadedItems(packs, definitions, templates, resourcePack, settings, included, bedrockPack)
    }

    /** Where the Bedrock pack and the Geyser mappings are written (copied to Geyser's `packs/` and `custom_mappings/`). */
    val bedrockFolder: Path get() = plugin.dataFolder.toPath().resolve("resourcepack").resolve("bedrock")
    val bedrockPackFile: Path get() = bedrockFolder.resolve("femitems.mcpack")
    val bedrockMappingsFile: Path get() = bedrockFolder.resolve("femitems-mappings.json")

    /** Raw pack files (music disc sounds, sounds.json, lang...) added to the built pack as-is. */
    val includeFolder: Path get() = plugin.dataFolder.toPath().resolve("resourcepack").resolve("include")

    /** The built pack, written on every load (upload this file for `mode: external`). */
    val packFile: Path get() = plugin.dataFolder.toPath().resolve("resourcepack").resolve("femitems-items.zip")

    @Volatile
    var externalStatus: ExternalPackStatus = ExternalPackStatus.NotConfigured
        private set

    /** Swaps in [loaded]; starts/stops the self-host server and re-sends a changed pack. Global region thread. */
    fun apply(loaded: LoadedItems) {
        val previous = current
        current = loaded
        registerSkinPermissions(loaded)
        val pack = loaded.resourcePack
        packServer.pack = pack
        if (pack != null && loaded.settings.mode == PackMode.SELF_HOST) {
            try {
                packServer.start(loaded.settings.selfHostPort)
            } catch (e: Exception) {
                plugin.logger.severe("Could not serve the resource pack on port ${loaded.settings.selfHostPort}: ${e.message}")
            }
        } else {
            packServer.stop()
        }
        if (pack != null) {
            val extra = loaded.included.files.size.takeIf { it > 0 }?.let { ", $it included files" }.orEmpty()
            plugin.logger.info("Built custom item resource pack (${loaded.count} items$extra, ${pack.size / 1024} KiB, sha1 ${pack.sha1}) at $packFile.")
        }
        val bedrock = loaded.bedrockPack
        if (bedrock != null && bedrock.sha1 != previous.bedrockPack?.sha1) {
            val records = bedrock.records.takeIf { it.isNotEmpty() }?.let { ", ${it.size} disc songs" }.orEmpty()
            plugin.logger.info(
                "Built Bedrock pack for Geyser (${bedrock.mapped.size} item icons$records, ${bedrock.pack.size / 1024} KiB) at $bedrockFolder. " +
                    "Copy femitems.mcpack to Geyser's packs/ and femitems-mappings.json to its custom_mappings/ (takes effect when Geyser restarts).",
            )
            if (bedrock.skipped.isNotEmpty()) {
                plugin.logger.info(
                    "Kept their vanilla look on Bedrock: " +
                        bedrock.skipped.entries.groupBy({ it.value }, { it.key }).entries.joinToString("; ") { (reason, ids) -> "${ids.size} ($reason)" },
                )
            }
        }
        if (loaded.included.ignored.isNotEmpty()) {
            plugin.logger.warning(
                "Ignored files in resourcepack/include (only an assets/ folder is used): ${loaded.included.ignored.joinToString(", ")}",
            )
        }
        if (loaded.settings.mode == PackMode.EXTERNAL) {
            // Until checkExternalPack verifies the link for this exact pack, nothing is sent.
            val verified = externalStatus as? ExternalPackStatus.Verified
            if (verified == null || verified.sha1 != pack?.sha1 || verified.url != loaded.settings.url) {
                externalStatus = ExternalPackStatus.Checking
            }
        } else {
            externalStatus = ExternalPackStatus.NotConfigured
            if (LoadedItems.packChanged(previous, loaded)) sendToOnlinePlayers()
        }
    }

    /**
     * mode: external — downloads the configured link on the AsyncScheduler and compares it with the built pack.
     * Players only get the link once it matches; [report] receives the outcome (e.g. the reloading admin).
     */
    fun checkExternalPack(report: (Component) -> Unit, retry: Boolean = true) {
        val loaded = current
        val pack = loaded.resourcePack
        if (loaded.settings.mode != PackMode.EXTERNAL || pack == null) return
        if (loaded.settings.url.isBlank()) {
            externalStatus = ExternalPackStatus.NotConfigured
            plugin.logger.warning("Custom item textures are not sent yet: upload $packFile (e.g. to mc-packs.net) and set resource-pack.url.")
            report(Messages.packStatus(externalStatus, packFile.fileName.toString()))
            return
        }
        externalStatus = ExternalPackStatus.Checking
        plugin.server.asyncScheduler.runNow(plugin) { _ ->
            val status = ExternalPackVerifier.verify(loaded.settings.url, pack.sha1)
            if (current !== loaded) return@runNow // a newer reload superseded this check
            val wasVerified = externalStatus is ExternalPackStatus.Verified
            externalStatus = status
            when (status) {
                is ExternalPackStatus.Verified -> plugin.logger.info("Uploaded resource pack verified at ${status.url}.")
                is ExternalPackStatus.Outdated -> plugin.logger.warning(
                    "The pack at ${status.url} is outdated (sha1 ${status.remoteSha1}, expected ${pack.sha1}); " +
                        "upload the new $packFile and update resource-pack.url. Players are not sent the old link.",
                )
                is ExternalPackStatus.Unreachable -> {
                    plugin.logger.warning("Could not download the pack from ${status.url}: ${status.reason}.")
                    // One more try: a link that only stalled once shouldn't leave players without the pack.
                    if (retry && plugin.isEnabled) {
                        plugin.logger.info("Checking the pack again in 30 seconds.")
                        plugin.server.asyncScheduler.runDelayed(plugin, { _ ->
                            if (current === loaded) checkExternalPack(report, retry = false)
                        }, 30, java.util.concurrent.TimeUnit.SECONDS)
                    }
                }
                else -> Unit
            }
            report(Messages.packStatus(status, packFile.fileName.toString()))
            if (status is ExternalPackStatus.Verified && !wasVerified) sendToOnlinePlayers()
        }
    }

    private fun sendToOnlinePlayers() {
        for (player in plugin.server.onlinePlayers) {
            player.scheduler.run(plugin, { sendPack(player) }, null)
        }
    }

    fun shutdown() {
        packServer.stop()
    }

    fun create(id: String, amount: Int = 1): ItemStack? =
        current.templates[id.lowercase()]?.clone()?.also { it.amount = amount }

    fun idOf(item: ItemStack?): String? =
        if (item == null || item.isEmpty) null else item.persistentDataContainer.get(itemKey, PersistentDataType.STRING)

    /** A `personal: true` custom item (bound or not yet), or any item wearing a skin put on with `skin apply`. */
    fun isPersonal(item: ItemStack?): Boolean =
        idOf(item)?.let { current.definitions[it]?.personal } == true || (skinOf(item) != null && !isAutoSkin(item))

    /** Whether [item] wears a selected skin ([SkinSelectionService]), which follows the player and isn't bound. */
    fun isAutoSkin(item: ItemStack?): Boolean =
        item != null && !item.isEmpty && item.persistentDataContainer.has(skinAutoKey, PersistentDataType.BYTE)

    /** Every loaded `skin: true` item, in items.yml order. */
    fun skins(): List<CustomItemDefinition> = current.definitions.values.filter(CustomItemDefinition::skin)

    /** Whether [player] may wear skin [skinId] (has its permission; ops do by default). */
    fun canUseSkin(player: Player, skinId: String): Boolean =
        skins().firstOrNull { it.id == skinId.lowercase() }?.let { player.hasPermission(it.skinPermission) } == true

    /** Skin permission nodes registered with the server, so permission plugins list them. */
    private var skinPermissions: Set<String> = emptySet()

    /** Registers each skin's permission (default: ops) and drops the ones of removed skins. Global region thread. */
    private fun registerSkinPermissions(loaded: LoadedItems) {
        val manager = plugin.server.pluginManager
        val wanted = loaded.definitions.values.filter(CustomItemDefinition::skin).associateBy(CustomItemDefinition::skinPermission)
        for (node in skinPermissions - wanted.keys) manager.getPermission(node)?.let(manager::removePermission)
        for ((node, skin) in wanted) {
            if (manager.getPermission(node) == null) {
                manager.addPermission(org.bukkit.permissions.Permission(node, "Wear the ${skin.id} skin (FemItems)", org.bukkit.permissions.PermissionDefault.OP))
            }
        }
        skinPermissions = wanted.keys
    }

    /** The skin id on [item], or null. */
    fun skinOf(item: ItemStack?): String? =
        if (item == null || item.isEmpty) null else item.persistentDataContainer.get(skinKey, PersistentDataType.STRING)

    enum class SkinResult { APPLIED, UNKNOWN_SKIN, WRONG_ITEM, LOCKED }

    /**
     * Puts skin [skinId] on [item] (in place): its model and worn look, a "Skin: name" lore line, and binds the item
     * to [player] while it wears the skin (it can't be dropped or handed over; see [PersonalItemGuard]). Enchants,
     * durability and name stay. Replaces any skin already on it. Call on the player's thread.
     */
    fun applySkin(item: ItemStack, skinId: String, player: Player, auto: Boolean = false): SkinResult {
        val id = skinId.lowercase()
        val definition = current.definitions[id]?.takeIf(CustomItemDefinition::skin) ?: return SkinResult.UNKNOWN_SKIN
        if (!player.hasPermission(definition.skinPermission)) return SkinResult.LOCKED
        val template = current.templates[id] ?: return SkinResult.UNKNOWN_SKIN
        if (item.isEmpty || item.type != definition.material || idOf(item) == id) return SkinResult.WRONG_ITEM
        removeSkin(item)
        template.getData(DataComponentTypes.ITEM_MODEL)?.let { item.setData(DataComponentTypes.ITEM_MODEL, it) }
        template.getData(DataComponentTypes.EQUIPPABLE)?.let { item.setData(DataComponentTypes.EQUIPPABLE, it) }
        val line = Messages.skinLore(template.effectiveName())
        item.editMeta { meta ->
            val data = meta.persistentDataContainer
            data.set(skinKey, PersistentDataType.STRING, id)
            data.set(skinLineKey, PersistentDataType.STRING, plain(line))
            if (auto) {
                // A selected skin follows the player instead: the item stays free and loses the skin when it leaves them.
                data.set(skinAutoKey, PersistentDataType.BYTE, 1)
            } else {
                data.set(ownerKey, PersistentDataType.STRING, player.uniqueId.toString())
                data.set(ownerNameKey, PersistentDataType.STRING, player.name)
            }
            meta.lore((meta.lore() ?: emptyList()) + line)
        }
        return SkinResult.APPLIED
    }

    /** Takes the skin off [item] (in place): its own look comes back and it is no longer bound. @return false if it had none */
    fun removeSkin(item: ItemStack): Boolean {
        if (skinOf(item) == null) return false
        val ownTemplate = idOf(item)?.let { current.templates[it] }
        for (type in listOf(DataComponentTypes.ITEM_MODEL, DataComponentTypes.EQUIPPABLE)) {
            @Suppress("UNCHECKED_CAST")
            val own = ownTemplate?.getData(type as io.papermc.paper.datacomponent.DataComponentType.Valued<Any>)
            if (own != null) {
                @Suppress("UNCHECKED_CAST")
                item.setData(type as io.papermc.paper.datacomponent.DataComponentType.Valued<Any>, own)
            } else {
                item.resetData(type)
            }
        }
        item.editMeta { meta ->
            val data = meta.persistentDataContainer
            val line = data.get(skinLineKey, PersistentDataType.STRING)
            meta.lore(meta.lore()?.filterNot { line != null && plain(it) == line }?.takeIf(List<Component>::isNotEmpty))
            data.remove(skinKey)
            data.remove(skinLineKey)
            val auto = data.has(skinAutoKey, PersistentDataType.BYTE)
            data.remove(skinAutoKey)
            // A personal custom item stays bound to its owner; a skinned plain item is free again.
            if (!auto && (ownTemplate == null || current.definitions[idOf(item)]?.personal != true)) {
                data.remove(ownerKey)
                data.remove(ownerNameKey)
            }
        }
        return true
    }

    /**
     * Skins that no longer exist (removed from items.yml) come off, so nothing shows a missing model, and so do
     * skins [player] lost the permission for (an expired rank or a refunded cosmetic).
     */
    fun dropUnknownSkins(inventory: org.bukkit.inventory.Inventory, player: Player) {
        val skins = current.definitions.filterValues(CustomItemDefinition::skin)
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot) ?: continue
            val skin = skinOf(item) ?: continue
            val definition = skins[skin]
            if ((definition == null || !player.hasPermission(definition.skinPermission)) && removeSkin(item)) inventory.setItem(slot, item)
        }
    }

    /**
     * The item a skin goes on (or comes off): the worn chestplate slot, then the main hand, then the off hand,
     * whichever is of [material] (any material when null, for removing: the first one wearing a skin).
     */
    fun skinTarget(player: Player, material: Material?): Pair<EquipmentSlot, ItemStack>? {
        val equipment = player.equipment
        for (slot in listOf(EquipmentSlot.CHEST, EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)) {
            val item = equipment.getItem(slot)
            if (item.isEmpty) continue
            if (if (material == null) skinOf(item) != null else item.type == material) return slot to item
        }
        return null
    }

    /** Who a personal item is bound to; null when it isn't bound (yet) or isn't personal. */
    fun ownerOf(item: ItemStack?): java.util.UUID? {
        if (item == null || item.isEmpty) return null
        val raw = item.persistentDataContainer.get(ownerKey, PersistentDataType.STRING) ?: return null
        return runCatching { java.util.UUID.fromString(raw) }.getOrNull()
    }

    /** Binds an unbound personal [item] to [player] (in place) and adds the "Personal: name" lore line. @return true if it changed */
    fun bind(item: ItemStack?, player: Player): Boolean {
        if (!isPersonal(item) || ownerOf(item) != null) return false
        item!!.editMeta { meta ->
            meta.persistentDataContainer.set(ownerKey, PersistentDataType.STRING, player.uniqueId.toString())
            meta.persistentDataContainer.set(ownerNameKey, PersistentDataType.STRING, player.name)
            meta.lore((meta.lore() ?: emptyList()) + Messages.personalLore(player.name))
        }
        return true
    }

    /** Binds every unbound personal item in [inventory] to [player]. Call on the player's thread. */
    fun bindAll(inventory: org.bukkit.inventory.Inventory, player: Player) {
        for (slot in 0 until inventory.size) {
            val item = inventory.getItem(slot) ?: continue
            if (bind(item, player)) inventory.setItem(slot, item)
        }
    }

    /** Sends the custom item pack to [player] (call on the player's thread). */
    fun sendPack(player: Player) {
        val loaded = current
        val pack = loaded.resourcePack ?: return
        val url = when (loaded.settings.mode) {
            PackMode.OFF -> return
            PackMode.SELF_HOST -> if (packServer.running) loaded.settings.selfHostUrlFor(pack, player.virtualHost?.hostString) else return
            // Only a link verified to serve exactly this pack is ever sent.
            PackMode.EXTERNAL -> (externalStatus as? ExternalPackStatus.Verified)?.takeIf { it.sha1 == pack.sha1 }?.url ?: return
        }
        val info = ResourcePackInfo.resourcePackInfo(PACK_ID, URI.create(url), pack.sha1)
        player.sendResourcePacks(
            ResourcePackRequest.resourcePackRequest()
                .packs(info)
                .required(loaded.settings.required)
                .prompt(legacy(loaded.settings.prompt))
                .replace(false),
        )
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        sendPack(event.player)
    }

    /**
     * Custom items keep their base material, so stop them from working in vanilla recipes for that material, and in
     * FemItems recipes except where the recipe asks for that custom item (a recipe wanting a plain bow must not eat
     * a Soulpiercer).
     */
    @EventHandler(priority = EventPriority.HIGH)
    fun onPrepareCraft(event: PrepareItemCraftEvent) {
        val recipe = event.recipe ?: return
        val allowed: Set<String> = if ((recipe as? Keyed)?.key?.namespace == plugin.name.lowercase()) {
            val choices = when (recipe) {
                is ShapedRecipe -> recipe.choiceMap.values.filterNotNull()
                is ShapelessRecipe -> recipe.choiceList
                else -> return
            }
            choices.filterIsInstance<RecipeChoice.ExactChoice>().flatMap { it.choices }.mapNotNull(::idOf).toSet()
        } else {
            emptySet()
        }
        if (event.inventory.matrix.any { item -> idOf(item)?.let { it !in allowed } == true }) event.inventory.result = null
    }

    /**
     * Smithing: a vanilla upgrade must not turn a custom diamond item into netherite while it keeps its custom id,
     * and a FemItems recipe whose slot takes a plain vanilla item must not take a custom item made of it (e.g. one
     * Reinforced piece upgraded again). Trimming custom armour stays allowed.
     */
    @EventHandler(priority = EventPriority.HIGH)
    fun onPrepareSmithing(event: PrepareSmithingEvent) {
        val inventory = event.inventory
        val recipe = inventory.recipe ?: return
        val template = inventory.inputTemplate
        val base = inventory.inputEquipment
        val addition = inventory.inputMineral
        val blocked = when {
            (recipe as? Keyed)?.key?.namespace == plugin.name.lowercase() -> {
                val transform = recipe as? SmithingTransformRecipe ?: return
                val baseId = smithingBases[transform.key]
                val wrongBase = if (baseId != null) idOf(base) != baseId else idOf(base) != null
                wrongBase || listOf(transform.template to template, transform.addition to addition)
                    .any { (choice, item) -> choice is RecipeChoice.MaterialChoice && idOf(item) != null }
            }
            // Trimming custom armour is fine, unless the item comes with a fixed trim (a set's look).
            recipe is SmithingTrimRecipe -> idOf(template) != null || idOf(addition) != null ||
                idOf(base)?.let { current.definitions[it]?.trim } != null
            else -> listOf(template, base, addition).any { idOf(it) != null }
        }
        if (blocked) event.result = null
    }

    @EventHandler(ignoreCancelled = true)
    fun onSmelt(event: FurnaceSmeltEvent) {
        if (event.recipe?.key?.namespace == plugin.name.lowercase()) return
        if (idOf(event.source) != null) event.isCancelled = true
    }

    private fun build(definition: CustomItemDefinition): ItemStack {
        val item = ItemStack(definition.material)
        item.editMeta { meta ->
            if (definition.hasOwnModel) meta.itemModel = NamespacedKey(definition.namespace, definition.key)
            meta.persistentDataContainer.set(itemKey, PersistentDataType.STRING, definition.id)
            meta.persistentDataContainer.set(versionKey, PersistentDataType.STRING, fingerprint(definition))
            meta.persistentDataContainer.set(baseNameKey, PersistentDataType.STRING, definition.name.orEmpty())
            definition.name?.let { meta.displayName(legacy(it)) }
            if (definition.lore.isNotEmpty()) meta.lore(definition.lore.map(::legacy))
            if (definition.unbreakable) meta.isUnbreakable = true
            definition.maxStackSize?.let { meta.setMaxStackSize(it) }
            if (definition.maxDurability != null && meta is Damageable) meta.setMaxDamage(definition.maxDurability)
            if (definition.enchants.isNotEmpty()) {
                val registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT)
                for ((key, level) in definition.enchants) {
                    val enchantment = registry.get(key) ?: continue
                    if (meta is EnchantmentStorageMeta) meta.addStoredEnchant(enchantment, level, true)
                    else meta.addEnchant(enchantment, level, true)
                }
            }
            val equipment = definition.equipment
            val slot = definition.armorSlot
            definition.trim?.let { spec ->
                val registries = RegistryAccess.registryAccess()
                val trimMaterial = registries.getRegistry(RegistryKey.TRIM_MATERIAL).get(spec.material)
                val trimPattern = registries.getRegistry(RegistryKey.TRIM_PATTERN).get(spec.pattern)
                if (meta is ArmorMeta && trimMaterial != null && trimPattern != null) meta.trim = ArmorTrim(trimMaterial, trimPattern)
            }
            definition.dyeColor?.let { rgb -> if (meta is LeatherArmorMeta) meta.setColor(Color.fromRGB(rgb)) }
            if (definition.glow) meta.setEnchantmentGlintOverride(true)
            if (definition.priorWork > 0 && meta is Repairable) meta.repairCost = (1 shl definition.priorWork) - 1
            if (equipment != null && slot != null) {
                val equippable = meta.equippable
                equippable.slot = equipmentSlot(slot)
                equippable.model = NamespacedKey.fromString(equipment)
                meta.setEquippable(equippable)
            }
        }
        if (definition.equipment != null && definition.armorSlot != null) {
            // A new equippable component plays the generic "Gear equips" sound; use the equipment's own sound,
            // else the base material's (a netherite chestplate clanks like netherite).
            // Through EquipSounds: the sound is a Key on Paper 26.3 and an org.bukkit.Sound on 26.4+.
            val sound: net.kyori.adventure.key.Key? = definition.equipSound?.let(NamespacedKey::fromString)
                ?: definition.material.getDefaultData(DataComponentTypes.EQUIPPABLE)?.let(EquipSounds::of)
            val equippable = item.getData(DataComponentTypes.EQUIPPABLE)
            if (sound != null && equippable != null) {
                item.setData(DataComponentTypes.EQUIPPABLE, EquipSounds.set(equippable.toBuilder(), sound).build())
            }
        }
        // consume-effects: what eating it gives replaces the base food's own effects (an enchanted golden apple's).
        definition.consumeEffects?.let { specs ->
            val registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT)
            val effects = specs.mapNotNull { spec ->
                registry.get(spec.effect)?.let { org.bukkit.potion.PotionEffect(it, (spec.durationSeconds * 20).toInt().coerceAtLeast(1), spec.level - 1) }
            }
            val consumable = item.getData(DataComponentTypes.CONSUMABLE)
            if (consumable != null) {
                item.setData(DataComponentTypes.CONSUMABLE, consumable.toBuilder().effects(listOf(ConsumeEffect.applyStatusEffects(effects, 1f))).build())
            }
        }
        // repair-with: the anvil no longer takes the material's own repair item (AnvilRepairService does the repair).
        if (definition.repairWith != null) item.unsetData(DataComponentTypes.REPAIRABLE)
        // jukebox-playable: false keeps a music disc's look but no jukebox (vanilla or FemItems') can play it.
        if (!definition.jukeboxPlayable) item.unsetData(DataComponentTypes.JUKEBOX_PLAYABLE)
        applyAttributes(item, definition)
        if (definition.hideAttributes) {
            item.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay().addHiddenComponents(DataComponentTypes.ATTRIBUTE_MODIFIERS).build())
        }
        return item
    }

    /**
     * Starts from the base item's own modifiers (a diamond sword's 7 damage / 1.6 speed, a helmet's armour),
     * replaces those whose attribute has a headline stat, then adds the extra `attributes` on top.
     * Uses the data component directly: ItemMeta modifiers would silently drop every default.
     */
    @Suppress("UnstableApiUsage")
    private fun applyAttributes(item: ItemStack, definition: CustomItemDefinition) {
        if (definition.stats.isEmpty() && definition.attributes.isEmpty()) return
        val registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE)
        val naturalGroup = definition.armorSlot?.let(::slotGroup) ?: EquipmentSlotGroup.MAINHAND
        val defaults = item.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS)?.modifiers().orEmpty()
        val statAttributes = definition.stats.keys.mapNotNull { registry.get(NamespacedKey.minecraft(it.attribute)) }.toSet()
        val builder = ItemAttributeModifiers.itemAttributes()
        for (entry in defaults) {
            if (entry.attribute() !in statAttributes) builder.addModifier(entry.attribute(), entry.modifier(), entry.group, entry.display())
        }
        for ((stat, value) in definition.stats) {
            val attribute = registry.get(NamespacedKey.minecraft(stat.attribute)) ?: continue
            val original = defaults.firstOrNull { it.attribute() == attribute }
            // Vanilla's own ids make the tooltip show the total ("12 Attack Damage") like a normal weapon.
            val key = when (stat) {
                ItemStat.ATTACK_DAMAGE -> NamespacedKey.minecraft("base_attack_damage")
                ItemStat.ATTACK_SPEED -> NamespacedKey.minecraft("base_attack_speed")
                else -> original?.modifier()?.key ?: NamespacedKey(plugin, "${definition.namespace}.${definition.key}.${stat.attribute}")
            }
            val group = original?.group ?: naturalGroup
            builder.addModifier(attribute, AttributeModifier(key, stat.modifierAmount(value), AttributeModifier.Operation.ADD_NUMBER, group), group)
        }
        for (spec in definition.attributes) {
            val attribute = registry.get(spec.attribute) ?: continue
            val group = spec.slot?.let(EquipmentSlotGroup::getByName) ?: naturalGroup
            val modifierKey = NamespacedKey(plugin, "${definition.namespace}.${definition.key}.${spec.attribute.key}")
            builder.addModifier(attribute, AttributeModifier(modifierKey, spec.amount, operation(spec.operation), group), group)
        }
        item.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, builder.build())
    }

    /**
     * The up-to-date version of a custom item someone already has, after items.yml changed: the current stats,
     * name, lore and ability, keeping what belongs to that copy (amount, enchantments added to it, wear, anvil
     * cost, armour trim, an anvil rename, other plugins' data). Null when [old] is current or not a custom item.
     */
    fun refreshed(old: ItemStack?): ItemStack? {
        val id = idOf(old) ?: return replaced(old)
        old!!
        val loaded = current
        val definition = loaded.definitions[id] ?: return null
        val template = loaded.templates[id] ?: return null
        val oldData = old.persistentDataContainer
        if (oldData.get(versionKey, PersistentDataType.STRING) == fingerprint(definition)) return null
        val fresh = template.clone()
        fresh.amount = old.amount
        val oldMeta = old.itemMeta
        fresh.editMeta { meta ->
            for ((enchantment, level) in oldMeta.enchants) {
                if (meta.getEnchantLevel(enchantment) < level) meta.addEnchant(enchantment, level, true)
            }
            if (oldMeta is EnchantmentStorageMeta && meta is EnchantmentStorageMeta) {
                for ((enchantment, level) in oldMeta.storedEnchants) {
                    if (meta.getStoredEnchantLevel(enchantment) < level) meta.addStoredEnchant(enchantment, level, true)
                }
            }
            if (oldMeta is Damageable && meta is Damageable && oldMeta.hasDamage()) {
                val max = if (meta.hasMaxDamage()) meta.maxDamage else fresh.type.maxDurability.toInt()
                meta.damage = if (max > 0) oldMeta.damage.coerceAtMost(max - 1) else oldMeta.damage
            }
            if (oldMeta is Repairable && meta is Repairable && oldMeta.hasRepairCost()) meta.repairCost = oldMeta.repairCost
            if (oldMeta is ArmorMeta && meta is ArmorMeta && oldMeta.hasTrim()) meta.trim = oldMeta.trim
            val oldName = oldMeta.displayName()
            val oldBase = oldData.get(baseNameKey, PersistentDataType.STRING)
            if (oldName != null && oldBase != null && plain(oldName) != plain(legacy(oldBase))) meta.displayName(oldName)
            // Other plugins' data stays; FemItems' own keys come from the template.
            oldData.copyTo(meta.persistentDataContainer, false)
            // A bound personal item keeps its owner line under the fresh lore.
            if (oldData.has(ownerKey, PersistentDataType.STRING) && !oldData.has(skinKey, PersistentDataType.STRING)) {
                oldData.get(ownerNameKey, PersistentDataType.STRING)?.let { meta.lore((meta.lore() ?: emptyList()) + Messages.personalLore(it)) }
            }
        }
        // A skin on a custom item survives the refresh: its look and its lore line come back.
        oldData.get(skinKey, PersistentDataType.STRING)?.let { skin ->
            old.getData(DataComponentTypes.ITEM_MODEL)?.let { fresh.setData(DataComponentTypes.ITEM_MODEL, it) }
            old.getData(DataComponentTypes.EQUIPPABLE)?.let { fresh.setData(DataComponentTypes.EQUIPPABLE, it) }
            loaded.templates[skin]?.let { skinTemplate ->
                fresh.editMeta { meta -> meta.lore((meta.lore() ?: emptyList()) + Messages.skinLore(skinTemplate.effectiveName())) }
            }
        }
        return fresh
    }

    /**
     * A plain item that reads exactly like an item's `replaces:` look (name and lore, colours ignored) becomes that
     * custom item. It keeps its amount, wear and anvil cost, and the stronger of its own and the custom item's level
     * for each enchantment. Null when [old] matches no look.
     */
    private fun replaced(old: ItemStack?): ItemStack? {
        if (old == null || old.isEmpty) return null
        val looks = current.replacements[old.type] ?: return null
        if (!old.hasItemMeta()) return null
        val oldMeta = old.itemMeta
        val name = oldMeta.displayName() ?: return null
        val lore = oldMeta.lore()?.takeIf(List<Component>::isNotEmpty) ?: return null
        val id = looks[listOf(plain(name)) + lore.map(::plain)] ?: return null
        val fresh = create(id, old.amount) ?: return null
        fresh.editMeta { meta ->
            for ((enchantment, level) in oldMeta.enchants) {
                if (meta.getEnchantLevel(enchantment) < level) meta.addEnchant(enchantment, level, true)
            }
            if (oldMeta is Damageable && meta is Damageable && oldMeta.hasDamage()) {
                val max = if (meta.hasMaxDamage()) meta.maxDamage else fresh.type.maxDurability.toInt()
                meta.damage = if (max > 0) oldMeta.damage.coerceAtMost(max - 1) else oldMeta.damage
            }
            if (oldMeta is Repairable && meta is Repairable && oldMeta.hasRepairCost() && oldMeta.repairCost > meta.repairCost) {
                meta.repairCost = oldMeta.repairCost
            }
            old.persistentDataContainer.copyTo(meta.persistentDataContainer, false)
        }
        return fresh
    }

    /** Replaces every out-of-date custom item in [inventory]. Call on the thread that owns it. @return how many */
    fun refreshAll(inventory: org.bukkit.inventory.Inventory): Int {
        var count = 0
        for (slot in 0 until inventory.size) {
            val fresh = refreshedDeep(inventory.getItem(slot)) ?: continue
            inventory.setItem(slot, fresh)
            count++
        }
        return count
    }

    /**
     * [refreshed], plus the custom items inside a shulker box or bundle, and inside the bundles in those (bundles
     * can be nested; a shulker box can't go in either), so a stored copy updates without being taken out first.
     * Null when nothing changed.
     */
    fun refreshedDeep(old: ItemStack?, depth: Int = 0): ItemStack? {
        refreshed(old)?.let { return it }
        if (old == null || old.isEmpty || depth > MAX_NESTING) return null
        if (org.bukkit.Tag.SHULKER_BOXES.isTagged(old.type)) {
            val meta = old.itemMeta as? org.bukkit.inventory.meta.BlockStateMeta ?: return null
            if (!meta.hasBlockState()) return null
            val box = meta.blockState as? org.bukkit.block.ShulkerBox ?: return null
            val contents = box.snapshotInventory
            var changed = false
            for (slot in 0 until contents.size) {
                val fresh = refreshedDeep(contents.getItem(slot), depth + 1) ?: continue
                contents.setItem(slot, fresh)
                changed = true
            }
            if (!changed) return null
            meta.blockState = box
            return old.clone().apply { itemMeta = meta }
        }
        if (old.type.name.endsWith("BUNDLE")) {
            val meta = old.itemMeta as? org.bukkit.inventory.meta.BundleMeta ?: return null
            if (!meta.hasItems()) return null
            var changed = false
            val contents = meta.items.map { item -> refreshedDeep(item, depth + 1)?.also { changed = true } ?: item }
            if (!changed) return null
            meta.setItems(contents)
            return old.clone().apply { itemMeta = meta }
        }
        return null
    }

    private fun enchantmentExists(key: NamespacedKey): Boolean =
        RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(key) != null

    private fun effectExists(key: NamespacedKey): Boolean =
        RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT).get(key) != null

    private fun particleExists(name: String): Boolean =
        ParticleNames.of(name)?.let(ParticleNames::usable) ?: false

    private fun attributeExists(key: NamespacedKey): Boolean =
        RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE).get(key) != null

    companion object {
        /** How many containers deep [refreshedDeep] looks (a bundle in a bundle in a bundle...). */
        private const val MAX_NESTING = 8

        /** Stable id: a re-sent pack replaces the previous FemItems pack on the client instead of stacking. */
        val PACK_ID: UUID = UUID.nameUUIDFromBytes("femitems:custom-items".toByteArray())

        private val MINI_TAG = Regex("""<[a-z#!/][^<>]*>""")

        /**
         * Item names, lore and ability texts: MiniMessage when they contain a tag (`<gradient:#f0f:#0ff>`, `<bold>`),
         * otherwise `&` colour codes. Not italic unless asked for, like vanilla custom names.
         */
        fun legacy(text: String): Component {
            val component = if (MINI_TAG.containsMatchIn(text)) MiniMessage.miniMessage().deserialize(text)
            else LegacyComponentSerializer.legacyAmpersand().deserialize(text)
            return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)
        }

        private fun plain(component: Component): String = PlainTextComponentSerializer.plainText().serialize(component)

        /** A `replaces:` look as plain text: the name, then each lore line. */
        fun plainLook(look: ReplacedLook): List<String> = listOf(plain(legacy(look.name))) + look.lore.map { plain(legacy(it)) }

        /** Stable across restarts (enum names, not identity hashes): changes whenever the definition does. */
        fun fingerprint(definition: CustomItemDefinition): String = Integer.toHexString("$BUILD_REVISION/$definition".hashCode())

        /** Bump when [build] makes different stacks from the same definition, so existing copies get refreshed. */
        private const val BUILD_REVISION = 2 // 2: armour plays its equip sound (2.15.0)

        private fun equipmentSlot(slot: ArmorSlot): EquipmentSlot = when (slot) {
            ArmorSlot.HEAD -> EquipmentSlot.HEAD
            ArmorSlot.CHEST -> EquipmentSlot.CHEST
            ArmorSlot.LEGS -> EquipmentSlot.LEGS
            ArmorSlot.FEET -> EquipmentSlot.FEET
        }

        internal fun operation(operation: ModifierOperation): AttributeModifier.Operation = when (operation) {
            ModifierOperation.ADD -> AttributeModifier.Operation.ADD_NUMBER
            ModifierOperation.MULTIPLY_BASE -> AttributeModifier.Operation.ADD_SCALAR
            ModifierOperation.MULTIPLY_TOTAL -> AttributeModifier.Operation.MULTIPLY_SCALAR_1
        }

        private fun slotGroup(slot: ArmorSlot): EquipmentSlotGroup = when (slot) {
            ArmorSlot.HEAD -> EquipmentSlotGroup.HEAD
            ArmorSlot.CHEST -> EquipmentSlotGroup.CHEST
            ArmorSlot.LEGS -> EquipmentSlotGroup.LEGS
            ArmorSlot.FEET -> EquipmentSlotGroup.FEET
        }
    }
}
