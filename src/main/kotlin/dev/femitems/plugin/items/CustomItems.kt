package dev.femitems.plugin.items

import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/** Which worn-armour slot a custom item occupies when equipped. */
enum class ArmorSlot(val configName: String, val materialSuffix: String) {
    HEAD("head", "_HELMET"),
    CHEST("chest", "_CHESTPLATE"),
    LEGS("legs", "_LEGGINGS"),
    FEET("feet", "_BOOTS");

    companion object {
        fun forMaterial(material: Material): ArmorSlot? =
            if (material == Material.ELYTRA) CHEST else entries.firstOrNull { material.name.endsWith(it.materialSuffix) }
        fun fromConfig(name: String): ArmorSlot? = entries.firstOrNull { it.configName == name.lowercase(Locale.ROOT) }
    }
}

/** How an attribute modifier combines with the player's value (vanilla `add_value`, `add_multiplied_base`, `add_multiplied_total`). */
enum class ModifierOperation(val configName: String) {
    ADD("add"),
    MULTIPLY_BASE("multiply_base"),
    MULTIPLY_TOTAL("multiply_total");

    companion object {
        fun fromConfig(name: String): ModifierOperation? = entries.firstOrNull { it.configName == name.trim().lowercase(Locale.ROOT) }
    }
}

/**
 * One extra attribute modifier applied while the item is held or worn, on top of the base item's own
 * stats. [slot] is a vanilla slot group name (`mainhand`, `head`, `armor`, `any`...); null means the
 * item's natural slot (its armour slot, otherwise the main hand).
 */
data class AttributeSpec(
    val attribute: NamespacedKey,
    val amount: Double,
    val operation: ModifierOperation = ModifierOperation.ADD,
    val slot: String? = null,
)

/** What an item's right-click ability does, and which extra options it takes. */
enum class AbilityType(val configName: String, val options: List<String>) {
    /** Dash [ItemAbility.distance] blocks forward (horizontally), stopping at walls. */
    TELEPORT("teleport", listOf("distance")),
    /** Launch forward and up with [ItemAbility.power]. */
    LEAP("leap", listOf("power")),
    /** Restore [ItemAbility.amount] health (2 = one heart). */
    HEAL("heal", listOf("amount")),
    /** Give yourself [ItemAbility.effect] at [ItemAbility.level] for [ItemAbility.durationSeconds]. */
    EFFECT("effect", listOf("effect", "level", "duration")),
    /** Shoot a blaze fireball; [ItemAbility.incendiary] also sets blocks on fire. */
    FIREBALL("fireball", listOf("incendiary")),
    /** Strike lightning at the block you look at, up to [ItemAbility.distance] away. */
    LIGHTNING("lightning", listOf("distance", "damage", "fire")),
    /** Give a potion effect to every mob (and optionally player) within [ItemAbility.radius]. */
    AURA("aura", listOf("effect", "level", "duration", "radius", "players")),
    /** Freeze (powder-snow frost + Slowness) everything within [ItemAbility.radius]. */
    FREEZE("freeze", listOf("level", "duration", "radius", "players")),
    /** Damage everything within [ItemAbility.radius] and heal yourself for [ItemAbility.healPercent] of it. */
    DRAIN("drain", listOf("damage", "heal-percent", "radius", "players")),
    /** Knock everything within [ItemAbility.radius] away from you, optionally with damage. */
    SHOCKWAVE("shockwave", listOf("power", "damage", "radius", "players")),
    /** Shoot [ItemAbility.count] arrows in a spread. */
    VOLLEY("volley", listOf("count"));

    companion object {
        fun fromConfig(name: String): AbilityType? = entries.firstOrNull { it.configName == name.trim().lowercase(Locale.ROOT) }
    }
}

/** A right-click ability with a per-player cooldown; [cooldownMessage] may use `{seconds}`. */
data class ItemAbility(
    val type: AbilityType,
    val cooldownSeconds: Double,
    val cooldownMessage: String = DEFAULT_COOLDOWN_MESSAGE,
    val distance: Double = 0.0,
    val power: Double = 0.0,
    val amount: Double = 0.0,
    /** Potion effect id (e.g. `minecraft:speed`), for [AbilityType.EFFECT]. */
    val effect: NamespacedKey? = null,
    val level: Int = 1,
    val durationSeconds: Double = 0.0,
    val incendiary: Boolean = false,
    /** Lightning: true = real lightning (damage), false = harmless visual strike. */
    val damage: Boolean = true,
    /** Lightning: may it set blocks on fire. */
    val fire: Boolean = false,
    /** Area abilities: how far around the user they reach. */
    val radius: Double = 0.0,
    /** Area abilities: also affect other players (only where PvP is on). */
    val players: Boolean = false,
    /** Drain / shockwave: damage dealt to each target. */
    val damageAmount: Double = 0.0,
    /** Drain: share of the damage dealt that heals the user, 0-100. */
    val healPercent: Double = 0.0,
    /** Volley: number of arrows. */
    val count: Int = 0,
    /** Particles around the user when it is used (a particle without extra data); null = none. */
    val particle: String? = null,
    /** Sound played at the user when it is used; null = none. */
    val sound: String? = null,
    /** How many of [particle] burst out around the user. */
    val particleCount: Int = 30,
) {
    companion object {
        const val DEFAULT_COOLDOWN_MESSAGE = "&cWait {seconds} seconds"
    }
}

/**
 * A light, mostly cosmetic effect on every fully charged melee hit (`on-hit:` in items.yml): [particle] and
 * [sound] always, and with [chancePercent] a small extra: a potion [effect] on the target, [fireSeconds] of fire,
 * or [heal] health for the attacker. When that extra happens it can also show its own burst ([procParticle],
 * [procSound]) and a harmless [lightning] flash, so players see the hit that "landed".
 */
data class OnHitEffect(
    /** Bukkit particle name (e.g. `SNOWFLAKE`); null = none. */
    val particle: String? = null,
    val particleCount: Int = 8,
    /** Sound key (e.g. `minecraft:block.amethyst_block.chime`); null = none. */
    val sound: String? = null,
    /** 0-100: how often the extra (effect / fire / heal) happens. */
    val chancePercent: Double = 100.0,
    val effect: NamespacedKey? = null,
    val level: Int = 1,
    val durationSeconds: Double = 1.0,
    val fireSeconds: Double = 0.0,
    val heal: Double = 0.0,
    /** Particle burst only when the extra happens; null = none. */
    val procParticle: String? = null,
    val procParticleCount: Int = 20,
    /** Sound only when the extra happens; null = none. */
    val procSound: String? = null,
    /** A harmless lightning flash on the target when the extra happens. */
    val lightning: Boolean = false,
)

/**
 * Headline stats, written as the total the tooltip shows (`attack-damage: 12` = "12 Attack Damage").
 * Each one replaces the base item's own value for that attribute. [playerBase] is the player's base
 * value, which vanilla adds to the item modifier for display, so the modifier is `value - playerBase`.
 */
enum class ItemStat(val configName: String, val attribute: String, val playerBase: Double, val range: ClosedFloatingPointRange<Double>) {
    ATTACK_DAMAGE("attack-damage", "attack_damage", 1.0, 0.0..2048.0),
    ATTACK_SPEED("attack-speed", "attack_speed", 4.0, 0.01..1024.0),
    ARMOR("armor", "armor", 0.0, 0.0..30.0),
    ARMOR_TOUGHNESS("armor-toughness", "armor_toughness", 0.0, 0.0..20.0),
    KNOCKBACK_RESISTANCE("knockback-resistance", "knockback_resistance", 0.0, 0.0..1.0);

    /** The modifier amount that makes the tooltip and the player's value show exactly [value]. */
    fun modifierAmount(value: Double): Double = value - playerBase
}

/**
 * A fully custom item: a vanilla [material] for behaviour/stats plus its own model and texture from the
 * generated resource pack (`item_model` = [id]).
 */
