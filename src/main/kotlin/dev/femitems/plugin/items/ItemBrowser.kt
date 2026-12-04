package dev.femitems.plugin.items

import dev.femitems.plugin.ConfigParser
import dev.femitems.plugin.Messages
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import io.papermc.paper.datacomponent.DataComponentType
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.TooltipDisplay
import org.bukkit.plugin.java.JavaPlugin
import java.util.Locale

/** One browser category: its display [name] and the item ids in it, in items.yml order. */
data class ItemCategory(val name: String, val ids: List<String>)

/** Pure grouping and paging for the item browser (unit-tested without a server). */
object ItemCategories {
    const val WEAPONS = "Weapons"
    const val TOOLS = "Tools"
    const val ARMOR = "Armor"
    const val OTHER = "Other"

    /** Items per category page: five rows, with the bottom row for navigation. */
    const val PAGE_SIZE = 45

    private val WEAPON_SUFFIXES = listOf("_SWORD", "_SPEAR")
    private val WEAPON_MATERIALS = setOf(Material.MACE, Material.TRIDENT, Material.BOW, Material.CROSSBOW)
    private val TOOL_SUFFIXES = listOf("_PICKAXE", "_AXE", "_SHOVEL", "_HOE")
    private val TOOL_MATERIALS = setOf(Material.SHEARS, Material.FISHING_ROD, Material.FLINT_AND_STEEL, Material.BRUSH)

    /** The automatic category for items without `category:`, from what the base material is. */
    fun automatic(definition: CustomItemDefinition): String {
        val material = definition.material
        val name = material.name
        return when {
            definition.armorSlot != null || material == Material.SHIELD || material == Material.ELYTRA -> ARMOR
            material in WEAPON_MATERIALS || WEAPON_SUFFIXES.any(name::endsWith) -> WEAPONS
            material in TOOL_MATERIALS || TOOL_SUFFIXES.any(name::endsWith) -> TOOLS
            else -> OTHER
        }
    }

    /**
     * Weapons, Tools and Armor first, then custom categories in the order they first appear, then Other.
     * Custom names match case-insensitively; the first spelling seen is shown.
     */
    fun group(definitions: Collection<CustomItemDefinition>): List<ItemCategory> {
        val names = LinkedHashMap<String, String>()
        val members = LinkedHashMap<String, MutableList<String>>()
        for (definition in definitions) {
            val name = definition.category ?: automatic(definition)
            val key = name.lowercase(Locale.ROOT)
            names.putIfAbsent(key, name)
            members.getOrPut(key) { ArrayList() } += definition.id
        }
        val fixedFirst = listOf(WEAPONS, TOOLS, ARMOR).map { it.lowercase(Locale.ROOT) }
        val order = fixedFirst.filter(members::containsKey) +
            members.keys.filter { it !in fixedFirst && it != OTHER.lowercase(Locale.ROOT) } +
            listOfNotNull(OTHER.lowercase(Locale.ROOT).takeIf(members::containsKey))
        return order.map { ItemCategory(names.getValue(it), members.getValue(it)) }
    }

    /** Name of the menu entry that lists every armour set. */
    const val ARMOR_SETS = "Armor Sets"

    /**
     * Where each set is listed: in the category holding all its pieces when that category also has other items
     * (e.g. the Platinum set among the Platinum tools), else (null) under [ARMOR_SETS].
     */
    fun setHomes(categories: List<ItemCategory>, sets: List<SetBonusDefinition>): Map<String, String?> {
        val setPieces = sets.flatMap { it.pieces }.toSet()
        return sets.associate { set ->
            val home = categories.firstOrNull { category -> set.pieces.all(category.ids::contains) }
                ?.takeIf { category -> category.ids.any { it !in setPieces } }
            set.id to home?.name
        }
    }

    /** What a slot of a category page shows: the set icon or the item at that index. */
    sealed interface Cell {
        data class SetIcon(val index: Int) : Cell
        data class Item(val index: Int) : Cell
    }

    /** Slots the set icons take before the items: whole rows, so the items always start on a fresh row. */
    private fun setSlots(setCount: Int): Int = if (setCount <= 0) 0 else (setCount + 8) / 9 * 9

