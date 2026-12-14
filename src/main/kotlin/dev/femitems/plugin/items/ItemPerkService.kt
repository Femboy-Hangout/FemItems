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
import org.bukkit.event.entity.EntityShootBowEvent
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Projectile
import org.bukkit.persistence.PersistentDataType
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
 *   Any copy that lands in a player's inventory some other way (back from a graves plugin, `/give`, another
 *   plugin) updates right away too.
 * - Soulbound and personal items on death: see [DeathKeeper].
 * - **Personal binding:** unbound `personal: true` items are bound to whoever holds them on join, when held and when
 *   an inventory is closed (pickups and gives bind right away; the rest is [PersonalItemGuard]).
 * - **On-hit** (`on-hit:`): a light particle/sound touch, with an occasional small extra, on fully charged hits,
 *   and on arrows and bolts shot from a custom bow or crossbow (fully drawn bows only).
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

    /**
     * Whatever puts an item in a player's inventory - a graves plugin giving items back, `/give`, another plugin -
     * an out-of-date custom copy is brought up to date at once (a tick later, not while the server is still
     * sending the slot). The crafting grid (raw slots 0-4) is left alone; it isn't part of the inventory.
     */
    @EventHandler
    fun onSlotChange(event: io.papermc.paper.event.player.PlayerInventorySlotChangeEvent) {
        if (event.rawSlot in 0..4 || event.newItemStack.isEmpty) return
        if (items.refreshedDeep(event.newItemStack) == null) return
        val player = event.player
        val slot = event.slot
        player.scheduler.run(plugin, { _ ->
            val inventory = player.inventory
            if (slot !in 0 until inventory.size) return@run
            val fresh = items.refreshedDeep(inventory.getItem(slot)) ?: return@run
            inventory.setItem(slot, fresh)
        }, null)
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

    /** Marks arrows and bolts from a custom bow or crossbow with an `on-hit`, so their hits carry it. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onShoot(event: EntityShootBowEvent) {
        if (event.entity !is Player) return
        val bow = event.bow ?: return
        val id = items.idOf(bow) ?: return
        if (items.current.definitions[id]?.onHit == null) return
        // A bow only counts fully drawn, like a melee swing only counts fully charged.
        if (bow.type == Material.BOW && event.force < FULL_DRAW) return
        event.projectile.persistentDataContainer.set(shotKey, PersistentDataType.STRING, id)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHit(event: EntityDamageByEntityEvent) {
        val target = event.entity as? LivingEntity ?: return
        if (event.cause == EntityDamageEvent.DamageCause.PROJECTILE) {
            val projectile = event.damager as? Projectile ?: return
            val id = projectile.persistentDataContainer.get(shotKey, PersistentDataType.STRING) ?: return
            val shooter = projectile.shooter as? Player ?: return
            val effect = items.current.definitions[id]?.onHit ?: return
            apply(shooter, target, effect, shot = true)
            return
        }
        if (event.cause != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return // not sweeps, thorns
        val player = event.damager as? Player ?: return
        val id = items.idOf(player.inventory.itemInMainHand) ?: return
        val effect = items.current.definitions[id]?.onHit ?: return
        // Only full swings, so spam-clicking adds nothing.
        if (fullSwings.remove(player.uniqueId) != true) return
        apply(player, target, effect, shot = false)
    }

    /**
     * The effect lands on [target]; runs on the target's thread. A [shot] player may be in another region (Folia),
     * so their heal is handed to their own scheduler.
     */
    private fun apply(player: Player, target: LivingEntity, effect: OnHitEffect, shot: Boolean) {
        val at = target.location.add(0.0, target.height * 0.6, 0.0)
        effect.particle?.let { name ->
            runCatching { Particle.valueOf(name) }.getOrNull()?.let {
                ItemParticles.spawn(it, at, effect.particleCount, 0.3, 0.35, 0.3, 0.02)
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
        val healed = effect.heal > 0
        if (healed) {
            val heal = {
                if (!player.isDead) {
                    val max = player.getAttribute(Attribute.MAX_HEALTH)?.value ?: 20.0
                    player.health = (player.health + effect.heal).coerceAtMost(max)
                }
            }
            if (shot) player.scheduler.run(plugin, { heal() }, null) else heal()
        }
        // The "it landed" burst: only when something actually happened (a protected player target shows nothing extra).
        if (!affectsTarget && !healed) return
        effect.procParticle?.let { name ->
            runCatching { Particle.valueOf(name) }.getOrNull()?.let {
                ItemParticles.spawn(it, at, effect.procParticleCount, 0.4, 0.5, 0.4, 0.05)
            }
        }
        effect.procSound?.let { target.world.playSound(at, it, SoundCategory.PLAYERS, 0.9f, 1.0f) }
        if (effect.lightning) target.world.strikeLightningEffect(target.location)
    }

    private val shotKey = NamespacedKey(plugin, "shot_by")

    private companion object {
        const val FULL_SWING = 0.9f
        const val FULL_DRAW = 0.9f
    }
}

/**
 * `item-effects.affect-players`: whether a weapon `on-hit` or set `when-hit` effect (potion effect, fire, shock
 * damage) may land on the entity. Mobs always; players only when the setting is on, so PvP stays vanilla.
 */
internal fun effectLands(isPlayer: Boolean, affectPlayers: Boolean): Boolean = affectPlayers || !isPlayer