data class CustomItemDefinition(
    val namespace: String,
    val key: String,
    val material: Material,
    val name: String?,
    val lore: List<String>,
    /**
     * Texture path inside the pack's `textures/` folder, without `.png` (e.g. `item/platinum_sword`); null = no
     * icon of its own, the item keeps its material's vanilla look (which also shows [trim] and [dyeColor]).
     */
    val texture: String?,
    /** Parent model: `minecraft:item/handheld` for tools/weapons, `minecraft:item/generated` otherwise. */
    val modelParent: String,
    val maxDurability: Int?,
    val maxStackSize: Int?,
    val unbreakable: Boolean,
    val enchants: Map<NamespacedKey, Int>,
    val attributes: List<AttributeSpec>,
    /** Headline stats replacing the base item's own values (see [ItemStat]). */
    val stats: Map<ItemStat, Double> = emptyMap(),
    /** Browser category (`/femitems gui`); null = automatic from the material (see [ItemCategories]). */
    val category: String? = null,
    /** Right-click ability (see [ItemAbility]); null = none. */
    val ability: ItemAbility? = null,
    /** Light effect on every fully charged hit (see [OnHitEffect]); null = none. */
    val onHit: OnHitEffect? = null,
    /** Kept on death instead of dropping. */
    val soulbound: Boolean = false,
    /**
     * Bound to the first player who gets it: they can't drop it, store it anywhere others can reach, or lose it on
     * death, and nobody else can pick it up (see [PersonalItemGuard]).
     */
    val personal: Boolean = false,
    /**
     * A skin: not handed out itself, its look (model, icon, worn texture) goes onto a player's own item of the same
     * material with `/femitems skin apply` or the API (see [CustomItemService.applySkin]). Hidden from /items.
     */
    val skin: Boolean = false,
    /** For a skin: the permission a player needs to wear it; null = [skinPermission]'s default `femitems.skins.<namespace>.<key>`. */
    val permission: String? = null,
    /**
     * `unlocks-skin: custom:storm_wings`: a skin voucher. Right-clicking it gives the player that skin's permission
     * (through `skin-vouchers.command` in config.yml) and uses it up (see [SkinVoucherService]).
     */
    val unlocksSkin: String? = null,
    /** Listed in the players' `/items` menu (false = staff only, e.g. ores players can't get). */
    val playerMenu: Boolean = true,
    /**
     * `menu-row: 2`: items of a category page with the same number share a row (centred), lowest number first,
     * after the set icons and before the items without one. Null = filled in after those, 7 per row.
     */
    val menuRow: Int? = null,
    /**
     * Only shown in `/items` (with its recipe), never handed out: another plugin makes the real item, FemItems just
     * shows players what it looks like and how it's made. Nobody can take it from the menu or `/femitems give` it,
     * and no drop or registered recipe may give it.
     */
    val displayOnly: Boolean = false,
    /** Announced to the whole server when a mob drops it. */
    val announce: Boolean = false,
    /** Hide the vanilla "When on Body / In Main Hand" attribute lines, for items whose lore says it all. */
    val hideAttributes: Boolean = false,
    /**
     * `jukebox-playable: false`: a music-disc base item loses its jukebox data, so no jukebox plays it and its tooltip
     * has no "C418 - 13" line; it just keeps the disc's look (a Mystery Disc).
     */
    val jukeboxPlayable: Boolean = true,
    /** Equipment asset id (`namespace:name`) giving the worn texture, for armour. */
    val equipment: String?,
    val armorSlot: ArmorSlot?,
    /** Sound played when it is put on, from its [equipment]'s `sound`/`caption`; null = the material's own. */
    val equipSound: String? = null,
    /**
     * `repair-with`: the only item that repairs it in an anvil, a custom item id or `minecraft:<item>`; null = the
     * material's own repair item (netherite gear: netherite ingots).
     */
    val repairWith: String? = null,
    /** A fixed armour trim (`trim: { pattern: tide, material: lapis }`); it can't be changed at a smithing table. */
    val trim: TrimSpec? = null,
    /** Dye colour (RGB) for leather armour, `color: "#7a1212"`. */
    val dyeColor: Int? = null,
    /** `glow: true`: the enchantment shimmer without any enchantment. */
    val glow: Boolean = false,
    /**
     * `prior-work: 2`: it comes as if it had been through an anvil this many times, so adding enchantments or
     * repairing it later costs more levels (anvil prior-work penalty = 2^n - 1).
     */
    val priorWork: Int = 0,
    /** Older plain items that turn into this one (see [ReplacedLook]). */
    val replaces: List<ReplacedLook> = emptyList(),
    /**
     * `model-file:` a Blockbench "Java Block/Item" model inside the pack's `models/` folder, without `.json`
     * (e.g. `molten_mace`); used instead of a flat [texture] (see [BlockbenchModel]). Null = none.
     */
    val modelFile: String? = null,
    /**
     * `consume-effects:` what eating or drinking it gives, replacing the base item's own effects (e.g. an enchanted
     * golden apple's); null = the base item's. Only for items that can be eaten or drunk.
     */
    val consumeEffects: List<ConsumeEffectSpec>? = null,
    /** `placeable: true`: right-clicking a block places its model there as a decoration (see [DecorationService]). */
    val placeable: Boolean = false,
    /** `aura:` faint particles around a player holding it (or wearing it, for armour); null = none. See [AuraService]. */
    val aura: ItemAura? = null,
    /** `held-scale: 1.25`: drawn this much bigger in the hands (first and third person); the icon stays the same. */
    val heldScale: Double? = null,
) {
    val id: String get() = "$namespace:$key"

    /** True when the resource pack has a model of its own for this item (so it gets an `item_model`). */
    val hasOwnModel: Boolean get() = texture != null || modelFile != null

    /** The permission node that unlocks this skin (other plugins grant it, e.g. a cosmetics shop or LuckPerms). */
    val skinPermission: String get() = permission ?: "femitems.skins.$namespace.$key"
}

/** An armour trim: [pattern] (e.g. `minecraft:tide`) in [material] (e.g. `minecraft:lapis`). */
data class TrimSpec(val pattern: NamespacedKey, val material: NamespacedKey)

/**
 * `replaces:` on an item: a plain (non-custom) item of the same material whose name and lore read exactly like
 * this (colours ignored) is turned into the custom item, e.g. copies crafted before a recipe result became a
 * custom item. Lore is required: players can rename items in an anvil but can't write lore.
 */
data class ReplacedLook(val name: String, val lore: List<String>)

/** A potion effect a set bonus gives while worn; [level] 1 = level I. */
data class SetEffect(val effect: NamespacedKey, val level: Int)

/**
 * `when-hit:` on a set: when a mob or player hits the wearer in melee, [particle] and [sound] always, and with
 * [chancePercent] a small extra on the attacker: a potion [effect], [fireSeconds] of fire, [damage] (like thorns),
 * or a harmless [lightning] flash.
 */
data class WhenHitEffect(
    val particle: String? = null,
    val particleCount: Int = 8,
    val sound: String? = null,
    val chancePercent: Double = 100.0,
    val effect: NamespacedKey? = null,
    val level: Int = 1,
    val durationSeconds: Double = 1.0,
    val fireSeconds: Double = 0.0,
    val damage: Double = 0.0,
    val lightning: Boolean = false,
)

/** `with-weapon:` on a set: extra [attributes] while the full set is worn and one of [items] is held. */
data class WeaponBonus(val items: List<String>, val attributes: List<AttributeSpec>)

/**
 * An armour set (`sets:` in a content pack): wearing every one of [pieces] (full item ids) gives [effects]
 * and [attributes] until a piece comes off.
 */
data class SetBonusDefinition(
    val namespace: String,
    val key: String,
    /** Shown when the bonus turns on/off (MiniMessage or `&` codes); null = the set id. */
    val name: String?,
    val pieces: List<String>,
    val effects: List<SetEffect>,
    val attributes: List<AttributeSpec>,
    /** `immune-to:` effects that can't be put on the wearer (and are removed when the set goes on). */
    val immuneTo: List<NamespacedKey> = emptyList(),
    /** `immune-to: [freezing]`: powder snow and frost attacks don't freeze the wearer. */
    val freezeImmune: Boolean = false,
    val whenHit: WhenHitEffect? = null,
    /** Health (2 = one heart) given back for every kill. */
    val healOnKill: Double = 0.0,
    val weapon: WeaponBonus? = null,
) {
    val id: String get() = "$namespace:$key"
}

/** One `consume-effects:` entry: [effect] at [level] (1 = I) for [durationSeconds]. */
/** Faint particles around whoever holds (or wears) the item: [count] of [particle] every [everyTicks] ticks. */
data class ItemAura(val particle: String, val count: Int = 2, val everyTicks: Int = 20)

data class ConsumeEffectSpec(val effect: NamespacedKey, val level: Int, val durationSeconds: Double)

/** Worn textures: [layer1] (helmet, chestplate, boots), [layer2] (leggings) and [wings] (an elytra), as texture paths. */
data class EquipmentDefinition(
    val namespace: String,
    val key: String,
    val layer1: String?,
    val layer2: String?,
    /** Sound event key played when a piece is put on (e.g. `minecraft:item.armor.equip_netherite`); null = the material's own. */
    val sound: String? = null,
    /** Closed-caption text; the resource pack then defines its own sound event ([captionedSound]) that plays [sound]. */
    val caption: String? = null,
    /** Elytra wings (64x32, vanilla's `entity/equipment/wings/elytra.png` layout). */
    val wings: String? = null,
) {
    val id: String get() = "$namespace:$key"

    /** The generated sound event that carries [caption]. */
    val captionedSound: String get() = "$namespace:item.armor.equip.$key"

    /** What the item's equippable component plays: the captioned event, else [sound]. */
    val equipSound: String? get() = if (caption != null) captionedSound else sound
}

/** A `contents/<namespace>/` folder: its YAML definitions plus the texture files they reference. */
data class ContentPack(
    val namespace: String,
    val folder: Path,
    val items: List<CustomItemDefinition>,
    val equipment: List<EquipmentDefinition>,
    val sets: List<SetBonusDefinition> = emptyList(),
    /** `categories:` - how the item browser shows its tabs, in the order listed. */
    val categories: List<CategoryStyle> = emptyList(),
    /** The file each entry came from, keyed `items.<key>`, `sets.<key>`, `equipment.<key>` or `categories.<name>`. */
    val sources: Map<String, File> = emptyMap(),
) {
    /** The file [section]`.`[key] is in (a pack may spread its entries over several .yml files). */
    fun fileOf(section: String, key: String): File = sources["$section.$key"] ?: folder.resolve("items.yml").toFile()

    /** Where [section]`.`[key] is, for messages: `contents/<namespace>/<file> <section>.<key>`. */
    fun where(section: String, key: String): String = "contents/$namespace/${fileOf(section, key).name} $section.$key"

    fun texturePath(texture: String): Path = folder.resolve("textures").resolve("$texture.png")

    /** A `model-file:` model (see [CustomItemDefinition.modelFile]). */
    fun modelPath(model: String): Path = folder.resolve("models").resolve("$model.json")
}

