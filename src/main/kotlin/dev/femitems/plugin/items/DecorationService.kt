package dev.femitems.plugin.items

import dev.femitems.plugin.MessageTexts
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID
import java.util.logging.Logger

/**
 * Who may place or take a decoration at a spot. [LandsProtection] asks Lands; without a claim plugin, everyone.
 * Called on the thread that owns [location].
 */
interface DecorationProtection {
    fun canPlace(player: Player, location: Location): Boolean
    fun canBreak(player: Player, location: Location): Boolean

    object Everyone : DecorationProtection {
        override fun canPlace(player: Player, location: Location) = true
        override fun canBreak(player: Player, location: Location) = true
    }
}

/**
 * Lands claims, through its API by reflection (no build dependency): placing needs the land's block-place role
 * flag and taking needs block-break, as for a normal block; Lands tells the player when they can't. Wilderness
 * (no claim) is open to everyone.
 */
class LandsProtection private constructor(
    private val integration: Any,
    private val getArea: java.lang.reflect.Method,
    private val getLandPlayer: java.lang.reflect.Method,
    /** For a Lands player; tells them when they can't. */
    private val hasRoleFlag: java.lang.reflect.Method,
    /** By player UUID, without a message. */
    private val hasRoleFlagById: java.lang.reflect.Method,
    private val placeFlag: Any,
    private val breakFlag: Any,
) : DecorationProtection {
    override fun canPlace(player: Player, location: Location) = check(player, location, placeFlag)
    override fun canBreak(player: Player, location: Location) = check(player, location, breakFlag)

    private fun check(player: Player, location: Location, flag: Any): Boolean {
        val area = getArea.invoke(integration, location) ?: return true
        // Null while Lands hasn't loaded the player yet: still ask about the claim, just without its message.
        val landPlayer = getLandPlayer.invoke(integration, player.uniqueId)
            ?: return hasRoleFlagById.invoke(area, player.uniqueId, flag) as Boolean
        // The material only matters for Lands' per-block lists; a head is the closest thing to a trophy.
        return hasRoleFlag.invoke(area, landPlayer, flag, Material.PLAYER_HEAD, true) as Boolean
    }

    companion object {
        /** Lands' protection when Lands is installed and its API is as expected, else null. */
        fun create(plugin: Plugin, logger: Logger): LandsProtection? {
            if (plugin.server.pluginManager.getPlugin("Lands")?.isEnabled != true) return null
            return try {
                connect(plugin)
            } catch (e: ReflectiveOperationException) {
                logger.warning("Lands is installed but its API could not be used (${e.javaClass.simpleName}: ${e.message}); placeable items ignore claims.")
                null
            } catch (e: LinkageError) {
                logger.warning("Lands is installed but its API could not be used (${e.javaClass.simpleName}: ${e.message}); placeable items ignore claims.")
                null
            }
        }

        /** Looks up the API (Lands 9's signatures); throws when a class or method isn't there. */
        internal fun connect(plugin: Plugin): LandsProtection {
            val integrationClass = Class.forName("me.angeschossen.lands.api.LandsIntegration")
            val areaClass = Class.forName("me.angeschossen.lands.api.land.Area")
            val landPlayerClass = Class.forName("me.angeschossen.lands.api.player.LandPlayer")
            val roleFlagClass = Class.forName("me.angeschossen.lands.api.flags.type.RoleFlag")
            val flags = Class.forName("me.angeschossen.lands.api.flags.type.Flags")
            return LandsProtection(
                integration = integrationClass.getMethod("of", Plugin::class.java).invoke(null, plugin),
                getArea = integrationClass.getMethod("getArea", Location::class.java),
                getLandPlayer = integrationClass.getMethod("getLandPlayer", UUID::class.java),
                hasRoleFlag = areaClass.getMethod("hasRoleFlag", landPlayerClass, roleFlagClass, Material::class.java, Boolean::class.javaPrimitiveType),
                hasRoleFlagById = areaClass.getMethod("hasRoleFlag", UUID::class.java, roleFlagClass),
                placeFlag = flags.getField("BLOCK_PLACE").get(null),
                breakFlag = flags.getField("BLOCK_BREAK").get(null),
            )
        }
    }
}

/** Pure placement maths, unit-tested without a server. */
object Decorations {
    /** At most this many decorations per chunk, so nobody can lag an area with hundreds of them (`advanced.decorations-per-chunk`). */
    @Volatile var MAX_PER_CHUNK = 24

    /**
     * The display's yaw for a player looking along [playerYaw], snapped to 45 degrees: a display entity turns its
     * model by -yaw, so the model's north side (a trophy's face) ends up pointing back at the player.
     */
    fun facing(playerYaw: Float): Float {
        val snapped = Math.round(playerYaw / 45f) * 45f
        return ((snapped % 360f) + 360f) % 360f
    }
}

/**
 * Placeable items (`placeable: true`, e.g. boss trophies): right-clicking the top of a block puts the item's model
 * there, standing in that block space and facing the player; hitting it gives the item back, like breaking a
 * block. Each one is an [ItemDisplay] (the model) plus an [Interaction] (what players click), linked by an id and
 * saved with the chunk, so they survive restarts.
 *
 * Threading: everything runs on the clicking player's thread, which owns the blocks within their reach (Folia).
 * Protection is checked through [protection] (Lands when installed).
 */