    /** Pages of a category with [setCount] set icons, then [itemCount] items from the next row on. */
    fun categoryPageCount(setCount: Int, itemCount: Int): Int =
        maxOf(1, (setSlots(setCount) + itemCount + PAGE_SIZE - 1) / PAGE_SIZE)

    /** Slot (0-44) -> what goes there on [page]. */
    fun categoryLayout(setCount: Int, itemCount: Int, page: Int): Map<Int, Cell> {
        val clamped = page.coerceIn(0, categoryPageCount(setCount, itemCount) - 1)
        val start = clamped * PAGE_SIZE
        val itemStart = setSlots(setCount)
        val cells = LinkedHashMap<Int, Cell>()
        for (slot in 0 until PAGE_SIZE) {
            val at = start + slot
            when {
                at < setCount -> cells[slot] = Cell.SetIcon(at)
                at >= itemStart && at - itemStart < itemCount -> cells[slot] = Cell.Item(at - itemStart)
            }
        }
        return cells
    }

    /** The slots inside a one-slot border of a [size]-slot menu (top-left to bottom-right). */
    fun innerSlots(size: Int): List<Int> {
        val rows = size / 9
        return (1 until rows - 1).flatMap { row -> (1..7).map { column -> row * 9 + column } }
    }

    /** Weapons and Tools always have a menu entry (empty when every weapon has its own category). */
    fun withFixedEntries(categories: List<ItemCategory>): List<ItemCategory> {
        val present = categories.map { it.name.lowercase(Locale.ROOT) }.toSet()
        val missing = listOf(WEAPONS, TOOLS).filter { it.lowercase(Locale.ROOT) !in present }
        if (missing.isEmpty()) return categories
        // Keep the fixed order: Weapons, Tools, Armor, then the rest.
        val fixed = listOf(WEAPONS, TOOLS, ARMOR).map { it.lowercase(Locale.ROOT) }
        val all = categories + missing.map { ItemCategory(it, emptyList()) }
        return all.sortedBy { category -> fixed.indexOf(category.name.lowercase(Locale.ROOT)).let { if (it < 0) fixed.size else it } }
    }

    /** The weapons a set's page shows (and its category doesn't list again): its `with-weapon` items in [category]. */
    fun rowWeapons(set: SetBonusDefinition, category: ItemCategory?): List<String> =
        set.weapon?.items.orEmpty().filter { category != null && it in category.ids }

    /** Categories that hold only set pieces are left off the main menu: those pieces are under [ARMOR_SETS]. */
    fun withoutSetOnly(categories: List<ItemCategory>, setPieces: Set<String>): List<ItemCategory> =
        categories.filterNot { category -> category.ids.isNotEmpty() && category.ids.all(setPieces::contains) }

    /** The set bonus in plain words, one line each (e.g. "Water Breathing", "+4 Armor", "-2 hearts", "+10% Movement Speed"). */
    fun describeBonus(set: SetBonusDefinition): List<String> {
        val lines = ArrayList<String>()
        set.effects.mapTo(lines) { effect -> words(effect.effect.key) + if (effect.level > 1) " " + roman(effect.level) else "" }
        set.attributes.mapTo(lines, ::describeAttribute)
        val immune = set.immuneTo.map { words(it.key) } + if (set.freezeImmune) listOf("Freezing") else emptyList()
        if (immune.isNotEmpty()) lines += "Immune to " + immune.joinToString(", ")
        set.whenHit?.let(::describeWhenHit)?.let(lines::add)
        if (set.healOnKill > 0) {
            val hearts = set.healOnKill / 2
            lines += "Heal ${number(hearts)} heart${if (hearts == 1.0) "" else "s"} per kill"
        }
        set.weapon?.let { weapon ->
            val names = weapon.items.joinToString(" or ") { words(it.substringAfter(':')) }
            lines += "With $names: " + weapon.attributes.joinToString(", ", transform = ::describeAttribute)
        }
        return lines
    }

    private fun describeWhenHit(effect: WhenHitEffect): String? {
        val parts = ArrayList<String>()
        effect.effect?.let { parts += words(it.key) + (if (effect.level > 1) " " + roman(effect.level) else "") + " for ${number(effect.durationSeconds)}s" }
        if (effect.fireSeconds > 0) parts += "${number(effect.fireSeconds)}s of fire"
        if (effect.damage > 0) parts += "${number(effect.damage)} damage"
        if (parts.isEmpty()) return null
        val chance = if (effect.chancePercent >= 100.0) "" else "${number(effect.chancePercent)}%: "
        return "Attackers get $chance${parts.joinToString(", ")}"
    }

