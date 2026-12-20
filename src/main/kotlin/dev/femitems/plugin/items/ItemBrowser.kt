package dev.femitems.plugin.items

import dev.femitems.plugin.MessageTexts
import dev.femitems.plugin.ConfigParser
import dev.femitems.plugin.CookingRecipeDefinition
import dev.femitems.plugin.Ingredient
import dev.femitems.plugin.Messages
import dev.femitems.plugin.RecipeDefinition
import dev.femitems.plugin.ShapedRecipeDefinition
import dev.femitems.plugin.ShapelessRecipeDefinition
import dev.femitems.plugin.SmithingRecipeDefinition
import dev.femitems.plugin.bedrock.BedrockForms
import dev.femitems.plugin.bedrock.BedrockTexts
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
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

    /** Items per page of [page]: five rows, with the bottom row for navigation. */
    const val PAGE_SIZE = 45

    /** A category page's grid: 7 columns inside the border, 4 rows between the header row and the navigation. */
    const val GRID_COLUMNS = 7
    const val GRID_ROWS = 4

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
    val ARMOR_SETS: String get() = MessageTexts.words("menus.armor-sets")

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

    /**
     * The rows of a category page: set icons first, then the items from a fresh row; at most 7 per row. [menuRows]
     * (by item index, `menu-row:` in items.yml) groups items: each number gets its own row(s), lowest first, before
     * the items without one.
     */
    private fun gridRows(setCount: Int, itemCount: Int, menuRows: List<Int?> = emptyList()): List<List<Cell>> {
        val items = (0 until itemCount).map { Cell.Item(it) }
        val numbered = items.filter { menuRows.getOrNull(it.index) != null }.groupBy { menuRows[it.index]!! }.toSortedMap().values
        val rest = items.filter { menuRows.getOrNull(it.index) == null }
        return (0 until setCount).map { Cell.SetIcon(it) }.chunked(GRID_COLUMNS) +
            numbered.flatMap { it.chunked(GRID_COLUMNS) } + rest.chunked(GRID_COLUMNS)
    }

    /** Pages of a category with [setCount] set icons and [itemCount] items. */
    fun categoryPageCount(setCount: Int, itemCount: Int, menuRows: List<Int?> = emptyList()): Int =
        maxOf(1, (gridRows(setCount, itemCount, menuRows).size + GRID_ROWS - 1) / GRID_ROWS)

    /**
     * Slot -> what goes there on [page] of a 6-row category page: rows 1-4 inside the border, each row centred
     * (a row of 3 sits in the middle), set icons on their own rows before the items.
     */
    fun categoryLayout(setCount: Int, itemCount: Int, page: Int, menuRows: List<Int?> = emptyList()): Map<Int, Cell> {
        val rows = gridRows(setCount, itemCount, menuRows)
        val clamped = page.coerceIn(0, categoryPageCount(setCount, itemCount, menuRows) - 1)
        val cells = LinkedHashMap<Int, Cell>()
        rows.drop(clamped * GRID_ROWS).take(GRID_ROWS).forEachIndexed { row, cellsInRow ->
            centredRow(row + 1, cellsInRow.size).zip(cellsInRow).forEach { (slot, cell) -> cells[slot] = cell }
        }
        return cells
    }

    /** Slots for [count] entries of a menu with a one-slot border, 7 per row from row 1, each row centred. */
    fun centredSlots(count: Int): List<Int> =
        (0 until count).chunked(GRID_COLUMNS).flatMapIndexed { row, entries -> centredRow(row + 1, entries.size) }

    /** [count] (1-7) slots in the middle of [row], inside the border. */
    private fun centredRow(row: Int, count: Int): List<Int> {
        val start = row * 9 + 1 + (GRID_COLUMNS - count) / 2
        return (start until start + count).toList()
    }

    /**
     * The menu order: the names listed in items.yml's `categories:` first, in that order (case-insensitive), then
     * the rest in their default order.
     */
    fun ordered(names: List<String>, preferred: List<String>): List<String> {
        val rank = preferred.withIndex().associate { (index, name) -> name.lowercase(Locale.ROOT) to index }
        return names.withIndex().sortedWith(compareBy({ rank[it.value.lowercase(Locale.ROOT)] ?: Int.MAX_VALUE }, { it.index })).map { it.value }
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
        val immune = set.immuneTo.map { words(it.key) } + if (set.freezeImmune) listOf(MessageTexts.words("menus.freezing")) else emptyList()
        if (immune.isNotEmpty()) lines += MessageTexts.words("menus.immune-to", "things" to immune.joinToString(", "))
        set.whenHit?.let(::describeWhenHit)?.let(lines::add)
        if (set.healOnKill > 0) {
            val hearts = set.healOnKill / 2
            lines += MessageTexts.words(if (hearts == 1.0) "menus.heal-per-kill-one" else "menus.heal-per-kill", "hearts" to number(hearts))
        }
        set.weapon?.let { weapon ->
            val names = weapon.items.joinToString(" or ") { words(it.substringAfter(':')) }
            lines += MessageTexts.words("menus.with-weapon", "weapons" to names, "bonus" to weapon.attributes.joinToString(", ", transform = ::describeAttribute))
        }
        return lines
    }

    private fun describeWhenHit(effect: WhenHitEffect): String? {
        val parts = ArrayList<String>()
        effect.effect?.let { parts += MessageTexts.words("menus.when-hit-effect", "effect" to words(it.key) + (if (effect.level > 1) " " + roman(effect.level) else ""),
            "seconds" to number(effect.durationSeconds)) }
        if (effect.fireSeconds > 0) parts += MessageTexts.words("menus.when-hit-fire", "seconds" to number(effect.fireSeconds))
        if (effect.damage > 0) parts += MessageTexts.words("menus.when-hit-damage", "damage" to number(effect.damage))
        if (parts.isEmpty()) return null
        val chance = if (effect.chancePercent >= 100.0) "" else "${number(effect.chancePercent)}%: "
        return MessageTexts.words("menus.when-hit", "chance" to chance, "effects" to parts.joinToString(", "))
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
 * - Items made by a recipe say so; clicking one (right-click in the staff menu) shows the recipe.
 *
 * Threading: opened and clicked on the viewing player's own thread; item data is read from the immutable
 * [CustomItemService.current] snapshot, so a reload while the menu is open is safe.
 */
class ItemBrowser(private val plugin: JavaPlugin, private val items: CustomItemService) : Listener {

    /** "How to get" lines per item id (see [ItemSources]), swapped on reload. */
    @Volatile
    var sources: Map<String, List<String>> = emptyMap()

    /** The recipes that make each custom item (see [RecipeLayout.byResult]), swapped on reload. */
    @Volatile
    var recipes: Map<String, List<RecipeDefinition>> = emptyMap()

    private sealed interface Action {
        data class OpenCategory(val name: String, val page: Int) : Action
        data class OpenSets(val page: Int) : Action
        data object Home : Action
        /**
         * An item icon: [take] = the staff menu gives it on a click (right-click shows the recipe instead);
         * otherwise a click shows its recipe, if it has one. [back] is the page it is on.
         */
        data class ItemCell(val id: String, val take: Boolean, val back: Action) : Action
        /** The [index]th recipe that makes [id]; [back] is where its Back button leads. */
        data class OpenRecipe(val id: String, val index: Int, val back: Action) : Action
        data class TakeSet(val setId: String) : Action
        /** One set's page; [back] is where its Back button leads (the category or Armor Sets page it came from). */
        data class OpenSet(val setId: String, val back: Action) : Action
    }

    /** [staff]: opened with `/femitems gui` (ids, taking items) rather than the players' `/items`. */
    private class Holder(val staff: Boolean) : InventoryHolder {
        val actions = HashMap<Int, Action>()
        /** Bedrock forms only: a short second line for a slot's button (e.g. a tab's item count). */
        val details = HashMap<Int, String>()
        /** The page this is, to show again after taking items from a Bedrock form. */
        var here: Action? = null
        lateinit var backing: Inventory
        override fun getInventory(): Inventory = backing
    }

    /**
     * Opens the category overview; call on [player]'s thread. [staff] = `/femitems gui`, false = `/items`.
     * Entries sit centred inside a gray border, in items.yml's `categories:` order; players don't see empty tabs.
     */
    fun openHome(player: Player, staff: Boolean = true) {
        val current = items.current
        if (current.definitions.isEmpty()) {
            player.sendMessage(Messages.customItems(emptyList()))
            return
        }
        val allSets = loadedSets()
        val grouped = ItemCategories.group(shown(staff))
        val homes = ItemCategories.setHomes(grouped, allSets)
        val sets = allSets.filter { homes[it.id] == null } // the rest are shown inside their own category
        val categories = ItemCategories.withFixedEntries(ItemCategories.withoutSetOnly(grouped, allSets.flatMap { it.pieces }.toSet()))
            // Staff keep the always-there Weapons and Tools entries; players only see tabs with something in them.
            .filter { staff || it.ids.isNotEmpty() }
        val byName = categories.associateBy { it.name }
        val names = ItemCategories.ordered(
            categories.map { it.name } + listOfNotNull(ItemCategories.ARMOR_SETS.takeIf { sets.isNotEmpty() && it !in byName }),
            current.categories.map { it.name },
        ).take(ItemCategories.GRID_COLUMNS * ItemCategories.GRID_ROWS)
        val rows = ((names.size + ItemCategories.GRID_COLUMNS - 1) / ItemCategories.GRID_COLUMNS).coerceIn(1, ItemCategories.GRID_ROWS)
        val size = (rows + 2) * 9
        val holder = Holder(staff)
        val title = title(homeTitle(staff))
        val inventory = Bukkit.createInventory(holder, size, title)
        holder.backing = inventory
        holder.here = Action.Home
        for (slot in 0 until size) inventory.setItem(slot, pane(BORDER_PANE))
        for ((slot, name) in ItemCategories.centredSlots(names.size).zip(names)) {
            val style = style(name)
            val category = byName[name]
            val icon: ItemStack
            val counts: List<String>
            if (category == null) {
                // The Armor Sets entry: every set with no category of its own.
                icon = styleIcon(style) ?: items.create(chestPiece(sets.first())) ?: ItemStack(Material.IRON_CHESTPLATE)
                counts = listOf("${sets.size} set${if (sets.size == 1) "" else "s"} with a full-set bonus")
                holder.actions[slot] = Action.OpenSets(0)
            } else {
                icon = styleIcon(style) ?: category.ids.firstOrNull()?.let(items::create) ?: ItemStack(EMPTY_ICONS[category.name] ?: Material.CHEST)
                val setCount = allSets.count { homes[it.id] == category.name }
                counts = listOfNotNull(
                    "${category.ids.size} item${if (category.ids.size == 1) "" else "s"}",
                    if (setCount > 0) "$setCount armour set${if (setCount == 1) "" else "s"}" else null,
                )
                holder.actions[slot] = Action.OpenCategory(category.name, 0)
            }
            holder.details[slot] = counts.joinToString(" · ")
            icon.amount = 1
            icon.editMeta { meta ->
                meta.displayName(heading(name, style))
                val lore = ArrayList<Component>()
                style?.description?.mapTo(lore) { CustomItemService.legacy(it).colorIfAbsent(NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false) }
                if (lore.isNotEmpty()) lore += Component.empty()
                lore += plain(counts.joinToString(" · "), NamedTextColor.DARK_GRAY)
                lore += plain("» Click to open", NamedTextColor.YELLOW)
                meta.lore(lore)
            }
            hideVanillaTooltip(icon)
            inventory.setItem(slot, icon)
        }
        if (bedrockMenu(player, title, inventory, holder)) return
        player.openInventory(inventory)
    }

    /** Every set with no category of its own, one icon each; clicking one opens its page. */
    private fun openSets(player: Player, requestedPage: Int, staff: Boolean) {
        val allSets = loadedSets()
        val homes = ItemCategories.setHomes(ItemCategories.group(shown(staff)), allSets)
        val sets = allSets.filter { homes[it.id] == null }
        if (sets.isEmpty()) return openHome(player, staff) // removed by a reload
        openGrid(player, staff, ItemCategories.ARMOR_SETS, sets, emptyList(), requestedPage) { Action.OpenSets(it) }
    }

    /** A tab's style from items.yml's `categories:` (null = default look). */
    private fun style(name: String): CategoryStyle? =
        items.current.categories.firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** The style's own icon: a custom item or a vanilla one. */
    private fun styleIcon(style: CategoryStyle?): ItemStack? {
        val icon = style?.icon ?: return null
        return if (icon.startsWith("minecraft:")) Material.matchMaterial(icon)?.let(::ItemStack) else items.create(icon)
    }

    /** A tab's name: bold, in its colour. */
    private fun heading(name: String, style: CategoryStyle?): Component =
        Component.text(name, style?.color?.let(TextColor::fromHexString) ?: NamedTextColor.LIGHT_PURPLE)
            .decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, true)

    /**
     * A tab's page: a border in the tab's pane colour with its icon at the top, the set icons and then the items in
     * centred rows of up to 7, and the navigation row at the bottom.
     */
    private fun openGrid(
        player: Player, staff: Boolean, name: String, sets: List<SetBonusDefinition>, others: List<String>,
        requestedPage: Int, open: (Int) -> Action,
    ) {
        val menuRows = others.map { items.current.definitions[it]?.menuRow }
        val pages = ItemCategories.categoryPageCount(sets.size, others.size, menuRows)
        val page = requestedPage.coerceIn(0, pages - 1)
        val style = style(name)
        val holder = Holder(staff)
        val suffix = if (pages > 1) " (${page + 1}/$pages)" else ""
        val title = title("${homeTitle(staff)} • $name$suffix")
        val inventory = Bukkit.createInventory(holder, 54, title)
        holder.backing = inventory
        val border = pane(style?.pane ?: BORDER_PANE)
        for (slot in 0 until 54) {
            val inside = slot / 9 in 1..ItemCategories.GRID_ROWS && slot % 9 in 1..ItemCategories.GRID_COLUMNS
            if (!inside) inventory.setItem(slot, border)
        }
        // The header: the tab's icon with its name and description.
        val header = styleIcon(style) ?: sets.firstOrNull()?.let { items.create(chestPiece(it)) } ?: others.firstOrNull()?.let(items::create)
        header?.let { icon ->
            icon.amount = 1
            icon.editMeta { meta ->
                meta.displayName(heading(name, style))
                meta.lore(style?.description.orEmpty().map { CustomItemService.legacy(it).colorIfAbsent(NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false) })
            }
            hideVanillaTooltip(icon)
            inventory.setItem(HEADER_SLOT, icon)
        }
        val canTake = staff && player.hasPermission(GIVE_PERMISSION)
        val here = open(page)
        holder.here = here
        for ((slot, cell) in ItemCategories.categoryLayout(sets.size, others.size, page, menuRows)) {
            when (cell) {
                is ItemCategories.Cell.SetIcon -> setIcon(inventory, holder, slot, sets[cell.index], here)
                is ItemCategories.Cell.Item -> {
                    val id = others[cell.index]
                    val icon = items.create(id) ?: continue
                    icon.amount = 1
                    val takeThis = canTake && takeable(id)
                    icon.editMeta { meta ->
                        meta.lore(meta.lore().orEmpty() + extraLore(id, staff, if (takeThis) MessageTexts.words("menus.click-take-stack") else null))
                    }
                    inventory.setItem(slot, icon)
                    holder.actions[slot] = Action.ItemCell(id, takeThis, here)
                }
            }
        }
        navigation(inventory, holder, page, pages, open)
        if (bedrockMenu(player, title, inventory, holder)) return
        player.openInventory(inventory)
    }

    /** The items a menu lists: everything for staff, only `player-menu` items in `/items`. */
    private fun shown(staff: Boolean): Collection<CustomItemDefinition> =
        items.current.definitions.values.let { all -> if (staff) all else all.filter(CustomItemDefinition::playerMenu) }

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
            meta.lore(bonusLore(set) + listOf(Component.empty(), plain(MessageTexts.words("menus.click-see-set"), NamedTextColor.YELLOW)))
            meta.setEnchantmentGlintOverride(true)
        }
        hideVanillaTooltip(icon)
        inventory.setItem(slot, icon)
        holder.actions[slot] = Action.OpenSet(set.id, from)
        holder.details[slot] = MessageTexts.words("menus.set-details", "pieces" to set.pieces.size)
    }

    private fun bonusLore(set: SetBonusDefinition): List<Component> =
        listOf(plain(MessageTexts.words("menus.full-set-bonus"), NamedTextColor.LIGHT_PURPLE)) +
            ItemCategories.describeBonus(set).map { plain("  $it", NamedTextColor.GRAY) }

    /**
     * One set on its own page, laid out like someone wearing it: helmet, chestplate, leggings and boots in a
     * column, the set's weapon beside the chestplate, the bonus on the right, and (with `femitems.give`) a button
     * that gives the whole set. Everything else is a pane, so nothing floats.
     */
    private fun openSet(player: Player, setId: String, back: Action, staff: Boolean) {
        val set = loadedSets().firstOrNull { it.id == setId } ?: return openHome(player, staff) // removed by a reload
        val grouped = ItemCategories.group(shown(staff))
        val home = ItemCategories.setHomes(grouped, loadedSets())[set.id]?.let { name -> grouped.firstOrNull { it.name == name } }
        val holder = Holder(staff)
        val title = CustomItemService.legacy(set.name ?: set.key)
        val inventory = Bukkit.createInventory(holder, 54, title)
        holder.backing = inventory
        for (slot in 0 until 54) inventory.setItem(slot, pane(SET_PANE))
        val canTake = staff && player.hasPermission(GIVE_PERMISSION)
        val definitions = items.current.definitions
        val here = Action.OpenSet(set.id, back)
        holder.here = here
        for (id in set.pieces) {
            val slot = when (definitions[id]?.armorSlot) {
                ArmorSlot.HEAD -> SET_HEAD_SLOT
                ArmorSlot.CHEST -> SET_CHEST_SLOT
                ArmorSlot.LEGS -> SET_LEGS_SLOT
                ArmorSlot.FEET -> SET_FEET_SLOT
                null -> continue
            }
            piece(inventory, holder, slot, id, canTake, staff, here)
        }
        // Weapons: the set's own (with-weapon) ones that live in the same tab, held beside the chestplate.
        ItemCategories.rowWeapons(set, home).take(SET_WEAPON_SLOTS.size).forEachIndexed { index, id ->
            piece(inventory, holder, SET_WEAPON_SLOTS[index], id, canTake, staff, here)
        }
        val info = ItemStack(Material.NETHER_STAR)
        info.editMeta { meta ->
            meta.displayName(CustomItemService.legacy(set.name ?: set.key))
            meta.lore(bonusLore(set) + listOf(Component.empty(), plain(MessageTexts.words("menus.wear-all", "pieces" to set.pieces.size), NamedTextColor.DARK_GRAY)))
        }
        inventory.setItem(SET_INFO_SLOT, info)
        if (canTake) {
            inventory.setItem(SET_TAKE_SLOT, button(Material.CHEST, MessageTexts.words("menus.take-set")))
            holder.actions[SET_TAKE_SLOT] = Action.TakeSet(set.id)
        }
        inventory.setItem(BACK_SLOT, button(Material.ARROW, MessageTexts.words("menus.back")))
        holder.actions[BACK_SLOT] = back
        // Bedrock: the pieces helmet to boots, then the weapons, then the buttons.
        val order = listOf(SET_HEAD_SLOT, SET_CHEST_SLOT, SET_LEGS_SLOT, SET_FEET_SLOT) + SET_WEAPON_SLOTS + listOf(SET_TAKE_SLOT, BACK_SLOT)
        if (bedrockMenu(player, title, inventory, holder, order)) return
        player.openInventory(inventory)
    }

    private fun piece(inventory: Inventory, holder: Holder, slot: Int, id: String, canTakeAny: Boolean, staff: Boolean, here: Action) {
        val icon = items.create(id) ?: return
        val canTake = canTakeAny && takeable(id)
        icon.amount = 1
        icon.editMeta { meta -> meta.lore(meta.lore().orEmpty() + extraLore(id, staff, if (canTake) MessageTexts.words("menus.click-take") else null)) }
        inventory.setItem(slot, icon)
        holder.actions[slot] = Action.ItemCell(id, canTake, here)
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
        val grouped = ItemCategories.group(shown(staff))
        val category = ItemCategories.withFixedEntries(grouped).firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: return openHome(player, staff) // removed by a reload
        // Sets that live in this category come first as one icon each; their pieces and weapons are on the set's page.
        val allSets = loadedSets()
        val homes = ItemCategories.setHomes(grouped, allSets)
        val sets = allSets.filter { homes[it.id] == category.name }
        val onSetPages = sets.flatMap { it.pieces + ItemCategories.rowWeapons(it, category) }.toSet()
        val others = category.ids.filterNot(onSetPages::contains)
        openGrid(player, staff, category.name, sets, others, requestedPage) { Action.OpenCategory(category.name, it) }
    }

    /**
     * What the browser adds under an item's own lore: how to get it, then (staff only) its id and the take hint.
     */
    private fun extraLore(id: String, staff: Boolean, takeHint: String?): List<Component> {
        val lore = infoLore(id, staff)
        if (staff) takeHint?.let { lore += plain(it, NamedTextColor.GRAY) }
        if (recipes[id].orEmpty().isNotEmpty()) {
            if (!staff) lore += Component.empty()
            lore += plain(if (takeHint != null) "Right-click: see the recipe" else "» Click to see the recipe", NamedTextColor.YELLOW)
        }
        return lore
    }

    /** How to get the item, then (staff only) its id. */
    private fun infoLore(id: String, staff: Boolean): ArrayList<Component> {
        val lore = ArrayList<Component>()
        val how = sources[id].orEmpty()
        if (how.isNotEmpty()) {
            lore += Component.empty()
            lore += plain(MessageTexts.words("menus.how-to-get"), NamedTextColor.LIGHT_PURPLE)
            how.mapTo(lore) { plain("  $it", NamedTextColor.GRAY) }
        }
        if (staff) {
            lore += Component.empty()
            lore += plain(id, NamedTextColor.DARK_GRAY)
        }
        return lore
    }

    /**
     * One recipe that makes [id], laid out like the station: a 3x3 crafting grid, a furnace input or the three
     * smithing slots, an arrow and the result, with the station on top. A custom ingredient that has a recipe
     * of its own opens that one on a click. Several recipes are paged.
     */
    private fun openRecipe(player: Player, id: String, requestedIndex: Int, back: Action, staff: Boolean) {
        val list = recipes[id].orEmpty()
        if (list.isEmpty()) return navigate(player, back, staff) // removed by a reload
        val index = requestedIndex.coerceIn(0, list.size - 1)
        val recipe = list[index]
        val holder = Holder(staff)
        val suffix = if (list.size > 1) " (${index + 1}/${list.size})" else ""
        val title = title(MessageTexts.words("menus.recipe-title", "item" to plainName(id)) + suffix)
        if (recipeForm(player, title, id, list, index, back, staff)) return
        val inventory = Bukkit.createInventory(holder, 54, title)
        holder.backing = inventory
        val inputs = RecipeLayout.inputs(recipe)
        val open = if (recipe is ShapedRecipeDefinition || recipe is ShapelessRecipeDefinition) RecipeLayout.GRID.flatten().toSet() else inputs.keys
        for (slot in 0 until 54) if (slot !in open && slot != RecipeLayout.RESULT_SLOT) inventory.setItem(slot, pane(SET_PANE))
        inventory.setItem(RecipeLayout.STATION_SLOT, station(recipe))
        val here = Action.OpenRecipe(id, index, back)
        for ((slot, ingredient) in inputs) {
            inventory.setItem(slot, ingredientIcon(ingredient))
            if (ingredient is Ingredient.Custom && recipes[ingredient.id].orEmpty().isNotEmpty()) {
                holder.actions[slot] = Action.ItemCell(ingredient.id, take = false, back = here)
            }
        }
        inventory.setItem(RecipeLayout.ARROW_SLOT, button(Material.ARROW, "Makes"))
        items.create(id, recipe.result.amount.coerceIn(1, 99))?.let { inventory.setItem(RecipeLayout.RESULT_SLOT, it) }
        inventory.setItem(BACK_SLOT, button(Material.ARROW, MessageTexts.words("menus.back")))
        holder.actions[BACK_SLOT] = back
        if (list.size > 1) inventory.setItem(PAGE_SLOT, button(Material.PAPER, MessageTexts.words("menus.recipe-page", "recipe" to index + 1, "recipes" to list.size)))
        if (index > 0) {
            inventory.setItem(PREVIOUS_SLOT, button(Material.SPECTRAL_ARROW, MessageTexts.words("menus.previous-recipe")))
            holder.actions[PREVIOUS_SLOT] = Action.OpenRecipe(id, index - 1, back)
        }
        if (index < list.size - 1) {
            inventory.setItem(NEXT_SLOT, button(Material.SPECTRAL_ARROW, MessageTexts.words("menus.next-recipe")))
            holder.actions[NEXT_SLOT] = Action.OpenRecipe(id, index + 1, back)
        }
        player.openInventory(inventory)
    }

    /** The recipe's station, named, with what else to know (shapeless, cooking time). */
    private fun station(recipe: RecipeDefinition): ItemStack {
        val (material, name, notes) = when (recipe) {
            is ShapedRecipeDefinition -> Triple(Material.CRAFTING_TABLE, MessageTexts.words("menus.crafting-table"), emptyList())
            is ShapelessRecipeDefinition -> Triple(Material.CRAFTING_TABLE, MessageTexts.words("menus.crafting-table"), listOf(MessageTexts.words("menus.any-arrangement")))
            is CookingRecipeDefinition -> Triple(
                when (recipe.machines.firstOrNull()) {
                    dev.femitems.plugin.CookingMachine.BLAST_FURNACE -> Material.BLAST_FURNACE
                    dev.femitems.plugin.CookingMachine.SMOKER -> Material.SMOKER
                    dev.femitems.plugin.CookingMachine.CAMPFIRE -> Material.CAMPFIRE
                    else -> Material.FURNACE
                },
                recipe.machines.joinToString(" / ") { machine -> machine.configName.split('_').joinToString(" ") { it.replaceFirstChar(Char::titlecase) } },
                listOf(MessageTexts.words("menus.cooks-in", "time" to RecipeLayout.seconds(recipe.cookTime))),
            )
            is SmithingRecipeDefinition -> Triple(Material.SMITHING_TABLE, MessageTexts.words("menus.smithing-table"), emptyList())
        }
        return ItemStack(material).apply {
            editMeta { meta ->
                meta.displayName(plain(name, NamedTextColor.LIGHT_PURPLE))
                meta.lore(notes.map { plain(it, NamedTextColor.GRAY) })
            }
        }
    }

    private fun ingredientIcon(ingredient: Ingredient): ItemStack = when (ingredient) {
        is Ingredient.Vanilla -> ingredient.material.takeIf(Material::isItem)?.let(::ItemStack) ?: ItemStack(Material.BARRIER)
        is Ingredient.Custom -> items.create(ingredient.id)?.also { icon ->
            if (recipes[ingredient.id].orEmpty().isNotEmpty()) {
                icon.editMeta { meta -> meta.lore(meta.lore().orEmpty() + listOf(Component.empty(), plain("» Click to see its recipe", NamedTextColor.YELLOW))) }
            }
        } ?: button(Material.BARRIER, ingredient.id)
    }

    /** A custom item's plain display name (its key when it has none). */
    private fun plainName(id: String): String {
        val definition = items.current.definitions[id] ?: return id
        return definition.name?.let { PlainTextComponentSerializer.plainText().serialize(CustomItemService.legacy(it)) } ?: definition.key
    }

    private fun homeTitle(staff: Boolean): String = MessageTexts.words(if (staff) "menus.home-staff" else "menus.home")

    /** The bottom row (over the border): back to the categories, previous / next page and where you are. */
    private fun navigation(inventory: Inventory, holder: Holder, page: Int, pages: Int, open: (Int) -> Action) {
        inventory.setItem(BACK_SLOT, button(Material.ARROW, MessageTexts.words("menus.back-to-categories")))
        holder.actions[BACK_SLOT] = Action.Home
        if (pages > 1) inventory.setItem(PAGE_SLOT, button(Material.PAPER, MessageTexts.words("menus.page", "page" to page + 1, "pages" to pages)))
        if (page > 0) {
            inventory.setItem(PREVIOUS_SLOT, button(Material.SPECTRAL_ARROW, MessageTexts.words("menus.previous-page")))
            holder.actions[PREVIOUS_SLOT] = open(page - 1)
        }
        if (page < pages - 1) {
            inventory.setItem(NEXT_SLOT, button(Material.SPECTRAL_ARROW, MessageTexts.words("menus.next-page")))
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
            // Taking is only ever offered in the staff menu; checked again in case of a stale action.
            is Action.ItemCell -> when {
                staff && action.take && event.click != ClickType.RIGHT ->
                    take(player, action.id, stack = event.click == ClickType.SHIFT_LEFT || event.click == ClickType.SHIFT_RIGHT)
                recipes[action.id].orEmpty().isNotEmpty() -> openRecipe(player, action.id, 0, action.back, staff)
            }
            is Action.TakeSet -> if (staff) takeSet(player, action.setId)
            else -> navigate(player, action, staff)
        }
    }

    /** Opens the page an action leads to (not the take actions). */
    private fun navigate(player: Player, action: Action, staff: Boolean) {
        when (action) {
            Action.Home -> openHome(player, staff)
            is Action.OpenCategory -> openCategory(player, action.name, action.page, staff)
            is Action.OpenSets -> openSets(player, action.page, staff)
            is Action.OpenSet -> openSet(player, action.setId, action.back, staff)
            is Action.OpenRecipe -> openRecipe(player, action.id, action.index, action.back, staff)
            is Action.ItemCell, is Action.TakeSet -> Unit
        }
    }

    private fun takeSet(player: Player, setId: String) {
        items.current.sets.firstOrNull { it.id == setId }?.let { set -> orderedPieces(set).forEach { take(player, it, stack = false) } }
    }

    // ---------------------------------------------------------------- Bedrock forms

    /**
     * A page as a Bedrock form: one button per clickable slot (in [order], else slot order), and the slots without
     * an action (the tab's header, a set's bonus, "Page 1 of 3") as the form's text. Panes are left out.
     */
    private fun bedrockMenu(player: Player, title: Component, inventory: Inventory, holder: Holder, order: List<Int>? = null): Boolean {
        if (!BedrockForms.canUse(player)) return false
        val info = ArrayList<String>()
        for (slot in 0 until inventory.size) {
            val icon = inventory.getItem(slot) ?: continue
            if (slot in holder.actions || icon.itemMeta?.isHideTooltip == true) continue
            if (info.isNotEmpty()) info += ""
            info += BedrockForms.legacy(icon.effectiveName())
            icon.lore().orEmpty().mapTo(info, BedrockForms::legacy)
        }
        val buttons = (order ?: (0 until inventory.size).toList()).mapNotNull { slot ->
            val action = holder.actions[slot] ?: return@mapNotNull null
            val icon = inventory.getItem(slot) ?: return@mapNotNull null
            BedrockForms.Button(BedrockTexts.button(icon, holder.details[slot])) { formAction(player, action, holder) }
        }
        return BedrockForms.menu(plugin, player, BedrockForms.legacy(title), info.joinToString("\n"), buttons, null)
    }

    /** A Bedrock button press: what the chest click does; an item opens its own small form (take / recipe). */
    private fun formAction(player: Player, action: Action, holder: Holder) {
        val staff = holder.staff
        when (action) {
            is Action.ItemCell -> itemForm(player, action, staff)
            is Action.TakeSet -> {
                if (staff) takeSet(player, action.setId)
                holder.here?.let { navigate(player, it, staff) } // the chest stays open after taking
            }
            else -> navigate(player, action, staff)
        }
    }

    /**
     * One item for a Bedrock player: its lore and how to get it (Java players see that when hovering), with the
     * clicks the chest has as buttons: take one, take a stack (staff with `femitems.give`), see the recipe, back.
     */
    private fun itemForm(player: Player, cell: Action.ItemCell, staff: Boolean) {
        val icon = items.create(cell.id) ?: return navigate(player, cell.back, staff) // removed by a reload
        val content = BedrockForms.legacy(icon.lore().orEmpty() + infoLore(cell.id, staff))
        val buttons = ArrayList<BedrockForms.Button>()
        if (staff && cell.take) {
            buttons += BedrockForms.Button(MessageTexts.words("menus.take-one")) { take(player, cell.id, stack = false); itemForm(player, cell, staff) }
            buttons += BedrockForms.Button(MessageTexts.words("menus.take-stack")) { take(player, cell.id, stack = true); itemForm(player, cell, staff) }
        }
        if (recipes[cell.id].orEmpty().isNotEmpty()) {
            buttons += BedrockForms.Button(MessageTexts.words("menus.see-recipe")) { openRecipe(player, cell.id, 0, cell.back, staff) }
        }
        buttons += BedrockForms.Button(BedrockTexts.BACK) { navigate(player, cell.back, staff) }
        BedrockForms.menu(plugin, player, BedrockForms.legacy(icon.effectiveName()), content, buttons, null)
    }

    /**
     * A recipe for a Bedrock player, written out: the station, the ingredients row by row, what it makes. Custom
     * ingredients with a recipe of their own get a button to it, like clicking them in the chest.
     */
    private fun recipeForm(
        player: Player, title: Component, id: String, list: List<RecipeDefinition>, index: Int, back: Action, staff: Boolean,
    ): Boolean {
        if (!BedrockForms.canUse(player)) return false
        val recipe = list[index]
        val station = station(recipe)
        val lines = ArrayList<String>()
        lines += BedrockForms.legacy(station.effectiveName())
        station.lore().orEmpty().mapTo(lines, BedrockForms::legacy)
        lines += ""
        when (recipe) {
            is ShapedRecipeDefinition -> recipe.shape.forEachIndexed { row, line ->
                lines += "§dRow ${row + 1}:§r " + line.map { symbol -> recipe.ingredients[symbol]?.let(::ingredientName) ?: "-" }.joinToString(", ")
            }
            is ShapelessRecipeDefinition -> recipe.ingredients.map(::ingredientName).groupingBy { it }.eachCount()
                .forEach { (name, count) -> lines += "§d${count}x§r $name" }
            is CookingRecipeDefinition -> lines += "§dInput:§r " + ingredientName(recipe.ingredient)
            is SmithingRecipeDefinition -> {
                recipe.template?.let { lines += "§dTemplate:§r " + ingredientName(it) }
                lines += "§dBase:§r " + ingredientName(recipe.base)
                recipe.addition?.let { lines += "§dAddition:§r " + ingredientName(it) }
            }
        }
        lines += ""
        lines += "§dMakes:§r ${recipe.result.amount.coerceIn(1, 99)}x ${plainName(id)}"
        val here = Action.OpenRecipe(id, index, back)
        val buttons = ArrayList<BedrockForms.Button>()
        RecipeLayout.inputs(recipe).values.filterIsInstance<Ingredient.Custom>().map { it.id }.distinct()
            .filter { recipes[it].orEmpty().isNotEmpty() }
            .forEach { ingredient ->
                buttons += BedrockForms.Button("${plainName(ingredient)}\n§8${MessageTexts.words("menus.see-its-recipe")}") { openRecipe(player, ingredient, 0, here, staff) }
            }
        if (index > 0) buttons += BedrockForms.Button(MessageTexts.words("menus.previous-recipe")) { openRecipe(player, id, index - 1, back, staff) }
        if (index < list.size - 1) buttons += BedrockForms.Button(MessageTexts.words("menus.next-recipe")) { openRecipe(player, id, index + 1, back, staff) }
        buttons += BedrockForms.Button(BedrockTexts.BACK) { navigate(player, back, staff) }
        return BedrockForms.menu(plugin, player, BedrockForms.legacy(title), lines.joinToString("\n"), buttons, null)
    }

    private fun ingredientName(ingredient: Ingredient): String = when (ingredient) {
        is Ingredient.Vanilla -> ingredient.material.key.key.split('_').joinToString(" ") { part -> part.replaceFirstChar { it.titlecase(Locale.ROOT) } }
        is Ingredient.Custom -> plainName(ingredient.id)
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onDrag(event: InventoryDragEvent) {
        if (event.view.topInventory.getHolder(false) is Holder) event.isCancelled = true
    }

    /** `display-only: true` items are only shown, never handed out. */
    private fun takeable(id: String): Boolean = items.current.definitions[id]?.displayOnly != true

    private fun take(player: Player, id: String, stack: Boolean) {
        if (!player.hasPermission(GIVE_PERMISSION)) return // permission removed while the menu was open
        if (items.current.definitions[id]?.displayOnly == true) return player.sendMessage(Messages.displayOnlyItem(id))
        val template = items.create(id) ?: return player.sendMessage(Messages.unknownCustomItem(id))
        val amount = if (stack) template.maxStackSize else 1
        for (size in ConfigParser.splitIntoStacks(amount, template.maxStackSize)) {
            val item = template.clone().apply { this.amount = size }
            items.bind(item, player)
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
        private const val PAGE_SLOT = 49
        /** A tab page's header: its icon, top middle. */
        private const val HEADER_SLOT = 4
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