/**
 * How the item browser shows one tab (`categories:` in items.yml). The order they are listed in is the menu order;
 * `Armor Sets` names the entry that lists the sets.
 */
data class CategoryStyle(
    val name: String,
    /** A custom item id (`ns:key`) or a vanilla material; null = the tab's first item. */
    val icon: String? = null,
    /** `#rrggbb` for the tab's name; null = the default pink. */
    val color: String? = null,
    /** The tab page's border: a stained glass pane; null = gray. */
    val pane: Material? = null,
    /** Lines under the tab's name. */
    val description: List<String> = emptyList(),
)

/** Thrown for a content-pack problem, naming the file so it can be reported with a line number. */
class ContentPackException(val file: File, message: String) : IllegalArgumentException(message)

/**
 * Loads every `contents/<namespace>/` folder. Pure file/YAML work (safe on the AsyncScheduler); injectable
 * validators keep it unit-testable without a live server registry.
 */
class ContentPackLoader(
    private val contentsFolder: Path,
    private val enchantmentExists: (NamespacedKey) -> Boolean,
    private val attributeExists: (NamespacedKey) -> Boolean,
    private val effectExists: (NamespacedKey) -> Boolean = { true },
    /** A particle name that can be spawned without extra data. */
    private val particleExists: (String) -> Boolean = { true },
    private val trimPatternExists: (NamespacedKey) -> Boolean = { true },
    private val trimMaterialExists: (NamespacedKey) -> Boolean = { true },
    /** Whether a material can be eaten or drunk (server registry; injectable for tests). */
    private val isFood: (Material) -> Boolean = { it.isEdible },
    /** Whether a material is a block that places itself (server registry; injectable for tests). */
    private val isBlock: (Material) -> Boolean = { it.isBlock },
) {
    fun load(): List<ContentPack> {
        if (!Files.isDirectory(contentsFolder)) return emptyList()
        val folders = Files.list(contentsFolder).use { stream ->
            stream.filter(Files::isDirectory).sorted().toList()
        }
        val packs = folders.map(::loadPack)
        validateSets(packs)
        validateRepairItems(packs)
        validateSkinVouchers(packs)
        validateCategoryIcons(packs)
        // Equip sounds come from the equipment entry, which may live in another pack.
        val sounds = packs.flatMap(ContentPack::equipment).mapNotNull { e -> e.equipSound?.let { e.id to it } }.toMap()
        return packs.map { pack ->
            pack.copy(items = pack.items.map { item -> item.equipment?.let(sounds::get)?.let { item.copy(equipSound = it) } ?: item })
        }
    }

    /** A voucher's `unlocks-skin` may name a skin in any pack, so it is checked once every pack is loaded. */
    private fun validateSkinVouchers(packs: List<ContentPack>) {
        val skins = packs.flatMap(ContentPack::items).filter(CustomItemDefinition::skin).map(CustomItemDefinition::id).toSet()
        val ids = packs.flatMap(ContentPack::items).map(CustomItemDefinition::id).toSet()
        for (pack in packs) {
            for (item in pack.items) {
                val target = item.unlocksSkin ?: continue
                if (target !in skins) {
                    throw ContentPackException(
                        pack.fileOf("items", item.key),
                        "${pack.where("items", item.key)}.unlocks-skin: " +
                            if (target in ids) "'$target' isn't a skin (skin: true)" else "unknown skin '$target'",
                    )
                }
            }
        }
    }

    /** A custom `repair-with` item may come from any pack, so it is checked once every pack is loaded. */
    private fun validateRepairItems(packs: List<ContentPack>) {
        val ids = packs.flatMap(ContentPack::items).map(CustomItemDefinition::id).toSet()
        for (pack in packs) {
            for (item in pack.items) {
                val repairWith = item.repairWith ?: continue
                if (!repairWith.startsWith("minecraft:") && repairWith !in ids) {
                    throw ContentPackException(
                        pack.fileOf("items", item.key),
                        "${pack.where("items", item.key)}.repair-with: unknown custom item '$repairWith'",
                    )
                }
            }
        }
    }

    /** A category's custom icon may come from any pack. */
    private fun validateCategoryIcons(packs: List<ContentPack>) {
        val ids = packs.flatMap(ContentPack::items).map(CustomItemDefinition::id).toSet()
        for (pack in packs) {
            for (category in pack.categories) {
                val icon = category.icon ?: continue
                if (!icon.startsWith("minecraft:") && icon !in ids) {
                    throw ContentPackException(
                        pack.fileOf("categories", category.name),
                        "${pack.where("categories", category.name)}.icon: unknown custom item '$icon'",
                    )
                }
            }
        }
    }

    /** Set pieces may come from any pack, so they are checked once every pack is loaded. */
    private fun validateSets(packs: List<ContentPack>) {
        val items = packs.flatMap(ContentPack::items).associateBy(CustomItemDefinition::id)
        for (pack in packs) {
            for (set in pack.sets) {
                val file = pack.fileOf("sets", set.key)
                val where = pack.where("sets", set.key)
                val slots = HashMap<ArmorSlot, String>()
                for (piece in set.pieces) {
                    val item = items[piece] ?: throw ContentPackException(file, "$where.pieces: unknown item '$piece'")
                    val slot = item.armorSlot ?: throw ContentPackException(file, "$where.pieces: '$piece' is not armour (sets are worn helmet, chestplate, leggings and boots)")
                    slots.put(slot, piece)?.let { other ->
                        throw ContentPackException(file, "$where.pieces: '$other' and '$piece' are both worn on ${slot.configName}, so the set could never be complete")
                    }
                }
                for (weapon in set.weapon?.items.orEmpty()) {
                    if (weapon !in items) throw ContentPackException(file, "$where.with-weapon.item: unknown item '$weapon'")
                }
            }
        }
    }

    private fun loadPack(folder: Path): ContentPack {
        val namespace = folder.fileName.toString()
        val anyFile = folder.resolve("items.yml").toFile()
        if (!NAMESPACE.matches(namespace) || namespace == "minecraft") {
            throw ContentPackException(anyFile, "contents/$namespace: folder name must be a lowercase namespace (a-z, 0-9, _ . -), not 'minecraft'")
        }
        val yamlFiles = Files.list(folder).use { stream ->
            stream.filter { Files.isRegularFile(it) && it.fileName.toString().lowercase(Locale.ROOT).endsWith(".yml") }.sorted().toList()
        }
        val items = ArrayList<CustomItemDefinition>()
        val equipment = ArrayList<EquipmentDefinition>()
        val sets = ArrayList<SetBonusDefinition>()
        val categories = ArrayList<CategoryStyle>()
        val sources = LinkedHashMap<String, File>()
        // The same id in two files would silently replace the first, so it is refused (categories: first one wins).
        fun claim(section: String, key: String, file: File, where: String) {
            val other = sources.putIfAbsent("$section.$key", file) ?: return
            if (section != "categories") {
                throw ContentPackException(file, "$where: '$key' is already in ${other.name}; an id can only be in one file of contents/$namespace")
            }
        }
        for (path in yamlFiles) {
            val file = path.toFile()
            val yaml = YamlConfiguration()
            try {
                yaml.load(file)
            } catch (e: Exception) {
                throw ContentPackException(file, e.message ?: "invalid YAML")
            }
            val where = "contents/$namespace/${path.fileName}"
            yaml.getConfigurationSection("equipment")?.let { section ->
                for (key in section.getKeys(false)) {
                    claim("equipment", key, file, "$where equipment.$key")
                    equipment += readEquipment(section.getConfigurationSection(key), namespace, key, "$where equipment.$key", file)
                }
            }
            yaml.getConfigurationSection("items")?.let { section ->
                for (key in section.getKeys(false)) {
                    claim("items", key, file, "$where items.$key")
                    items += readItem(section.getConfigurationSection(key), namespace, key, "$where items.$key", file)
                }
            }
            yaml.getConfigurationSection("sets")?.let { section ->
                for (key in section.getKeys(false)) {
                    claim("sets", key, file, "$where sets.$key")
                    sets += readSet(section.getConfigurationSection(key), namespace, key, "$where sets.$key", file)
                }
            }
            yaml.getConfigurationSection("categories")?.let { section ->
                for (key in section.getKeys(false)) {
                    claim("categories", key, file, "$where categories.$key")
                    categories += readCategory(section.getConfigurationSection(key), key, "$where categories.$key", file)
                }
            }
        }
        val pack = ContentPack(namespace, folder, items, equipment, sets, categories, sources)
        validate(pack)
        return pack
    }

    /** `categories: { Boss Loot: { icon: ns:molten_mace, color: "#ff8c42", pane: orange, description: "..." } }`. */
    private fun readCategory(section: ConfigurationSection?, name: String, where: String, file: File): CategoryStyle {
        if (section == null) throw ContentPackException(file, "$where must be a section (options: ${CATEGORY_OPTIONS.joinToString(", ")})")
        for (option in section.getKeys(false)) {
            if (option !in CATEGORY_OPTIONS) throw ContentPackException(file, "$where.$option: unknown option (options: ${CATEGORY_OPTIONS.joinToString(", ")})")
        }
        val icon = section.getString("icon")?.trim()?.takeIf(String::isNotEmpty)?.let { raw ->
            val lower = raw.lowercase(Locale.ROOT)
            if (lower.startsWith("minecraft:") || ':' !in lower) {
                val name = lower.removePrefix("minecraft:")
                // By enum name: no server registry needed (unit tests), and legacy or air names are refused.
                runCatching { Material.valueOf(name.uppercase(Locale.ROOT)) }.getOrNull()?.takeIf { !it.name.startsWith("LEGACY_") && it != Material.AIR }
                    ?: throw ContentPackException(file, "$where.icon: unknown item '$raw' (a custom item id like ns:key, or a vanilla item)")
                "minecraft:$name"
            } else {
                lower // a custom item: checked once every pack is loaded
            }
        }
        val color = section.getString("color")?.trim()?.takeIf(String::isNotEmpty)?.also {
            if (!CATEGORY_COLOR.matches(it)) throw ContentPackException(file, "$where.color must look like \"#ff8c42\"")
        }
        val pane = section.getString("pane")?.trim()?.takeIf(String::isNotEmpty)?.let { raw ->
            runCatching { Material.valueOf(raw.uppercase(Locale.ROOT).replace(' ', '_') + "_STAINED_GLASS_PANE") }.getOrNull()
                ?: throw ContentPackException(file, "$where.pane: unknown colour '$raw' (a dye colour: white, orange, magenta, light_blue, yellow, lime, pink, gray, light_gray, cyan, purple, blue, brown, green, red, black)")
        }
        val description = when (val raw = section.get("description")) {
            null -> emptyList()
            is String -> listOf(raw)
            is List<*> -> raw.map { it?.toString() ?: "" }
            else -> throw ContentPackException(file, "$where.description must be text or a list of lines")
        }
        return CategoryStyle(name, icon, color, pane, description)
    }

    private fun readEquipment(section: ConfigurationSection?, namespace: String, key: String, where: String, file: File): EquipmentDefinition {
        if (section == null || !KEY.matches(key)) throw ContentPackException(file, "$where: invalid equipment entry")
        for (option in section.getKeys(false)) {
            if (option !in EQUIPMENT_OPTIONS) throw ContentPackException(file, "$where.$option: unknown option (options: ${EQUIPMENT_OPTIONS.joinToString(", ")})")
        }
        val layer1 = section.getString("layer-1")?.let { checkedTexture(it, "$where.layer-1", file) }
        val layer2 = section.getString("layer-2")?.let { checkedTexture(it, "$where.layer-2", file) }
        val wings = section.getString("wings")?.let { checkedTexture(it, "$where.wings", file) }
        if (layer1 == null && layer2 == null && wings == null) throw ContentPackException(file, "$where needs layer-1, layer-2 and/or wings")
        val sound = section.getString("sound")?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.let { raw ->
            ARMOR_SOUNDS[raw]?.let { "minecraft:item.armor.equip_$it" }
                ?: raw.takeIf(SOUND_KEY::matches)?.let { if (':' in it) it else "minecraft:$it" }
                ?: throw ContentPackException(file, "$where.sound must be one of ${ARMOR_SOUNDS.keys.joinToString(", ")} or a sound key like minecraft:item.armor.equip_iron")
        }
        val caption = section.getString("caption")?.trim()?.takeIf(String::isNotEmpty)
        if (caption != null && sound == null) {
            throw ContentPackException(file, "$where.caption needs a sound to play (e.g. sound: netherite)")
        }
        return EquipmentDefinition(namespace, key, layer1, layer2, sound, caption, wings)
    }

    private fun readItem(section: ConfigurationSection?, namespace: String, key: String, where: String, file: File): CustomItemDefinition {
        if (section == null) throw ContentPackException(file, "$where must be a section")
        if (!KEY.matches(key)) throw ContentPackException(file, "$where: item id must be lowercase (a-z, 0-9, _ . -)")
        for (option in section.getKeys(false)) {
            if (option in ITEM_OPTIONS) continue
            val hint = OPTION_HINTS[option.lowercase(Locale.ROOT)]?.let { " (did you mean $it?)" }
                ?: " (options: ${ITEM_OPTIONS.joinToString(", ")})"
            throw ContentPackException(file, "$where.$option: unknown option$hint")
        }
        val materialName = section.getString("material").orEmpty()
        val material = Material.matchMaterial(materialName)?.takeIf { !it.name.endsWith("AIR") }
            ?: throw ContentPackException(file, "$where.material: unknown item material '$materialName'")
        // No texture: the item keeps its material's vanilla icon (and model), e.g. trimmed or dyed armour.
        val texture = section.getString("texture")?.let { checkedTexture(it, "$where.texture", file) }
        // model-file: a Blockbench model replaces the flat icon (and its parent model) completely.
        val modelFile = section.getString("model-file")?.takeIf(String::isNotBlank)?.let { raw ->
            try {
                modelFilePath(raw)
            } catch (e: IllegalArgumentException) {
                throw ContentPackException(file, "$where.model-file: ${e.message}")
            }
        }
        if (modelFile != null && texture != null) {
            throw ContentPackException(file, "$where: use either texture (a flat icon) or model-file (a Blockbench model), not both")
        }
        if (modelFile != null && section.contains("model")) {
            throw ContentPackException(file, "$where: model has no effect with model-file (the Blockbench model is the whole model); remove it")
        }
        val modelParent = when (val model = section.getString("model")?.trim()?.lowercase(Locale.ROOT)) {
            null, "" -> if (isHandheld(material)) HANDHELD else GENERATED
            "handheld" -> HANDHELD
            "generated" -> GENERATED
            else -> if (model.contains(':')) model else throw ContentPackException(file, "$where.model must be handheld, generated or a namespaced parent model")
        }
        val maxDurability = optionalInt(section, "max-durability", where, file)?.also {
            if (it < 1) throw ContentPackException(file, "$where.max-durability must be at least 1")
        }
        val maxStackSize = optionalInt(section, "max-stack-size", where, file)?.also {
            if (it !in 1..99) throw ContentPackException(file, "$where.max-stack-size must be 1 to 99")
        }
        if (maxDurability != null && (maxStackSize ?: 1) > 1) {
            throw ContentPackException(file, "$where: items with max-durability cannot stack")
        }
        val enchants = LinkedHashMap<NamespacedKey, Int>()
        section.getConfigurationSection("enchants")?.let { enchSection ->
            for (name in enchSection.getKeys(false)) {
                val enchantKey = minecraftKey(name) ?: throw ContentPackException(file, "$where.enchants.$name: invalid key")
                if (!enchantmentExists(enchantKey)) throw ContentPackException(file, "$where.enchants.$name: unknown enchantment")
                val level = enchSection.getInt(name, 0)
                if (level < 1) throw ContentPackException(file, "$where.enchants.$name: level must be at least 1")
                enchants[enchantKey] = level
            }
        }
        val stats = LinkedHashMap<ItemStat, Double>()
        for (stat in ItemStat.entries) {
            val value = section.get(stat.configName) ?: continue
            val amount = number(value) ?: throw ContentPackException(file, "$where.${stat.configName} must be a number")
            if (amount !in stat.range) {
                throw ContentPackException(file, "$where.${stat.configName} must be ${fmt(stat.range.start)} to ${fmt(stat.range.endInclusive)}")
            }
            stats[stat] = amount
        }
        val attributes = ArrayList<AttributeSpec>()
        section.getConfigurationSection("attributes")?.let { attrSection ->
            for (name in attrSection.getKeys(false)) {
                val attributeKey = minecraftKey(name) ?: throw ContentPackException(file, "$where.attributes.$name: invalid key")
                if (!attributeExists(attributeKey)) throw ContentPackException(file, "$where.attributes.$name: unknown attribute")
                attributes += readAttribute(attrSection, name, attributeKey, "$where.attributes.$name", file)
            }
        }
        val equipment = section.getString("equipment")?.trim()?.takeIf(String::isNotEmpty)?.let {
            if (':' in it) it.lowercase(Locale.ROOT) else "$namespace:${it.lowercase(Locale.ROOT)}"
        }
        val armorSlot = section.getString("slot")?.let {
            ArmorSlot.fromConfig(it) ?: throw ContentPackException(file, "$where.slot must be head, chest, legs or feet")
        } ?: ArmorSlot.forMaterial(material)
        if (equipment != null && armorSlot == null) {
            throw ContentPackException(file, "$where: equipment needs an armour material or slot: head|chest|legs|feet")
        }
        val repairWith = section.getString("repair-with")?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.let { raw ->
            // namespace:id = a custom item; a bare name = a vanilla material, else an item from this pack.
            // Custom items are checked once every pack is loaded.
            when {
                raw.startsWith("minecraft:") -> Material.matchMaterial(raw)?.takeIf { !it.name.endsWith("AIR") }
                    ?.let { "minecraft:${it.name.lowercase(Locale.ROOT)}" }
                    ?: throw ContentPackException(file, "$where.repair-with: unknown item '$raw'")
                ':' in raw -> raw
                else -> Material.matchMaterial(raw)?.takeIf { !it.name.endsWith("AIR") }
                    ?.let { "minecraft:${it.name.lowercase(Locale.ROOT)}" }
                    ?: "$namespace:$raw"
            }
        }
        return CustomItemDefinition(
            namespace = namespace,
            key = key,
            material = material,
            name = section.getString("name"),
            lore = section.getStringList("lore"),
            texture = texture,
            modelParent = modelParent,
            maxDurability = maxDurability,
            maxStackSize = maxStackSize,
            unbreakable = section.getBoolean("unbreakable", false),
            enchants = enchants,
            attributes = attributes,
            stats = stats,
            category = section.getString("category")?.trim()?.takeIf(String::isNotEmpty)?.also {
                if (it.length > 32) throw ContentPackException(file, "$where.category must be at most 32 characters")
            },
            ability = section.get("ability")?.let { readAbility(section.getConfigurationSection("ability"), "$where.ability", file) },
            onHit = section.get("on-hit")?.let { readOnHit(section.getConfigurationSection("on-hit"), "$where.on-hit", file) },
            soulbound = flag(section, "soulbound", where, file),
            personal = flag(section, "personal", where, file),
            skin = flag(section, "skin", where, file).also { skin ->
                if (skin && section.getString("texture") == null && section.getString("model-file") == null) {
                    throw ContentPackException(file, "$where: a skin needs a texture or model-file (its look)")
                }
            },
            permission = section.getString("permission")?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.also {
                if (!section.getBoolean("skin")) throw ContentPackException(file, "$where.permission is only for skins (skin: true)")
                if (!PERMISSION.matches(it)) throw ContentPackException(file, "$where.permission must look like cosmetics.elytra.hearts (a-z, 0-9, _ - .)")
            },
            unlocksSkin = section.getString("unlocks-skin")?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.let { raw ->
                if (section.getBoolean("skin")) throw ContentPackException(file, "$where.unlocks-skin: a skin can't be a voucher")
                // Checked against every pack's skins once they are all loaded.
                if (':' in raw) raw else "$namespace:$raw"
            },
            // Skins are hidden from /items unless they opt in (player-menu: true): then players can see what they look like.
            playerMenu = section.get("player-menu")?.let { flag(section, "player-menu", where, file) } ?: !section.getBoolean("skin"),
            menuRow = section.get("menu-row")?.let {
                section.getInt("menu-row").takeIf { n -> section.isInt("menu-row") && n in 1..99 }
                    ?: throw ContentPackException(file, "$where.menu-row must be a whole number from 1 to 99")
            },
            displayOnly = flag(section, "display-only", where, file),
            announce = flag(section, "announce", where, file),
            hideAttributes = flag(section, "hide-attributes", where, file),
            jukeboxPlayable = !section.contains("jukebox-playable") || flag(section, "jukebox-playable", where, file),
            repairWith = repairWith,
            trim = section.get("trim")?.let { readTrim(section.getConfigurationSection("trim"), armorSlot, "$where.trim", file) },
            dyeColor = section.get("color")?.let { raw ->
                if (!material.name.startsWith("LEATHER_") && material != Material.WOLF_ARMOR) {
                    throw ContentPackException(file, "$where.color: only leather armour can be dyed")
                }
                val hex = raw.toString().trim().removePrefix("#")
                hex.takeIf { HEX_COLOR.matches(it) }?.toInt(16)
                    ?: throw ContentPackException(file, "$where.color must be a hex colour like \"#7a1212\"")
            },
            glow = flag(section, "glow", where, file),
            priorWork = optionalInt(section, "prior-work", where, file)?.also {
                if (it !in 0..5) throw ContentPackException(file, "$where.prior-work must be 0 to 5 (anvil uses)")
            } ?: 0,
            replaces = readReplaces(section, where, file),
            modelFile = modelFile,
            consumeEffects = section.get("consume-effects")?.let { readConsumeEffects(section.getConfigurationSection("consume-effects"), material, "$where.consume-effects", file) },
            placeable = flag(section, "placeable", where, file).also { placeable ->
                if (placeable && texture == null && modelFile == null) throw ContentPackException(file, "$where: a placeable item needs a texture or model-file (what is shown where it is placed)")
                if (placeable && isBlock(material)) throw ContentPackException(file, "$where: a placeable item needs a material that isn't a block (e.g. paper), or it would place that block too")
            },
            aura = readAura(section, "$where.aura", file),
            heldScale = section.get("held-scale")?.let { raw ->
                val scale = number(raw) ?: throw ContentPackException(file, "$where.held-scale must be a number, e.g. 1.25")
                if (scale !in 1.0..2.0) throw ContentPackException(file, "$where.held-scale must be 1 to 2")
                if (texture == null) throw ContentPackException(file, "$where: held-scale needs a texture (a flat icon); scale a model-file in Blockbench instead")
                if (material in HELD_SCALE_EXCLUDED || material.name.endsWith("_SPEAR")) {
                    throw ContentPackException(file, "$where: held-scale isn't for ${material.name.lowercase(Locale.ROOT)}s (they have their own held models)")
                }
                scale
            },
            equipment = equipment,
            armorSlot = armorSlot,
        )
    }

    /** `consume-effects: { absorption: { level: 5, duration: 120 }, regeneration: { level: 2, duration: 30 } }`. */
    private fun readConsumeEffects(section: ConfigurationSection?, material: Material, where: String, file: File): List<ConsumeEffectSpec> {
        val example = "{ absorption: { level: 2, duration: 120 } }"
        if (section == null) throw ContentPackException(file, "$where must be a section, e.g. $example")
        if (!isFood(material)) throw ContentPackException(file, "$where: only food can have consume effects (${material.name.lowercase(Locale.ROOT)} can't be eaten)")
        return section.getKeys(false).map { name ->
            val key = minecraftKey(name) ?: throw ContentPackException(file, "$where.$name: invalid key")
            if (!effectExists(key)) throw ContentPackException(file, "$where.$name: unknown effect")
            val entry = section.getConfigurationSection(name) ?: throw ContentPackException(file, "$where.$name must be a section, e.g. { level: 2, duration: 30 }")
            for (option in entry.getKeys(false)) {
                if (option != "level" && option != "duration") throw ContentPackException(file, "$where.$name.$option: unknown option (options: level, duration)")
            }
            val level = (entry.get("level")?.let(::number) ?: 1.0).also {
                if (it != Math.floor(it) || it !in 1.0..10.0) throw ContentPackException(file, "$where.$name.level must be a whole number from 1 to 10")
            }.toInt()
            val duration = entry.get("duration")?.let { number(it) ?: throw ContentPackException(file, "$where.$name.duration must be a number (seconds)") }
                ?: throw ContentPackException(file, "$where.$name.duration is required (seconds)")
            if (duration !in 0.05..3600.0) throw ContentPackException(file, "$where.$name.duration must be 0.05 to 3600 seconds")
            ConsumeEffectSpec(key, level, duration)
        }.also { if (it.isEmpty()) throw ContentPackException(file, "$where needs at least one effect, e.g. $example") }
    }

    private fun readSet(section: ConfigurationSection?, namespace: String, key: String, where: String, file: File): SetBonusDefinition {
        if (section == null) throw ContentPackException(file, "$where must be a section (options: ${SET_OPTIONS.joinToString(", ")})")
        if (!KEY.matches(key)) throw ContentPackException(file, "$where: set id must be lowercase (a-z, 0-9, _ . -)")
        for (option in section.getKeys(false)) {
            if (option !in SET_OPTIONS) throw ContentPackException(file, "$where.$option: unknown option (options: ${SET_OPTIONS.joinToString(", ")})")
        }
        val pieces = section.getStringList("pieces").map { raw ->
            val id = raw.trim().lowercase(Locale.ROOT)
            if (':' in id) id else "$namespace:$id"
        }.distinct()
        if (pieces.size < 2) throw ContentPackException(file, "$where.pieces needs at least 2 items (e.g. [my_helmet, my_chestplate, my_leggings, my_boots])")
        val effects = ArrayList<SetEffect>()
        section.getConfigurationSection("effects")?.let { effectSection ->
            for (name in effectSection.getKeys(false)) {
                val effectKey = minecraftKey(name) ?: throw ContentPackException(file, "$where.effects.$name: invalid key")
                if (!effectExists(effectKey)) throw ContentPackException(file, "$where.effects.$name: unknown effect")
                val level = number(effectSection.get(name))?.takeIf { it == Math.floor(it) }?.toInt()
                    ?: throw ContentPackException(file, "$where.effects.$name must be a whole number (the level, 1 = I)")
                if (level !in 1..10) throw ContentPackException(file, "$where.effects.$name must be 1 to 10")
                effects += SetEffect(effectKey, level)
            }
        } ?: section.get("effects")?.let { throw ContentPackException(file, "$where.effects must be a section, e.g. { regeneration: 1 }") }
        val attributes = ArrayList<AttributeSpec>()
        section.getConfigurationSection("attributes")?.let { attrSection ->
            for (name in attrSection.getKeys(false)) {
                val attributeKey = minecraftKey(name) ?: throw ContentPackException(file, "$where.attributes.$name: invalid key")
                if (!attributeExists(attributeKey)) throw ContentPackException(file, "$where.attributes.$name: unknown attribute")
                val spec = readAttribute(attrSection, name, attributeKey, "$where.attributes.$name", file)
                if (spec.slot != null) throw ContentPackException(file, "$where.attributes.$name.slot: a set bonus has no slot; leave it out")
                attributes += spec
            }
        }
        val immuneTo = ArrayList<NamespacedKey>()
        var freezeImmune = false
        section.get("immune-to")?.let { raw ->
            val names = (raw as? List<*>)?.map { it.toString() } ?: listOf(raw.toString())
            for (name in names) {
                if (name.trim().lowercase(Locale.ROOT) in FREEZING_NAMES) {
                    freezeImmune = true
                    continue
                }
                val effectKey = minecraftKey(name) ?: throw ContentPackException(file, "$where.immune-to: invalid key '$name'")
                if (!effectExists(effectKey)) throw ContentPackException(file, "$where.immune-to: unknown effect '$name' (or freezing)")
                if (effects.any { it.effect == effectKey }) throw ContentPackException(file, "$where.immune-to: '$name' is also one of the set's own effects")
                if (effectKey !in immuneTo) immuneTo += effectKey
            }
        }
        val whenHit = section.get("when-hit")?.let { readWhenHit(section.getConfigurationSection("when-hit"), "$where.when-hit", file) }
        val healOnKill = section.get("heal-on-kill")?.let { raw ->
            val amount = number(raw) ?: throw ContentPackException(file, "$where.heal-on-kill must be a number (health, 2 = one heart)")
            if (amount !in 0.5..10.0) throw ContentPackException(file, "$where.heal-on-kill must be 0.5 to 10 (health, 2 = one heart)")
            amount
        } ?: 0.0
        val weapon = section.get("with-weapon")?.let { readWeaponBonus(section.getConfigurationSection("with-weapon"), namespace, "$where.with-weapon", file) }
        if (effects.isEmpty() && attributes.isEmpty() && immuneTo.isEmpty() && !freezeImmune && whenHit == null && healOnKill == 0.0 && weapon == null) {
            throw ContentPackException(file, "$where needs effects, attributes, immune-to, when-hit, heal-on-kill or with-weapon")
        }
        return SetBonusDefinition(
            namespace, key, section.getString("name"), pieces, effects, attributes,
            immuneTo = immuneTo, freezeImmune = freezeImmune, whenHit = whenHit, healOnKill = healOnKill, weapon = weapon,
        )
    }

    /** `with-weapon: { item: custom:frost_axe, attributes: { attack_damage: 1 } }` (`item` may be a list). */
    private fun readWeaponBonus(section: ConfigurationSection?, namespace: String, where: String, file: File): WeaponBonus {
        if (section == null) throw ContentPackException(file, "$where must be a section, e.g. { item: custom:frost_axe, attributes: { attack_damage: 1 } }")
        for (option in section.getKeys(false)) {
            if (option != "item" && option != "attributes") throw ContentPackException(file, "$where.$option: unknown option (options: item, attributes)")
        }
        val raw = section.get("item") ?: throw ContentPackException(file, "$where.item is required (a custom item id)")
        val items = ((raw as? List<*>)?.map { it.toString() } ?: listOf(raw.toString())).map { name ->
            val id = name.trim().lowercase(Locale.ROOT)
            if (':' in id) id else "$namespace:$id"
        }.distinct()
        if (items.isEmpty()) throw ContentPackException(file, "$where.item is required (a custom item id)")
        val attributes = ArrayList<AttributeSpec>()
        section.getConfigurationSection("attributes")?.let { attrSection ->
            for (name in attrSection.getKeys(false)) {
                val attributeKey = minecraftKey(name) ?: throw ContentPackException(file, "$where.attributes.$name: invalid key")
                if (!attributeExists(attributeKey)) throw ContentPackException(file, "$where.attributes.$name: unknown attribute")
                val spec = readAttribute(attrSection, name, attributeKey, "$where.attributes.$name", file)
                if (spec.slot != null) throw ContentPackException(file, "$where.attributes.$name.slot: a set bonus has no slot; leave it out")
                attributes += spec
            }
        }
        if (attributes.isEmpty()) throw ContentPackException(file, "$where.attributes is required, e.g. { attack_damage: 1 }")
        return WeaponBonus(items, attributes)
    }

    private fun readWhenHit(section: ConfigurationSection?, where: String, file: File): WhenHitEffect {
        if (section == null) throw ContentPackException(file, "$where must be a section (options: ${WHEN_HIT_OPTIONS.joinToString(", ")})")
        for (option in section.getKeys(false)) {
            if (option !in WHEN_HIT_OPTIONS) throw ContentPackException(file, "$where.$option: unknown option (options: ${WHEN_HIT_OPTIONS.joinToString(", ")})")
        }
        fun ranged(path: String, default: Double, range: ClosedFloatingPointRange<Double>): Double {
            val value = section.get(path) ?: return default
            val number = number(value) ?: throw ContentPackException(file, "$where.$path must be a number")
            if (number !in range) throw ContentPackException(file, "$where.$path must be ${fmt(range.start)} to ${fmt(range.endInclusive)}")
            return number
        }
        val particle = section.getString("particle")?.trim()?.uppercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.also {
            if (!particleExists(it)) throw ContentPackException(file, "$where.particle: unknown particle '$it' (or one that needs extra data, like DUST)")
        }
        val sound = section.getString("sound")?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.also {
            if (NamespacedKey.fromString(it) == null) throw ContentPackException(file, "$where.sound: invalid sound '$it'")
        }
        val effect = section.getString("effect")?.let { name ->
            val key = minecraftKey(name) ?: throw ContentPackException(file, "$where.effect: invalid key '$name'")
            if (!effectExists(key)) throw ContentPackException(file, "$where.effect: unknown effect '$name'")
            key
        }
        return WhenHitEffect(
            particle = particle,
            particleCount = ranged("particles", 8.0, 1.0..50.0).toInt(),
            sound = sound,
            chancePercent = ranged("chance", 100.0, 0.0..100.0),
            effect = effect,
            level = ranged("level", 1.0, 1.0..3.0).toInt(),
            durationSeconds = ranged("duration", 1.0, 0.05..10.0),
            fireSeconds = ranged("fire", 0.0, 0.0..8.0),
            damage = ranged("damage", 0.0, 0.0..4.0),
            lightning = flag(section, "lightning", where, file),
        )
    }

    /** `replaces: [{ name: "Soulpiercer Bow", lore: ["A bow attuned to lost souls."] }]`. */
    private fun readReplaces(section: ConfigurationSection, where: String, file: File): List<ReplacedLook> {
        val raw = section.get("replaces") ?: return emptyList()
        val entries = raw as? List<*> ?: throw ContentPackException(file, "$where.replaces must be a list of { name, lore }")
        return entries.mapIndexed { index, entry ->
            val map = entry as? Map<*, *> ?: throw ContentPackException(file, "$where.replaces[$index] must be { name: ..., lore: [...] }")
            for (option in map.keys) {
                if (option != "name" && option != "lore") throw ContentPackException(file, "$where.replaces[$index].$option: unknown option (options: name, lore)")
            }
            val name = map["name"]?.toString()?.takeIf(String::isNotBlank)
                ?: throw ContentPackException(file, "$where.replaces[$index].name is required")
            val lore = when (val l = map["lore"]) {
                is List<*> -> l.map { it.toString() }
                null -> emptyList()
                else -> listOf(l.toString())
            }
            // Without lore an anvil rename would be enough to forge the custom item.
            if (lore.isEmpty()) throw ContentPackException(file, "$where.replaces[$index].lore is required (anyone can rename an item, but not write lore)")
            ReplacedLook(name, lore)
        }
    }

    private fun readAbility(section: ConfigurationSection?, where: String, file: File): ItemAbility {
        val types = AbilityType.entries.joinToString(", ") { it.configName }
        if (section == null) throw ContentPackException(file, "$where must be a section with a type ($types)")
        val typeName = section.getString("type") ?: throw ContentPackException(file, "$where.type is required ($types)")
        val type = AbilityType.fromConfig(typeName) ?: throw ContentPackException(file, "$where.type: unknown ability '$typeName' ($types)")
        val allowed = ABILITY_OPTIONS + type.options
        for (option in section.getKeys(false)) {
            if (option !in allowed) throw ContentPackException(file, "$where.$option: not an option for ${type.configName} (options: ${allowed.joinToString(", ")})")
        }
        fun ranged(path: String, default: Double, range: ClosedFloatingPointRange<Double>): Double {
            val value = section.get(path) ?: return default
            val number = number(value) ?: throw ContentPackException(file, "$where.$path must be a number")
            if (number !in range) throw ContentPackException(file, "$where.$path must be ${fmt(range.start)} to ${fmt(range.endInclusive)}")
            return number
        }
        val cooldown = ranged("cooldown", 10.0, 0.0..86400.0)
        val message = section.getString("cooldown-message") ?: ItemAbility.DEFAULT_COOLDOWN_MESSAGE
        val particle = section.getString("particle")?.trim()?.uppercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.also {
            if (!particleExists(it)) throw ContentPackException(file, "$where.particle: unknown particle '$it' (or one that needs extra data, like DUST)")
        }
        val sound = section.getString("sound")?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.also {
            if (NamespacedKey.fromString(it) == null) throw ContentPackException(file, "$where.sound: invalid sound '$it'")
        }
        val base = ItemAbility(type, cooldown, message, particle = particle, sound = sound, particleCount = ranged("particles", 30.0, 1.0..100.0).toInt())
        fun effectKey(example: String): NamespacedKey {
            val name = section.getString("effect") ?: throw ContentPackException(file, "$where.effect is required (e.g. $example)")
            val key = minecraftKey(name) ?: throw ContentPackException(file, "$where.effect: invalid key '$name'")
            if (!effectExists(key)) throw ContentPackException(file, "$where.effect: unknown effect '$name'")
            return key
        }
        fun radius() = ranged("radius", 5.0, 1.0..16.0)
        fun players() = section.getBoolean("players", false)
        return when (type) {
            AbilityType.TELEPORT -> base.copy(distance = ranged("distance", 5.0, 1.0..32.0))
            AbilityType.LEAP -> base.copy(power = ranged("power", 1.5, 0.1..4.0))
            AbilityType.HEAL -> base.copy(amount = ranged("amount", 6.0, 0.5..1024.0))
            AbilityType.EFFECT -> base.copy(
                effect = effectKey("speed, strength, regeneration"),
                level = ranged("level", 1.0, 1.0..255.0).toInt(),
                durationSeconds = ranged("duration", 10.0, 0.05..3600.0),
            )
            AbilityType.FIREBALL -> base.copy(incendiary = section.getBoolean("incendiary", false))
            AbilityType.LIGHTNING -> base.copy(
                distance = ranged("distance", 20.0, 1.0..32.0),
                damage = section.getBoolean("damage", true),
                fire = section.getBoolean("fire", false),
            )
            AbilityType.AURA -> base.copy(
                effect = effectKey("poison, slowness, weakness, wither, glowing"),
                level = ranged("level", 1.0, 1.0..255.0).toInt(),
                durationSeconds = ranged("duration", 5.0, 0.05..3600.0),
                radius = radius(),
                players = players(),
            )
            AbilityType.FREEZE -> base.copy(
                level = ranged("level", 2.0, 1.0..10.0).toInt(),
                durationSeconds = ranged("duration", 5.0, 0.5..60.0),
                radius = radius(),
                players = players(),
            )
            AbilityType.DRAIN -> base.copy(
                damageAmount = ranged("damage", 4.0, 0.5..100.0),
                healPercent = ranged("heal-percent", 50.0, 0.0..100.0),
                radius = radius(),
                players = players(),
            )
            AbilityType.SHOCKWAVE -> base.copy(
                power = ranged("power", 1.2, 0.1..4.0),
                damageAmount = ranged("damage", 0.0, 0.0..100.0),
                radius = radius(),
                players = players(),
            )
            AbilityType.VOLLEY -> base.copy(count = ranged("count", 5.0, 1.0..15.0).toInt())
        }
    }

    /** `trim: { pattern: tide, material: lapis }`, for armour only. */
    private fun readTrim(section: ConfigurationSection?, armorSlot: ArmorSlot?, where: String, file: File): TrimSpec {
        if (section == null) throw ContentPackException(file, "$where must be a section, e.g. { pattern: tide, material: lapis }")
        if (armorSlot == null) throw ContentPackException(file, "$where: only armour can have a trim")
        for (option in section.getKeys(false)) {
            if (option != "pattern" && option != "material") throw ContentPackException(file, "$where.$option: unknown option (options: pattern, material)")
        }
        fun key(option: String): NamespacedKey {
            val raw = section.getString(option)?.trim()?.takeIf(String::isNotEmpty)
                ?: throw ContentPackException(file, "$where.$option is required")
            return minecraftKey(raw) ?: throw ContentPackException(file, "$where.$option: invalid key '$raw'")
        }
        val pattern = key("pattern")
        if (!trimPatternExists(pattern)) throw ContentPackException(file, "$where.pattern: unknown trim pattern '$pattern'")
        val material = key("material")
        if (!trimMaterialExists(material)) throw ContentPackException(file, "$where.material: unknown trim material '$material'")
        return TrimSpec(pattern, material)
    }

    private fun flag(section: ConfigurationSection, path: String, where: String, file: File): Boolean {
        val value = section.get(path) ?: return false
        return value as? Boolean ?: throw ContentPackException(file, "$where.$path must be true or false")
    }

    private fun readOnHit(section: ConfigurationSection?, where: String, file: File): OnHitEffect {
        if (section == null) throw ContentPackException(file, "$where must be a section (options: ${ON_HIT_OPTIONS.joinToString(", ")})")
        for (option in section.getKeys(false)) {
            if (option !in ON_HIT_OPTIONS) throw ContentPackException(file, "$where.$option: unknown option (options: ${ON_HIT_OPTIONS.joinToString(", ")})")
        }
        fun ranged(path: String, default: Double, range: ClosedFloatingPointRange<Double>): Double {
            val value = section.get(path) ?: return default
            val number = number(value) ?: throw ContentPackException(file, "$where.$path must be a number")
            if (number !in range) throw ContentPackException(file, "$where.$path must be ${fmt(range.start)} to ${fmt(range.endInclusive)}")
            return number
        }
        val particle = section.getString("particle")?.trim()?.uppercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.also {
            if (!particleExists(it)) throw ContentPackException(file, "$where.particle: unknown particle '$it' (or one that needs extra data, like DUST)")
        }
        val sound = section.getString("sound")?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.also {
            if (NamespacedKey.fromString(it) == null) throw ContentPackException(file, "$where.sound: invalid sound '$it'")
        }
        val effect = section.getString("effect")?.let { name ->
            val key = minecraftKey(name) ?: throw ContentPackException(file, "$where.effect: invalid key '$name'")
            if (!effectExists(key)) throw ContentPackException(file, "$where.effect: unknown effect '$name'")
            key
        }
        return OnHitEffect(
            particle = particle,
            particleCount = ranged("particles", 8.0, 1.0..50.0).toInt(),
            sound = sound,
            chancePercent = ranged("chance", 100.0, 0.0..100.0),
            effect = effect,
            level = ranged("level", 1.0, 1.0..5.0).toInt(),
            durationSeconds = ranged("duration", 1.0, 0.05..10.0),
            fireSeconds = ranged("fire", 0.0, 0.0..10.0),
            heal = ranged("heal", 0.0, 0.0..4.0),
            procParticle = section.getString("proc-particle")?.trim()?.uppercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.also {
                if (!particleExists(it)) throw ContentPackException(file, "$where.proc-particle: unknown particle '$it' (or one that needs extra data, like DUST)")
            },
            procParticleCount = ranged("proc-particles", 20.0, 1.0..60.0).toInt(),
            procSound = section.getString("proc-sound")?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty)?.also {
                if (NamespacedKey.fromString(it) == null) throw ContentPackException(file, "$where.proc-sound: invalid sound '$it'")
            },
            lightning = flag(section, "lightning", where, file),
        )
    }

    /** `aura: { particle: end_rod, particles: 2, every: 1 }` (or just `aura: end_rod`). */
    private fun readAura(item: ConfigurationSection, where: String, file: java.io.File): ItemAura? {
        val raw = item.get("aura") ?: return null
        val section = item.getConfigurationSection("aura")
        val particleName = (if (section != null) section.getString("particle") else raw.toString())?.trim()?.uppercase(Locale.ROOT)
            ?.takeIf(String::isNotEmpty) ?: throw ContentPackException(file, "$where.particle is required (e.g. aura: { particle: end_rod })")
        if (!particleExists(particleName)) throw ContentPackException(file, "$where: unknown particle '$particleName' (or one that needs extra data, like DUST)")
        if (section == null) return ItemAura(particleName)
        for (option in section.getKeys(false)) {
            if (option !in AURA_OPTIONS) throw ContentPackException(file, "$where.$option: unknown option (options: ${AURA_OPTIONS.joinToString(", ")})")
        }
        fun ranged(path: String, default: Double, range: ClosedFloatingPointRange<Double>): Double {
            val value = section.get(path) ?: return default
            val number = number(value) ?: throw ContentPackException(file, "$where.$path must be a number")
            if (number !in range) throw ContentPackException(file, "$where.$path must be ${fmt(range.start)} to ${fmt(range.endInclusive)}")
            return number
        }
        return ItemAura(
            particle = particleName,
            count = ranged("particles", 2.0, 1.0..10.0).toInt(),
            everyTicks = Math.round(ranged("every", 1.0, 0.5..10.0) * 20).toInt(),
        )
    }

    private fun validate(pack: ContentPack) {
        val equipmentIds = pack.equipment.map(EquipmentDefinition::id).toSet()
        for (item in pack.items) {
            val file = pack.fileOf("items", item.key)
            if (item.texture != null && !Files.isRegularFile(pack.texturePath(item.texture))) {
                throw ContentPackException(file, "${pack.where("items", item.key)}: texture file textures/${item.texture}.png not found")
            }
            if (item.texture != null && item.material == Material.BOW) {
                // A bow's draw frames are optional, but all three or none: a missing one would show vanilla's bow.
                val missing = ResourcePackBuilder.bowFrames(item.texture).filterNot { Files.isRegularFile(pack.texturePath(it)) }
                if (missing.size in 1..2) {
                    throw ContentPackException(file, "${pack.where("items", item.key)}: bow draw frames need all three textures; missing ${missing.joinToString { "textures/$it.png" }}")
                }
            }
            if (item.texture != null && item.material == Material.CROSSBOW) {
                // Loading frames plus the loaded (arrow / firework) looks: all five or none.
                val frames = ResourcePackBuilder.crossbowFrames(item.texture)
                val missing = frames.filterNot { Files.isRegularFile(pack.texturePath(it)) }
                if (missing.isNotEmpty() && missing.size < frames.size) {
                    throw ContentPackException(file, "${pack.where("items", item.key)}: crossbow frames need all five textures; missing ${missing.joinToString { "textures/$it.png" }}")
                }
            }
            if (item.modelFile != null) {
                if (!Files.isRegularFile(pack.modelPath(item.modelFile))) {
                    throw ContentPackException(file, "${pack.where("items", item.key)}: model file models/${item.modelFile}.json not found")
                }
                // Reads the model and finds its textures now, so a broken export fails the load, not the pack build.
                try {
                    BlockbenchModel.convert(pack, item)
                } catch (e: IllegalArgumentException) {
                    throw ContentPackException(file, "${pack.where("items", item.key)}: ${e.message}")
                }
            }
            val equipment = item.equipment
            if (equipment != null && equipment.startsWith("${pack.namespace}:") && equipment !in equipmentIds) {
                throw ContentPackException(file, "${pack.where("items", item.key)}: equipment '$equipment' is not defined")
            }
        }
        for (equipment in pack.equipment) {
            val file = pack.fileOf("equipment", equipment.key)
            for (layer in listOfNotNull(equipment.layer1, equipment.layer2, equipment.wings)) {
                if (!Files.isRegularFile(pack.texturePath(layer))) {
                    throw ContentPackException(file, "${pack.where("equipment", equipment.key)}: texture file textures/$layer.png not found")
                }
            }
        }
    }

    /** `name: 4` (added in the item's natural slot) or `name: { amount: 4, operation: multiply_base, slot: any }`. */
    private fun readAttribute(parent: ConfigurationSection, name: String, key: NamespacedKey, where: String, file: File): AttributeSpec {
        val detail = parent.getConfigurationSection(name)
            ?: return AttributeSpec(key, number(parent.get(name)) ?: throw ContentPackException(file, "$where must be a number"))
        for (option in detail.getKeys(false)) {
            if (option !in ATTRIBUTE_OPTIONS) throw ContentPackException(file, "$where.$option: unknown option (options: amount, operation, slot)")
        }
        val amount = number(detail.get("amount")) ?: throw ContentPackException(file, "$where.amount must be a number")
        val operation = detail.getString("operation")?.let {
            ModifierOperation.fromConfig(it) ?: throw ContentPackException(file, "$where.operation must be add, multiply_base or multiply_total")
        } ?: ModifierOperation.ADD
        val slot = detail.getString("slot")?.trim()?.lowercase(Locale.ROOT)?.also {
            if (it !in SLOT_GROUPS) throw ContentPackException(file, "$where.slot must be one of ${SLOT_GROUPS.joinToString(", ")}")
        }
        return AttributeSpec(key, amount, operation, slot)
    }

    private fun number(value: Any?): Double? =
        ((value as? Number)?.toDouble() ?: value?.toString()?.trim()?.toDoubleOrNull())?.takeIf { it.isFinite() }

    private fun fmt(value: Double): String = if (value == Math.floor(value)) value.toLong().toString() else value.toString()

    private fun checkedTexture(raw: String, where: String, file: File): String =
        try {
            texturePath(raw)
        } catch (e: IllegalArgumentException) {
            throw ContentPackException(file, "$where: ${e.message}")
        }

    private fun optionalInt(section: ConfigurationSection, path: String, where: String, file: File): Int? {
        val value = section.get(path) ?: return null
        return (value as? Number)?.toInt() ?: value.toString().trim().toIntOrNull()
            ?: throw ContentPackException(file, "$where.$path must be a whole number")
    }

    companion object {
        /** Items with their own held models in the pack (bow and crossbow frames, shield, fishing rod). */
        private val HELD_SCALE_EXCLUDED = setOf(Material.BOW, Material.CROSSBOW, Material.SHIELD, Material.FISHING_ROD)
        const val HANDHELD = "minecraft:item/handheld"
        const val GENERATED = "minecraft:item/generated"
        private val NAMESPACE = Regex("[a-z0-9_.-]+")
        private val KEY = Regex("[a-z0-9_.-]+")
        private val PERMISSION = Regex("[a-z0-9_-]+(\\.[a-z0-9_-]+)*")
        private val TEXTURE = Regex("[a-z0-9_./-]+")
        /** Every option an item section may have; anything else is a typo and is reported. */
        val ITEM_OPTIONS: List<String> = listOf(
            "name", "lore", "material", "texture", "model", "max-durability", "max-stack-size", "unbreakable",
            "enchants", "attributes", "equipment", "slot", "category", "ability", "on-hit", "soulbound", "personal", "skin", "permission", "unlocks-skin", "announce", "hide-attributes", "repair-with",
            "player-menu", "trim", "color", "glow", "prior-work", "replaces", "model-file", "consume-effects", "placeable", "aura",
            "held-scale", "display-only", "menu-row", "jukebox-playable",
        ) + ItemStat.entries.map(ItemStat::configName)
        private val WHEN_HIT_OPTIONS = listOf("particle", "particles", "sound", "chance", "effect", "level", "duration", "fire", "damage", "lightning")
        private val FREEZING_NAMES = setOf("freezing", "freeze", "frost", "powder_snow")
        private val ABILITY_OPTIONS = listOf("type", "cooldown", "cooldown-message", "particle", "particles", "sound")
        private val AURA_OPTIONS = listOf("particle", "particles", "every")
        private val CATEGORY_OPTIONS = listOf("icon", "color", "pane", "description")
        private val CATEGORY_COLOR = Regex("#[0-9a-fA-F]{6}")
        private val ON_HIT_OPTIONS = listOf("particle", "particles", "sound", "chance", "effect", "level", "duration", "fire", "heal",
            "proc-particle", "proc-particles", "proc-sound", "lightning")
        private val OPTION_HINTS = mapOf(
            "trail" to "aura", "particles" to "aura", "held-particle" to "aura", "ambient" to "aura",
            "damage" to "attack-damage", "attack_damage" to "attack-damage", "attack-dmg" to "attack-damage",
            "speed" to "attack-speed", "attack_speed" to "attack-speed",
            "armour" to "armor", "toughness" to "armor-toughness", "armor_toughness" to "armor-toughness",
            "knockback_resistance" to "knockback-resistance",
            "durability" to "max-durability", "max_durability" to "max-durability",
            "stack-size" to "max-stack-size", "max_stack_size" to "max-stack-size",
            "enchantments" to "enchants", "attribute" to "attributes", "display-name" to "name",
            "onhit" to "on-hit", "on_hit" to "on-hit", "soul-bound" to "soulbound", "soulbind" to "soulbound",
            "bound" to "personal", "bind" to "personal", "player-bound" to "personal", "account-bound" to "personal", "untradeable" to "personal",
            "repair" to "repair-with", "repair_with" to "repair-with", "repair-item" to "repair-with",
            "prior_work" to "prior-work", "repair-cost" to "prior-work", "anvil-uses" to "prior-work",
            "colour" to "color", "dye" to "color", "glint" to "glow", "enchant-glow" to "glow", "armor-trim" to "trim",
            "hide_attributes" to "hide-attributes", "hide-stats" to "hide-attributes", "hide-tooltip" to "hide-attributes",
            "model_file" to "model-file", "modelfile" to "model-file", "blockbench" to "model-file", "bbmodel" to "model-file",
            "3d-model" to "model-file", "model-json" to "model-file",
            "consume-effect" to "consume-effects", "consume_effects" to "consume-effects", "food-effects" to "consume-effects", "eat-effects" to "consume-effects",
            "decoration" to "placeable", "trophy" to "placeable", "place" to "placeable",
        )
        private val ATTRIBUTE_OPTIONS = setOf("amount", "operation", "slot")
        private val EQUIPMENT_OPTIONS = listOf("layer-1", "layer-2", "wings", "sound", "caption")
        /** `sound:` shorthands -> the vanilla `item.armor.equip_<name>` event. */
        private val ARMOR_SOUNDS = linkedMapOf(
            "leather" to "leather", "chain" to "chain", "chainmail" to "chain", "iron" to "iron", "gold" to "gold",
            "golden" to "gold", "diamond" to "diamond", "netherite" to "netherite", "turtle" to "turtle",
            "elytra" to "elytra", "copper" to "copper", "generic" to "generic",
        )
        private val SOUND_KEY = Regex("([a-z0-9_.-]+:)?[a-z0-9_./-]+")
        private val HEX_COLOR = Regex("[0-9a-fA-F]{6}")
        private val SET_OPTIONS = listOf("name", "pieces", "effects", "attributes", "immune-to", "when-hit", "heal-on-kill", "with-weapon")
        /** Vanilla equipment slot group names (`EquipmentSlotGroup.getByName`). */
        val SLOT_GROUPS = listOf("mainhand", "offhand", "hand", "head", "chest", "legs", "feet", "armor", "body", "saddle", "any")
        private val HANDHELD_SUFFIXES = listOf("_SWORD", "_AXE", "_PICKAXE", "_SHOVEL", "_HOE", "_SPEAR")

        fun isHandheld(material: Material): Boolean =
            material == Material.MACE || material == Material.TRIDENT || material == Material.STICK ||
                HANDHELD_SUFFIXES.any { material.name.endsWith(it) }

        /** Normalises `item/sword.png` / `item\sword` to `item/sword`; rejects paths escaping the folder. */
        fun texturePath(raw: String): String {
            val path = raw.trim().replace('\\', '/').removeSuffix(".png").trim('/').lowercase(Locale.ROOT)
            require(TEXTURE.matches(path) && path.split('/').none { it == ".." || it.isEmpty() }) {
                "invalid texture path '$raw'"
            }
            return path
        }

        /** Normalises `models/mace.json` / `weapons\mace` to `mace` / `weapons/mace` (inside `models/`). */
        fun modelFilePath(raw: String): String {
            var path = raw.trim().replace('\\', '/').trim('/')
            if (path.lowercase(Locale.ROOT).endsWith(".bbmodel")) {
                throw IllegalArgumentException("'$raw' is a Blockbench project; export it with File > Export > Export Java Block/Item Model and use that .json")
            }
            path = path.removeSuffix(".json").removeSuffix(".JSON").removePrefix("models/")
            require(path.isNotEmpty() && path.split('/').none { it == ".." || it.isEmpty() }) { "invalid model path '$raw'" }
            return path
        }

        fun minecraftKey(name: String): NamespacedKey? {
            val normalized = name.trim().lowercase(Locale.ROOT)
            return if (':' in normalized) NamespacedKey.fromString(normalized)
            else runCatching { NamespacedKey.minecraft(normalized) }.getOrNull()
        }
    }
}