    private fun describeAttribute(spec: AttributeSpec): String {
        val name = spec.attribute.key
        val sign = if (spec.amount < 0) "-" else "+"
        return when {
            // Shares (multipliers, and knockback resistance which is 0 to 1) read better as percentages.
            spec.operation != ModifierOperation.ADD || name.endsWith("knockback_resistance") ->
                "$sign${number(kotlin.math.abs(spec.amount) * 100)}% ${words(name)}"
            name == "max_health" -> {
                val hearts = kotlin.math.abs(spec.amount) / 2
                "$sign${number(hearts)} heart${if (hearts == 1.0) "" else "s"}"
            }
            else -> "$sign${number(kotlin.math.abs(spec.amount))} ${words(name)}"
        }
    }

    private fun words(key: String): String =
        key.split('_').joinToString(" ") { part -> part.replaceFirstChar { it.titlecase(Locale.ROOT) } }

    private fun number(value: Double): String =
        if (value == Math.floor(value)) value.toLong().toString() else "%.2f".format(Locale.ROOT, value).trimEnd('0').trimEnd('.')

    private fun roman(level: Int): String =
        listOf("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X").getOrElse(level - 1) { level.toString() }

    fun pageCount(itemCount: Int): Int = maxOf(1, (itemCount + PAGE_SIZE - 1) / PAGE_SIZE)

    /** The ids on [page] (0-based, clamped to the last page). */
    fun page(ids: List<String>, page: Int): List<String> {
        val clamped = page.coerceIn(0, pageCount(ids.size) - 1)
        return ids.drop(clamped * PAGE_SIZE).take(PAGE_SIZE)
    }
}

/**
 * The item browser: a chest GUI listing every custom item by category, with how to get each one.
 * - `/femitems gui` (staff): shows item ids; players with `femitems.give` take items by clicking (left: one,
 *   shift: a stack).
 * - `/items` (everyone): the same menus, view only, without ids.
 *
 * Threading: opened and clicked on the viewing player's own thread; item data is read from the immutable
 * [CustomItemService.current] snapshot, so a reload while the menu is open is safe.
 */
