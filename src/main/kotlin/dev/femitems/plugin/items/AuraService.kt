package dev.femitems.plugin.items

import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.persistence.PersistentDataType
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.potion.PotionEffectType
import java.util.UUID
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
 * Item particles (auras, on-hit, ability bursts) go only to nearby players who haven't hidden them with
 * `/items particles`. [hidden] holds the online players who did; any thread may read it.
 */
object ItemParticles {
    /** How far away particles are seen (`advanced.particle-view-range`; vanilla sends particles within 32 blocks). */
    @Volatile var VIEW_RANGE = 32.0

    val hidden: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

    /** Shows [count] of [particle] at [at] to everyone nearby who hasn't hidden item particles. */
    fun spawn(particle: Particle, at: org.bukkit.Location, count: Int, dx: Double, dy: Double, dz: Double, extra: Double = 0.0) {
        val viewers = at.getNearbyPlayers(VIEW_RANGE).filter { it.uniqueId !in hidden }
        if (viewers.isEmpty()) return
        particle.builder().location(at).count(count).offset(dx, dy, dz).extra(extra).data(ParticleNames.data(particle)).receivers(viewers).spawn()
    }
}

/**
 * `aura:` items: faint particles around a player while they hold the item (or wear it, for armour), so crafted
 * gear stands out in use and not only by its texture.
 *
 * Each online player has one repeating task on their own scheduler (Folia-safe: it only reads that player's
 * equipment and spawns at their location); the task ends by itself when they leave.
 *
 * Players can hide item particles for themselves with `/items particles` ([toggle]); that choice is kept on the
 * player (saved with them) and mirrored in [ItemParticles.hidden], so other threads can check it.
 */
class AuraService(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {
    private val particles = ConcurrentHashMap<String, Particle>()

    /** On a player who chose to hide auras. */
    private val hideKey = NamespacedKey(plugin, "hide_auras")

    private val hidden get() = ItemParticles.hidden

    fun hides(player: Player): Boolean = player.uniqueId in hidden

    /** Flips whether [player] sees auras and saves it on them; call on their thread. @return true if now hidden */
    fun toggle(player: Player): Boolean {
        val hide = player.uniqueId !in hidden
        if (hide) {
            player.persistentDataContainer.set(hideKey, PersistentDataType.BYTE, 1)
            hidden += player.uniqueId
        } else {
            player.persistentDataContainer.remove(hideKey)
            hidden -= player.uniqueId
        }
        return hide
    }

    /** Starts the task for players already online (on enable, e.g. after a plugin reload). */
    fun startOnline() {
        for (player in plugin.server.onlinePlayers) player.scheduler.run(plugin, { _ -> begin(player) }, null)
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) = begin(event.player)

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        hidden -= event.player.uniqueId
    }

    private fun begin(player: Player) {
        if (player.persistentDataContainer.has(hideKey, PersistentDataType.BYTE)) hidden += player.uniqueId else hidden -= player.uniqueId
        start(player)
    }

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
        val due = auras.filter { Auras.due(tick, it.everyTicks, STEP) }
        if (due.isEmpty()) return
        val center = player.location.add(0.0, 1.0, 0.0)
        for (aura in due) {
            val particle = particles.computeIfAbsent(aura.particle) { name -> (ParticleNames.of(name) ?: Particle.END_ROD) }
            ItemParticles.spawn(particle, center, aura.count, 0.35, 0.5, 0.35, 0.01)
        }
    }

    private companion object {
        /** Ticks between checks. */
        const val STEP = 10
    }
}
