package dev.femitems.plugin

import dev.femitems.plugin.items.ExternalPackStatus
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver

/**
 * FemItems chat messages. The texts come from `messages.yml` ([MessageTexts]); with the default texts every
 * message's plain-text form starts with `[FemItems] ` and stays stable, because live fake-player tests match on it.
 * Values put into a message (names, ids, errors) are never parsed as MiniMessage.
 */
object Messages {
    private fun render(key: String, vararg resolvers: TagResolver): Component =
        MessageTexts.prefixed("prefix", "items.$key", *resolvers)

    private fun value(name: String, value: Any): TagResolver = Placeholder.unparsed(name, value.toString())

    /** Custom items are only mentioned when there are some, so existing output stays unchanged. */
    fun reloaded(mobRules: Int, recipes: Int, customItems: Int = 0): Component = render(
        "reloaded",
        value("rules", mobRules),
        value("recipes", recipes),
        Placeholder.component(
            "items",
            if (customItems > 0) MessageTexts.render("items.reloaded-custom-items", value("count", customItems)) else Component.empty(),
        ),
    )

    /** Drops/recipes left out of a reload because they name a custom item that isn't loaded; hover lists them. */
    fun skippedMissing(entries: List<String>): Component =
        render("skipped-missing", value("count", entries.size))
            .hoverEvent(HoverEvent.showText(Component.text(entries.joinToString("\n"))))

    /** [separator]: ", " in chat; a Bedrock form lists one per line. */
    fun customItems(ids: List<String>, separator: String = ", "): Component = render(
        "custom-items",
        value("count", ids.size),
        if (ids.isEmpty()) Placeholder.component("list", MessageTexts.render("items.custom-items-none"))
        else value("list", (if (separator == ", ") "" else separator) + ids.joinToString(separator)),
    )

    fun unknownCustomItem(id: String): Component = render("unknown-item", value("id", id))

    /** `/femitems give` or a menu take of a `display-only: true` item, which only exists to be shown in /items. */
    fun displayOnlyItem(id: String): Component = render("display-only-item", value("id", id))

    fun gaveCustomItem(amount: Int, id: String, target: String): Component =
        render("gave-item", value("amount", amount), value("id", id), value("target", target))

    /** The item name of a mob spawner that has no `name:` of its own. */
    fun spawnerName(mob: String): Component = MessageTexts.render("items.spawner-name", value("mob", mob))

    fun gaveSpawner(id: String, target: String): Component = render("gave-spawner", value("id", id), value("target", target))

    fun unknownSpawner(id: String): Component = render("spawner-unknown", value("id", id))

    fun unknownSpawnerMob(mob: String): Component = render("spawner-unknown-mob", value("mob", mob))

    fun spawnerNoFemMobs(): Component = render("spawner-no-femmobs")

    fun spawnerNeedsPlayer(): Component = render("spawner-needs-player")

    /** An `announce: true` item dropped. [item] is its hoverable name; [player] is null with no player killer. */
    fun rareDrop(player: String?, item: Component, mob: Component): Component =
        if (player != null) render("rare-drop", value("player", player), Placeholder.component("item", item), Placeholder.component("mob", mob))
        else render("rare-drop-no-player", Placeholder.component("item", item), Placeholder.component("mob", mob))

