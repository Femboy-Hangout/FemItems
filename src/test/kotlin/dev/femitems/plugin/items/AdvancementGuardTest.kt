package dev.femitems.plugin.items

import dev.femitems.plugin.ConfigParser
import dev.femitems.plugin.items.AdvancementGuard.Held
import org.bukkit.Material
import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Custom items don't earn vanilla item advancements (2.41.0). */
class AdvancementGuardTest {
    private val suitUp = AdvancementGuard.RULES.getValue("story/obtain_armor")
    private val debris = AdvancementGuard.RULES.getValue("nether/netherite_armor")

    @Test
    fun `custom iron armour alone does not give Suit Up`() {
        assertTrue(AdvancementGuard.onlyCustom(suitUp, listOf(Held(Material.IRON_CHESTPLATE, true))))
    }

    @Test
    fun `a vanilla iron piece still gives Suit Up`() {
        assertFalse(AdvancementGuard.onlyCustom(suitUp, listOf(Held(Material.IRON_BOOTS, true), Held(Material.IRON_HELMET, false))))
        assertFalse(AdvancementGuard.onlyCustom(suitUp, listOf(Held(Material.IRON_HELMET, false))))
    }

    @Test
    fun `no items at all is left alone so commands still work`() {
        assertFalse(AdvancementGuard.onlyCustom(suitUp, emptyList()))
    }

    @Test
    fun `full netherite set needs four vanilla pieces`() {
        val pieces = listOf(Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE, Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS)
        assertFalse(AdvancementGuard.onlyCustom(debris, pieces.map { Held(it, false) }))
        val oneCustom = pieces.mapIndexed { i, m -> Held(m, i == 0) }
        assertTrue(AdvancementGuard.onlyCustom(debris, oneCustom))
        // Three pieces don't complete it either way, so nothing to block.
        assertFalse(AdvancementGuard.onlyCustom(debris, pieces.drop(1).map { Held(it, true) }))
    }

    @Test
    fun `config option defaults to false and must be a boolean`() {
        assertFalse(ConfigParser.readCustomItemsCountForAdvancements(YamlConfiguration()))
        val on = YamlConfiguration().apply { set("custom-items-count-for-advancements", true) }
        assertTrue(ConfigParser.readCustomItemsCountForAdvancements(on))
        val bad = YamlConfiguration().apply { set("custom-items-count-for-advancements", "yes") }
        assertFailsWith<IllegalArgumentException> { ConfigParser.readCustomItemsCountForAdvancements(bad) }
    }
}
