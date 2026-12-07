package dev.femitems.plugin.items

import org.bukkit.GameMode
import org.bukkit.Particle
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.potion.PotionEffectType
import java.util.concurrent.ConcurrentHashMap

/** Which auras a player shows: pure, so it is unit-tested without a server. */
object Auras {
    /**
     * The auras to show from what a player holds and wears: held items count from the hands (but not armour held
     * in a hand), armour from its slots. The same particle twice (a full set) shows once, as the busiest of them.
     */
    fun active(held: List<CustomItemDefinition?>, worn: List<CustomItemDefinition?>): List<ItemAura> {
        val auras = held.filterNotNull().filter { it.armorSlot == null }.mapNotNull(CustomItemDefinition::aura) +
            worn.filterNotNull().filter { it.armorSlot != null }.mapNotNull(CustomItemDefinition::aura)
        return auras.groupBy(ItemAura::particle).map { (particle, same) ->
            ItemAura(particle, same.maxOf(ItemAura::count), same.minOf(ItemAura::everyTicks))
        }
    }

    /** Whether an aura repeating every [everyTicks] is due on the check at [tick] (checks run every [step] ticks). */
    fun due(tick: Long, everyTicks: Int, step: Int): Boolean = tick % everyTicks.coerceAtLeast(step) < step
}

/**
 * `aura:` items: faint particles around a player while they hold the item (or wear it, for armour), so crafted
 * gear stands out in use and not only by its texture.
 *
 * Each online player has one repeating task on their own scheduler (Folia-safe: it only reads that player's
 * equipment and spawns at their location); the task ends by itself when they leave.
 */
class AuraService(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {
    private val particles = ConcurrentHashMap<String, Particle>()

    /** Starts the task for players already online (on enable, e.g. after a plugin reload). */
    fun startOnline() {
        for (player in plugin.server.onlinePlayers) start(player)
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) = start(event.player)

    private fun start(player: Player) {
        var tick = 0L
        player.scheduler.runAtFixedRate(plugin, { _ ->
            tick += STEP
            show(player, tick)
        }, null, STEP.toLong(), STEP.toLong())
    }

    private fun show(player: Player, tick: Long) {
        if (!player.isValid || player.isDead || player.gameMode == GameMode.SPECTATOR) return
        // Invisible players stay invisible.
        if (player.isInvisible || player.hasPotionEffect(PotionEffectType.INVISIBILITY)) return
        val definitions = items.current.definitions
        fun at(slot: EquipmentSlot) = items.idOf(player.equipment.getItem(slot))?.let(definitions::get)
        val auras = Auras.active(
            held = listOf(at(EquipmentSlot.HAND), at(EquipmentSlot.OFF_HAND)),
            worn = listOf(at(EquipmentSlot.HEAD), at(EquipmentSlot.CHEST), at(EquipmentSlot.LEGS), at(EquipmentSlot.FEET)),
        )
        if (auras.isEmpty()) return
        val center = player.location.add(0.0, 1.0, 0.0)
        for (aura in auras) {
            if (!Auras.due(tick, aura.everyTicks, STEP)) continue
            val particle = particles.computeIfAbsent(aura.particle) { name -> runCatching { Particle.valueOf(name) }.getOrDefault(Particle.END_ROD) }
            player.world.spawnParticle(particle, center, aura.count, 0.35, 0.5, 0.35, 0.01)
        }
    }

    private companion object {
        /** Ticks between checks. */
        const val STEP = 10
    }
}