class ItemBrowser(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {

    /** "How to get" lines per item id (see [ItemSources]), swapped on reload. */
    @Volatile
    var sources: Map<String, List<String>> = emptyMap()

    private sealed interface Action {
        data class OpenCategory(val name: String, val page: Int) : Action
        data class OpenSets(val page: Int) : Action
        data object Home : Action
        data class Take(val id: String) : Action
        data class TakeSet(val setId: String) : Action
        /** One set's page; [back] is where its Back button leads (the category or Armor Sets page it came from). */
        data class OpenSet(val setId: String, val back: Action) : Action
    }

    /** [staff]: opened with `/femitems gui` (ids, taking items) rather than the players' `/items`. */
    private class Holder(val staff: Boolean) : InventoryHolder {
        val actions = HashMap<Int, Action>()
        lateinit var backing: Inventory
        override fun getInventory(): Inventory = backing
    }

    /** Opens the category overview; call on [player]'s thread. [staff] = `/femitems gui`, false = `/items`. */
    fun openHome(player: Player, staff: Boolean = true) {
        val current = items.current
        if (current.definitions.isEmpty()) {
            player.sendMessage(Messages.customItems(emptyList()))
            return
        }
        val allSets = loadedSets()
        val grouped = ItemCategories.group(current.definitions.values)
        val homes = ItemCategories.setHomes(grouped, allSets)
        val sets = allSets.filter { homes[it.id] == null } // the rest are shown inside their own category
        val categories = ItemCategories.withFixedEntries(ItemCategories.withoutSetOnly(grouped, allSets.flatMap { it.pieces }.toSet()))
        val entries = categories.size + if (sets.isEmpty()) 0 else 1
        // A one-slot border of gray panes around the entries (7 per row inside it).
        val innerRows = ((entries + 6) / 7).coerceIn(1, 4)
        val size = (innerRows + 2) * 9
        val holder = Holder(staff)
        val inventory = Bukkit.createInventory(holder, size, title(homeTitle(staff)))
        holder.backing = inventory
        for (slot in 0 until size) inventory.setItem(slot, pane(BORDER_PANE))
        val inner = ItemCategories.innerSlots(size)
        var next = 0
        for (category in categories) {
            if (next >= inner.size) break
            val icon = category.ids.firstOrNull()?.let(items::create) ?: ItemStack(EMPTY_ICONS[category.name] ?: Material.CHEST)
            icon.amount = 1
            icon.editMeta { meta ->
                meta.displayName(plain(category.name, NamedTextColor.LIGHT_PURPLE))
                val setCount = allSets.count { homes[it.id] == category.name }
                val itemCount = category.ids.size
                val lore = ArrayList<Component>()
                lore += plain("$itemCount item${if (itemCount == 1) "" else "s"}", NamedTextColor.GRAY)
                if (setCount > 0) lore += plain("$setCount armour set${if (setCount == 1) "" else "s"}", NamedTextColor.GRAY)
                meta.lore(lore)
            }
            hideVanillaTooltip(icon)
            val slot = inner[next++]
            inventory.setItem(slot, icon)
            holder.actions[slot] = Action.OpenCategory(category.name, 0)
        }
        if (sets.isNotEmpty() && next < inner.size) {
            // One entry for every armour set; its icon is the first set's chest piece (or first piece).
            val icon = items.create(chestPiece(sets.first())) ?: ItemStack(Material.IRON_CHESTPLATE)
            icon.amount = 1
            icon.editMeta { meta ->
                meta.displayName(plain(ItemCategories.ARMOR_SETS, NamedTextColor.LIGHT_PURPLE))
                meta.lore(listOf(plain("${sets.size} set${if (sets.size == 1) "" else "s"} with a full-set bonus", NamedTextColor.GRAY)))
            }
            hideVanillaTooltip(icon)
            val slot = inner[next]
            inventory.setItem(slot, icon)
            holder.actions[slot] = Action.OpenSets(0)
        }
        player.openInventory(inventory)
    }

    /** Every set with no category of its own, one icon each; clicking one opens its page. */
    private fun openSets(player: Player, requestedPage: Int, staff: Boolean) {
        val allSets = loadedSets()
        val homes = ItemCategories.setHomes(ItemCategories.group(items.current.definitions.values), allSets)
        val sets = allSets.filter { homes[it.id] == null }
        if (sets.isEmpty()) return openHome(player, staff) // removed by a reload
        val pages = ItemCategories.categoryPageCount(sets.size, 0)
        val page = requestedPage.coerceIn(0, pages - 1)
        val holder = Holder(staff)
        val suffix = if (pages > 1) " (${page + 1}/$pages)" else ""
        val inventory = Bukkit.createInventory(holder, 54, title("${homeTitle(staff)} • ${ItemCategories.ARMOR_SETS}$suffix"))
        holder.backing = inventory
        val here = Action.OpenSets(page)
        for ((slot, cell) in ItemCategories.categoryLayout(sets.size, 0, page)) {
            if (cell is ItemCategories.Cell.SetIcon) setIcon(inventory, holder, slot, sets[cell.index], here)
        }
        navigation(inventory, holder, page, pages) { Action.OpenSets(it) }
        player.openInventory(inventory)
    }

    /** Sets whose pieces are all loaded. */
    private fun loadedSets(): List<SetBonusDefinition> {
        val current = items.current
        return current.sets.filter { set -> set.pieces.all(current.definitions::containsKey) }
    }

    /** A set in a list: its chest piece, glowing, named after the set, with the bonus; click to open its page. */
    private fun setIcon(inventory: Inventory, holder: Holder, slot: Int, set: SetBonusDefinition, from: Action) {
        val icon = items.create(chestPiece(set)) ?: ItemStack(Material.IRON_CHESTPLATE)
        icon.amount = 1
        icon.editMeta { meta ->
            meta.displayName(CustomItemService.legacy(set.name ?: set.key))
            meta.lore(bonusLore(set) + listOf(Component.empty(), plain("Click to see the set", NamedTextColor.YELLOW)))
            meta.setEnchantmentGlintOverride(true)
        }
        hideVanillaTooltip(icon)
        inventory.setItem(slot, icon)
        holder.actions[slot] = Action.OpenSet(set.id, from)
    }

    private fun bonusLore(set: SetBonusDefinition): List<Component> =
        listOf(plain("Full set bonus:", NamedTextColor.LIGHT_PURPLE)) +
            ItemCategories.describeBonus(set).map { plain("  $it", NamedTextColor.GRAY) }

    /**
     * One set on its own page, laid out like someone wearing it: helmet, chestplate, leggings and boots in a
     * column, the set's weapon beside the chestplate, the bonus on the right, and (with `femitems.give`) a button
     * that gives the whole set. Everything else is a pane, so nothing floats.
     */
    private fun openSet(player: Player, setId: String, back: Action, staff: Boolean) {
        val set = loadedSets().firstOrNull { it.id == setId } ?: return openHome(player, staff) // removed by a reload
        val grouped = ItemCategories.group(items.current.definitions.values)
        val home = ItemCategories.setHomes(grouped, loadedSets())[set.id]?.let { name -> grouped.firstOrNull { it.name == name } }
        val holder = Holder(staff)
        val inventory = Bukkit.createInventory(holder, 54, CustomItemService.legacy(set.name ?: set.key))
        holder.backing = inventory
        for (slot in 0 until 54) inventory.setItem(slot, pane(SET_PANE))
        val canTake = staff && player.hasPermission(GIVE_PERMISSION)
        val definitions = items.current.definitions
        for (id in set.pieces) {
            val slot = when (definitions[id]?.armorSlot) {
                ArmorSlot.HEAD -> SET_HEAD_SLOT
                ArmorSlot.CHEST -> SET_CHEST_SLOT
                ArmorSlot.LEGS -> SET_LEGS_SLOT
                ArmorSlot.FEET -> SET_FEET_SLOT
                null -> continue
            }
            piece(inventory, holder, slot, id, canTake, staff)
        }
        // Weapons: the set's own (with-weapon) ones that live in the same tab, held beside the chestplate.
        ItemCategories.rowWeapons(set, home).take(SET_WEAPON_SLOTS.size).forEachIndexed { index, id ->
            piece(inventory, holder, SET_WEAPON_SLOTS[index], id, canTake, staff)
        }
        val info = ItemStack(Material.NETHER_STAR)
        info.editMeta { meta ->
            meta.displayName(CustomItemService.legacy(set.name ?: set.key))
            meta.lore(bonusLore(set) + listOf(Component.empty(), plain("Wear all ${set.pieces.size} pieces for the bonus", NamedTextColor.DARK_GRAY)))
        }
        inventory.setItem(SET_INFO_SLOT, info)
        if (canTake) {
            inventory.setItem(SET_TAKE_SLOT, button(Material.CHEST, "Take the whole set"))
            holder.actions[SET_TAKE_SLOT] = Action.TakeSet(set.id)
        }
        inventory.setItem(BACK_SLOT, button(Material.ARROW, "Back"))
        holder.actions[BACK_SLOT] = back
        player.openInventory(inventory)
    }

    private fun piece(inventory: Inventory, holder: Holder, slot: Int, id: String, canTake: Boolean, staff: Boolean) {
        val icon = items.create(id) ?: return
        icon.amount = 1
        icon.editMeta { meta -> meta.lore(meta.lore().orEmpty() + extraLore(id, staff, if (canTake) "Click: take 1" else null)) }
        inventory.setItem(slot, icon)
        if (canTake) holder.actions[slot] = Action.Take(id)
    }

    /** The set's pieces, helmet to boots. */
    private fun orderedPieces(set: SetBonusDefinition): List<String> {
        val definitions = items.current.definitions
        return set.pieces.sortedBy { definitions[it]?.armorSlot?.ordinal ?: Int.MAX_VALUE }
    }

    private fun chestPiece(set: SetBonusDefinition): String {
        val definitions = items.current.definitions
        return set.pieces.firstOrNull { definitions[it]?.armorSlot == ArmorSlot.CHEST } ?: orderedPieces(set).first()
    }

    private fun openCategory(player: Player, name: String, requestedPage: Int, staff: Boolean) {
        val grouped = ItemCategories.group(items.current.definitions.values)
        val category = ItemCategories.withFixedEntries(grouped).firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: return openHome(player, staff) // removed by a reload
        // Sets that live in this category come first as one icon each; their pieces and weapons are on the set's page.
        val allSets = loadedSets()
        val homes = ItemCategories.setHomes(grouped, allSets)
        val sets = allSets.filter { homes[it.id] == category.name }
        val onSetPages = sets.flatMap { it.pieces + ItemCategories.rowWeapons(it, category) }.toSet()
        val others = category.ids.filterNot(onSetPages::contains)
        val pages = ItemCategories.categoryPageCount(sets.size, others.size)
        val page = requestedPage.coerceIn(0, pages - 1)
        val holder = Holder(staff)
        val suffix = if (pages > 1) " (${page + 1}/$pages)" else ""
        val inventory = Bukkit.createInventory(holder, 54, title("${homeTitle(staff)} • ${category.name}$suffix"))
        holder.backing = inventory
        val canTake = staff && player.hasPermission(GIVE_PERMISSION)
        val here = Action.OpenCategory(category.name, page)
        for ((slot, cell) in ItemCategories.categoryLayout(sets.size, others.size, page)) {
            when (cell) {
                is ItemCategories.Cell.SetIcon -> setIcon(inventory, holder, slot, sets[cell.index], here)
                is ItemCategories.Cell.Item -> {
                    val id = others[cell.index]
                    val icon = items.create(id) ?: continue
                    icon.amount = 1
                    icon.editMeta { meta ->
                        meta.lore(meta.lore().orEmpty() + extraLore(id, staff, if (canTake) "Click: take 1 · Shift-click: take a stack" else null))
                    }
                    inventory.setItem(slot, icon)
                    if (canTake) holder.actions[slot] = Action.Take(id)
                }
            }
        }
        navigation(inventory, holder, page, pages) { Action.OpenCategory(category.name, it) }
        player.openInventory(inventory)
    }

    /**
     * What the browser adds under an item's own lore: how to get it, then (staff only) its id and the take hint.
     */
    private fun extraLore(id: String, staff: Boolean, takeHint: String?): List<Component> {
        val lore = ArrayList<Component>()
        val how = sources[id].orEmpty()
        if (how.isNotEmpty()) {
            lore += Component.empty()
            lore += plain("How to get:", NamedTextColor.LIGHT_PURPLE)
            how.mapTo(lore) { plain("  $it", NamedTextColor.GRAY) }
        }
        if (staff) {
            lore += Component.empty()
            lore += plain(id, NamedTextColor.DARK_GRAY)
            takeHint?.let { lore += plain(it, NamedTextColor.GRAY) }
        }
        return lore
    }

    private fun homeTitle(staff: Boolean): String = if (staff) "Custom items" else "Items"

    /** The bottom row: back to the categories, previous / next page, gray panes between. */
    private fun navigation(inventory: Inventory, holder: Holder, page: Int, pages: Int, open: (Int) -> Action) {
        for (slot in BACK_SLOT until 54) inventory.setItem(slot, pane(BORDER_PANE))
        inventory.setItem(BACK_SLOT, button(Material.ARROW, "Back to categories"))
        holder.actions[BACK_SLOT] = Action.Home
        if (page > 0) {
            inventory.setItem(PREVIOUS_SLOT, button(Material.SPECTRAL_ARROW, "Previous page"))
            holder.actions[PREVIOUS_SLOT] = open(page - 1)
        }
        if (page < pages - 1) {
            inventory.setItem(NEXT_SLOT, button(Material.SPECTRAL_ARROW, "Next page"))
            holder.actions[NEXT_SLOT] = open(page + 1)
        }
    }

    /**
     * Leaves a menu icon with just its picture, name and our lore: hides the vanilla tooltip lines (attributes,
     * enchantments, dye, trim, unbreakable, ...) that the custom item it is copied from would otherwise show.
     */
    private fun hideVanillaTooltip(icon: ItemStack) {
        val hidden = (icon.dataTypes + ALWAYS_HIDDEN) - TOOLTIP_KEPT
        icon.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay().hiddenComponents(hidden).build())
    }

    private fun pane(material: Material): ItemStack =
        ItemStack(material).apply { editMeta { it.isHideTooltip = true } }

    @EventHandler(priority = EventPriority.LOW)
    fun onClick(event: InventoryClickEvent) {
        val holder = event.view.topInventory.getHolder(false) as? Holder ?: return
        event.isCancelled = true
        val player = event.whoClicked as? Player ?: return
        if (event.clickedInventory != event.view.topInventory) return
        val staff = holder.staff
        when (val action = holder.actions[event.slot] ?: return) {
            Action.Home -> openHome(player, staff)
            is Action.OpenCategory -> openCategory(player, action.name, action.page, staff)
            is Action.OpenSets -> openSets(player, action.page, staff)
            is Action.OpenSet -> openSet(player, action.setId, action.back, staff)
            // Taking is only ever offered in the staff menu; checked again in case of a stale action.
            is Action.Take -> if (staff) take(player, action.id, stack = event.click == ClickType.SHIFT_LEFT || event.click == ClickType.SHIFT_RIGHT)
            is Action.TakeSet -> if (staff) items.current.sets.firstOrNull { it.id == action.setId }?.let { set ->
                orderedPieces(set).forEach { take(player, it, stack = false) }
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onDrag(event: InventoryDragEvent) {
        if (event.view.topInventory.getHolder(false) is Holder) event.isCancelled = true
    }

    private fun take(player: Player, id: String, stack: Boolean) {
        if (!player.hasPermission(GIVE_PERMISSION)) return // permission removed while the menu was open
        val template = items.create(id) ?: return player.sendMessage(Messages.unknownCustomItem(id))
        val amount = if (stack) template.maxStackSize else 1
        for (size in ConfigParser.splitIntoStacks(amount, template.maxStackSize)) {
            val item = template.clone().apply { this.amount = size }
            player.inventory.addItem(item).values.forEach { player.world.dropItemNaturally(player.location, it) }
        }
        player.sendMessage(Messages.gaveCustomItem(amount, id, player.name))
    }

    private fun button(material: Material, name: String): ItemStack =
        ItemStack(material).apply { editMeta { it.displayName(plain(name, NamedTextColor.YELLOW)) } }

    private fun title(text: String): Component = Component.text(text, NamedTextColor.DARK_PURPLE)

    private fun plain(text: String, color: NamedTextColor): Component =
        Component.text(text, color).decoration(TextDecoration.ITALIC, false)

    companion object {
        const val GIVE_PERMISSION = "femitems.give"
        /** Hidden on menu icons even when only the item's prototype has them (armour's default attributes). */
        private val ALWAYS_HIDDEN: Set<DataComponentType> = setOf(
            DataComponentTypes.ATTRIBUTE_MODIFIERS, DataComponentTypes.ENCHANTMENTS, DataComponentTypes.STORED_ENCHANTMENTS,
            DataComponentTypes.DYED_COLOR, DataComponentTypes.TRIM, DataComponentTypes.UNBREAKABLE,
            DataComponentTypes.EQUIPPABLE, DataComponentTypes.DAMAGE, DataComponentTypes.MAX_DAMAGE,
        )
        /** What a menu icon still shows: its name and our lore. */
        private val TOOLTIP_KEPT: Set<DataComponentType> = setOf(
            DataComponentTypes.CUSTOM_NAME, DataComponentTypes.ITEM_NAME, DataComponentTypes.LORE, DataComponentTypes.TOOLTIP_DISPLAY,
        )
        private const val BACK_SLOT = 45
        private const val PREVIOUS_SLOT = 48
        private const val NEXT_SLOT = 50
        private val BORDER_PANE = Material.GRAY_STAINED_GLASS_PANE
        private val SET_PANE = Material.BLACK_STAINED_GLASS_PANE
        // A set's page: the armour in a column (column 2), its weapon beside the chestplate, the bonus on the right.
        private const val SET_HEAD_SLOT = 11
        private const val SET_CHEST_SLOT = 20
        private const val SET_LEGS_SLOT = 29
        private const val SET_FEET_SLOT = 38
        private val SET_WEAPON_SLOTS = listOf(21, 22)
        private const val SET_INFO_SLOT = 24
        private const val SET_TAKE_SLOT = 33
        /** Menu icons for a fixed category with no items. */
        private val EMPTY_ICONS = mapOf(ItemCategories.WEAPONS to Material.IRON_SWORD, ItemCategories.TOOLS to Material.IRON_PICKAXE)
    }
}
