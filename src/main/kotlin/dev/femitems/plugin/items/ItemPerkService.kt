package dev.femitems.plugin.items

import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import org.bukkit.Particle
import org.bukkit.SoundCategory
import org.bukkit.attribute.Attribute
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.potion.PotionEffect
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.event.player.PlayerQuitEvent
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadLocalRandom

/**
 * What custom items do besides their right-click ability:
 * - **Refresh:** copies players already have pick up items.yml changes (stats, name, lore, ability) on join,
 *   after a reload, when held, picked up, or when an inventory is closed; worn armour, the off hand, the ender
 *   chest and shulker boxes/bundles in them included. Copies stored in containers update when those are opened.
 * - **Soulbound** (`soulbound: true`): kept on death instead of dropped; `personal: true` items too.
 * - **Personal binding:** unbound `personal: true` items are bound to whoever holds them on join, when held and when
 *   an inventory is closed (pickups and gives bind right away; the rest is [PersonalItemGuard]).
 * - **On-hit** (`on-hit:`): a light particle/sound touch, with an occasional small extra, on fully charged hits.
 *
 * Threading: every handler runs on the thread that owns the player (or the hit entity, which a melee attacker is
 * next to); [refreshOnline] hops onto each player's own scheduler.
 */
class ItemPerkService(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {
    /** Player -> whether their swing in progress is fully charged. */
    private val fullSwings = ConcurrentHashMap<UUID, Boolean>()

    /** After `/femitems reload`: brings every online player's items up to date on their own thread. */
    fun refreshOnline() {
        for (player in plugin.server.onlinePlayers) {
            player.scheduler.run(plugin, { refreshPlayer(player) }, null)
        }
    }

    private fun refreshPlayer(player: Player) {
        if (!player.isOnline) return
        items.refreshAll(player.inventory)
        items.refreshAll(player.enderChest)
        items.bindAll(player.inventory, player)
        items.bindAll(player.enderChest, player)
        items.dropUnknownSkins(player.inventory, player)
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) = refreshPlayer(event.player)

    @EventHandler(ignoreCancelled = true)
    fun onHeld(event: PlayerItemHeldEvent) {
        val inventory = event.player.inventory
        items.refreshed(inventory.getItem(event.newSlot))?.let { inventory.setItem(event.newSlot, it) }
        inventory.getItem(event.newSlot)?.let { if (items.bind(it, event.player)) inventory.setItem(event.newSlot, it) }
    }

    /** Items taken out of chests or shulkers update as soon as the chest is closed. */
    @EventHandler
    fun onClose(event: InventoryCloseEvent) {
        val player = event.player as? Player ?: return
        items.refreshAll(player.inventory)
        items.bindAll(player.inventory, player)
    }

    /**
     * Copies stored in a chest, barrel, shulker box, hopper, minecart, donkey and so on update when the container is
     * opened. Menus (FemItems' own included) have no block or entity holder and are left alone.
     */
    @EventHandler(ignoreCancelled = true)
    fun onOpen(event: org.bukkit.event.inventory.InventoryOpenEvent) {
        val holder = event.inventory.getHolder(false)
        val stored = holder is org.bukkit.block.Container || holder is org.bukkit.block.DoubleChest ||
            (holder is org.bukkit.entity.Entity && holder !is Player)
        if (stored) items.refreshAll(event.inventory)
    }

    @EventHandler(ignoreCancelled = true)
    fun onPickup(event: EntityPickupItemEvent) {
        val fresh = items.refreshedDeep(event.item.itemStack) ?: return
        event.item.itemStack = fresh
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onDeath(event: PlayerDeathEvent) {
        if (event.keepInventory) return
        val definitions = items.current.definitions
        val iterator = event.drops.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next()
            val ownDefinition = items.idOf(item)?.let { definitions[it] }
            // A skin comes off on death (the item drops as usual), unless the item itself is kept.
            if (items.skinOf(item) != null && ownDefinition?.soulbound != true && ownDefinition?.personal != true) {
                items.removeSkin(item)
                continue
            }
            val id = items.idOf(item) ?: continue
            val definition = definitions[id] ?: continue
            if (!definition.soulbound && !definition.personal) continue
            iterator.remove()
            event.itemsToKeep.add(item)
        }
    }

    /** Vanilla resets the attack charge before the damage event, so it is read here, just before the swing. */
    @EventHandler(priority = EventPriority.MONITOR)
    fun onSwing(event: PrePlayerAttackEntityEvent) {
        if (event.willAttack()) fullSwings[event.player.uniqueId] = event.player.attackCooldown >= FULL_SWING
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        fullSwings.remove(event.player.uniqueId)
    }

    /** Players currently tracked for full swings (for `/femitems stats`; must drop back as players leave). */
    fun trackedSwings(): Int = fullSwings.size

    /** `item-effects.affect-players` from config.yml, swapped on reload. */
    @Volatile
    var effectsAffectPlayers: Boolean = false

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHit(event: EntityDamageByEntityEvent) {
        if (event.cause != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return // not sweeps, thorns, projectiles
        val player = event.damager as? Player ?: return
        val target = event.entity as? LivingEntity ?: return
        val id = items.idOf(player.inventory.itemInMainHand) ?: return
        val effect = items.current.definitions[id]?.onHit ?: return
        // Only full swings, so spam-clicking adds nothing.
        if (fullSwings.remove(player.uniqueId) != true) return
        val at = target.location.add(0.0, target.height * 0.6, 0.0)
        effect.particle?.let { name ->
            runCatching { Particle.valueOf(name) }.getOrNull()?.let {
                target.world.spawnParticle(it, at, effect.particleCount, 0.3, 0.35, 0.3, 0.02)
            }
        }
        effect.sound?.let { target.world.playSound(at, it, SoundCategory.PLAYERS, 0.6f, 1.2f) }
        if (effect.chancePercent < 100.0 && ThreadLocalRandom.current().nextDouble(100.0) >= effect.chancePercent) return
        // item-effects.affect-players: false keeps potion effects and fire off players; the attacker's heal still applies.
        val affectsTarget = effectLands(target is Player, effectsAffectPlayers)
        effect.effect?.takeIf { affectsTarget }?.let { key ->
            val type = RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT).get(key) ?: return@let
            target.addPotionEffect(PotionEffect(type, (effect.durationSeconds * 20).toInt().coerceAtLeast(1), effect.level - 1))
        }
        if (affectsTarget && effect.fireSeconds > 0) target.fireTicks = maxOf(target.fireTicks, (effect.fireSeconds * 20).toInt())
        val healed = effect.heal > 0 && !player.isDead
        if (healed) {
            val max = player.getAttribute(Attribute.MAX_HEALTH)?.value ?: 20.0
            player.health = (player.health + effect.heal).coerceAtMost(max)
        }
        // The "it landed" burst: only when something actually happened (a protected player target shows nothing extra).
        if (!affectsTarget && !healed) return
        effect.procParticle?.let { name ->
            runCatching { Particle.valueOf(name) }.getOrNull()?.let {
                target.world.spawnParticle(it, at, effect.procParticleCount, 0.4, 0.5, 0.4, 0.05)
            }
        }
        effect.procSound?.let { target.world.playSound(at, it, SoundCategory.PLAYERS, 0.9f, 1.0f) }
        if (effect.lightning) target.world.strikeLightningEffect(target.location)
    }

    private companion object {
        const val FULL_SWING = 0.9f
    }
}

/**
 * `item-effects.affect-players`: whether a weapon `on-hit` or set `when-hit` effect (potion effect, fire, shock
 * damage) may land on the entity. Mobs always; players only when the setting is on, so PvP stays vanilla.
 */
internal fun effectLands(isPlayer: Boolean, affectPlayers: Boolean): Boolean = affectPlayers || !isPlayer
