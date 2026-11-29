package dev.femitems.plugin.items

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import dev.femitems.plugin.Messages
import io.papermc.paper.event.entity.EntityEquipmentChangedEvent
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import net.kyori.adventure.text.Component
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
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

/**
 * Armour set bonuses (`sets:` in a content pack): while a player wears every piece of a set, they get its
 * effects (infinite, no particles) and attribute modifiers (transient, so never saved with the player).
 *
 * Threading: every handler runs on the thread that owns the player; [refreshOnline] hops onto each player's
 * own scheduler. [active] is the only shared state.
 *
 * Effects are saved with the player, so they are removed on quit; one left behind by a crash or shutdown
 * (infinite, ambient, no particles, the set's level) is cleaned up when the player joins without the set.
 */
class SetBonusService(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {
    /** Player -> the set bonus currently applied to them. */
    private val active = ConcurrentHashMap<UUID, SetBonusDefinition>()

    /** Players with an active set bonus (for `/femitems stats`; must drop back as players leave). */
    fun trackedPlayers(): Int = active.size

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
            return
        }
        if (current != null) remove(player, current)
        if (target != null) {
            active[player.uniqueId] = target
            apply(player, target)
        } else {
            active.remove(player.uniqueId)
        }
        if (current?.id != target?.id) {
            val shown = target ?: current ?: return
            player.sendActionBar(Messages.setBonus(target != null, displayName(shown)))
        }
    }

    private fun apply(player: Player, set: SetBonusDefinition) {
        val attributes = RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE)
        for ((index, spec) in set.attributes.withIndex()) {
            val instance = attributes.get(spec.attribute)?.let(player::getAttribute) ?: continue
            val key = modifierKey(set, index)
            // Only when missing: removing and re-adding max_health would clamp the player's health.
            if (instance.getModifier(key) == null) {
                instance.addTransientModifier(AttributeModifier(key, spec.amount, CustomItemService.operation(spec.operation), EquipmentSlotGroup.ANY))
            }
        }
        for (effect in set.effects) {
            val type = effectType(effect) ?: continue
            val existing = player.getPotionEffect(type)
            if (existing != null && existing.isInfinite && existing.amplifier >= effect.level - 1) continue
            player.addPotionEffect(PotionEffect(type, PotionEffect.INFINITE_DURATION, effect.level - 1, true, false, true))
        }
    }

    private fun remove(player: Player, set: SetBonusDefinition) {
        val attributes = RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE)
        for ((index, spec) in set.attributes.withIndex()) {
            attributes.get(spec.attribute)?.let(player::getAttribute)?.removeModifier(modifierKey(set, index))
        }
        removeOwnEffects(player, set)
        val max = player.getAttribute(Attribute.MAX_HEALTH)?.value ?: return
        if (player.health > max) player.health = max
    }

    /** Removes only the effects this set gave (a stronger or timed potion of the same type is left alone). */
    private fun removeOwnEffects(player: Player, set: SetBonusDefinition) {
        for (effect in set.effects) {
            val type = effectType(effect) ?: continue
            val existing = player.getPotionEffect(type) ?: continue
            if (existing.isInfinite && existing.amplifier == effect.level - 1 && existing.isAmbient && !existing.hasParticles()) {
                player.removePotionEffect(type)
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onEquipmentChange(event: EntityEquipmentChangedEvent) {
        val player = event.entity as? Player ?: return
        if (event.equipmentChanges.keys.any { it in ARMOR_SLOTS }) check(player)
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
        val set = active.remove(event.player.uniqueId) ?: return
        remove(event.player, set)
    }

    /** Death resets effects and modifiers anyway; the respawned player is checked afresh. */
    @EventHandler(priority = EventPriority.MONITOR)
    fun onDeath(event: PlayerDeathEvent) {
        active.remove(event.player.uniqueId)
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
        if (set.effects.none { effectType(it) == removed }) return
        player.scheduler.runDelayed(plugin, { check(player) }, null, 1L)
    }

    private fun modifierKey(set: SetBonusDefinition, index: Int): NamespacedKey =
        NamespacedKey(plugin, "set/${set.namespace}/${set.key}/$index")

    private fun effectType(effect: SetEffect): PotionEffectType? =
        RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT).get(effect.effect)

    private fun displayName(set: SetBonusDefinition): Component =
        set.name?.let(CustomItemService::legacy) ?: Component.text(set.id)

    private companion object {
        val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    }
}
