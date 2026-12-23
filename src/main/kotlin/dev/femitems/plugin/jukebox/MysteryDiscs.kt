package dev.femitems.plugin.jukebox

import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import java.util.Locale

/**
 * Mystery Discs: right-clicking one (the content-pack item `mystery-disc.item`) unlocks a random song of the
 * earnable groups the player doesn't have yet, at most once per `mystery-disc.cooldown-hours`. It is used up only
 * when it unlocks something. The item itself is meant to be `personal: true` in the content pack, so it is bound to
 * whoever crafted it. Runs on the player's thread (an interact event), where the library is read and written.
 */
class MysteryDiscs(
    private val feature: JukeboxFeature,
    private val now: () -> Long = System::currentTimeMillis,
) : Listener {

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    fun onUse(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_AIR && event.action != Action.RIGHT_CLICK_BLOCK) return
        val hand = event.hand ?: return
        val player = event.player
        val item = if (hand == EquipmentSlot.HAND) player.inventory.itemInMainHand else player.inventory.itemInOffHand
        val settings = feature.settings
        if (feature.items.idOf(item)?.lowercase(Locale.ROOT) != settings.mysteryDiscItem) return
        // Never placed, eaten or used as its base item.
        event.isCancelled = true

        val left = SongLibrary.cooldownLeft(SongLibrary.lastRedeem(player), now(), settings.mysteryDiscCooldownMillis)
        if (left > 0) return player.sendMessage(JukeboxMessages.mysteryCooldown(left))
        val pool = SongLibrary.redeemable(feature.music.catalog, SongLibrary.owned(player), settings)
        if (pool.isEmpty()) return player.sendMessage(JukeboxMessages.mysteryAllOwned())

        val song = pool.random()
        SongLibrary.unlock(player, song.id)
        SongLibrary.markRedeemed(player, now())
        item.amount -= 1
        player.playSound(player, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.6f, 1.2f)
        // Without personal music the only way to hear it is a Custom Jukebox.
        player.sendMessage(JukeboxMessages.mysteryUnlocked(song.title, JukeboxFeature.mayPlayPersonal(player)))
    }
}
