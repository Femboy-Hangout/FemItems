package dev.femitems.plugin.items

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import dev.femitems.plugin.Messages
import io.papermc.paper.event.entity.EntityEquipmentChangedEvent
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import net.kyori.adventure.text.Component
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.SoundCategory
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.EntityPotionEffectEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.EquipmentSlotGroup
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadLocalRandom

/**
 * Armour set bonuses (`sets:` in a content pack): while a player wears every piece of a set, they get its
 * effects (infinite, no particles) and attribute modifiers (transient, so never saved with the player), plus:
 * - `immune-to`: those effects can't be put on them (and are removed when the set goes on); `freezing` stops
 *   powder snow and frost attacks from freezing them.
 * - `when-hit`: a melee attacker may get a small effect back (see [WhenHitEffect]).
 * - `heal-on-kill`: health back for every kill.
 * - `with-weapon`: extra attributes while one of the set's weapons is held.
 *
 * Threading: every handler runs on the thread that owns the player; [refreshOnline] hops onto each player's
 * own scheduler, and anything done to another entity (an attacker, a far-away killer) runs on that entity's
 * scheduler. The maps are the only shared state.
 *
 * Effects are saved with the player, so they are removed on quit; one left behind by a crash or shutdown
 * (infinite, ambient, no particles, the set's level) is cleaned up when the player joins without the set.
 */
