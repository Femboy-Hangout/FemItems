package dev.femitems.plugin.items

import dev.femitems.plugin.Messages
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Skin vouchers: an item with `unlocks-skin: <skin id>`. Right-clicking one gives the player the skin's permission by
 * running [command] as the console (LuckPerms by default), then uses one voucher up. A player who already has the
 * permission keeps the voucher. Once the permission has arrived (permission plugins apply it a moment later) the
 * skin is selected for them, so it shows on their elytra straight away; `/items skin` switches or takes it off. The command runs on the global region and the item is taken on the player's own
 * thread afterwards, so this is Folia-safe; while one is being redeemed, more clicks from that player are ignored.
 */
class SkinVoucherService(
    private val plugin: JavaPlugin,
    private val items: CustomItemService,
    private val selections: SkinSelectionService,
) : Listener {

    private val redeeming = ConcurrentHashMap.newKeySet<UUID>()

    @EventHandler(priority = EventPriority.HIGH)
    fun onUse(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_AIR && event.action != Action.RIGHT_CLICK_BLOCK) return
        val hand = event.hand ?: return
        val id = items.idOf(event.item) ?: return
        val skinId = items.current.definitions[id]?.unlocksSkin ?: return
        // A voucher is never placed or used as its base item (a name tag on a mob, paper, ...).
        event.setUseItemInHand(Event.Result.DENY)
        event.setUseInteractedBlock(Event.Result.DENY)
        val player = event.player
        val skin = items.current.definitions[skinId]?.takeIf(CustomItemDefinition::skin) ?: return
        val skinName = items.create(skinId)?.effectiveName() ?: Component.text(skinId)
        val permission = skin.skinPermission
        if (player.hasPermission(permission)) {
            player.sendMessage(Messages.voucherAlready(skinName))
            return
        }
        if (!redeeming.add(player.uniqueId)) return
        val command = COMMAND.replace("{player}", player.name).replace("{uuid}", player.uniqueId.toString()).replace("{permission}", permission)
        Bukkit.getGlobalRegionScheduler().execute(plugin) {
            val ok = runCatching { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command) }
                .onFailure { plugin.logger.warning("Skin voucher command failed for ${player.name}: ${it.message}") }
                .getOrDefault(false)
            val ran = player.scheduler.run(plugin, {
                redeeming.remove(player.uniqueId)
                if (!ok) {
                    player.sendMessage(Messages.voucherFailed())
                    return@run
                }
                takeOne(player, hand, id)
                plugin.logger.info("${player.name} used a skin voucher: $skinId ($permission)")
                player.sendMessage(Messages.voucherRedeemed(skinName))
                wearWhenAllowed(player, skinId, permission, tries = 10)
            }, { redeeming.remove(player.uniqueId) })
            if (ran == null) redeeming.remove(player.uniqueId)
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        redeeming.remove(event.player.uniqueId)
    }

    /** Selects the skin once the player has its permission: checked every second, [tries] times. */
    private fun wearWhenAllowed(player: Player, skinId: String, permission: String, tries: Int) {
        player.scheduler.runDelayed(plugin, {
            if (player.hasPermission(permission)) selections.select(player, skinId)
            else if (tries > 1) wearWhenAllowed(player, skinId, permission, tries - 1)
        }, null, 20L)
    }

    /** One voucher from the hand it was used from; if it moved meanwhile, from anywhere in the inventory. */
    private fun takeOne(player: Player, hand: EquipmentSlot, id: String) {
        val inventory = player.inventory
        val inHand = inventory.getItem(hand)
        if (items.idOf(inHand) == id) {
            inventory.setItem(hand, inHand.subtract())
            return
        }
        for (slot in 0 until inventory.size) {
            val stack = inventory.getItem(slot)
            if (items.idOf(stack) == id) {
                inventory.setItem(slot, stack!!.subtract())
                return
            }
        }
    }

    companion object {
        /** `skin-vouchers.command` in config.yml: {player}, {uuid}, {permission}. */
        @Volatile
        var COMMAND: String = "lp user {player} permission set {permission} true"
    }
}