    /** The lore line under a bound `personal: true` item (never italic). */
    fun personalLore(player: String): Component =
        MessageTexts.render("items.personal-lore", value("player", player)).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)

    /** The lore line on an item wearing a skin; [skin] is the skin's name. */
    fun skinLore(skin: Component): Component =
        MessageTexts.render("items.skin-lore", Placeholder.component("skin", skin)).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)

    fun skinApplied(skin: Component, target: String): Component = render("skin-applied", Placeholder.component("skin", skin), value("target", target))
    fun skinRemoved(target: String): Component = render("skin-removed", value("target", target))
    fun skinSelected(skin: Component, target: String): Component = render("skin-selected", Placeholder.component("skin", skin), value("target", target))
    fun skinDeselected(target: String): Component = render("skin-deselected", value("target", target))
    fun skinNoneSelected(target: String): Component = render("skin-none-selected", value("target", target))
    fun skinNoItem(skin: String, target: String): Component = render("skin-no-item", value("skin", skin), value("target", target))
    fun skinLocked(skin: String, target: String, permission: String): Component =
        render("skin-locked", value("skin", skin), value("target", target), value("permission", permission))
    fun skinUnknown(skin: String): Component = render("skin-unknown", value("skin", skin))
    fun skinNone(target: String): Component = render("skin-none", value("target", target))
    fun skinList(skins: String): Component = render("skin-list", value("skins", skins))

    /** Skin vouchers ([dev.femitems.plugin.items.SkinVoucherService]); [skin] is the skin's name. */
    fun voucherRedeemed(skin: Component): Component = render("voucher-redeemed", Placeholder.component("skin", skin))
    fun voucherAlready(skin: Component): Component = render("voucher-already", Placeholder.component("skin", skin))
    fun voucherFailed(): Component = render("voucher-failed")

    /** `/items skin` for players. */
    fun ownSkins(skins: String): Component = render("own-skins", value("skins", skins))
    fun ownSkinsNone(): Component = render("own-skins-none")
    fun ownSkinWorn(skin: Component): Component = render("own-skin-worn", Placeholder.component("skin", skin))
    fun ownSkinOff(): Component = render("own-skin-off")
    fun ownSkinNoneWorn(): Component = render("own-skin-none-worn")
    fun ownSkinNotOwned(skin: String): Component = render("own-skin-not-owned", value("skin", skin))

    /** Action bar (no prefix) when a player tries to drop, store or hand over a personal item. */
    fun personalBlocked(): Component = MessageTexts.render("items.personal-blocked")

    /** Action bar (no prefix) when a set bonus turns on or off; [set] is the set's display name. */
    fun setBonus(active: Boolean, set: Component): Component =
        MessageTexts.render(if (active) "items.set-bonus-on" else "items.set-bonus-off", Placeholder.component("set", set))

    fun playersOnly(): Component = render("players-only")

    /** `/items particles`: [hidden] = the player no longer sees item auras. */
    fun particlesToggled(hidden: Boolean): Component = render(if (hidden) "particles-off" else "particles-on")

    fun reloadInProgress(): Component = render("reload-in-progress")

    fun configError(line: Int?, detail: String, source: String = "config.yml"): Component {
        val key = when {
            source == "config.yml" -> "config-error"
            source.startsWith("drops/") || source.startsWith("recipes/") || source == "spawners.yml" -> "content-error"
            else -> "pack-error"
        } + (if (line != null) "-at-line" else "")
        return render(key, value("line", line ?: 0), value("file", source))
            .hoverEvent(HoverEvent.showText(Component.text(detail)))
    }

    /** Where the custom item resource pack stands (mode: external). */
    fun packStatus(status: ExternalPackStatus, fileName: String): Component = when (status) {
        is ExternalPackStatus.Verified -> render("pack.verified", value("url", status.url))
        is ExternalPackStatus.Outdated -> render("pack.outdated", value("file", fileName)).hoverEvent(
            HoverEvent.showText(MessageTexts.render("items.pack.outdated-hover", value("url", status.url), value("sha1", status.remoteSha1))),
        )
        is ExternalPackStatus.Unreachable -> render("pack.unreachable", value("reason", status.reason)).hoverEvent(
            HoverEvent.showText(MessageTexts.render("items.pack.unreachable-hover", value("url", status.url))),
        )
        ExternalPackStatus.NotConfigured -> render("pack.not-configured", value("file", fileName))
        ExternalPackStatus.Checking -> render("pack.checking")
    }

    fun packMode(mode: String): Component = render("pack.nothing-to-check", value("mode", mode))

    /** Internal state sizes, e.g. "playbacks=0 bossbars=1 ..." (used by leak/soak tests). */
    fun stats(sizes: Map<String, Int>): Component =
        render("stats", value("sizes", sizes.entries.joinToString(" ") { "${it.key}=${it.value}" }))

    fun debugToggled(enabled: Boolean): Component = render(if (enabled) "debug-on" else "debug-off")

    /** The /femitems info panel's commands and their description keys in messages.yml. */
    val INFO_COMMANDS = listOf("/femitems reload" to "items.info.reload", "/femitems gui" to "items.info.gui", "/femitems debug" to "items.info.debug")

    fun info(version: String, platform: String, mobRules: Int, recipes: Int, debug: Boolean): Component {
        val builder = Component.text().append(infoStats(version, platform, mobRules, recipes, debug))
        for ((command, key) in INFO_COMMANDS) builder.append(Component.newline()).append(commandLine(command, MessageTexts.text(key)))
        return builder.build()
    }

    /** The /femitems info panel's header and stats lines (also the text of its Bedrock form). */
    fun infoStats(version: String, platform: String, mobRules: Int, recipes: Int, debug: Boolean): Component {
        val header = render("info.header", value("version", version), value("platform", platform))
        val stats = MessageTexts.render(
            "items.info.stats",
            value("rules", mobRules),
            value("recipes", recipes),
            Placeholder.component("debug", MessageTexts.render(if (debug) "items.info.debug-on" else "items.info.debug-off")),
        )
        return Component.text().append(header).append(Component.newline()).append(stats).build()
    }

    /**
     * A clickable `  ▸ /command — description` help line (`command-line` in messages.yml) that fills [fill] into chat.
     * [description] is MiniMessage from messages.yml.
     */
    fun commandLine(command: String, description: String, fill: String = command): Component =
        MessageTexts.render(
            "command-line",
            value("command", command),
            Placeholder.parsed("description", description),
        )
            .clickEvent(ClickEvent.suggestCommand(fill))
            .hoverEvent(HoverEvent.showText(MessageTexts.render("command-line-hover", value("command", fill.trim()))))
}