class SetBonusService(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {
    /** Player -> the set bonus currently applied to them. */
    private val active = ConcurrentHashMap<UUID, SetBonusDefinition>()

    /** Player -> the set whose `with-weapon` attributes they have right now. */
    private val weaponActive = ConcurrentHashMap<UUID, SetBonusDefinition>()

    /** Player -> the task keeping them unfrozen (`immune-to: [freezing]`). */
    private val thawTasks = ConcurrentHashMap<UUID, ScheduledTask>()

    /** Players with an active set bonus (for `/femitems stats`; must drop back as players leave). */
    fun trackedPlayers(): Int = active.size

    /** Weapon bonuses and thaw tasks in use (for `/femitems stats`; must drop back as players leave). */
    fun trackedExtras(): Int = weaponActive.size + thawTasks.size

    /** After `/femitems reload`: picks up changed or removed sets on each player's own thread. */
    fun refreshOnline() {
        for (player in plugin.server.onlinePlayers) {
            player.scheduler.run(plugin, { check(player) }, null)
        }
    }

    /** Best effort on plugin disable; whatever can't be removed here is cleaned up on the next join. */
    fun shutdown() {
        for (player in plugin.server.onlinePlayers) {
            val set = active.remove(player.uniqueId) ?: continue
            runCatching { remove(player, set) }
        }
        active.clear()
        weaponActive.clear()
        thawTasks.values.forEach { runCatching { it.cancel() } }
        thawTasks.clear()
    }

    /** Applies, swaps or removes the player's set bonus to match what they are wearing now. */
    fun check(player: Player) {
        if (!player.isOnline || player.isDead) return
        val worn = ARMOR_SLOTS.mapNotNullTo(HashSet()) { items.idOf(player.inventory.getItem(it)) }
        val target = if (worn.size < 2) null else items.current.sets.firstOrNull { worn.containsAll(it.pieces) }
        val current = active[player.uniqueId]
        if (current == target) {
            // Same set: put back anything taken away (milk, a totem, an end-portal respawn).
            if (target != null) apply(player, target)
            checkWeapon(player)
            return
        }
        if (current != null) remove(player, current)
        if (target != null) {
            active[player.uniqueId] = target
            apply(player, target)
        } else {
            active.remove(player.uniqueId)
        }
        checkWeapon(player)
        if (current?.id != target?.id) {
            val shown = target ?: current ?: return
            player.sendActionBar(Messages.setBonus(target != null, displayName(shown)))
        }
    }

    /** Adds or removes the active set's `with-weapon` attributes to match the item in the main hand. */
    private fun checkWeapon(player: Player) {
        val set = active[player.uniqueId]
        val held = items.idOf(player.inventory.itemInMainHand)
        val wanted = set?.takeIf { s -> s.weapon?.items?.contains(held) == true }
        val current = weaponActive[player.uniqueId]
        if (current == wanted) return
        if (current != null) {
            removeModifiers(player, current.weapon?.attributes.orEmpty()) { weaponKey(current, it) }
            weaponActive.remove(player.uniqueId)
        }
        if (wanted != null) {
            addModifiers(player, wanted.weapon?.attributes.orEmpty()) { weaponKey(wanted, it) }
            weaponActive[player.uniqueId] = wanted
        }
    }

    private fun apply(player: Player, set: SetBonusDefinition) {
        addModifiers(player, set.attributes) { modifierKey(set, it) }
        for (effect in set.effects) {
            val type = effectType(effect.effect) ?: continue
            val existing = player.getPotionEffect(type)
            if (existing != null && existing.isInfinite && existing.amplifier >= effect.level - 1) continue
            player.addPotionEffect(PotionEffect(type, PotionEffect.INFINITE_DURATION, effect.level - 1, true, false, true))
        }
        for (key in set.immuneTo) {
            effectType(key)?.let { if (player.hasPotionEffect(it)) player.removePotionEffect(it) }
        }
        if (set.freezeImmune && !thawTasks.containsKey(player.uniqueId)) {
            player.freezeTicks = 0
            // Powder snow adds a tick of frost every tick; clearing it often keeps the slowdown and frost overlay away.
            player.scheduler.runAtFixedRate(plugin, { _ ->
                if (player.freezeTicks > 0) player.freezeTicks = 0
            }, null, 1L, THAW_PERIOD_TICKS)?.let { task -> thawTasks.put(player.uniqueId, task)?.cancel() }
        }
    }

    private fun remove(player: Player, set: SetBonusDefinition) {
        removeModifiers(player, set.attributes) { modifierKey(set, it) }
        weaponActive.remove(player.uniqueId)?.let { held -> removeModifiers(player, held.weapon?.attributes.orEmpty()) { weaponKey(held, it) } }
        thawTasks.remove(player.uniqueId)?.cancel()
        removeOwnEffects(player, set)
        val max = player.getAttribute(Attribute.MAX_HEALTH)?.value ?: return
        if (player.health > max) player.health = max
    }

    private fun addModifiers(player: Player, specs: List<AttributeSpec>, key: (Int) -> NamespacedKey) {
        val attributes = RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE)
        for ((index, spec) in specs.withIndex()) {
            val instance = attributes.get(spec.attribute)?.let(player::getAttribute) ?: continue
            val modifierKey = key(index)
            // Only when missing: removing and re-adding max_health would clamp the player's health.
            if (instance.getModifier(modifierKey) == null) {
                instance.addTransientModifier(AttributeModifier(modifierKey, spec.amount, CustomItemService.operation(spec.operation), EquipmentSlotGroup.ANY))
            }
        }
    }

    private fun removeModifiers(player: Player, specs: List<AttributeSpec>, key: (Int) -> NamespacedKey) {
        val attributes = RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE)
        for ((index, spec) in specs.withIndex()) {
            attributes.get(spec.attribute)?.let(player::getAttribute)?.removeModifier(key(index))
        }
    }

    /** Removes only the effects this set gave (a stronger or timed potion of the same type is left alone). */
    private fun removeOwnEffects(player: Player, set: SetBonusDefinition) {
        for (effect in set.effects) {
            val type = effectType(effect.effect) ?: continue
            val existing = player.getPotionEffect(type) ?: continue
            if (existing.isInfinite && existing.amplifier == effect.level - 1 && existing.isAmbient && !existing.hasParticles()) {
                player.removePotionEffect(type)
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onEquipmentChange(event: EntityEquipmentChangedEvent) {
        val player = event.entity as? Player ?: return
        val slots = event.equipmentChanges.keys
        if (slots.any { it in ARMOR_SLOTS }) {
            check(player)
        } else if (EquipmentSlot.HAND in slots && (active[player.uniqueId]?.weapon != null || weaponActive.containsKey(player.uniqueId))) {
            checkWeapon(player)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        if (!active.containsKey(player.uniqueId)) {
            for (set in items.current.sets) removeOwnEffects(player, set)
        }
        check(player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) {
        val id = event.player.uniqueId
        val set = active.remove(id)
        if (set != null) remove(event.player, set)
        weaponActive.remove(id)
        thawTasks.remove(id)?.cancel()
    }

    /** Death resets effects and modifiers anyway; the respawned player is checked afresh. */
    @EventHandler(priority = EventPriority.MONITOR)
    fun onDeath(event: PlayerDeathEvent) {
        val id = event.player.uniqueId
        active.remove(id)
        weaponActive.remove(id)
        thawTasks.remove(id)?.cancel()
    }

    @EventHandler
    fun onRespawn(event: PlayerPostRespawnEvent) {
        val player = event.player
        player.scheduler.run(plugin, { check(player) }, null)
    }

    /** Milk, a totem or a command cleared a set effect: put it back next tick while the set is still worn. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEffectRemoved(event: EntityPotionEffectEvent) {
        val player = event.entity as? Player ?: return
        if (event.action != EntityPotionEffectEvent.Action.REMOVED && event.action != EntityPotionEffectEvent.Action.CLEARED) return
        if (event.cause == EntityPotionEffectEvent.Cause.PLUGIN || event.cause == EntityPotionEffectEvent.Cause.DEATH) return
        val set = active[player.uniqueId] ?: return
        val removed = event.oldEffect?.type ?: return
        if (set.effects.none { effectType(it.effect) == removed }) return
        player.scheduler.runDelayed(plugin, { check(player) }, null, 1L)
    }

    /** `immune-to`: the effect never lands, whatever gives it (a mob, a potion, another plugin, a command). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onEffectAdded(event: EntityPotionEffectEvent) {
        val player = event.entity as? Player ?: return
        if (event.action != EntityPotionEffectEvent.Action.ADDED && event.action != EntityPotionEffectEvent.Action.CHANGED) return
        val set = active[player.uniqueId] ?: return
        if (set.immuneTo.isEmpty()) return
        val type = event.newEffect?.type ?: return
        if (set.immuneTo.any { effectType(it) == type }) event.isCancelled = true
    }

    /** `immune-to: [freezing]`: no freeze damage (the thaw task keeps the frost itself away). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onFreezeDamage(event: EntityDamageEvent) {
        if (event.cause != EntityDamageEvent.DamageCause.FREEZE) return
        val player = event.entity as? Player ?: return
        if (active[player.uniqueId]?.freezeImmune != true) return
        event.isCancelled = true
        player.freezeTicks = 0
    }

    /** `item-effects.affect-players` from config.yml, swapped on reload. */
    @Volatile
    var effectsAffectPlayers: Boolean = false

    /** `when-hit`: a melee attacker may get something back (a player only when `item-effects.affect-players` is on). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHurt(event: EntityDamageByEntityEvent) {
        if (event.cause != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return // not thorns, sweeps or arrows
        val player = event.entity as? Player ?: return
        val attacker = event.damager as? LivingEntity ?: return
        if (attacker == player) return
        val effect = active[player.uniqueId]?.whenHit ?: return
        val affectPlayers = effectsAffectPlayers
        // Next tick on the attacker's own thread, outside this damage event.
        attacker.scheduler.run(plugin, { _ ->
            if (!attacker.isValid || attacker.isDead) return@run
            val at = attacker.location.add(0.0, attacker.height * 0.6, 0.0)
            effect.particle?.let { name ->
                runCatching { Particle.valueOf(name) }.getOrNull()?.let {
                    attacker.world.spawnParticle(it, at, effect.particleCount, 0.3, 0.35, 0.3, 0.02)
                }
            }
            effect.sound?.let { attacker.world.playSound(at, it, SoundCategory.PLAYERS, 0.6f, 1.1f) }
            if (effect.chancePercent < 100.0 && ThreadLocalRandom.current().nextDouble(100.0) >= effect.chancePercent) return@run
            if (effect.lightning) attacker.world.strikeLightningEffect(attacker.location)
            // item-effects.affect-players: false = a player attacker only sees the particles and sound.
            if (!effectLands(attacker is Player, affectPlayers)) return@run
            effect.effect?.let { key ->
                val type = effectType(key) ?: return@let
                attacker.addPotionEffect(PotionEffect(type, (effect.durationSeconds * 20).toInt().coerceAtLeast(1), effect.level - 1))
            }
            if (effect.fireSeconds > 0) attacker.fireTicks = maxOf(attacker.fireTicks, (effect.fireSeconds * 20).toInt())
            if (effect.damage > 0) {
                attacker.damage(effect.damage, DamageSource.builder(DamageType.THORNS).withCausingEntity(player).withDirectEntity(player).build())
            }
        }, null)
    }

    /** `heal-on-kill`: the killer gets health back, on their own thread (a bow kill can be far away). */
    @EventHandler(priority = EventPriority.MONITOR)
    fun onKill(event: EntityDeathEvent) {
        val killer = event.entity.killer ?: return
        if (killer == event.entity) return
        val amount = active[killer.uniqueId]?.healOnKill?.takeIf { it > 0 } ?: return
        killer.scheduler.run(plugin, { _ ->
            if (killer.isDead || !killer.isOnline) return@run
            val max = killer.getAttribute(Attribute.MAX_HEALTH)?.value ?: 20.0
            killer.health = (killer.health + amount).coerceAtMost(max)
        }, null)
    }

    private fun modifierKey(set: SetBonusDefinition, index: Int): NamespacedKey =
        NamespacedKey(plugin, "set/${set.namespace}/${set.key}/$index")

    private fun weaponKey(set: SetBonusDefinition, index: Int): NamespacedKey =
        NamespacedKey(plugin, "set/${set.namespace}/${set.key}/weapon/$index")

    private fun effectType(key: NamespacedKey): PotionEffectType? =
        RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT).get(key)

    private fun displayName(set: SetBonusDefinition): Component =
        set.name?.let(CustomItemService::legacy) ?: Component.text(set.id)

    private companion object {
        val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
        const val THAW_PERIOD_TICKS = 2L
    }
}