class DecorationService(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {
    @Volatile
    var protection: DecorationProtection = DecorationProtection.Everyone

    /** On both entities: the custom item id shown. */
    private val itemKey = NamespacedKey(plugin, "decoration")
    /** On both entities: the id linking a display to its hitbox. */
    private val linkKey = NamespacedKey(plugin, "decoration_link")

    @EventHandler(priority = EventPriority.HIGH)
    fun onPlace(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        val item = event.item ?: return
        val id = items.idOf(item) ?: return
        if (items.current.definitions[id]?.placeable != true) return
        val clicked = event.clickedBlock ?: return
        val player = event.player
        // Doors, chests and buttons keep working; sneak to place on them.
        if (clicked.type.isInteractable && !player.isSneaking) return
        event.setUseItemInHand(Event.Result.DENY)
        event.setUseInteractedBlock(Event.Result.DENY)
        if (event.blockFace != BlockFace.UP || !clicked.type.isSolid) return
        val spot = clicked.getRelative(BlockFace.UP)
        if (!spot.isEmpty || spot.y >= spot.world.maxHeight) return
        if (occupied(spot)) return
        if (spot.chunk.entities.count(::isDecoration) >= Decorations.MAX_PER_CHUNK * 2) {
            player.sendActionBar(MessageTexts.render("items.decorations-full"))
            return
        }
        val center = spot.location.add(0.5, 0.0, 0.5)
        if (!protection.canPlace(player, center)) return
        place(spot, center, item, id, Decorations.facing(player.location.yaw))
        if (player.gameMode != GameMode.CREATIVE) {
            val hand = event.hand ?: EquipmentSlot.HAND
            val held = player.inventory.getItem(hand)
            held.amount -= 1
            player.inventory.setItem(hand, held.takeIf { it.amount > 0 })
        }
        player.swingHand(event.hand ?: EquipmentSlot.HAND)
        spot.world.playSound(center, Sound.BLOCK_STONE_PLACE, SoundCategory.BLOCKS, 1f, 0.9f)
    }

    private fun place(spot: Block, center: Location, item: ItemStack, id: String, yaw: Float) {
        val link = UUID.randomUUID().toString()
        val shown = item.clone().apply { amount = 1 }
        // The model fills the block space like a block model: a display item with no transform is drawn 1:1
        // around its position, so it sits at the middle of the block.
        val displayAt = center.clone().add(0.0, 0.5, 0.0).apply { this.yaw = yaw; pitch = 0f }
        spot.world.spawn(displayAt, ItemDisplay::class.java) { display ->
            display.setItemStack(shown)
            display.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
            display.isPersistent = true
            mark(display, id, link)
        }
        spot.world.spawn(center, Interaction::class.java) { hitbox ->
            hitbox.interactionWidth = HITBOX_WIDTH
            hitbox.interactionHeight = HITBOX_HEIGHT
            hitbox.isResponsive = true
            hitbox.isPersistent = true
            mark(hitbox, id, link)
        }
    }

    private fun mark(entity: Entity, id: String, link: String) {
        entity.persistentDataContainer.set(itemKey, PersistentDataType.STRING, id)
        entity.persistentDataContainer.set(linkKey, PersistentDataType.STRING, link)
    }

    private fun isDecoration(entity: Entity): Boolean = entity.persistentDataContainer.has(itemKey, PersistentDataType.STRING)

    private fun occupied(spot: Block): Boolean =
        spot.world.getNearbyEntities(spot.location.add(0.5, 0.5, 0.5), 0.5, 0.5, 0.5, ::isDecoration).isNotEmpty()

    /** Hitting a decoration takes it, like breaking a block (where the player may break blocks). */
    @EventHandler(priority = EventPriority.HIGH)
    fun onHit(event: PrePlayerAttackEntityEvent) {
        val hitbox = event.attacked as? Interaction ?: return
        val id = hitbox.persistentDataContainer.get(itemKey, PersistentDataType.STRING) ?: return
        event.isCancelled = true
        val player = event.player
        if (player.gameMode == GameMode.ADVENTURE || player.gameMode == GameMode.SPECTATOR) return
        if (!protection.canBreak(player, hitbox.location)) return
        val link = hitbox.persistentDataContainer.get(linkKey, PersistentDataType.STRING)
        val displays = hitbox.world.getNearbyEntities(hitbox.location.clone().add(0.0, 0.5, 0.0), 0.6, 0.8, 0.6) { entity ->
            entity is ItemDisplay && entity.persistentDataContainer.get(linkKey, PersistentDataType.STRING) == link
        }
        val stored = displays.firstNotNullOfOrNull { (it as ItemDisplay).itemStack.takeIf { stack -> !stack.isEmpty } }
        displays.forEach(Entity::remove)
        hitbox.remove()
        val at = hitbox.location.add(0.0, 0.4, 0.0)
        hitbox.world.playSound(at, Sound.BLOCK_STONE_BREAK, SoundCategory.BLOCKS, 1f, 0.9f)
        if (player.gameMode == GameMode.CREATIVE) return
        // A fresh copy (the current look); the stored one if the item has since been removed from items.yml.
        val drop = items.create(id) ?: stored ?: return
        hitbox.world.dropItemNaturally(at, drop)
    }

    /** Right-clicking a decoration does nothing (no use of the held item on it). */
    @EventHandler(priority = EventPriority.HIGH)
    fun onUse(event: PlayerInteractEntityEvent) {
        if (event.rightClicked is Interaction && isDecoration(event.rightClicked)) event.isCancelled = true
    }

    private companion object {
        const val HITBOX_WIDTH = 0.8f
        const val HITBOX_HEIGHT = 1.0f
    }
}
