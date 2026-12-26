package dev.femitems.plugin.live

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * End-to-end integration test suite that boots a real Paper 26.3 server and a real Folia 26.3 server,
 * connects headless fake players via MCProtocolLib 26.3, and verifies live plugin behavior:
 * - Startup & platform detection (Paper / Folia)
 * - Non-OP permission enforcement
 * - Player-initiated /femitems reload (region thread -> GlobalRegionScheduler on Folia)
 * - Player-initiated /femitems debug + live custom-named mob kill + custom drop pickup
 * - Live shaped & shapeless recipe registration in Minecraft's RecipeManager
 * - Invalid config reload error reporting without crashing
 * - Jukebox: song reload, permission-gated admin commands, personal music only its player hears (and locked
 *   without femjukebox.personal), jukebox playback heard by nearby players
 *   (global region clock -> each listener's EntityScheduler), pause/resume/stop, Custom Jukebox items,
 *   disc insertion into a Custom Jukebox block, automatic disc ejection, and the jukebox GUI
 * - Custom items: content pack -> generated resource pack; mode external (upload verified by SHA-1, nothing
 *   sent before upload or when outdated) and self-host, offered to and downloaded by both players,
 *   crafting with a custom ingredient at a crafting table, wearing custom armour (seen by the other
 *   player), smelting custom ore in a furnace, custom mob drops, and /femitems give permissions
 * - Leak soak: fresh players repeatedly join, play music, toggle shuffle, change volume and leave; every
 *   per-player store in /femitems stats must return to its baseline
 * - Jukebox driven purely by player actions: placing the block from its item, GUI clicks (volume, song
 *   browser, pause/resume/stop, admin page, disc eject), /femjukebox map, and survival mining of a playing jukebox
 * - Clean disconnect and zero-error server shutdown
 *
 * Run via Maven Failsafe:
 *   ./mvnw -B verify -P live-test
 *   ./mvnw -B verify -P live-test -Dlive.platform=paper
 *   ./mvnw -B verify -P live-test -Dlive.platform=folia
 */
class LiveServerFakePlayerIT {

    private val requestedPlatform: String =
        System.getProperty("live.platform", "all").lowercase()

    private val mcVersion: String =
        System.getProperty("live.mcVersion", "26.3")

    private val pluginVersion: String =
        System.getProperty("femitems.version")
            ?: error("Missing system property 'femitems.version'")

    private val pluginJar: Path =
        Path.of(System.getProperty("femitems.jar") ?: error("Missing system property 'femitems.jar'"))

    private val repoRoot: Path = Path.of("").toAbsolutePath()

    @Test
    fun `live Paper 26_3 server passes full fake-player functional suite`() {
        assumeTrue(requestedPlatform == "all" || requestedPlatform == "paper")
        runFullLiveFunctionalSuite(platform = "paper", expectedPlatformLabel = "Paper")
    }

    @Test
    fun `live Folia 26_3 server passes full fake-player functional suite`() {
        assumeTrue(requestedPlatform == "all" || requestedPlatform == "folia")
        runFullLiveFunctionalSuite(platform = "folia", expectedPlatformLabel = "Folia")
    }

    private fun runFullLiveFunctionalSuite(platform: String, expectedPlatformLabel: String) {
        LiveServerHarness(
            platform = platform,
            mcVersion = mcVersion,
            repoRoot = repoRoot,
            pluginJar = pluginJar,
        ).use { server ->
            server.start()

            // 1. Verify FemItems enabled cleanly with expected version & platform
            val startupLog = server.readLog()
            assertTrue(
                startupLog.contains("Initializing FemItems $pluginVersion on $expectedPlatformLabel."),
                "[$platform] Expected startup banner for $pluginVersion on $expectedPlatformLabel",
            )
            assertTrue(
                startupLog.contains("Loaded 30 mob rules and 0 recipes."),
                "[$platform] Expected the 30 example mob rules (docs/examples; their recipes all need the custom: pack) on startup",
            )
            assertTrue(
                startupLog.contains("Jukebox ready: loaded 4 song(s)."),
                "[$platform] Expected the jukebox to load the 4 example resource-pack tracks on startup",
            )
            // The freshly saved default files have every setting, so nothing may be reported missing.
            assertFalse(
                startupLog.contains("setting(s) missing"),
                "[$platform] A fresh install must not report missing settings",
            )

            // 2. Connect two real fake players: FakeOp (operator) and FakeGuest (non-operator)
            FakePlayerClient(username = "FakeOp", port = server.port).use { opPlayer ->
                FakePlayerClient(username = "FakeGuest", port = server.port).use { guestPlayer ->
                    opPlayer.connectAndAwaitSpawn()
                    guestPlayer.connectAndAwaitSpawn()

                    // Flat worlds spawn slimes; a fake player killed by one can no longer run commands
                    // ("chat.disabled.options") or pick up items, so make both immune for the whole suite.
                    for (name in listOf("FakeOp", "FakeGuest")) {
                        val logBeforeEffect = server.readLog().length
                        server.sendConsoleCommand("effect give $name minecraft:resistance infinite 4 true")
                        server.awaitLog(Regex("""Applied effect Resistance to $name"""), fromOffset = logBeforeEffect)
                    }

                    // The default config's recipes all need the custom: pack, so none load here; unlocking recipes on
                    // join is checked in the soak test, with the custom items suite's recipes loaded.

                    val logBeforeOp = server.readLog().length
                    server.sendConsoleCommand("op FakeOp")
                    server.awaitLog(Regex("""Made FakeOp a server operator"""), fromOffset = logBeforeOp)

                    // The world is kept between runs: a run that failed in the spawner steps left its spawner where the
                    // sword step puts its pig, which then suffocated and lost more health than the hit took.
                    opPlayer.sendCommand("setblock 0 -60 2 minecraft:air")

                    // Verify the bare /femitems info panel shows version, platform, and default counts
                    val opChatBeforeInfo = opPlayer.chatCount()
                    opPlayer.sendCommand("femitems")
                    opPlayer.awaitChatContaining(
                        "[FemItems] v$pluginVersion on $expectedPlatformLabel",
                        sinceIndex = opChatBeforeInfo,
                    )
                    opPlayer.awaitChatContaining("30 mob rules · 0 recipes · debug off", sinceIndex = opChatBeforeInfo)

                    // Only the plain commands exist: /femi still works, the femitems: namespaced copies are gone.
                    val opChatBeforeAlias = opPlayer.chatCount()
                    opPlayer.sendCommand("femi")
                    opPlayer.awaitChatContaining("[FemItems] v$pluginVersion on $expectedPlatformLabel", sinceIndex = opChatBeforeAlias)
                    for (namespaced in listOf("femitems:femitems", "femitems:femi", "femitems:femjukebox")) {
                        val mark = opPlayer.chatCount()
                        opPlayer.sendCommand(namespaced)
                        opPlayer.awaitChatContaining("command.unknown.command", sinceIndex = mark)
                    }

                    // 3. Verify non-OP fake player cannot run /femitems reload
                    val guestChatMark = guestPlayer.chatCount()
                    guestPlayer.sendCommand("femitems reload")
                    guestPlayer.assertNoChatContaining("[FemItems] Config reloaded.", sinceIndex = guestChatMark)

                    // A fresh install puts the drops and recipes in their own folders, and config.yml only holds settings.
                    for (folder in dev.femitems.plugin.ContentFiles.ALL) for (file in folder.bundled) {
                        assertTrue(Files.isRegularFile(server.pluginDataDir().resolve(folder.name).resolve(file)), "[$platform] ${folder.name}/$file written on first start")
                    }
                    assertTrue(Files.readAllLines(server.pluginConfigFile()).none { it.startsWith("mobs:") || it.startsWith("recipes:") }, "[$platform] config.yml has no mobs:/recipes:")
                    // The steps below set their drops and recipes in config.yml (still read): empty the folders so only those count.
                    // (Since 2.61.0 they hold the docs/examples files the harness put there, not bundled ones.)
                    for (folder in dev.femitems.plugin.ContentFiles.ALL) {
                        Files.list(server.pluginDataDir().resolve(folder.name)).use { files -> files.forEach(Files::delete) }
                    }

                    // 4. Write deterministic config with colorized mob drops + shaped/shapeless/book recipes & metadata
                    Files.writeString(
                        server.pluginConfigFile(),
                        """
                        mobs:
                          champion:
                            entity: ANY
                            entity-tag: femitems.test_champion
                            name-contains: "Champion"
                            drops:
                              - { material: ECHO_SHARD, min: 1, max: 1, chance: 1.0, name: "&6Champion's Trophy" }
                              - { material: GOLD_INGOT, min: 2, max: 2, chance: 1.0 }
                              - { material: ARROW, min: 70, max: 70, chance: "1.0" }
                              - { material: ENCHANTED_BOOK, min: 1, max: 1, chance: 1.0, random-enchantment: true }
                        recipes:
                          arena_blade:
                            type: shaped
                            shape:
                              - " I "
                              - " I "
                              - " S "
                            ingredients:
                              I: IRON_INGOT
                              S: STICK
                            result:
                              material: IRON_SWORD
                              amount: 1
                              name: "&6Arena Blade"
                              lore:
                                - "&7Forged in the arena."
                              unbreakable: true
                              enchants:
                                sharpness: 10
                                minecraft:unbreaking: 5
                          gem_mix:
                            type: shapeless
                            ingredients: [DIAMOND, EMERALD]
                            result:
                              material: ECHO_SHARD
                              amount: 1
                          power_book:
                            type: shapeless
                            ingredients: [BOOK, ECHO_SHARD]
                            result:
                              material: ENCHANTED_BOOK
                              amount: 1
                              name: "&5Tome of Power"
                              enchants:
                                power: 5
                        """.trimIndent() + "\n",
                        StandardCharsets.UTF_8,
                    )

                    // 5. Player-initiated /femitems reload (tests player region thread -> GlobalRegionScheduler -> entity.scheduler on Folia!)
                    val opChatBeforeReload = opPlayer.chatCount()
                    val logBeforeReload = server.readLog().length
                    val resyncsBeforeReload = opPlayer.recipeResyncCount()
                    opPlayer.sendCommand("femitems reload")
                    opPlayer.awaitChatContaining(
                        "[FemItems] Config reloaded. (1 mob rules, 3 recipes)",
                        sinceIndex = opChatBeforeReload,
                    )
                    server.awaitLog(Regex("""Loaded 1 mob rules and 3 recipes\."""), fromOffset = logBeforeReload)
                    // That config has no resource-pack section, blocked-loot list, item-effects section, advancements or bedrock-forms setting: the console names each once.
                    // The default mobs and recipes it left out are the server's own lists and are never reported.
                    val reloadLog = server.readLog().substring(logBeforeReload)
                    assertTrue(
                        reloadLog.contains("[config.yml] 'resource-pack' (the whole section) is missing"),
                        "[$platform] Expected the missing resource-pack section to be reported on reload:\n$reloadLog",
                    )
                    assertTrue(
                        reloadLog.contains("[config.yml] 'blocked-loot' is missing"),
                        "[$platform] Expected the missing blocked-loot list to be reported on reload:\n$reloadLog",
                    )
                    assertTrue(
                        reloadLog.contains("[config.yml] 'item-effects' (the whole section) is missing"),
                        "[$platform] Expected the missing item-effects section to be reported on reload:\n$reloadLog",
                    )
                    assertTrue(
                        reloadLog.contains("[config.yml] 'custom-items-count-for-advancements' is missing"),
                        "[$platform] Expected the missing custom-items-count-for-advancements setting to be reported on reload:\n$reloadLog",
                    )
                    assertTrue(
                        reloadLog.contains("[config.yml] 'bedrock-forms' is missing"),
                        "[$platform] Expected the missing bedrock-forms setting to be reported on reload:\n$reloadLog",
                    )
                    assertTrue(
                        reloadLog.contains("[config.yml] 'advanced' (the whole section) is missing"),
                        "[$platform] Expected the missing advanced section to be reported on reload:\n$reloadLog",
                    )
                    assertTrue(
                        reloadLog.contains("[config.yml] 'skin-vouchers' (the whole section) is missing"),
                        "[$platform] Expected the missing skin-vouchers section to be reported on reload",
                    )
                    assertTrue(
                        reloadLog.contains("[config.yml] 7 setting(s) missing (above). Add them to plugins/FemItems/config.yml"),
                        "[$platform] Expected exactly seven missing settings (own lists skipped):\n$reloadLog",
                    )

                    // Every recipe-manager change makes the server re-send advancements, tags and the full recipe
                    // book to every player. Swapping 8 default recipes for 3 new ones must cost at most one batch
                    // removal + one batch addition (it used to be one resync per recipe: 11+ here, 16 in prod).
                    Thread.sleep(500)
                    val reloadResyncs = opPlayer.recipeResyncCount() - resyncsBeforeReload
                    assertTrue(
                        reloadResyncs in 1..2,
                        "[$platform] Changed-recipe reload caused $reloadResyncs recipe resyncs; expected 1..2",
                    )
                    val resyncsBeforeUnchanged = opPlayer.recipeResyncCount()

                    // 5b. Async reload: back-to-back reloads must never overlap or double-apply. Each one either
                    //     completes or is rejected with the in-progress notice; at least one must complete.
                    val opChatBeforeBurst = opPlayer.chatCount()
                    opPlayer.sendCommand("femitems reload")
                    opPlayer.sendCommand("femitems reload")
                    opPlayer.awaitChatContaining(
                        "[FemItems] Config reloaded. (1 mob rules, 3 recipes)",
                        sinceIndex = opChatBeforeBurst,
                    )
                    Thread.sleep(1000)
                    val burstReplies = opPlayer.chatMessagesSnapshot().drop(opChatBeforeBurst)
                        .filter { it.startsWith("[FemItems]") }
                    assertTrue(
                        burstReplies.size == 2 && burstReplies.all {
                            it == "[FemItems] Config reloaded. (1 mob rules, 3 recipes)" ||
                                it == "[FemItems] A reload is already running, give it a moment."
                        },
                        "[$platform] Unexpected replies to back-to-back reloads: $burstReplies",
                    )

                    // 5c. Console-initiated reload (global region -> AsyncScheduler -> global region)
                    val logBeforeConsoleReload = server.readLog().length
                    server.sendConsoleCommand("femitems reload")
                    server.awaitLog(Regex("""Loaded 1 mob rules and 3 recipes\."""), fromOffset = logBeforeConsoleReload)

                    // Reloads with unchanged recipes (5b + 5c) must not touch the recipe manager at all.
                    Thread.sleep(500)
                    val unchangedResyncs = opPlayer.recipeResyncCount() - resyncsBeforeUnchanged
                    assertEquals(
                        0,
                        unchangedResyncs,
                        "[$platform] Reloads with unchanged recipes caused $unchangedResyncs recipe resyncs",
                    )

                    // 5d. messages.yml: saved on first start; edited texts reach the player after a reload, for both
                    //     FemItems and jukebox messages; deleted texts are reported and use the default again.
                    val messagesFile = server.pluginDataDir().resolve("messages.yml")
                    assertTrue(Files.exists(messagesFile), "[$platform] messages.yml should be saved on first start")
                    val defaultMessages = Files.readString(messagesFile, StandardCharsets.UTF_8)
                    Files.writeString(
                        messagesFile,
                        """
                        prefix: "<gold>[Items]</gold> "
                        items:
                          reloaded: "<green>Reloaded! <rules> rules / <recipes> recipes<items>"
                        jukebox:
                          nothing-playing: "<gray>Silence.</gray>"
                        """.trimIndent() + "\n",
                        StandardCharsets.UTF_8,
                    )
                    val opChatBeforeMessages = opPlayer.chatCount()
                    val logBeforeMessages = server.readLog().length
                    opPlayer.sendCommand("femitems reload")
                    opPlayer.awaitChatContaining("[Items] Reloaded! 1 rules / 3 recipes", sinceIndex = opChatBeforeMessages)
                    opPlayer.sendCommand("femjukebox stop")
                    opPlayer.awaitChatContaining("[FemJukebox] Silence.", sinceIndex = opChatBeforeMessages)
                    val messagesLog = server.readLog().substring(logBeforeMessages)
                    assertTrue(
                        messagesLog.contains("[messages.yml] 'jukebox.prefix' is missing"),
                        "[$platform] Expected the deleted jukebox.prefix to be reported:\n$messagesLog",
                    )
                    // Back to the default file: the default texts return.
                    Files.writeString(messagesFile, defaultMessages, StandardCharsets.UTF_8)
                    val opChatBeforeDefaults = opPlayer.chatCount()
                    opPlayer.sendCommand("femitems reload")
                    opPlayer.awaitChatContaining("[FemItems] Config reloaded. (1 mob rules, 3 recipes)", sinceIndex = opChatBeforeDefaults)

                    // Allow 1-tick entity.scheduler recipe discovery task to complete for online players
                    Thread.sleep(500)

                    // 6. Verify reloaded recipes exist in RecipeManager AND were auto-unlocked for online FakeOp
                    val logBeforeShaped = server.readLog().length
                    server.sendConsoleCommand("recipe take FakeOp femitems:arena_blade")
                    server.awaitLog(Regex("""Took 1 recipe\(s\) from FakeOp"""), fromOffset = logBeforeShaped)

                    val logBeforeShapeless = server.readLog().length
                    server.sendConsoleCommand("recipe take FakeOp femitems:gem_mix")
                    server.awaitLog(Regex("""Took 1 recipe\(s\) from FakeOp"""), fromOffset = logBeforeShapeless)

                    val logBeforeBook = server.readLog().length
                    server.sendConsoleCommand("recipe take FakeOp femitems:power_book")
                    server.awaitLog(Regex("""Took 1 recipe\(s\) from FakeOp"""), fromOffset = logBeforeBook)

                    // 7. Player-initiated /femitems debug + live custom-named mob kill + colorized custom drop verification
                    val opChatBeforeDebug = opPlayer.chatCount()
                    opPlayer.sendCommand("femitems debug")
                    opPlayer.awaitChatContaining("[FemItems] Mob death debug is on", sinceIndex = opChatBeforeDebug)

                    // Ensure FakeOp is in survival, protected from flat-world slimes, with a clean inventory
                    server.sendConsoleCommand("gamemode survival FakeOp")
                    server.sendConsoleCommand("effect give FakeOp minecraft:resistance 300 4 true")
                    server.sendConsoleCommand("clear FakeOp")
                    Thread.sleep(500)

                    // Summon custom-named Champion zombie at FakeOp's location and kill it
                    val itemCountBeforeKill = opPlayer.receivedItemCount()
                    val logBeforeMobKill = server.readLog().length
                    opPlayer.sendCommand(
                        """summon minecraft:zombie ~ ~ ~ {Tags:["femitems.test_champion"],CustomName:"Arena Champion",NoAI:1b,Invulnerable:0b}""",
                    )
                    Thread.sleep(500)
                    opPlayer.sendCommand("kill @e[type=minecraft:zombie,distance=..10]")

                    server.awaitLog(
                        Regex("""Mob death debug: entity=ZOMBIE, customName=Arena Champion, matchingRules=\[champion\]"""),
                        timeout = Duration.ofSeconds(15),
                        fromOffset = logBeforeMobKill,
                    )

                    // Drops scatter on death and may land outside pickup range (seen on CI); bring them to the
                    // player instead of depending on item physics, again each second until they are picked up
                    // (on Folia a single early tp sometimes ran before the drops existed: no item ever arrived).
                    Thread.sleep(500)
                    val trophyDeadline = System.currentTimeMillis() + 10_000
                    while (System.currentTimeMillis() < trophyDeadline &&
                        opPlayer.receivedItemsSince(itemCountBeforeKill).none { it.dataComponentsPatch?.toString().orEmpty().contains("Champion's Trophy") }
                    ) {
                        opPlayer.sendCommand("tp @e[type=minecraft:item,distance=..16] @s")
                        Thread.sleep(1000)
                    }

                    // Verify FakeOp actually receives the colorized Champion's Trophy and 2x gold drop via Minecraft protocol
                    opPlayer.awaitItemMatching(
                        description = "Champion's Trophy colorized custom-named item",
                        sinceIndex = itemCountBeforeKill,
                    ) { item ->
                        val components = item.dataComponentsPatch?.toString().orEmpty()
                        components.contains("Champion's Trophy") && !components.contains("&6")
                    }
                    opPlayer.awaitItemMatching(
                        description = "2x gold ingot drop stack",
                        sinceIndex = itemCountBeforeKill,
                    ) { item ->
                        item.amount == 2 && item.dataComponentsPatch == null
                    }
                    opPlayer.awaitItemMatching(
                        description = "randomly enchanted book drop",
                        sinceIndex = itemCountBeforeKill,
                    ) { item ->
                        item.dataComponentsPatch?.toString().orEmpty().contains("stored_enchantments")
                    }

                    // Double-check on the server side that both materials exist in FakeOp's inventory
                    val logBeforeEchoCheck = server.readLog().length
                    server.sendConsoleCommand("clear FakeOp minecraft:echo_shard 0")
                    server.awaitLog(
                        Regex("""Found [1-9]\d* matching item\(s\) on player FakeOp"""),
                        timeout = Duration.ofSeconds(15),
                        fromOffset = logBeforeEchoCheck,
                    )

                    val logBeforeGoldCheck = server.readLog().length
                    server.sendConsoleCommand("clear FakeOp minecraft:gold_ingot 0")
                    server.awaitLog(
                        Regex("""Found [1-9]\d* matching item\(s\) on player FakeOp"""),
                        timeout = Duration.ofSeconds(15),
                        fromOffset = logBeforeGoldCheck,
                    )

                    // 70 arrows (quoted chance) must arrive as valid stacks (64 + 6), never one illegal 70-stack.
                    // Checked via client inventory packets: Folia's `clear <player> <item> 0` count is not reliable.
                    opPlayer.awaitItemMatching(
                        description = "full 64-arrow stack from oversized drop",
                        sinceIndex = itemCountBeforeKill,
                    ) { item -> item.amount == 64 }
                    opPlayer.awaitItemMatching(
                        description = "6-arrow remainder stack from oversized drop",
                        sinceIndex = itemCountBeforeKill,
                    ) { item -> item.amount == 6 }
                    val oversized = opPlayer.receivedItemsSnapshot().drop(itemCountBeforeKill).filter { it.amount > 64 }
                    assertTrue(oversized.isEmpty(), "[$platform] Received stacks above 64: $oversized")

                    // Toggle debug back off
                    val opChatBeforeDebugOff = opPlayer.chatCount()
                    opPlayer.sendCommand("femitems debug")
                    opPlayer.awaitChatContaining("[FemItems] Mob death debug is off.", sinceIndex = opChatBeforeDebugOff)

                    // 8. Verify invalid material & invalid enchantment config reloads report error lines cleanly without crashing
                    Files.writeString(
                        server.pluginConfigFile(),
                        """
                        mobs:
                          broken:
                            entity: ZOMBIE
                            entity-tag: test.broken
                            drops:
                              - { material: NOT_A_REAL_MATERIAL, min: 1, max: 1, chance: 1.0 }
                        """.trimIndent() + "\n",
                        StandardCharsets.UTF_8,
                    )
                    val opChatBeforeBadReload = opPlayer.chatCount()
                    opPlayer.sendCommand("femitems reload")
                    opPlayer.awaitChatContaining("[FemItems] Config error at line 6.", sinceIndex = opChatBeforeBadReload)

                    Files.writeString(
                        server.pluginConfigFile(),
                        """
                        recipes:
                          bad_enchant:
                            type: shapeless
                            ingredients: [DIAMOND]
                            result:
                              material: DIAMOND_SWORD
                              enchants:
                                definitely_not_an_enchant: 1
                        """.trimIndent() + "\n",
                        StandardCharsets.UTF_8,
                    )
                    val opChatBeforeBadEnchant = opPlayer.chatCount()
                    opPlayer.sendCommand("femitems reload")
                    opPlayer.awaitChatContaining("[FemItems] Config error at line 8.", sinceIndex = opChatBeforeBadEnchant)

                    // 9. A shaped ingredient symbol missing from the shape must fail the reload up front
                    //    (not report success and then wipe recipes on the global region thread)
                    Files.writeString(
                        server.pluginConfigFile(),
                        """
                        recipes:
                          bad_shape:
                            type: shaped
                            shape:
                              - "I"
                            ingredients:
                              I: IRON_INGOT
                              X: DIAMOND
                            result:
                              material: IRON_SWORD
                        """.trimIndent() + "\n",
                        StandardCharsets.UTF_8,
                    )
                    val opChatBeforeBadShape = opPlayer.chatCount()
                    opPlayer.sendCommand("femitems reload")
                    opPlayer.awaitChatContaining("[FemItems] Config error at line 6.", sinceIndex = opChatBeforeBadShape)
                    opPlayer.assertNoChatContaining("[FemItems] Config reloaded.", sinceIndex = opChatBeforeBadShape)

                    // A mistake in a drops/ file names that file and its line, and keeps the previous content too.
                    val liveDrops = server.pluginDataDir().resolve("drops").resolve("zz_live.yml")
                    Files.writeString(
                        liveDrops,
                        """
                        broken_live:
                          entity: ZOMBIE
                          entity-tag: test.broken_live
                          drops:
                            - { material: NOT_A_REAL_MATERIAL, min: 1, max: 1, chance: 1.0 }
                        """.trimIndent() + "\n",
                        StandardCharsets.UTF_8,
                    )
                    val opChatBeforeBadDrops = opPlayer.chatCount()
                    opPlayer.sendCommand("femitems reload")
                    opPlayer.awaitChatContaining("[FemItems] Error in drops/zz_live.yml at line 5.", sinceIndex = opChatBeforeBadDrops)
                    opPlayer.assertNoChatContaining("[FemItems] Config reloaded.", sinceIndex = opChatBeforeBadDrops)
                    Files.delete(liveDrops)

                    // Previously loaded recipes must still be registered after all the failed reloads
                    val logBeforeGive = server.readLog().length
                    server.sendConsoleCommand("recipe give FakeOp femitems:arena_blade")
                    server.awaitLog(Regex("""Unlocked 1 recipe\(s\) for FakeOp"""), fromOffset = logBeforeGive)

                    runJukeboxSuite(server, opPlayer, guestPlayer)
                    runCustomItemsSuite(server, opPlayer, guestPlayer)
                    runSpawnerSuite(server, opPlayer, guestPlayer)
                    runSoakTest(server, opPlayer)
                }
            }

            // 10. Clean server shutdown & assert zero plugin/Folia errors in logs
            server.stopAndAssertClean()
        }
    }

    /** Checks a block through `/execute if block`, whose pass/fail translation keys survive plain-text capture. */
    private fun assertBlock(player: FakePlayerClient, position: String, block: String, expected: Boolean) {
        val mark = player.chatCount()
        player.sendCommand("execute if block $position $block")
        val reply = player.awaitChatContaining("commands.execute.conditional", sinceIndex = mark)
        assertEquals(expected, reply.contains(".pass"), "Expected block at $position to ${if (expected) "" else "not "}be $block (got $reply)")
    }

    /** Runs an `/execute if|unless ...` check as [player] and returns whether it passed. */
    private fun conditional(player: FakePlayerClient, command: String): Boolean {
        val mark = player.chatCount()
        player.sendCommand(command)
        return player.awaitChatContaining("commands.execute.conditional", sinceIndex = mark).contains(".pass")
    }

    /**
     * Clears [player] from the console until the inventory and armour really are empty. One `clear` plus a fixed sleep
     * was flaky: items still in a just-closed container (a smithing table's inputs) come back to the inventory when
     * the server handles the close, which can be after the clear - so the next "wear the piece in hotbar 0" put on a
     * leftover plain netherite helmet instead.
     */
    private fun clearInventory(server: LiveServerHarness, player: FakePlayerClient, platform: String) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            server.sendConsoleCommand("clear ${player.username}")
            Thread.sleep(300) // the console runs it on its own
            if (!conditional(player, "execute if items entity @s container.* *") &&
                !conditional(player, "execute if items entity @s armor.* *")) return
        }
        throw AssertionError("[$platform] /clear never emptied ${player.username}'s inventory")
    }

    /** What [player] holds and carries, asked slot by slot (Folia has no /data), to explain a failed step. */
    private fun describeItems(player: FakePlayerClient): String {
        val names = listOf(
            "minecraft:diamond_sword", "minecraft:diamond_helmet", "minecraft:netherite_helmet", "minecraft:diamond",
            "minecraft:netherite_ingot", "minecraft:netherite_upgrade_smithing_template", "*",
        )
        fun at(slot: String) = names.firstOrNull { conditional(player, "execute if items entity @s $slot $it") }
        val slots = listOf("weapon.mainhand", "armor.head") + (0..35).map { "container.$it" }
        return slots.mapNotNull { slot -> at(slot)?.let { "$slot=$it" } }.toString()
    }

    /** Waits for [item] to reach the hotbar, then holds that slot (like a player would) and waits until it's in hand. */
    private fun holdItem(player: FakePlayerClient, item: String) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val slot = (0..8).firstOrNull { conditional(player, "execute if items entity @s hotbar.$it $item") }
            if (slot != null) {
                player.selectHotbarSlot(slot)
                Thread.sleep(200)
                if (conditional(player, "execute if items entity @s weapon.mainhand $item")) return
            } else {
                Thread.sleep(250)
            }
        }
        throw AssertionError("[${player.username}] never got $item into the hand")
    }

    /** Fails (naming the cause) if any entity's hitbox intersects the selector volume. */
    private fun assertNoEntityIn(player: FakePlayerClient, volume: String) {
        val mark = player.chatCount()
        player.sendCommand("execute if entity @e[$volume]")
        val reply = player.awaitChatContaining("commands.execute.conditional", sinceIndex = mark)
        if (!reply.contains(".fail")) {
            // Name what is in the way (the server log shows "[<name>] in the way").
            player.sendCommand("execute as @e[$volume] run say in the way")
            Thread.sleep(500)
        }
        assertTrue(reply.contains(".fail"), "Expected no entity in [$volume] (got $reply; see '[...] in the way' in the server log)")
    }

    private fun runJukeboxSuite(server: LiveServerHarness, op: FakePlayerClient, guest: FakePlayerClient) {
        val platform = server.platform

        // Players spawn at random spots near world spawn; pin both to known positions (within hearing range
        // of each other, away from the blocks this suite places at x=2) so nobody blocks a placement.
        op.sendCommand("tp @s 0.5 -60 0.5")
        op.sendCommand("tp FakeGuest -6.5 -60 0.5")
        Thread.sleep(1000)

        // J1. Drop two GNBS songs into group folders and reload (player thread -> AsyncScheduler). 2.63.0: the folder
        //     is the song's group (originals/, covers/), and Author / OriginalAuthor / Description are its credits.
        val songsDir = server.jukeboxSongsDir()
        Files.writeString(
            Files.createDirectories(songsDir.resolve("originals")).resolve("livetest.gnbs"),
            """
            Song:
              Id: livetest
              Title: Live Test Tune
              Author: Live Tester
              Description: Test beat
              Content:
                Instruments:
                  '0': '0'
                Main:
                  - '0!0:100:#12'
                  - '250!0:100:#14'
                  - '250!0:100:#16'
                  - '250!0:100:#17'
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8,
        )
        Files.writeString(
            Files.createDirectories(songsDir.resolve("covers")).resolve("livelong.gnbs"),
            """
            Song:
              Id: livelong
              Title: Live Long Tune
              Author: Live Arranger
              OriginalAuthor: Live Band
              Content:
                Instruments:
                  '0': '0'
                Main:
                  - '500!0:100:#12;40'
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8,
        )
        // A setting deleted from jukebox/config.yml is named on reload (its default, PURPLE, still applies).
        val jukeboxConfig = server.pluginDataDir().resolve("jukebox").resolve("config.yml")
        val jukeboxLines = Files.readAllLines(jukeboxConfig, StandardCharsets.UTF_8)
        assertTrue(jukeboxLines.any { it.trimStart().startsWith("bossbar-color:") }, "[$platform] bossbar-color in jukebox/config.yml")
        // 2.63.0: the craftable Custom Jukebox plays the Originals group (so livetest, not livelong) by default.
        assertTrue(jukeboxLines.any { it.trim() == "groups:" } && jukeboxLines.any { it.trim() == "- originals" },
            "[$platform] player-jukebox.groups: [originals] in jukebox/config.yml")
        Files.write(
            jukeboxConfig,
            jukeboxLines.filterNot { it.trimStart().startsWith("bossbar-color:") },
            StandardCharsets.UTF_8,
        )
        val logBeforeJukeboxReload = server.readLog().length

        val opChatBeforeReload = op.chatCount()
        op.sendCommand("femjukebox reload")
        op.awaitChatContaining("[FemJukebox] Loaded 6 song(s).", sinceIndex = opChatBeforeReload)
        server.awaitLog(
            Regex("""\[jukebox/config\.yml] 'jukebox\.bossbar-color' is missing - the default is: "PURPLE""""),
            fromOffset = logBeforeJukeboxReload,
        )

        // J2. Non-admins only see note songs and cannot use admin subcommands or disc-only tracks.
        val guestChatBeforeSongs = guest.chatCount()
        guest.sendCommand("femjukebox songs")
        // Listed by group (2.63.0).
        val songsList = guest.awaitChatContaining("[FemJukebox] Songs (2):", sinceIndex = guestChatBeforeSongs)
        assertTrue("Originals (1): livetest" in songsList && "Covers (1): livelong" in songsList, "[$platform] songs by group: $songsList")
        val guestItemsBeforeGive = guest.receivedItemCount()
        guest.sendCommand("femjukebox give")
        // 2.62.0: personal music needs femjukebox.personal (a tier reward); FakeGuest has none, so every personal
        // command answers with the locked message, the help leaves them out, and /femjukebox gui opens nothing.
        val guestScreensBeforePersonal = guest.openedScreenCount()
        for (command in listOf("femjukebox play pack-lucys-ward", "femjukebox play livetest", "femjukebox gui", "femjukebox shuffle")) {
            val mark = guest.chatCount()
            guest.sendCommand(command)
            guest.awaitChatContaining("[FemJukebox] Personal music comes with a higher /tier. You can still use any jukebox.", sinceIndex = mark)
        }
        val guestChatBeforeHelp = guest.chatCount()
        guest.sendCommand("femjukebox help")
        guest.awaitChatContaining("/femjukebox songs", sinceIndex = guestChatBeforeHelp)
        guest.assertNoChatContaining("/femjukebox play", sinceIndex = guestChatBeforeHelp)
        assertEquals(guestScreensBeforePersonal, guest.openedScreenCount(), "[$platform] /femjukebox gui opened without femjukebox.personal")
        guest.assertNoChatContaining("Now playing", sinceIndex = guestChatBeforeSongs, waitDuration = java.time.Duration.ZERO)
        guest.assertNoChatContaining("Gave", sinceIndex = guestChatBeforeSongs)
        assertTrue(
            guest.receivedItemsSnapshot().drop(guestItemsBeforeGive)
                .none { it.dataComponentsPatch?.toString().orEmpty().contains("Jukebox") },
            "[$platform] Non-admin received a jukebox item",
        )

        // J3. Personal music (FakeOp has it as an admin) is heard only by that player, not by FakeGuest 6.5 blocks
        //     away, and finishes on its own.
        val opChatBeforePlay = op.chatCount()
        val opSoundsBefore = op.soundCount()
        val guestSoundsBefore = guest.soundCount()
        op.sendCommand("femjukebox play livetest")
        op.awaitChatContaining("[FemJukebox] Now playing: Live Test Tune", sinceIndex = opChatBeforePlay)
        op.awaitSoundContaining("note_block.harp", sinceIndex = opSoundsBefore)
        op.awaitChatContaining("[FemJukebox] Finished: Live Test Tune", sinceIndex = opChatBeforePlay)
        assertTrue(
            guest.soundsSince(guestSoundsBefore).none { it.name.contains("note_block.harp") },
            "[$platform] FakeGuest heard FakeOp's personal music: ${guest.soundsSince(guestSoundsBefore)}",
        )

        // J3b (2.64.0). Personal music is note block songs only: a resource-pack disc track is refused, for admins too.
        val opChatBeforeDiscTrack = op.chatCount()
        op.sendCommand("femjukebox play pack-lucys-ward")
        op.awaitChatContaining("put the disc in a jukebox to play it", sinceIndex = opChatBeforeDiscTrack)
        op.assertNoChatContaining("Now playing", sinceIndex = opChatBeforeDiscTrack)

        // J4. Pause / resume / stop; stopping sends stop-sound packets for the notes that were playing.
        val opChatBeforeLong = op.chatCount()
        op.sendCommand("femjukebox play livelong")
        op.awaitChatContaining("[FemJukebox] Now playing: Live Long Tune", sinceIndex = opChatBeforeLong)
        op.sendCommand("femjukebox pause")
        op.awaitChatContaining("[FemJukebox] Paused.", sinceIndex = opChatBeforeLong)
        op.sendCommand("femjukebox resume")
        op.awaitChatContaining("[FemJukebox] Resumed.", sinceIndex = opChatBeforeLong)
        val opSoundsBeforeStop = op.soundCount()
        op.awaitSoundContaining("note_block.harp", sinceIndex = opSoundsBeforeStop)
        val opStopsBefore = op.stoppedSoundCount()
        op.sendCommand("femjukebox stop")
        op.awaitChatContaining("[FemJukebox] Stopped.", sinceIndex = opChatBeforeLong)
        op.awaitStoppedSoundContaining("note_block.harp", sinceIndex = opStopsBefore)
        op.assertNoChatContaining("Finished: Live Long Tune", sinceIndex = opChatBeforeLong)

        // J5. Admin item commands deliver a Custom Jukebox and a mapped disc (target's EntityScheduler).
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        val opItemsBeforeGive = op.receivedItemCount()
        val opChatBeforeGive = op.chatCount()
        op.sendCommand("femjukebox give FakeOp 2")
        op.awaitChatContaining("[FemJukebox] Gave 2 Admin Jukebox item(s) to FakeOp.", sinceIndex = opChatBeforeGive)
        op.awaitItemMatching("Admin Jukebox item", sinceIndex = opItemsBeforeGive) { item ->
            item.amount == 2 && item.dataComponentsPatch?.toString().orEmpty().contains("Admin Jukebox")
        }
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        val opItemsBeforeDisc = op.receivedItemCount()
        op.sendCommand("femjukebox disc livetest")
        op.awaitChatContaining("[FemJukebox] Gave ♫ Live Test Tune to FakeOp.", sinceIndex = opChatBeforeGive)
        op.awaitItemMatching("mapped Live Test Tune disc with its credits", sinceIndex = opItemsBeforeDisc) { item ->
            val data = item.dataComponentsPatch?.toString().orEmpty()
            data.contains("Live Test Tune") && data.contains("Live Tester") && data.contains("Test beat")
        }

        // J6. Insert the disc into a Custom Jukebox block (block's region thread), which starts playback there.
        op.sendCommand("kill @e[type=minecraft:item]")
        op.sendCommand("tp @s 0.5 -60 0.5")
        Thread.sleep(1000)
        op.sendCommand("setblock 2 -60 0 minecraft:air")
        op.sendCommand("""setblock 2 -60 0 minecraft:jukebox{PublicBukkitValues:{"femjukebox:custom_jukebox":1b}}""")
        Thread.sleep(1000)
        val opChatBeforeInsert = op.chatCount()
        val guestSoundsBeforeInsert = guest.soundCount()
        op.useItemOnBlock(2, -60, 0)
        op.awaitChatContaining("[FemJukebox] Now playing: Live Test Tune", sinceIndex = opChatBeforeInsert)
        // A jukebox is still shared: FakeGuest, 8.5 blocks from it, hears it.
        guest.awaitSoundContaining("note_block.harp", sinceIndex = guestSoundsBeforeInsert)

        // J7. When the song ends the disc is ejected from the block, intact, and can be picked up again.
        //     (Verified through gameplay: Folia has no /data command to inspect the block directly.)
        val opItemsBeforePickup = op.receivedItemCount()
        op.awaitChatContaining("[FemJukebox] Finished: Live Test Tune", sinceIndex = opChatBeforeInsert)
        // Items were cleared before inserting, so any item now is the ejected disc; bring it to the player
        // rather than depending on where it rolls after popping out of the jukebox.
        Thread.sleep(1000)
        op.sendCommand("tp @e[type=minecraft:item,distance=..8] @s")
        op.awaitItemMatching("ejected Live Test Tune disc picked up", sinceIndex = opItemsBeforePickup) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("Live Test Tune")
        }

        // J8. Re-insert, then right-click again: an inserted disc is never replaced; the GUI opens instead.
        Thread.sleep(500)
        val opChatBeforeGui = op.chatCount()
        val screensBefore = op.openedScreenCount()
        op.useItemOnBlock(2, -60, 0)
        op.awaitChatContaining("[FemJukebox] Now playing: Live Test Tune", sinceIndex = opChatBeforeGui)
        op.useItemOnBlock(2, -60, 0)
        val guiAtFirstJukebox = op.awaitScreenTitleContaining("Admin Jukebox • home", sinceIndex = screensBefore)
        op.awaitChatContaining("[FemJukebox] Finished: Live Test Tune", sinceIndex = opChatBeforeGui)
        op.closeContainer(guiAtFirstJukebox) // a real player closes the menu before doing anything else

        // J8b (2.56.0). Without femjukebox.use.admin a player can't use the Admin Jukebox: a message, no menu.
        op.sendCommand("tp FakeGuest 1.5 -60 -1.5")
        Thread.sleep(1000)
        val guestChatBeforeLocked = guest.chatCount()
        val guestScreensBeforeLocked = guest.openedScreenCount()
        guest.useItemOnBlock(2, -60, 0)
        guest.awaitChatContaining("Only staff can use this Admin Jukebox.", sinceIndex = guestChatBeforeLocked)
        Thread.sleep(500)
        assertEquals(guestScreensBeforeLocked, guest.openedScreenCount(), "[$platform] Non-admin opened the Admin Jukebox menu")
        op.sendCommand("tp FakeGuest -6.5 -60 0.5")
        Thread.sleep(500)

        // ---- Everything below is driven purely by player actions: placing, right-clicking, GUI clicks, mining.

        // J9. Place a Custom Jukebox from the real item (BlockPlaceEvent tags the block).
        op.sendCommand("setblock 2 -60 2 minecraft:air") // stale block from an earlier run
        op.sendCommand("kill @e[type=minecraft:item]")
        op.sendCommand("kill @e[type=!minecraft:player,x=1,y=-61,z=1,dx=2,dy=2,dz=2]") // anything else in the way (an orb, an arrow)
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        // The give lands in the first free slot (hotbar 0 on an empty inventory); hold that slot like a player would.
        op.selectHotbarSlot(0)
        val opChatBeforePlace = op.chatCount()
        val opItemsBeforePlace = op.receivedItemCount()
        op.sendCommand("femjukebox give FakeOp 1")
        op.awaitChatContaining("[FemJukebox] Gave 1 Admin Jukebox item(s) to FakeOp.", sinceIndex = opChatBeforePlace)
        op.awaitItemMatching("Admin Jukebox item to place", sinceIndex = opItemsBeforePlace) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("Admin Jukebox")
        }
        assertBlock(op, "2 -60 2", "minecraft:air", expected = true)
        // An entity in the space blocks placement. Something (a disc or orb from the jukebox before) can land there
        // a moment after the kill above, so clear it until it stays empty.
        for (attempt in 1..10) {
            if (!conditional(op, "execute if entity @e[x=2,y=-60,z=2,dx=0,dy=0,dz=0]")) break
            op.sendCommand("kill @e[type=!minecraft:player,x=1,y=-61,z=1,dx=2,dy=2,dz=2]")
            Thread.sleep(300)
        }
        assertNoEntityIn(op, "x=2,y=-60,z=2,dx=0,dy=0,dz=0")
        assertBlock(op, "2 -61 2", "minecraft:air", expected = false) // solid ground (grass turns to dirt under blocks)
        if (!conditional(op, "execute if items entity @s weapon.mainhand minecraft:jukebox")) {
            // A stray pickup can take hotbar 0 first (flaky on Paper): hold the slot the jukebox went to, like a player.
            (0..8).firstOrNull { conditional(op, "execute if items entity @s hotbar.$it minecraft:jukebox") }?.let { slot ->
                op.selectHotbarSlot(slot)
                Thread.sleep(300)
            }
        }
        if (!conditional(op, "execute if items entity @s weapon.mainhand minecraft:jukebox")) {
            // Say where it went instead of a bare failure.
            val hotbar = (0..8).filter { conditional(op, "execute if items entity @s hotbar.$it minecraft:jukebox") }
            val inInventory = conditional(op, "execute if items entity @s inventory.* minecraft:jukebox")
            val occupied = (0..8).filter { conditional(op, "execute if items entity @s hotbar.$it *") }
            throw AssertionError(
                "[$platform] FakeOp is not holding the jukebox before placing: it is in hotbar slot(s) $hotbar" +
                    " (main inventory: $inInventory); occupied hotbar slots: $occupied",
            )
        }
        op.useItemOnBlock(2, -61, 2) // top face of the ground block -> places at (2, -60, 2)
        Thread.sleep(1000)
        if (!conditional(op, "execute if block 2 -60 2 minecraft:jukebox")) {
            // Diagnose instead of guessing: what is in hand now, and what occupies the space?
            val stillHolding = conditional(op, "execute if items entity @s weapon.mainhand minecraft:jukebox")
            val entityInSpace = conditional(op, "execute if entity @e[x=2,y=-60,z=2,dx=0,dy=0,dz=0]")
            val blockNow = listOf("air", "jukebox", "dirt", "grass_block").firstOrNull { conditional(op, "execute if block 2 -60 2 minecraft:$it") }
            throw AssertionError(
                "[$platform] Jukebox was not placed at 2 -60 2: still holding jukebox=$stillHolding, " +
                    "entity in space=$entityInSpace, block now=$blockNow, recent chat=${op.chatMessagesSnapshot().takeLast(8)}",
            )
        }

        // J10. Empty-handed right-click opens the GUI (a vanilla jukebox would not), then drive it by clicks.
        var screens = op.openedScreenCount()
        op.useItemOnBlock(2, -60, 2)
        var home = op.awaitScreenTitleContaining("Admin Jukebox • home", sinceIndex = screens)

        // Volume + raises this jukebox's shared volume and reopens the menu showing it.
        val opChatBeforeVolume = op.chatCount()
        screens = op.openedScreenCount()
        op.clickContainerSlot(home, 17)
        op.awaitChatContaining("[FemJukebox] Volume: 110%", sinceIndex = opChatBeforeVolume)
        home = op.awaitScreenTitleContaining("Admin Jukebox • home", sinceIndex = screens)

        // The top row has a button per group (2.63.0): Originals (slot 2), Covers (4), then the admin Custom discs (6).
        // Covers -> pick "livelong" (slot 0), which shows its credits. It plays at the jukebox at 110%.
        screens = op.openedScreenCount()
        val slotsBeforeCovers = op.slotUpdateCount()
        op.clickContainerSlot(home, 4)
        val songsPage = op.awaitScreenTitleContaining("Admin Jukebox • Covers", sinceIndex = screens)
        op.awaitSlotUpdate("livelong with its cover credits on the Covers page", sinceIndex = slotsBeforeCovers) { update ->
            val data = update.item?.dataComponentsPatch?.toString().orEmpty()
            update.slot == 0 && data.contains("Live Long Tune") && data.contains("Live Band") && data.contains("Live Arranger")
        }
        val opChatBeforeGuiPlay = op.chatCount()
        val opSoundsBeforeGuiPlay = op.soundCount()
        op.clickContainerSlot(songsPage, 0)
        op.awaitChatContaining("[FemJukebox] Now playing: Live Long Tune", sinceIndex = opChatBeforeGuiPlay)
        val loud = op.awaitSoundContaining("note_block.harp", sinceIndex = opSoundsBeforeGuiPlay)
        assertTrue(abs(loud.volume - 1.1f) < 0.01f, "[$platform] Jukebox volume 110% not applied to sound: $loud")

        // Pause / resume / stop from the GUI.
        screens = op.openedScreenCount()
        op.useItemOnBlock(2, -60, 2)
        home = op.awaitScreenTitleContaining("Admin Jukebox • home", sinceIndex = screens)
        op.clickContainerSlot(home, 12)
        op.awaitChatContaining("[FemJukebox] Paused.", sinceIndex = opChatBeforeGuiPlay)
        op.clickContainerSlot(home, 12)
        op.awaitChatContaining("[FemJukebox] Resumed.", sinceIndex = opChatBeforeGuiPlay)
        // Pausing silenced everything; wait for a note to sound again so Stop has something to stop.
        op.awaitSoundContaining("note_block.harp", sinceIndex = op.soundCount())
        val opStopsBeforeGuiStop = op.stoppedSoundCount()
        op.clickContainerSlot(home, 14)
        op.awaitChatContaining("[FemJukebox] Stopped.", sinceIndex = opChatBeforeGuiPlay)
        op.awaitStoppedSoundContaining("note_block.harp", sinceIndex = opStopsBeforeGuiStop)

        // Admin-only Custom discs page is reachable for an operator.
        screens = op.openedScreenCount()
        op.clickContainerSlot(home, 6)
        op.closeContainer(op.awaitScreenTitleContaining("Admin Jukebox • Custom discs", sinceIndex = screens))

        // J11. /femjukebox map turns a plain held item into a disc, which plays and is ejected via the GUI.
        server.sendConsoleCommand("clear FakeOp")
        server.sendConsoleCommand("give FakeOp minecraft:paper")
        holdItem(op, "minecraft:paper") // the give goes to the first free slot, which isn't always the held one
        val opChatBeforeMap = op.chatCount()
        val opItemsBeforeMap = op.receivedItemCount()
        op.sendCommand("femjukebox map livelong")
        op.awaitChatContaining("[FemJukebox] Mapped the held item to Live Long Tune.", sinceIndex = opChatBeforeMap)
        op.awaitItemMatching("paper mapped to livelong", sinceIndex = opItemsBeforeMap) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("song_id")
        }
        op.useItemOnBlock(2, -60, 2)
        op.awaitChatContaining("[FemJukebox] Now playing: Live Long Tune", sinceIndex = opChatBeforeMap)

        screens = op.openedScreenCount()
        op.useItemOnBlock(2, -60, 2) // disc already inserted -> GUI, never a replacement
        home = op.awaitScreenTitleContaining("Admin Jukebox • home", sinceIndex = screens)
        screens = op.openedScreenCount()
        op.clickContainerSlot(home, 10)
        val discsPage = op.awaitScreenTitleContaining("Admin Jukebox • Discs", sinceIndex = screens)
        op.awaitSoundContaining("note_block.harp", sinceIndex = op.soundCount())
        val opItemsBeforeEject = op.receivedItemCount()
        val opStopsBeforeEject = op.stoppedSoundCount()
        op.clickContainerSlot(discsPage, 13)
        op.awaitItemMatching("mapped paper returned by the Eject button", sinceIndex = opItemsBeforeEject) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("song_id")
        }
        op.awaitStoppedSoundContaining("note_block.harp", sinceIndex = opStopsBeforeEject)
        op.assertNoChatContaining("Finished: Live Long Tune", sinceIndex = opChatBeforeMap)

        // J12. Breaking a playing jukebox in survival stops the music and drops both the jukebox and its disc.
        val opChatBeforeBreak = op.chatCount()
        op.useItemOnBlock(2, -60, 2)
        op.awaitChatContaining("[FemJukebox] Now playing: Live Long Tune", sinceIndex = opChatBeforeBreak)
        server.sendConsoleCommand("effect give FakeOp minecraft:haste 60 255 true")
        op.awaitSoundContaining("note_block.harp", sinceIndex = op.soundCount())
        val opStopsBeforeBreak = op.stoppedSoundCount()
        val opItemsBeforeBreak = op.receivedItemCount()
        op.breakBlock(2, -60, 2)
        op.awaitStoppedSoundContaining("note_block.harp", sinceIndex = opStopsBeforeBreak)
        Thread.sleep(1000)
        op.sendCommand("tp @e[type=minecraft:item,distance=..8] @s")
        op.awaitItemMatching("Admin Jukebox item dropped by breaking", sinceIndex = opItemsBeforeBreak) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("Admin Jukebox")
        }
        op.awaitItemMatching("inserted disc dropped by breaking", sinceIndex = opItemsBeforeBreak) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("song_id")
        }
        op.assertNoChatContaining("Finished: Live Long Tune", sinceIndex = opChatBeforeBreak)
        server.sendConsoleCommand("effect clear FakeOp minecraft:haste")

        // J13 (2.52.0). A Custom Jukebox (tier 2, the craftable kind) plays its groups (Originals: livetest here) and the
        // covers a player unlocked (2.64.0): FakeOp (an admin, who has every cover) sees Originals (slot 3) and Covers
        // (slot 5); FakeGuest, with no covers unlocked, sees the cover greyed out and its disc is refused. Breaking
        // the jukebox drops a Custom Jukebox.
        op.sendCommand("tp @s 0.5 -60 0.5")
        op.sendCommand("kill @e[type=minecraft:item]")
        server.sendConsoleCommand("clear FakeOp")
        op.sendCommand("""setblock 2 -60 -2 minecraft:jukebox{PublicBukkitValues:{"femjukebox:custom_jukebox":2b}}""")
        Thread.sleep(500)
        var customScreens = op.openedScreenCount()
        op.useItemOnBlock(2, -60, -2)
        val customHome = op.awaitScreenTitleContaining("Custom Jukebox • home", sinceIndex = customScreens)
        customScreens = op.openedScreenCount()
        op.clickContainerSlot(customHome, 3) // Originals, then Covers at 5
        val customSongs = op.awaitScreenTitleContaining("Custom Jukebox • Originals", sinceIndex = customScreens)
        val opChatBeforeCustom = op.chatCount()
        op.clickContainerSlot(customSongs, 0)
        op.awaitChatContaining("[FemJukebox] Now playing: Live Test Tune", sinceIndex = opChatBeforeCustom)
        op.awaitChatContaining("[FemJukebox] Finished: Live Test Tune", sinceIndex = opChatBeforeCustom)
        // FakeGuest: the Covers button (name only, no lore since 2.65.1) opens the covers, where the locked one is a grey,
        // unclickable item.
        op.sendCommand("tp FakeGuest 1.5 -60 -3.5")
        server.sendConsoleCommand("clear FakeGuest")
        Thread.sleep(1000)
        var guestScreens = guest.openedScreenCount()
        val guestSlots = guest.slotUpdateCount()
        guest.useItemOnBlock(2, -60, -2)
        val guestHome = guest.awaitScreenTitleContaining("Custom Jukebox • home", sinceIndex = guestScreens)
        guest.awaitSlotUpdate("the Covers button without lore", sinceIndex = guestSlots) { update ->
            val data = update.item?.dataComponentsPatch?.toString().orEmpty()
            update.slot == 5 && data.contains("Covers") && !data.contains("minecraft:lore")
        }
        guestScreens = guest.openedScreenCount()
        val guestCoverSlots = guest.slotUpdateCount()
        guest.clickContainerSlot(guestHome, 5)
        val guestCovers = guest.awaitScreenTitleContaining("Custom Jukebox • Covers", sinceIndex = guestScreens)
        guest.awaitSlotUpdate("Live Long Tune locked on the Covers page", sinceIndex = guestCoverSlots) { update ->
            val data = update.item?.dataComponentsPatch?.toString().orEmpty()
            update.slot == 0 && update.item?.id?.toString().orEmpty().isNotEmpty() && data.contains("Live Long Tune") && data.contains("Locked")
        }
        val guestChatBeforeLockedClick = guest.chatCount()
        guest.clickContainerSlot(guestCovers, 0)
        guest.assertNoChatContaining("Now playing", sinceIndex = guestChatBeforeLockedClick)
        guest.closeContainer(guestCovers)
        // A disc of a cover FakeGuest hasn't unlocked stays in the hand.
        op.sendCommand("femjukebox disc livelong FakeGuest")
        op.awaitChatContaining("[FemJukebox] Gave ♫ Live Long Tune to FakeGuest.", sinceIndex = opChatBeforeCustom)
        Thread.sleep(700)
        assertTrue(conditional(op, "execute if items entity FakeGuest hotbar.0 minecraft:music_disc_13"), "[$platform] the cover disc isn't in FakeGuest's hotbar 0")
        guest.selectHotbarSlot(0)
        Thread.sleep(300)
        val guestChatBeforeRefuse = guest.chatCount()
        guestScreens = guest.openedScreenCount()
        guest.useItemOnBlock(2, -60, -2)
        guest.awaitChatContaining("This Custom Jukebox can't play that song", sinceIndex = guestChatBeforeRefuse)
        guest.assertNoChatContaining("Now playing", sinceIndex = guestChatBeforeRefuse)
        assertTrue(conditional(op, "execute if items entity FakeGuest weapon.mainhand minecraft:music_disc_13"), "[$platform] The Custom Jukebox took a disc of a locked cover")
        guest.closeContainer(guest.awaitScreenTitleContaining("Custom Jukebox • home", sinceIndex = guestScreens))
        server.sendConsoleCommand("clear FakeGuest")
        op.sendCommand("tp FakeGuest -6.5 -60 0.5")
        // Breaking it drops a Custom Jukebox again, never an Admin Jukebox.
        server.sendConsoleCommand("effect give FakeOp minecraft:haste 60 255 true")
        val opItemsBeforeCustomBreak = op.receivedItemCount()
        op.breakBlock(2, -60, -2)
        Thread.sleep(1000)
        op.sendCommand("tp @e[type=minecraft:item,distance=..8] @s")
        val customDrop = op.awaitItemMatching("Custom Jukebox dropped by breaking", sinceIndex = opItemsBeforeCustomBreak) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("Custom Jukebox")
        }
        assertTrue("Admin Jukebox" !in customDrop.dataComponentsPatch.toString(), "[$platform] A broken Custom Jukebox dropped an Admin Jukebox")

        // J14 (2.53.0). A vanilla jukebox stores discs for a playlist: sneak + right-click with an empty hand opens the
        // storage page, clicking discs in your inventory stores them, Play in order plays them, Stop stops, clicking a
        // stored disc takes it out, and breaking the jukebox drops what is still stored.
        op.sendCommand("tp @s 0.5 -60 0.5")
        op.sendCommand("kill @e[type=minecraft:item]")
        server.sendConsoleCommand("clear FakeOp")
        op.sendCommand("setblock 3 -60 -1 minecraft:jukebox")
        server.sendConsoleCommand("give FakeOp minecraft:music_disc_cat")
        server.sendConsoleCommand("give FakeOp minecraft:music_disc_13")
        Thread.sleep(700)
        assertTrue(conditional(op, "execute if items entity @s hotbar.0 minecraft:music_disc_cat"), "[$platform] Cat disc not in hotbar 0")
        op.selectHotbarSlot(8) // an empty hand
        Thread.sleep(300)
        // 2.53.0: disc storage is off by default, so sneak + right-click stays vanilla (no storage page).
        val screensWhileOff = op.openedScreenCount()
        op.setSneaking(true)
        Thread.sleep(300)
        op.useItemOnBlock(3, -60, -1)
        Thread.sleep(1500)
        op.setSneaking(false)
        assertEquals(screensWhileOff, op.openedScreenCount(), "[$platform] Disc storage opened while disc-storage.enabled is false")
        val storageConfig = Files.readString(jukeboxConfig)
        assertTrue(Regex("disc-storage:\\R  enabled: false") in storageConfig, "[$platform] disc-storage.enabled: false in the default jukebox/config.yml")
        Files.writeString(jukeboxConfig, storageConfig.replace("  enabled: false", "  enabled: true"))
        val opChatBeforeStorageOn = op.chatCount()
        op.sendCommand("femjukebox reload")
        op.awaitChatContaining("[FemJukebox] Loaded", sinceIndex = opChatBeforeStorageOn)
        var playlistScreens = op.openedScreenCount()
        op.setSneaking(true)
        Thread.sleep(300)
        op.useItemOnBlock(3, -60, -1)
        var playlistPage = op.awaitScreenTitleContaining("Jukebox • Playlist", sinceIndex = playlistScreens)
        op.setSneaking(false)
        assertTrue("Admin" !in playlistPage.toString() && "Custom" !in playlistPage.toString(), "[$platform] Not a vanilla jukebox page: $playlistPage")
        // Container slots 81 and 82 are hotbar slots 0 and 1 under a 6-row menu.
        for ((hotbarSlot, title) in listOf(81 to "Cat", 82 to "13")) {
            playlistScreens = op.openedScreenCount()
            val slotsBefore = op.slotUpdateCount()
            op.clickContainerSlot(playlistPage, hotbarSlot)
            playlistPage = op.awaitScreenTitleContaining("Jukebox • Playlist", sinceIndex = playlistScreens)
            op.awaitSlotUpdate("the stored $title disc", sinceIndex = slotsBefore) { update ->
                update.containerId == playlistPage.id && update.slot == (hotbarSlot - 81) && "Click to take it out" in update.item.toString()
            }
        }
        assertFalse(conditional(op, "execute if items entity @s container.* minecraft:music_disc_cat"), "[$platform] The stored Cat disc is still in the inventory")
        val opChatBeforePlaylist = op.chatCount()
        val opSoundsBeforePlaylist = op.soundCount()
        op.clickContainerSlot(playlistPage, 45) // Play in order
        op.awaitChatContaining("[FemJukebox] Now playing: Cat", sinceIndex = opChatBeforePlaylist)
        op.awaitSoundContaining("music_disc.cat", sinceIndex = opSoundsBeforePlaylist)
        // Stop, then take the Cat disc out again.
        playlistScreens = op.openedScreenCount()
        op.setSneaking(true)
        Thread.sleep(300)
        op.useItemOnBlock(3, -60, -1)
        playlistPage = op.awaitScreenTitleContaining("Jukebox • Playlist", sinceIndex = playlistScreens)
        op.setSneaking(false)
        val opStopsBeforePlaylist = op.stoppedSoundCount()
        op.clickContainerSlot(playlistPage, 47)
        op.awaitStoppedSoundContaining("music_disc.cat", sinceIndex = opStopsBeforePlaylist)
        playlistScreens = op.openedScreenCount()
        op.clickContainerSlot(playlistPage, 0)
        playlistPage = op.awaitScreenTitleContaining("Jukebox • Playlist", sinceIndex = playlistScreens)
        Thread.sleep(500)
        assertTrue(conditional(op, "execute if items entity @s container.* minecraft:music_disc_cat"), "[$platform] Taking the Cat disc out didn't give it back")
        op.closeContainer(playlistPage)
        // Breaking the jukebox drops the 13 disc that is still stored (and the jukebox, as in vanilla).
        assertFalse(conditional(op, "execute if items entity @s container.* minecraft:music_disc_13"), "[$platform] The 13 disc should be stored, not held")
        server.sendConsoleCommand("effect give FakeOp minecraft:haste 60 255 true")
        op.breakBlock(3, -60, -1)
        Thread.sleep(1000)
        op.sendCommand("tp @e[type=minecraft:item,distance=..8] @s")
        Thread.sleep(1000)
        assertTrue(conditional(op, "execute if items entity @s container.* minecraft:music_disc_13"), "[$platform] Breaking the jukebox didn't drop its stored disc")
        server.sendConsoleCommand("effect clear FakeOp minecraft:haste")

        // J15 (2.53.0). The Admin Jukebox plays every kind of music: a plain vanilla disc too.
        op.sendCommand("""setblock 3 -60 1 minecraft:jukebox{PublicBukkitValues:{"femjukebox:custom_jukebox":1b}}""")
        Thread.sleep(500)
        holdItem(op, "minecraft:music_disc_cat")
        val opChatBeforeAdminDisc = op.chatCount()
        op.useItemOnBlock(3, -60, 1)
        op.awaitChatContaining("[FemJukebox] Now playing: Cat", sinceIndex = opChatBeforeAdminDisc)
        op.sendCommand("femjukebox stop")
        op.awaitChatContaining("[FemJukebox] Stopped.", sinceIndex = opChatBeforeAdminDisc)
        op.sendCommand("setblock 3 -60 1 minecraft:air")
    }

    /** Writes a real PNG (solid colour) so the generated resource pack contains valid textures. */
    private fun writePng(file: Path, width: Int, height: Int, rgb: Int) {
        Files.createDirectories(file.parent)
        val image = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until width) for (y in 0 until height) image.setRGB(x, y, (0xFF shl 24) or rgb)
        javax.imageio.ImageIO.write(image, "png", file.toFile())
    }

    private fun runCustomItemsSuite(server: LiveServerHarness, op: FakePlayerClient, guest: FakePlayerClient) {
        val platform = server.platform

        // C1. A content pack (like the Platinum Set template) plus recipes, smelting and a drop that use it.
        val pack = server.pluginDataDir().resolve("contents").resolve("livetest")
        Files.createDirectories(pack)
        Files.writeString(
            pack.resolve("items.yml"),
            """
            equipment:
              ruby:
                layer-1: armor/ruby_layer_1
                layer-2: armor/ruby_layer_2
                sound: netherite
                caption: Ruby armor clanks
            categories:   # the browser's look (C9): Gems keeps its place after the fixed tabs listed first
              Weapons: { description: "Sharp things" }
              Tools: {}
              Armor: {}
              Gems: { color: "#ff5555", pane: red, description: ["Shiny stones", "Smelt the raw ones"] }
            items:
              ruby:
                name: "&cRuby"
                material: PAPER
                texture: item/ruby
                category: Gems
              raw_ruby:
                name: "Raw Ruby"
                material: PAPER
                texture: item/raw_ruby
                category: gems
              ruby_sword:
                name: "&cRuby Sword"
                material: DIAMOND_SWORD
                texture: item/ruby_sword
                max-durability: 1800
                attack-damage: 12
                attack-speed: 2
                attributes:
                  max_health: 4
                ability: { type: teleport, distance: 5, cooldown: 2 }
              ruby_helmet:
                name: "&cRuby Helmet"
                material: DIAMOND_HELMET
                texture: item/ruby_helmet
                max-durability: 468
                equipment: ruby
                armor: 5
                attributes:
                  armor_toughness: 1
                  movement_speed: { amount: 0.5, operation: multiply_base }
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8,
        )
        for (texture in listOf("ruby", "raw_ruby", "ruby_sword", "ruby_helmet")) {
            writePng(pack.resolve("textures/item/$texture.png"), 16, 16, 0xC0102A)
        }
        writePng(pack.resolve("textures/armor/ruby_layer_1.png"), 64, 32, 0xC0102A)
        writePng(pack.resolve("textures/armor/ruby_layer_2.png"), 64, 32, 0xC0102A)
        // Raw pack files (like music disc sounds) dropped into resourcepack/include ride along in the built pack.
        val include = server.pluginDataDir().resolve("resourcepack").resolve("include")
        Files.createDirectories(include.resolve("assets/minecraft/sounds/records"))
        Files.write(include.resolve("assets/minecraft/sounds/records/pigstep.ogg"), byteArrayOf(79, 103, 103, 83))
        Files.writeString(include.resolve("assets/minecraft/sounds.json"), """{"music_disc.pigstep":{"sounds":[{"name":"records/pigstep","stream":true}]}}""")
        Files.writeString(include.resolve("pack.mcmeta"), "{}") // ignored: FemItems writes its own
        // A stand-in for mc-packs.net: serves whatever zip was last "uploaded" (404 until then).
        val uploaded = java.util.concurrent.atomic.AtomicReference<ByteArray?>(null)
        val packHost = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        packHost.createContext("/pack/femitems-items.zip") { exchange ->
            exchange.use {
                val body = uploaded.get()
                if (body == null) exchange.sendResponseHeaders(404, -1)
                else { exchange.sendResponseHeaders(200, body.size.toLong()); exchange.responseBody.write(body) }
            }
        }
        packHost.start()
        val hostedUrl = "http://127.0.0.1:${packHost.address.port}/pack/femitems-items.zip"
        val selfHostPort = java.net.ServerSocket(0).use { it.localPort }
        fun writeConfig(resourcePack: String) = Files.writeString(
            server.pluginConfigFile(),
            """
            mobs:
              ruby_golem:
                entity: ZOMBIE
                entity-tag: femitems.test_ruby
                drops:
                  - { item: livetest:raw_ruby, min: 1, max: 1, chance: 1.0 }
                  - { material: DIAMOND_SWORD, min: 1, max: 1, chance: 1.0, name: "&6Champion's Blade", enchants: { sharpness: 4, unbreaking: 3 } }
            recipes:
              ruby_sword:
                type: shapeless
                ingredients: [livetest:ruby]
                result:
                  item: livetest:ruby_sword
              raw_ruby_smelt:
                type: smelting
                ingredient: livetest:raw_ruby
                machines: [furnace]
                experience: 0.5
                cook-time: 20
                result:
                  item: livetest:ruby
            resource-pack:
            """.trimIndent() + "\n" + resourcePack.trimIndent().prependIndent("  ") + "\n",
            StandardCharsets.UTF_8,
        )
        val builtPack = server.pluginDataDir().resolve("resourcepack").resolve("femitems-items.zip")
        fun assertOffered(player: FakePlayerClient, since: Int, expectedUrl: String? = null, urlContains: String? = null) {
            val offer = player.awaitPackOffer(sinceIndex = since)
            assertTrue(offer.sha1Matches, "[$platform] ${player.username} downloaded a pack whose SHA-1 does not match: $offer")
            expectedUrl?.let { assertEquals(it, offer.url, "[$platform] Unexpected pack URL") }
            urlContains?.let { assertTrue(offer.url.contains(it), "[$platform] Unexpected pack URL ${offer.url}") }
            val entries = java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(offer.bytes!!)).use { zip ->
                generateSequence { zip.nextEntry }.map { it.name }.toSet()
            }
            for (entry in listOf(
                "pack.mcmeta",
                "assets/livetest/items/ruby_sword.json",
                "assets/livetest/models/item/ruby_sword.json",
                "assets/livetest/textures/item/ruby_sword.png",
                "assets/livetest/equipment/ruby.json",
                "assets/livetest/textures/entity/equipment/humanoid/ruby.png",
                "assets/livetest/textures/entity/equipment/humanoid_leggings/ruby.png",
                "assets/minecraft/sounds/records/pigstep.ogg",
                "assets/minecraft/sounds.json",
                "assets/livetest/sounds.json",
                "assets/livetest/lang/en_us.json",
            )) {
                assertTrue(entry in entries, "[$platform] Resource pack is missing $entry: $entries")
            }
        }

        try {
            // C2a. mode: external (the recommended setup behind Velocity). Nothing uploaded yet: no pack is sent,
            //      and the admin is told what to upload.
            writeConfig("mode: external\nurl: \"$hostedUrl\"")
            var opPacks = op.offeredPackCount()
            var guestPacks = guest.offeredPackCount()
            val opChatBeforeReload = op.chatCount()
            op.sendCommand("femitems reload")
            op.awaitChatContaining("[FemItems] Config reloaded. (1 mob rules, 2 recipes, 4 custom items)", sinceIndex = opChatBeforeReload)
            op.awaitChatContaining("[FemItems] Could not download the resource pack: HTTP 404", sinceIndex = opChatBeforeReload)
            Thread.sleep(1500)
            assertEquals(opPacks, op.offeredPackCount(), "[$platform] A pack was sent before it was uploaded")
            assertTrue(Files.isRegularFile(builtPack), "[$platform] FemItems did not write $builtPack for uploading")

            // C2b. "Upload" the built zip; /femitems pack verifies the link and both players download it from there.
            uploaded.set(Files.readAllBytes(builtPack))
            val opChatBeforeCheck = op.chatCount()
            op.sendCommand("femitems pack")
            op.awaitChatContaining("[FemItems] Resource pack verified; players get it from $hostedUrl", sinceIndex = opChatBeforeCheck)
            assertOffered(op, opPacks, expectedUrl = hostedUrl)
            assertOffered(guest, guestPacks, expectedUrl = hostedUrl)

            // C2c. Changing an item makes the upload outdated: FemItems says so and does not send the old zip.
            val oldUpload = uploaded.get()
            writePng(pack.resolve("textures/item/ruby.png"), 16, 16, 0xE0405A)
            opPacks = op.offeredPackCount()
            val opChatBeforeChange = op.chatCount()
            op.sendCommand("femitems reload")
            op.awaitChatContaining("[FemItems] Uploaded resource pack is outdated.", sinceIndex = opChatBeforeChange)
            Thread.sleep(1500)
            assertEquals(opPacks, op.offeredPackCount(), "[$platform] An outdated upload was sent to players")
            assertTrue(!Files.readAllBytes(builtPack).contentEquals(oldUpload), "[$platform] The rebuilt pack did not change")

            // C2d. Re-upload: players get the new pack.
            uploaded.set(Files.readAllBytes(builtPack))
            guestPacks = guest.offeredPackCount()
            val opChatBeforeRecheck = op.chatCount()
            op.sendCommand("femitems pack")
            op.awaitChatContaining("[FemItems] Resource pack verified", sinceIndex = opChatBeforeRecheck)
            assertOffered(op, opPacks, expectedUrl = hostedUrl)
            assertOffered(guest, guestPacks, expectedUrl = hostedUrl)
        } finally {
            packHost.stop(0)
        }

        // C2e. mode: self-host still works for servers players join directly.
        writeConfig("mode: self-host\nself-host:\n  port: $selfHostPort")
        val opPacksSelf = op.offeredPackCount()
        val opChatBeforeSelf = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = opChatBeforeSelf)
        assertOffered(op, opPacksSelf, urlContains = ":$selfHostPort/")

        // C2f. Plain `mode: off` (YAML reads it as false) must load everything and send no pack. This exact
        //      config once made the server reject all of config.yml, so no custom items loaded at all.
        writeConfig("mode: off")
        val opPacksOff = op.offeredPackCount()
        val opChatBeforeOff = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded. (1 mob rules, 2 recipes, 4 custom items)", sinceIndex = opChatBeforeOff)
        Thread.sleep(1500)
        assertEquals(opPacksOff, op.offeredPackCount(), "[$platform] mode: off still sent a pack")

        // C2g. A broken resource-pack setting must never stop items, recipes and drops from loading.
        writeConfig("mode: cloud")
        val opChatBeforeBad = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded. (1 mob rules, 2 recipes, 4 custom items)", sinceIndex = opChatBeforeBad)
        writeConfig("mode: off")

        // C2h. A textured bow with draw frames and a textured shield (a 64x64 shield sheet) get their own
        //      models in the pack, and a player holding them gets the custom item model.
        val gear = server.pluginDataDir().resolve("contents").resolve("livegear")
        Files.createDirectories(gear)
        Files.writeString(
            gear.resolve("items.yml"),
            """
            items:
              soul_bow:
                material: BOW
                texture: item/soul_bow
                player-menu: false
              aegis:
                material: SHIELD
                texture: item/aegis
                player-menu: false
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8,
        )
        for (texture in listOf("soul_bow", "soul_bow_pulling_0", "soul_bow_pulling_1", "soul_bow_pulling_2")) {
            writePng(gear.resolve("textures/item/$texture.png"), 16, 16, 0x2BD4C4)
        }
        writePng(gear.resolve("textures/item/aegis.png"), 64, 64, 0x9BE7FF)
        val opChatBeforeGear = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded. (1 mob rules, 2 recipes, 6 custom items)", sinceIndex = opChatBeforeGear)
        val gearEntries = java.util.zip.ZipInputStream(Files.newInputStream(builtPack)).use { zip ->
            generateSequence { zip.nextEntry }.map { it.name }.toSet()
        }
        for (entry in listOf(
            "assets/livegear/items/soul_bow.json",
            "assets/livegear/models/item/soul_bow_pulling_2.json",
            "assets/livegear/textures/item/soul_bow_pulling_2.png",
            "assets/livegear/items/aegis.json",
            "assets/livegear/models/item/aegis_blocking.json",
            "assets/livegear/textures/item/aegis.png",
        )) {
            assertTrue(entry in gearEntries, "[$platform] Resource pack is missing $entry: $gearEntries")
        }
        val opItemsBeforeGear = op.receivedItemCount()
        op.sendCommand("femitems give FakeOp livegear:aegis")
        op.awaitItemMatching("the textured shield with its own item model", sinceIndex = opItemsBeforeGear) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("livegear:aegis")
        }

        // C2h2 (2.54.1). A pack split over several files: an item in a second .yml file loads like one in items.yml,
        //      and the same id in two files fails the reload, naming the file and the other one.
        Files.writeString(gear.resolve("charms.yml"), "items:\n  split_charm:\n    material: PAPER\n    texture: item/aegis\n    player-menu: false\n", StandardCharsets.UTF_8)
        val opChatBeforeSplit = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded. (1 mob rules, 2 recipes, 7 custom items)", sinceIndex = opChatBeforeSplit)
        val opItemsBeforeSplit = op.receivedItemCount()
        op.sendCommand("femitems give FakeOp livegear:split_charm")
        op.awaitItemMatching("the item from the pack's second file", sinceIndex = opItemsBeforeSplit) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("livegear:split_charm")
        }
        Files.writeString(gear.resolve("zz-copy.yml"), "items:\n  aegis:\n    material: PAPER\n    texture: item/aegis\n", StandardCharsets.UTF_8)
        val logBeforeDuplicate = server.readLog().length
        val opChatBeforeDuplicate = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("Content pack error in contents/livegear/zz-copy.yml at line 2", sinceIndex = opChatBeforeDuplicate)
        server.awaitLog(Regex("""contents/livegear/zz-copy\.yml.*'aegis' is already in items\.yml"""), fromOffset = logBeforeDuplicate)
        Files.delete(gear.resolve("zz-copy.yml"))
        val opChatAfterDuplicate = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded. (1 mob rules, 2 recipes, 7 custom items)", sinceIndex = opChatAfterDuplicate)

        server.sendConsoleCommand("clear FakeOp")
        gear.toFile().deleteRecursively()

        // C2i. A personal elytra skin (`personal: true`, equipment `wings:`): the pack gets its wings texture, the
        //      item is bound to FakeOp when given ("Personal: FakeOp"), and FakeOp can't drop it or put it in a chest.
        val personalPack = server.pluginDataDir().resolve("contents").resolve("livepersonal")
        Files.createDirectories(personalPack)
        Files.writeString(
            personalPack.resolve("items.yml"),
            """
            equipment:
              star_wings:
                wings: armor/star_wings
            items:
              star_elytra:
                name: "Star Wings"
                material: ELYTRA
                texture: item/star_elytra
                equipment: star_wings
                personal: true
                player-menu: false
              star_skin:
                name: "Star Skin"
                material: ELYTRA
                texture: item/star_elytra
                equipment: star_wings
                skin: true
              star_voucher:
                name: "Star Voucher"
                material: PAPER
                texture: item/star_elytra
                unlocks-skin: star_skin
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8,
        )
        writePng(personalPack.resolve("textures/item/star_elytra.png"), 16, 16, 0xFFD24A)
        writePng(personalPack.resolve("textures/armor/star_wings.png"), 64, 32, 0xFFD24A)
        val opChatBeforePersonal = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded. (1 mob rules, 2 recipes, 7 custom items)", sinceIndex = opChatBeforePersonal)
        val personalEntries = java.util.zip.ZipInputStream(Files.newInputStream(builtPack)).use { zip ->
            generateSequence { zip.nextEntry }.map { it.name }.toSet()
        }
        for (entry in listOf("assets/livepersonal/equipment/star_wings.json", "assets/livepersonal/textures/entity/equipment/wings/star_wings.png")) {
            assertTrue(entry in personalEntries, "[$platform] Resource pack is missing $entry: $personalEntries")
        }
        server.sendConsoleCommand("gamemode survival FakeOp") // creative is never limited
        server.sendConsoleCommand("clear FakeOp")
        op.sendCommand("tp @s 0.5 -60 0.5")
        op.sendCommand("setblock 3 -60 0 minecraft:chest")
        op.selectHotbarSlot(0)
        Thread.sleep(800)
        val opItemsBeforePersonal = op.receivedItemCount()
        op.sendCommand("femitems give FakeOp livepersonal:star_elytra")
        op.awaitItemMatching("the elytra skin bound to FakeOp", sinceIndex = opItemsBeforePersonal) { item ->
            val components = item.dataComponentsPatch?.toString().orEmpty()
            components.contains("livepersonal:star_elytra") && components.contains("Personal") && components.contains("FakeOp")
        }
        // Ctrl+Q: refused, nothing lands on the ground.
        val spawnsBeforeDrop = op.spawnedEntityCount()
        val chatBeforeDrop = op.chatCount()
        op.dropHeldStack()
        op.awaitChatContaining("This item is personal", sinceIndex = chatBeforeDrop)
        Thread.sleep(1000)
        assertTrue(
            op.spawnedEntitiesSince(spawnsBeforeDrop).none { it.type == "ITEM" },
            "[$platform] A personal item was dropped on the ground",
        )
        // Shift-click into a chest: refused, the chest stays empty.
        val screensBeforeChest = op.openedScreenCount()
        op.useItemOnBlock(3, -60, 0)
        val chest = op.awaitScreenTitleContaining("container.chest", sinceIndex = screensBeforeChest)
        Thread.sleep(500)
        val slotsBeforeShift = op.slotUpdateCount()
        val chatBeforeShift = op.chatCount()
        op.shiftClickContainerSlot(chest, 27 + 27) // the hotbar's first slot below a 27-slot chest
        op.awaitChatContaining("This item is personal", sinceIndex = chatBeforeShift)
        Thread.sleep(800)
        assertTrue(
            op.slotUpdatesSince(slotsBeforeShift).none { update ->
                update.containerId == chest.id && update.slot < 27 && update.item?.dataComponentsPatch?.toString().orEmpty().contains("livepersonal:")
            },
            "[$platform] A personal item went into a chest",
        )
        op.closeContainer(chest)
        op.sendCommand("setblock 3 -60 0 minecraft:air")

        // C2j. A skin (`skin: true`) goes onto FakeOp's own plain elytra by command (what a cosmetics plugin
        //      runs), binds it while worn (dropping is refused), and comes off again.
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        server.sendConsoleCommand("give FakeOp minecraft:elytra")
        Thread.sleep(800)
        // FakeGuest (not an op) doesn't have the skin's permission (femitems.skins.livepersonal.star_skin).
        val chatBeforeLocked = op.chatCount()
        op.sendCommand("femitems skin apply FakeGuest livepersonal:star_skin")
        op.awaitChatContaining("FakeGuest doesn't have the livepersonal:star_skin skin (permission femitems.skins.livepersonal.star_skin)", sinceIndex = chatBeforeLocked)
        val slotsBeforeSkin = op.slotUpdateCount()
        val chatBeforeSkin = op.chatCount()
        op.sendCommand("femitems skin apply FakeOp livepersonal:star_skin")
        op.awaitChatContaining("Put the Star Skin skin on FakeOp's item.", sinceIndex = chatBeforeSkin)
        op.awaitSlotUpdate("the elytra wearing the skin", sinceIndex = slotsBeforeSkin) { update ->
            val components = update.item?.dataComponentsPatch?.toString().orEmpty()
            components.contains("livepersonal:star_skin") && components.contains("Skin")
        }
        val chatBeforeSkinDrop = op.chatCount()
        op.dropHeldStack()
        op.awaitChatContaining("This item is personal", sinceIndex = chatBeforeSkinDrop)
        val slotsBeforeRemove = op.slotUpdateCount()
        val chatBeforeRemove = op.chatCount()
        op.sendCommand("femitems skin remove FakeOp")
        op.awaitChatContaining("Took the skin off FakeOp's item.", sinceIndex = chatBeforeRemove)
        op.awaitSlotUpdate("the plain elytra again", sinceIndex = slotsBeforeRemove) { update ->
            update.item != null && !update.item.dataComponentsPatch?.toString().orEmpty().contains("livepersonal:")
        }

        // C2k. A selected skin (2.42.0) shows on whatever elytra is worn until deselected. FakeOp puts elytras on
        //      by right-clicking them, like a player. A spare elytra, or one taken off again, stays plain.
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(700)
        fun awaitCheck(command: String, expected: Boolean, what: String) {
            val deadline = System.currentTimeMillis() + 10_000
            while (conditional(op, command) != expected) {
                if (System.currentTimeMillis() > deadline) throw AssertionError("[$platform] $what")
                Thread.sleep(250)
            }
        }
        val skinnedChest = """execute if items entity @s armor.chest minecraft:elytra[minecraft:item_model="livepersonal:star_skin"]"""
        op.selectHotbarSlot(0)
        server.sendConsoleCommand("give FakeOp minecraft:elytra")
        holdItem(op, "minecraft:elytra")
        op.useHeldItem()
        awaitCheck("execute if items entity @s armor.chest minecraft:elytra", true, "Right-clicking the elytra didn't put it on")
        server.sendConsoleCommand("""give FakeOp minecraft:elytra[minecraft:custom_name="Fresh"]""")
        awaitCheck("""execute if items entity @s weapon.mainhand minecraft:elytra[minecraft:custom_name="Fresh"]""", true, "The spare elytra never arrived")
        val lockedMark = op.chatCount()
        op.sendCommand("femitems skin select FakeGuest livepersonal:star_skin")
        op.awaitChatContaining("FakeGuest doesn't have the livepersonal:star_skin skin", sinceIndex = lockedMark)
        val selectMark = op.chatCount()
        op.sendCommand("femitems skin select FakeOp livepersonal:star_skin")
        op.awaitChatContaining("FakeOp now wears the Star Skin skin on any matching item.", sinceIndex = selectMark)
        awaitCheck(skinnedChest, true, "The selected skin never showed on the worn elytra")
        assertFalse(
            conditional(op, """execute if items entity @s weapon.mainhand minecraft:elytra[minecraft:item_model="livepersonal:star_skin"]"""),
            "[$platform] The spare elytra in the hand got the selected skin",
        )
        // Right-clicking the spare swaps it on: it gets the skin and the one taken off comes back plain.
        op.useHeldItem()
        awaitCheck(
            """execute if items entity @s armor.chest minecraft:elytra[minecraft:custom_name="Fresh",minecraft:item_model="livepersonal:star_skin"]""",
            true, "The selected skin didn't follow to the newly worn elytra",
        )
        awaitCheck(
            """execute if items entity @s weapon.mainhand minecraft:elytra[minecraft:item_model="livepersonal:star_skin"]""",
            false, "The elytra taken off kept the selected skin",
        )
        // It isn't bound either: FakeOp can drop it (no "personal" refusal).
        val dropMark = op.chatCount()
        op.dropHeldStack()
        Thread.sleep(800)
        op.assertNoChatContaining("This item is personal", sinceIndex = dropMark)
        server.sendConsoleCommand("kill @e[type=minecraft:item]") // so FakeOp doesn't pick it back up later
        val deselectMark = op.chatCount()
        op.sendCommand("femitems skin deselect FakeOp")
        op.awaitChatContaining("Took off FakeOp's selected skin.", sinceIndex = deselectMark)
        awaitCheck(skinnedChest.replace("armor.chest minecraft:elytra[", "armor.chest *["), false, "Deselecting didn't take the skin off")

        // C2j (2.58.0). Skin vouchers (unlocks-skin:) and /items skin. FakeOp (an op) has every skin: the voucher
        //      says so and stays. FakeGuest hasn't: the voucher runs skin-vouchers.command (here a `say`, as the test
        //      server has no permission plugin) and is used up. /items skin lists, wears and takes off own skins.
        val voucherModel = """minecraft:paper[minecraft:item_model="livepersonal:star_voucher"]"""
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        op.selectHotbarSlot(0)
        op.sendCommand("femitems give FakeOp livepersonal:star_voucher")
        awaitCheck("execute if items entity @s weapon.mainhand $voucherModel", true, "FakeOp didn't get the voucher in hand")
        val alreadyMark = op.chatCount()
        op.useHeldItem()
        op.awaitChatContaining("You already have the Star Skin skin.", sinceIndex = alreadyMark)
        awaitCheck("execute if items entity @s weapon.mainhand $voucherModel", true, "An owned skin's voucher was used up")

        val config = server.pluginConfigFile()
        // This suite's config.yml has no skin-vouchers section (the default LuckPerms command would fail here).
        Files.writeString(config, Files.readString(config) + "\nskin-vouchers:\n  command: \"say voucher for {player}: {permission}\"\n")
        val voucherReload = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = voucherReload)
        server.sendConsoleCommand("clear FakeGuest")
        Thread.sleep(500)
        guest.selectHotbarSlot(0)
        op.sendCommand("femitems give FakeGuest livepersonal:star_voucher")
        awaitCheck("execute if items entity FakeGuest weapon.mainhand $voucherModel", true, "FakeGuest didn't get the voucher in hand")
        val guestVoucherMark = guest.chatCount()
        val logBeforeVoucher = server.readLog().length
        guest.useHeldItem()
        guest.awaitChatContaining("Unlocked the Star Skin skin!", sinceIndex = guestVoucherMark)
        server.awaitLog(Regex("""voucher for FakeGuest: femitems\.skins\.livepersonal\.star_skin"""), fromOffset = logBeforeVoucher)
        server.awaitLog(Regex("""FakeGuest used a skin voucher: livepersonal:star_skin"""), fromOffset = logBeforeVoucher)
        awaitCheck("execute if items entity FakeGuest container.* $voucherModel", false, "The voucher wasn't used up")

        // /items skin: FakeGuest still has no skin (the `say` granted nothing); FakeOp lists, wears and takes off.
        val guestSkinsMark = guest.chatCount()
        guest.sendCommand("items skin")
        guest.awaitChatContaining("You don't have any skins yet.", sinceIndex = guestSkinsMark)
        guest.sendCommand("items skin star_skin")
        guest.awaitChatContaining("You don't have the skin 'star_skin'.", sinceIndex = guestSkinsMark)
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        val ownMark = op.chatCount()
        op.sendCommand("items skin")
        op.awaitChatContaining("Your skins: livepersonal:star_skin", sinceIndex = ownMark)
        op.sendCommand("items skin star_skin")
        op.awaitChatContaining("You now wear the Star Skin skin.", sinceIndex = ownMark)
        server.sendConsoleCommand("give FakeOp minecraft:elytra")
        holdItem(op, "minecraft:elytra")
        op.useHeldItem()
        awaitCheck(skinnedChest, true, "/items skin didn't put the skin on the worn elytra")
        op.sendCommand("items skin off")
        op.awaitChatContaining("Took your skins off.", sinceIndex = ownMark)
        awaitCheck(skinnedChest.replace("armor.chest minecraft:elytra[", "armor.chest *["), false, "/items skin off didn't take the skin off")

        server.sendConsoleCommand("clear FakeOp")
        personalPack.toFile().deleteRecursively()
        val opChatAfterGear = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded. (1 mob rules, 2 recipes, 4 custom items)", sinceIndex = opChatAfterGear)

        // C3. Listing and giving custom items; a non-op cannot give.
        val opChatBeforeList = op.chatCount()
        op.sendCommand("femitems items")
        op.awaitChatContaining("[FemItems] Custom items (4): livetest:ruby, livetest:raw_ruby, livetest:ruby_sword, livetest:ruby_helmet", sinceIndex = opChatBeforeList)
        val guestChatBeforeGive = guest.chatCount()
        val guestItemsBeforeGive = guest.receivedItemCount()
        guest.sendCommand("femitems give FakeGuest livetest:ruby_sword")
        guest.assertNoChatContaining("Gave", sinceIndex = guestChatBeforeGive)
        assertTrue(
            guest.receivedItemsSnapshot().drop(guestItemsBeforeGive).none { it.dataComponentsPatch?.toString().orEmpty().contains("livetest:") },
            "[$platform] Non-op received a custom item",
        )

        // C4. Craft a custom item from a custom ingredient at a crafting table, by clicking like a player.
        server.sendConsoleCommand("clear FakeOp")
        op.sendCommand("tp @s 0.5 -60 0.5")
        op.sendCommand("setblock 1 -60 -2 minecraft:crafting_table")
        op.sendCommand("setblock -1 -60 -2 minecraft:furnace")
        Thread.sleep(1000)
        val opItemsBeforeRuby = op.receivedItemCount()
        val opChatBeforeRuby = op.chatCount()
        op.sendCommand("femitems give FakeOp livetest:ruby")
        op.awaitChatContaining("[FemItems] Gave 1x livetest:ruby to FakeOp.", sinceIndex = opChatBeforeRuby)
        op.awaitItemMatching("custom ruby with its own item model", sinceIndex = opItemsBeforeRuby) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("livetest:ruby")
        }
        var screens = op.openedScreenCount()
        op.useItemOnBlock(1, -60, -2)
        val table = op.awaitScreenTitleContaining("crafting", sinceIndex = screens)
        val slotsBeforeCraft = op.slotUpdateCount()
        op.clickContainerSlot(table, 37) // hotbar 0: pick up the ruby
        op.clickContainerSlot(table, 1)  // put it in the crafting grid
        op.awaitSlotUpdate("ruby sword in the crafting result slot", sinceIndex = slotsBeforeCraft) { update ->
            update.containerId == table.id && update.slot == 0 &&
                update.item?.dataComponentsPatch?.toString().orEmpty().contains("livetest:ruby_sword")
        }
        val slotsBeforeTake = op.slotUpdateCount()
        op.clickContainerSlot(table, 0)  // take the sword
        op.clickContainerSlot(table, 38) // put it in hotbar 1
        val crafted = op.awaitSlotUpdate("crafted ruby sword in the inventory", sinceIndex = slotsBeforeTake) { update ->
            update.containerId == table.id && update.slot == 38 &&
                update.item?.dataComponentsPatch?.toString().orEmpty().contains("livetest:ruby_sword")
        }
        assertTrue(crafted.item!!.dataComponentsPatch.toString().contains("1800"), "[$platform] Custom durability missing: ${crafted.item}")
        op.closeContainer(table)

        // C5. Right-click to wear a custom helmet; the other player sees it worn (custom equipment texture).
        val opChatBeforeHelmet = op.chatCount()
        val guestEquipmentBefore = guest.seenEquipmentCount()
        val slotsBeforeEquip = op.slotUpdateCount()
        op.sendCommand("femitems give FakeOp livetest:ruby_helmet")
        op.awaitChatContaining("[FemItems] Gave 1x livetest:ruby_helmet to FakeOp.", sinceIndex = opChatBeforeHelmet)
        Thread.sleep(500)
        op.useHeldItem()
        op.awaitSlotUpdate("ruby helmet in the head armour slot", sinceIndex = slotsBeforeEquip) { update ->
            update.containerId == 0 && update.slot == 5 &&
                update.item?.dataComponentsPatch?.toString().orEmpty().contains("livetest:ruby_helmet")
        }
        guest.awaitSeenEquipmentContaining("livetest:ruby", sinceIndex = guestEquipmentBefore)
        // Worn stats reach the wearer: `armor: 5` replaces the diamond helmet's 3, while `attributes` add on top
        // of its defaults (toughness 2 + 1) and a multiply_base modifier scales walking speed (0.1 * 1.5).
        op.awaitOwnAttribute("minecraft:armor", 5.0)
        op.awaitOwnAttribute("minecraft:armor_toughness", 3.0)
        op.awaitOwnAttribute("minecraft:movement_speed", 0.15)

        // C6. Smelt custom raw ore into a custom ingot in a furnace, by clicking like a player.
        val opChatBeforeRaw = op.chatCount()
        op.sendCommand("femitems give FakeOp livetest:raw_ruby")
        op.awaitChatContaining("[FemItems] Gave 1x livetest:raw_ruby to FakeOp.", sinceIndex = opChatBeforeRaw)
        server.sendConsoleCommand("give FakeOp minecraft:coal")
        Thread.sleep(1000)
        screens = op.openedScreenCount()
        op.useItemOnBlock(-1, -60, -2)
        val furnace = op.awaitScreenTitleContaining("furnace", sinceIndex = screens)
        val slotsBeforeSmelt = op.slotUpdateCount()
        op.clickContainerSlot(furnace, 30) // hotbar 0: raw ruby
        op.clickContainerSlot(furnace, 0)  // furnace input
        op.clickContainerSlot(furnace, 32) // hotbar 2: coal
        op.clickContainerSlot(furnace, 1)  // furnace fuel
        op.awaitSlotUpdate("smelted ruby in the furnace output", sinceIndex = slotsBeforeSmelt, timeout = Duration.ofSeconds(20)) { update ->
            update.containerId == furnace.id && update.slot == 2 &&
                Regex("""livetest:ruby(?![_a-z])""").containsMatchIn(update.item?.dataComponentsPatch?.toString().orEmpty())
        }
        op.closeContainer(furnace)

        // C7. A tagged mob drops a custom item.
        val opItemsBeforeKill = op.receivedItemCount()
        op.sendCommand("""summon minecraft:zombie ~ ~ ~ {Tags:["femitems.test_ruby"],NoAI:1b}""")
        Thread.sleep(500)
        op.sendCommand("kill @e[type=minecraft:zombie,distance=..10]")
        Thread.sleep(500)
        op.sendCommand("tp @e[type=minecraft:item,distance=..8] @s") // drops scatter; don't rely on where they land
        op.awaitItemMatching("raw ruby dropped by the tagged zombie", sinceIndex = opItemsBeforeKill) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("livetest:raw_ruby")
        }
        // The same mob also drops a named sword with fixed enchantments (Sharpness IV, Unbreaking III).
        val blade = op.awaitItemMatching("enchanted Champion's Blade dropped by the tagged zombie", sinceIndex = opItemsBeforeKill) { item ->
            item.dataComponentsPatch?.get(DataComponentTypes.ENCHANTMENTS) != null &&
                item.dataComponentsPatch.toString().contains("Champion's Blade")
        }
        assertEquals(
            listOf(3, 4),
            blade.dataComponentsPatch!!.get(DataComponentTypes.ENCHANTMENTS)!!.enchantments.values.sorted(),
            "[$platform] The dropped sword does not carry exactly Sharpness IV + Unbreaking III: ${blade.dataComponentsPatch}",
        )

        // C8. Holding the crafted ruby sword (hotbar 1) applies its stats, and hitting a mob deals exactly
        // `attack-damage: 12`, not the diamond sword's 7.
        op.selectHotbarSlot(1)
        op.awaitOwnAttribute("minecraft:attack_speed", 2.0)
        op.awaitOwnAttribute("minecraft:max_health", 24.0)
        val spawnsBeforePig = op.spawnedEntityCount()
        op.sendCommand("""summon minecraft:pig 0.5 -60 2.5 {NoAI:1b,Silent:1b,Health:100f,attributes:[{id:"minecraft:max_health",base:100}]}""")
        val pig = op.awaitSpawnedEntity("PIG", sinceIndex = spawnsBeforePig)
        Thread.sleep(1500) // a full attack-cooldown charge after switching items
        val healthBeforeHit = op.entityHealthCount()
        op.attack(pig.id)
        val hit = op.awaitEntityHealth(pig.id, sinceIndex = healthBeforeHit) { it < 100f }
        assertEquals(88f, hit.health, "[$platform] Ruby sword hit did not deal its configured 12 damage (${op.damageHistory(pig.id)})")
        op.sendCommand("kill @e[type=minecraft:pig,distance=..10]")
        op.selectHotbarSlot(0)

        // C9. /femitems gui: categories (automatic Weapons/Armor, then the custom "Gems" whose two spellings
        // merge), open one, take an item by clicking, and go back.
        var browseScreens = op.openedScreenCount()
        val slotsBeforeBrowse = op.slotUpdateCount()
        op.sendCommand("femitems gui")
        val home = op.awaitScreenTitleContaining("Custom items", sinceIndex = browseScreens)
        assertEquals("Custom items", home.title)
        fun browserSlot(screen: OpenedScreen, slot: Int, pattern: Regex, since: Int) =
            op.awaitSlotUpdate("browser slot $slot matching $pattern", sinceIndex = since) { update ->
                update.containerId == screen.id && update.slot == slot && pattern.containsMatchIn(update.item?.dataComponentsPatch?.toString().orEmpty())
            }
        val ruby = Regex("""livetest:ruby(?![_a-z])""")
        // Inside a one-slot gray border, centred: 4 entries on row 1 take slots 11-14.
        val swordIcon = browserSlot(home, 11, Regex("livetest:ruby_sword"), slotsBeforeBrowse)
        val grayPane = op.awaitSlotUpdate("the main menu's gray border", sinceIndex = slotsBeforeBrowse) { it.containerId == home.id && it.slot == 0 && it.item != null }.item?.id
        // Menu icons show only the picture, the category name and the item count: the vanilla attribute and
        // enchantment lines of the item they are copied from are hidden.
        val iconHidden = swordIcon.item!!.dataComponentsPatch!!.get(DataComponentTypes.TOOLTIP_DISPLAY)?.hiddenComponents().orEmpty()
        assertTrue(
            DataComponentTypes.ATTRIBUTE_MODIFIERS in iconHidden && DataComponentTypes.ENCHANTMENTS in iconHidden,
            "[$platform] The Weapons icon still shows vanilla tooltip lines: ${swordIcon.item}",
        )
        assertTrue(
            Regex("""[0-9]+ items?""").containsMatchIn(swordIcon.item.toString()),
            "[$platform] The Weapons icon lost its item count: ${swordIcon.item}",
        )
        browserSlot(home, 12, Regex("Tools"), slotsBeforeBrowse) // no tools in the pack, but staff always see Tools
        browserSlot(home, 13, Regex("livetest:ruby_helmet"), slotsBeforeBrowse)
        val gemsIcon = browserSlot(home, 14, ruby, slotsBeforeBrowse) // the Gems icon is its first item
        assertTrue("Shiny stones" in gemsIcon.item.toString() && "Click to open" in gemsIcon.item.toString(), "[$platform] The Gems entry lacks its description: ${gemsIcon.item}")
        // The empty Tools tab opens (nothing in it) and leads back.
        browseScreens = op.openedScreenCount()
        op.clickContainerSlot(home, 12)
        val tools = op.awaitScreenTitleContaining("Custom items • Tools", sinceIndex = browseScreens)
        browseScreens = op.openedScreenCount()
        op.clickContainerSlot(tools, 45) // back
        val homeAgain = op.awaitScreenTitleContaining("Custom items", sinceIndex = browseScreens)
        browseScreens = op.openedScreenCount()
        val slotsBeforeGems = op.slotUpdateCount()
        op.clickContainerSlot(homeAgain, 14)
        val gems = op.awaitScreenTitleContaining("Custom items • Gems", sinceIndex = browseScreens)
        // A tab page: the header (its first item) top middle, the two gems centred on row 1, in a gray border.
        browserSlot(gems, 4, ruby, slotsBeforeGems)
        val gemsRuby = browserSlot(gems, 12, ruby, slotsBeforeGems)
        browserSlot(gems, 13, Regex("livetest:raw_ruby"), slotsBeforeGems)
        // pane: red - the Gems page's border is another item than the gray one of the main menu.
        val gemsBorder = op.awaitSlotUpdate("the Gems page border", sinceIndex = slotsBeforeGems) { it.containerId == gems.id && it.slot == 0 && it.item != null }.item?.id
        assertTrue(gemsBorder != null && gemsBorder != grayPane, "[$platform] The Gems page border is still gray ($gemsBorder)")
        val opChatBeforeTake = op.chatCount()
        val opItemsBeforeTake = op.receivedItemCount()
        op.clickContainerSlot(gems, 13)
        op.awaitChatContaining("[FemItems] Gave 1x livetest:raw_ruby to FakeOp.", sinceIndex = opChatBeforeTake)
        op.awaitItemMatching("raw ruby taken from the browser", sinceIndex = opItemsBeforeTake) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("livetest:raw_ruby")
        }
        browseScreens = op.openedScreenCount()
        op.clickContainerSlot(gems, 45) // back
        val backHome = op.awaitScreenTitleContaining("Custom items", sinceIndex = browseScreens)
        assertEquals("Custom items", backHome.title)
        // The staff menu shows how to get each item too (the ruby is smelted from raw ruby).
        assertTrue(
            Regex("How to get:.*Furnace: smelt").containsMatchIn(
                gemsRuby.item.toString(),
            ),
            "[$platform] The staff menu's ruby has no how-to-get line",
        )
        op.closeContainer(backHome)

        // C9b. /items for players (FakeGuest is not op): the same menus titled "Items", each item with how to get
        //      it (smelting, drops) and no take hint; clicking an item gives nothing.
        var guestScreens = guest.openedScreenCount()
        var guestSlots = guest.slotUpdateCount()
        guest.sendCommand("items")
        val guestHome = guest.awaitScreenTitleContaining("Items", sinceIndex = guestScreens)
        assertEquals("Items", guestHome.title)
        // Players don't see the empty Tools tab: Weapons, Armor and Gems are centred on slots 12-14.
        guest.awaitSlotUpdate("the Gems entry in /items", sinceIndex = guestSlots) { update ->
            update.containerId == guestHome.id && update.slot == 14 && ruby.containsMatchIn(update.item?.dataComponentsPatch?.toString().orEmpty())
        }
        Thread.sleep(300)
        assertTrue(
            guest.slotUpdatesSince(guestSlots).none { it.containerId == guestHome.id && "Tools" in it.item.toString() },
            "[$platform] /items showed the empty Tools tab",
        )
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.clickContainerSlot(guestHome, 14)
        val guestGems = guest.awaitScreenTitleContaining("Items • Gems", sinceIndex = guestScreens)
        val guestRuby = guest.awaitSlotUpdate("the ruby with how to get it", sinceIndex = guestSlots) { update ->
            update.containerId == guestGems.id && update.slot == 12 && update.item.toString().contains("How to get:")
        }
        assertTrue("Furnace: smelt" in guestRuby.item.toString(), "[$platform] /items: no smelting line for the ruby: ${guestRuby.item}")
        val guestRaw = guest.awaitSlotUpdate("the raw ruby with its drop", sinceIndex = guestSlots) { update ->
            update.containerId == guestGems.id && update.slot == 13 && update.item.toString().contains("Dropped by")
        }
        assertTrue("(100%)" in guestRaw.item.toString(), "[$platform] /items: the drop line has no chance: ${guestRaw.item}")
        assertTrue("Click: take" !in guestRaw.item.toString(), "[$platform] /items offers to take items: ${guestRaw.item}")
        val guestChatBeforeClick = guest.chatCount()
        val guestItemsBeforeClick = guest.receivedItemCount()
        guest.clickContainerSlot(guestGems, 13)
        Thread.sleep(1000)
        assertTrue(
            guest.receivedItemsSince(guestItemsBeforeClick).none { it.dataComponentsPatch?.toString().orEmpty().contains("livetest:raw_ruby") } &&
                guest.chatSince(guestChatBeforeClick).none { it.contains("Gave") },
            "[$platform] Clicking an item in /items gave it to a player",
        )
        // An item made by a recipe says so, and a click shows the recipe: the smelted ruby's page has the furnace on
        // top, the raw ruby as the input (slot 20) and the ruby as the result (slot 25); Back returns to Gems.
        assertTrue("Click to see the recipe" in guestRuby.item.toString(), "[$platform] /items: the ruby has no recipe hint: ${guestRuby.item}")
        assertTrue("Click to see the recipe" !in guestRaw.item.toString(), "[$platform] /items: the raw ruby (no recipe) offers one: ${guestRaw.item}")
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.clickContainerSlot(guestGems, 12)
        val rubyRecipe = guest.awaitScreenTitleContaining("Recipe • Ruby", sinceIndex = guestScreens)
        guest.awaitSlotUpdate("the furnace on the ruby's recipe", sinceIndex = guestSlots) { update ->
            update.containerId == rubyRecipe.id && update.slot == 4 && "Furnace" in update.item.toString()
        }
        guest.awaitSlotUpdate("the raw ruby as the recipe's input", sinceIndex = guestSlots) { update ->
            update.containerId == rubyRecipe.id && update.slot == 20 && "livetest:raw_ruby" in update.item?.dataComponentsPatch?.toString().orEmpty()
        }
        guest.awaitSlotUpdate("the ruby as the recipe's result", sinceIndex = guestSlots) { update ->
            update.containerId == rubyRecipe.id && update.slot == 25 && ruby.containsMatchIn(update.item?.dataComponentsPatch?.toString().orEmpty())
        }
        guestScreens = guest.openedScreenCount()
        guest.clickContainerSlot(rubyRecipe, 45) // back
        val gemsAfterRecipe = guest.awaitScreenTitleContaining("Items • Gems", sinceIndex = guestScreens)
        guest.closeContainer(gemsAfterRecipe)
        // player-menu: false hides an item from /items only: with it on the raw ruby, the Gems page shows just the
        // ruby (centred on slot 13), while staff still see both.
        val gemsItemsFile = pack.resolve("items.yml")
        val gemsBefore = Files.readString(gemsItemsFile)
        Files.writeString(gemsItemsFile, gemsBefore.replace("    category: gems\n", "    category: gems\n    player-menu: false\n"))
        var hideMark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = hideMark)
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.sendCommand("items")
        val hiddenHome = guest.awaitScreenTitleContaining("Items", sinceIndex = guestScreens)
        guest.awaitSlotUpdate("the Gems entry", sinceIndex = guestSlots) { it.containerId == hiddenHome.id && it.slot == 14 }
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.clickContainerSlot(hiddenHome, 14)
        val hiddenGems = guest.awaitScreenTitleContaining("Items • Gems", sinceIndex = guestScreens)
        guest.awaitSlotUpdate("the ruby alone, centred", sinceIndex = guestSlots) { update ->
            update.containerId == hiddenGems.id && update.slot == 13 && ruby.containsMatchIn(update.item?.dataComponentsPatch?.toString().orEmpty())
        }
        Thread.sleep(500)
        assertTrue(
            guest.slotUpdatesSince(guestSlots).none { it.containerId == hiddenGems.id && "livetest:raw_ruby" in it.item?.dataComponentsPatch?.toString().orEmpty() },
            "[$platform] /items still lists an item with player-menu: false",
        )
        guest.closeContainer(hiddenGems)
        Files.writeString(gemsItemsFile, gemsBefore)
        hideMark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = hideMark)

        // C9d (2.51.0). display-only: an item another plugin makes, shown in /items with its recipe but never handed
        // out, and its recipe never registered (the other plugin owns the real one).
        val tomeConfigFile = server.pluginConfigFile()
        val tomeConfigBefore = Files.readString(tomeConfigFile)
        Files.writeString(
            gemsItemsFile,
            gemsBefore + "  ember_tome:\n    name: \"&6Ember Tome\"\n    material: BOOK\n    category: gems\n    display-only: true\n",
        )
        val tomeRecipe = "recipes:\n  ember_tome_recipe:\n    type: shapeless\n    ingredients: [BOOK, BLAZE_POWDER]\n    result: { item: livetest:ember_tome }\n"
        // Without display-only on the recipe, it would hand out a fake copy: that's a config error.
        Files.writeString(tomeConfigFile, tomeConfigBefore.replaceFirst("recipes:\n", tomeRecipe))
        var tomeMark = op.chatCount()
        val logBeforeTome = server.readLog().length
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config error", sinceIndex = tomeMark)
        op.assertNoChatContaining("[FemItems] Config reloaded.", sinceIndex = tomeMark)
        server.awaitLog(Regex("""recipes\.ember_tome_recipe makes livetest:ember_tome, which is display-only"""), fromOffset = logBeforeTome)
        Files.writeString(tomeConfigFile, tomeConfigBefore.replaceFirst("recipes:\n", tomeRecipe + "    display-only: true\n"))
        tomeMark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = tomeMark)
        // The guest finds the tome on the Gems page and a click opens its recipe.
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.sendCommand("items")
        val tomeHome = guest.awaitScreenTitleContaining("Items", sinceIndex = guestScreens)
        guest.awaitSlotUpdate("the Gems entry", sinceIndex = guestSlots) { it.containerId == tomeHome.id && it.slot == 14 }
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.clickContainerSlot(tomeHome, 14)
        val tomeGems = guest.awaitScreenTitleContaining("Items • Gems", sinceIndex = guestScreens)
        val tomeCell = guest.awaitSlotUpdate("the display-only tome on the Gems page", sinceIndex = guestSlots) { update ->
            update.containerId == tomeGems.id && "livetest:ember_tome" in update.item?.dataComponentsPatch?.toString().orEmpty()
        }
        assertTrue("Click to see the recipe" in tomeCell.item.toString(), "[$platform] /items: the display-only tome has no recipe hint: ${tomeCell.item}")
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.clickContainerSlot(tomeGems, tomeCell.slot)
        val tomeRecipeScreen = guest.awaitScreenTitleContaining("Recipe • Ember Tome", sinceIndex = guestScreens)
        for (inputSlot in listOf(10, 11)) { // shapeless: book, blaze powder in the grid's first two slots
            guest.awaitSlotUpdate("an ingredient in slot $inputSlot of the tome's recipe", sinceIndex = guestSlots) { update ->
                update.containerId == tomeRecipeScreen.id && update.slot == inputSlot && update.item != null
            }
        }
        guest.awaitSlotUpdate("the tome as the recipe's result", sinceIndex = guestSlots) { update ->
            update.containerId == tomeRecipeScreen.id && update.slot == 25 && "livetest:ember_tome" in update.item?.dataComponentsPatch?.toString().orEmpty()
        }
        guest.closeContainer(tomeRecipeScreen)
        // Nobody can be given it, and the recipe is not on the server.
        tomeMark = op.chatCount()
        op.sendCommand("femitems give FakeOp livetest:ember_tome")
        op.awaitChatContaining("livetest:ember_tome is display-only", sinceIndex = tomeMark)
        op.assertNoChatContaining("Gave ", sinceIndex = tomeMark)
        val logBeforeTomeGive = server.readLog().length
        server.sendConsoleCommand("recipe give FakeOp femitems:ember_tome_recipe")
        server.awaitLog(Regex("""Unknown recipe"""), fromOffset = logBeforeTomeGive)
        assertTrue("Unlocked" !in server.readLog().substring(logBeforeTomeGive), "[$platform] The display-only recipe was registered")
        Files.writeString(tomeConfigFile, tomeConfigBefore)
        Files.writeString(gemsItemsFile, gemsBefore)
        tomeMark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = tomeMark)

        // C9d2 (2.59.0). A skin with player-menu: true shows in /items as a preview, and its How to get names the
        //      voucher that unlocks it and where that voucher drops.
        Files.writeString(
            gemsItemsFile,
            gemsBefore + "  ruby_wings:\n    name: \"&cRuby Wings\"\n    material: ELYTRA\n    texture: item/ruby\n    skin: true\n" +
                "    player-menu: true\n    category: gems\n    menu-row: 1\n" +
                "  ruby_wings_voucher:\n    name: \"&cRuby Wings Voucher\"\n    material: PAPER\n    texture: item/ruby\n    unlocks-skin: ruby_wings\n    category: gems\n",
        )
        Files.writeString(
            tomeConfigFile,
            tomeConfigBefore.replaceFirst("mobs:\n", "mobs:\n  wings_boss:\n    entity: ANY\n    entity-tag: femitems.wings_boss\n    drops:\n" +
                "      - { item: livetest:ruby_wings_voucher, chance: 0.025 }\n"),
        )
        var wingsMark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = wingsMark)
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.sendCommand("items")
        val wingsHome = guest.awaitScreenTitleContaining("Items", sinceIndex = guestScreens)
        guest.awaitSlotUpdate("the Gems entry", sinceIndex = guestSlots) { it.containerId == wingsHome.id && it.slot == 14 }
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.clickContainerSlot(wingsHome, 14)
        val wingsGems = guest.awaitScreenTitleContaining("Items • Gems", sinceIndex = guestScreens)
        val wingsCell = guest.awaitSlotUpdate("the Ruby Wings skin on the Gems page", sinceIndex = guestSlots) { update ->
            update.containerId == wingsGems.id && "livetest:ruby_wings\"" in update.item?.dataComponentsPatch?.toString().orEmpty()
        }
        val wingsLore = wingsCell.item.toString()
        // menu-row: 1 puts it on its own row before the other Gems items: alone, in the middle of row 1.
        assertEquals(13, wingsCell.slot, "[$platform] /items: menu-row 1 didn't put the skin alone in the middle of row 1")
        assertTrue("Unlocked with the Ruby Wings Voucher" in wingsLore, "[$platform] /items: the skin doesn't name its voucher: $wingsLore")
        assertTrue("Dropped by Wings Boss (2.5%)" in wingsLore, "[$platform] /items: the skin doesn't say where its voucher drops: $wingsLore")
        guest.closeContainer(wingsGems)
        Files.writeString(tomeConfigFile, tomeConfigBefore)
        Files.writeString(gemsItemsFile, gemsBefore)
        wingsMark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = wingsMark)

        // C9e (2.52.0). The craftable Custom Jukebox is a content-pack item with a jukebox base: /items shows it with its
        // recipe, /femjukebox give ... custom hands out that item, and placing it makes a Custom Jukebox.
        Files.writeString(gemsItemsFile, gemsBefore + "  custom_jukebox:\n    name: \"&dCustom Jukebox\"\n    material: JUKEBOX\n    category: gems\n")
        val jukeboxRecipe = "recipes:\n  custom_jukebox_test:\n    type: shaped\n    shape: [ANA, NDN, ANA]\n" +
            "    ingredients: { A: AMETHYST_SHARD, N: NOTE_BLOCK, D: DIAMOND }\n    result: { item: livetest:custom_jukebox }\n"
        Files.writeString(tomeConfigFile, tomeConfigBefore.replaceFirst("recipes:\n", jukeboxRecipe))
        val jukeboxSettingsFile = server.pluginDataDir().resolve("jukebox").resolve("config.yml")
        val jukeboxSettingsBefore = Files.readString(jukeboxSettingsFile)
        Files.writeString(jukeboxSettingsFile, jukeboxSettingsBefore.replace("item: custom:custom_jukebox", "item: livetest:custom_jukebox"))
        var jukeMark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = jukeMark)
        op.sendCommand("femjukebox reload")
        op.awaitChatContaining("[FemJukebox] Loaded", sinceIndex = jukeMark)
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.sendCommand("items")
        val jukeHome = guest.awaitScreenTitleContaining("Items", sinceIndex = guestScreens)
        guest.awaitSlotUpdate("the Gems entry", sinceIndex = guestSlots) { it.containerId == jukeHome.id && it.slot == 14 }
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.clickContainerSlot(jukeHome, 14)
        val jukeGems = guest.awaitScreenTitleContaining("Items • Gems", sinceIndex = guestScreens)
        val jukeCell = guest.awaitSlotUpdate("the Custom Jukebox on the Gems page", sinceIndex = guestSlots) { update ->
            update.containerId == jukeGems.id && "livetest:custom_jukebox" in update.item?.dataComponentsPatch?.toString().orEmpty()
        }
        assertTrue("Click to see the recipe" in jukeCell.item.toString(), "[$platform] /items: the Custom Jukebox has no recipe hint: ${jukeCell.item}")
        guestScreens = guest.openedScreenCount()
        guestSlots = guest.slotUpdateCount()
        guest.clickContainerSlot(jukeGems, jukeCell.slot)
        val jukeRecipeScreen = guest.awaitScreenTitleContaining("Recipe • Custom Jukebox", sinceIndex = guestScreens)
        guest.awaitSlotUpdate("the Custom Jukebox as the recipe's result", sinceIndex = guestSlots) { update ->
            update.containerId == jukeRecipeScreen.id && update.slot == 25 && "livetest:custom_jukebox" in update.item?.dataComponentsPatch?.toString().orEmpty()
        }
        guest.closeContainer(jukeRecipeScreen)
        // The given item is the content-pack item, and placing it makes a Custom Jukebox (found by its custom id).
        op.sendCommand("tp @s 0.5 -60 0.5")
        op.sendCommand("setblock -2 -60 2 minecraft:air")
        op.sendCommand("kill @e[type=minecraft:item]")
        // No `clear`: the teleport test below (C10) needs the ruby sword that's in the hotbar.
        Thread.sleep(500)
        jukeMark = op.chatCount()
        val jukeItems = op.receivedItemCount()
        op.sendCommand("femjukebox give FakeOp 1 custom")
        op.awaitChatContaining("[FemJukebox] Gave 1 Custom Jukebox item(s) to FakeOp.", sinceIndex = jukeMark)
        op.awaitItemMatching("the content-pack Custom Jukebox", sinceIndex = jukeItems) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("livetest:custom_jukebox")
        }
        holdItem(op, "minecraft:jukebox")
        op.useItemOnBlock(-2, -61, 2) // top face of the ground -> places at (-2, -60, 2)
        Thread.sleep(1000)
        assertBlock(op, "-2 -60 2", "minecraft:jukebox", expected = true)
        val jukeScreens = op.openedScreenCount()
        op.useItemOnBlock(-2, -60, 2)
        op.closeContainer(op.awaitScreenTitleContaining("Custom Jukebox • home", sinceIndex = jukeScreens))
        op.sendCommand("setblock -2 -60 2 minecraft:air")
        Files.writeString(jukeboxSettingsFile, jukeboxSettingsBefore)
        Files.writeString(tomeConfigFile, tomeConfigBefore)
        Files.writeString(gemsItemsFile, gemsBefore)
        jukeMark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = jukeMark)
        op.sendCommand("femjukebox reload")
        op.awaitChatContaining("[FemJukebox] Loaded", sinceIndex = jukeMark)

        // C9f (2.64.0). Mystery Discs. A drop rule with a tag list and a wildcard (femmobs.profile.*) drops Disc
        // Fragments from FemMobs mobs but not from an excluded tag; a player-bound Mystery Disc unlocks a cover
        // (livelong, the only one) into FakeGuest's library with the jukebox-only message, the second disc waits for
        // the cooldown, the disc can't be dropped, and the admin library commands list and take the cover back.
        Files.writeString(gemsItemsFile, gemsBefore +
            "  disc_fragment:\n    name: \"&dDisc Fragment\"\n    material: PAPER\n    category: gems\n" +
            "  mystery_disc:\n    name: \"&dMystery Disc\"\n    material: MUSIC_DISC_5\n    jukebox-playable: false\n    max-stack-size: 16\n    personal: true\n    category: gems\n" +
            "    lore: [\"&cPlayer bound: it can't be traded or stored.\"]\n")
        Files.writeString(tomeConfigFile, tomeConfigBefore.replaceFirst("mobs:\n",
            "mobs:\n  livetest_fragments:\n    entity: ANY\n    entity-tag: [\"femmobs.profile.*\", \"femmobs.structure\"]\n" +
                "    exclude-tags: [\"femmobs.npc\"]\n    drops:\n      - { item: livetest:disc_fragment, min: 1, max: 1, chance: 1.0 }\n"))
        Files.writeString(jukeboxSettingsFile, jukeboxSettingsBefore.replace("item: custom:mystery_disc", "item: livetest:mystery_disc"))
        jukeMark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = jukeMark)
        op.sendCommand("femjukebox reload")
        op.awaitChatContaining("[FemJukebox] Loaded", sinceIndex = jukeMark)

        fun killTagged(tags: String) {
            op.sendCommand("""summon minecraft:zombie ~ ~ ~2 {Tags:[$tags],NoAI:1b,Silent:1b}""")
            Thread.sleep(500)
            op.sendCommand("kill @e[type=minecraft:zombie,distance=..10]")
            Thread.sleep(500)
            op.sendCommand("tp @e[type=minecraft:item,distance=..8] @s")
        }
        op.sendCommand("kill @e[type=minecraft:item]")
        val opItemsBeforeExcluded = op.receivedItemCount()
        killTagged(""""femmobs.profile.livetest","femmobs.npc"""")
        Thread.sleep(1500)
        assertTrue(op.receivedItemsSince(opItemsBeforeExcluded).none { it.dataComponentsPatch?.toString().orEmpty().contains("livetest:disc_fragment") },
            "[$platform] an excluded FemMobs NPC dropped a Disc Fragment")
        val opItemsBeforeFragment = op.receivedItemCount()
        killTagged(""""femmobs.profile.livetest"""")
        op.awaitItemMatching("a Disc Fragment from a FemMobs profile mob", sinceIndex = opItemsBeforeFragment) { item ->
            item.dataComponentsPatch?.toString().orEmpty().contains("livetest:disc_fragment")
        }

        server.sendConsoleCommand("clear FakeGuest")
        Thread.sleep(500)
        val guestItemsBeforeDisc = guest.receivedItemCount()
        jukeMark = op.chatCount()
        op.sendCommand("femitems give FakeGuest livetest:mystery_disc 2")
        guest.awaitItemMatching("two player-bound Mystery Discs", sinceIndex = guestItemsBeforeDisc) { item ->
            val data = item.dataComponentsPatch?.toString().orEmpty()
            item.amount == 2 && data.contains("livetest:mystery_disc") && data.contains("Player bound")
        }
        Thread.sleep(500)
        assertTrue(conditional(op, "execute if items entity FakeGuest hotbar.0 minecraft:music_disc_5"), "[$platform] the Mystery Discs aren't in FakeGuest's hotbar 0")
        guest.selectHotbarSlot(0)
        Thread.sleep(300)
        val guestChatBeforeRedeem = guest.chatCount()
        guest.useHeldItem()
        guest.awaitChatContaining("[FemJukebox] Unlocked Live Long Tune! Play it in a Custom Jukebox.", sinceIndex = guestChatBeforeRedeem)
        Thread.sleep(500)
        assertTrue(conditional(op, "execute if items entity FakeGuest weapon.mainhand minecraft:music_disc_5"), "[$platform] redeeming used up both discs")
        val guestChatBeforeSecond = guest.chatCount()
        guest.useHeldItem()
        guest.awaitChatContaining("You can open another Mystery Disc in", sinceIndex = guestChatBeforeSecond)
        guest.assertNoChatContaining("Unlocked", sinceIndex = guestChatBeforeSecond)
        // Player bound: dropping it does nothing.
        guest.dropHeldStack()
        Thread.sleep(700)
        assertTrue(conditional(op, "execute if items entity FakeGuest weapon.mainhand minecraft:music_disc_5"), "[$platform] FakeGuest dropped a player-bound Mystery Disc")
        // It looks like Music Disc 5 but isn't a record (jukebox-playable: false): a vanilla jukebox doesn't take it.
        op.sendCommand("setblock 6 -60 6 minecraft:jukebox")
        op.sendCommand("tp FakeGuest 6.5 -60 4.5 0 30")
        Thread.sleep(1000)
        guest.useItemOnBlock(6, -60, 6)
        Thread.sleep(700)
        assertTrue(conditional(op, "execute if items entity FakeGuest weapon.mainhand minecraft:music_disc_5"), "[$platform] a vanilla jukebox took the Mystery Disc")
        assertFalse(conditional(op, "execute if items block 6 -60 6 container.0 *"), "[$platform] the Mystery Disc is in the vanilla jukebox")
        op.sendCommand("setblock 6 -60 6 minecraft:air")
        op.sendCommand("tp FakeGuest -6.5 -60 0.5")

        jukeMark = op.chatCount()
        op.sendCommand("femjukebox library FakeGuest")
        op.awaitChatContaining("[FemJukebox] FakeGuest's library (1/1): Live Long Tune", sinceIndex = jukeMark)
        op.sendCommand("femjukebox lock FakeGuest livelong")
        op.awaitChatContaining("[FemJukebox] Took Live Long Tune out of FakeGuest's library.", sinceIndex = jukeMark)
        op.sendCommand("femjukebox library FakeGuest")
        op.awaitChatContaining("[FemJukebox] FakeGuest's library (0/1): none", sinceIndex = jukeMark)

        server.sendConsoleCommand("clear FakeGuest")
        // Leave nothing behind for the area abilities below (C12 expects nothing in range).
        repeat(10) {
            op.sendCommand("kill @e[type=minecraft:zombie]")
            op.sendCommand("kill @e[type=minecraft:item]")
            Thread.sleep(300)
            if (!conditional(op, "execute if entity @e[type=minecraft:zombie]")) return@repeat
        }
        assertFalse(conditional(op, "execute if entity @e[type=minecraft:zombie]"), "[$platform] a zombie from C9f is still alive")
        Files.writeString(jukeboxSettingsFile, jukeboxSettingsBefore)
        Files.writeString(tomeConfigFile, tomeConfigBefore)
        Files.writeString(gemsItemsFile, gemsBefore)
        jukeMark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = jukeMark)
        op.sendCommand("femjukebox reload")
        op.awaitChatContaining("[FemJukebox] Loaded", sinceIndex = jukeMark)

        // C10. Teleport ability (ruby sword: 5 blocks, 2 s cooldown): right-click dashes forward, a second
        // click right away says to wait and does not move, and a wall stops the dash in front of it.
        op.sendCommand("tp @s 0.5 -60 0.5 0 0") // facing south (+z) on flat ground
        Thread.sleep(500)
        op.selectHotbarSlot(1)
        Thread.sleep(300)
        var teleportsBefore = op.teleportCount()
        op.useHeldItem()
        val dashed = op.awaitTeleport("a 5-block dash south", sinceIndex = teleportsBefore) { (x, _, z) -> abs(x - 0.5) < 0.01 && abs(z - 5.5) < 0.01 }
        assertEquals(-60.0, dashed[1], 0.01, "[$platform] The dash changed height")
        // 2.48.0: the blink keeps your momentum (velocity relative, so an elytra flight carries on). Folia's
        // teleportAsync drops relative flags; there the plugin sets the old velocity again instead.
        if (platform == "paper") assertTrue(op.lastTeleportRelatives().containsAll(setOf("DELTA_X", "DELTA_Y", "DELTA_Z")),
            "[$platform] The dash reset the player's velocity: relatives ${op.lastTeleportRelatives()}")
        Thread.sleep(300)
        val chatBeforeCooldown = op.chatCount()
        teleportsBefore = op.teleportCount()
        op.useHeldItem()
        val wait = op.awaitChatContaining("Wait ", sinceIndex = chatBeforeCooldown)
        assertTrue(Regex("""Wait [12] seconds?$""").containsMatchIn(wait), "[$platform] Unexpected cooldown message: $wait")
        Thread.sleep(500)
        assertEquals(teleportsBefore, op.teleportCount(), "[$platform] The ability teleported during its cooldown")
        op.sendCommand("fill 0 -60 8 1 -57 8 minecraft:stone") // a wall 2.5 blocks ahead, too tall to blink on top of
        Thread.sleep(2500) // cooldown over
        teleportsBefore = op.teleportCount()
        op.useHeldItem()
        val stopped = op.awaitTeleport("a dash stopped by the wall", sinceIndex = teleportsBefore) { (_, _, z) -> z > 5.6 }
        assertEquals(7.5, stopped[2], 0.01, "[$platform] The dash did not stop right in front of the wall (wall starts at z=8)")
        assertEquals(-60.0, stopped[1], 0.01, "[$platform] The dash went up a wall too tall to stand on")
        // Blink where you look (2.44.0): the wall cut down to a 2-block ledge; aiming at it lands on top.
        op.sendCommand("fill 0 -58 8 1 -57 8 minecraft:air")
        Thread.sleep(2500) // cooldown over
        teleportsBefore = op.teleportCount()
        op.useHeldItem()
        val climbed = op.awaitTeleport("a blink onto the 2-block ledge", sinceIndex = teleportsBefore) { (_, y, _) -> y > -58.5 }
        assertEquals(-58.0, climbed[1], 0.01, "[$platform] The blink didn't land on top of the ledge")
        assertEquals(8.3, climbed[2], 0.01, "[$platform] The blink didn't land just inside the ledge's edge")
        op.sendCommand("fill 0 -60 8 1 -59 8 minecraft:air")
        op.sendCommand("tp @s 0.5 -60 7.5 0 0") // where the next steps expect FakeOp

        // C11. The other abilities, each swapped onto the sword with a reload (the held stack picks it up).
        fun swordAbility(ability: String) {
            val file = pack.resolve("items.yml")
            Files.writeString(file, Files.readString(file).replace(Regex("""ability: \{[^\n]*}"""), "ability: $ability"))
            val mark = op.chatCount()
            op.sendCommand("femitems reload")
            op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
            Thread.sleep(300)
        }
        Thread.sleep(2000) // the teleport cooldown (same item) runs out
        // Leap: launched forward (south) with lift.
        swordAbility("{ type: leap, power: 1.5, cooldown: 0 }")
        val motionBefore = op.motionCount()
        op.useHeldItem()
        val leap = op.awaitMotion("a leap forward and up", sinceIndex = motionBefore) { (_, y, z) -> y > 0.3 && z > 1.0 }
        assertTrue(abs(leap[1] - 0.4) < 0.05 && abs(leap[2] - 1.5) < 0.05, "[$platform] Unexpected leap velocity $leap")
        // Heal: +10 health in one go (natural regeneration alone can't add that much within the timeout).
        server.sendConsoleCommand("gamemode survival FakeOp")
        val healthBeforeHurt = op.healthCount()
        server.sendConsoleCommand("damage FakeOp 14 minecraft:out_of_world")
        val hurt = op.awaitHealth("health after 14 damage", sinceIndex = healthBeforeHurt) { it <= 10.5f }
        swordAbility("{ type: heal, amount: 10, cooldown: 0 }")
        val healthBeforeHeal = op.healthCount()
        op.useHeldItem()
        op.awaitHealth("+10 health from the heal ability", sinceIndex = healthBeforeHeal, timeout = Duration.ofSeconds(3)) { it >= hurt + 9.9f }
        // Effect: Speed II.
        swordAbility("{ type: effect, effect: speed, level: 2, duration: 5, cooldown: 0 }")
        val effectsBefore = op.effectCount()
        op.useHeldItem()
        op.awaitEffect("Speed II", sinceIndex = effectsBefore) { it.uppercase().contains("SPEED") && it.endsWith(":1") }
        // Fireball.
        swordAbility("{ type: fireball, cooldown: 0 }")
        var spawns = op.spawnedEntityCount()
        op.useHeldItem()
        op.awaitSpawnedEntity("SMALL_FIREBALL", sinceIndex = spawns)
        // Lightning (visual only here) at the block looked at; looking at the sky says there is no target.
        swordAbility("{ type: lightning, distance: 20, damage: false, cooldown: 0 }")
        op.sendCommand("tp @s 0.5 -60 0.5 0 60") // looking down at the ground ahead
        Thread.sleep(500)
        spawns = op.spawnedEntityCount()
        op.useHeldItem(pitch = 60f)
        op.awaitSpawnedEntity("LIGHTNING_BOLT", sinceIndex = spawns)
        op.sendCommand("tp @s 0.5 -60 0.5 0 -60") // looking at the sky
        Thread.sleep(500)
        val chatBeforeSky = op.chatCount()
        op.useHeldItem(pitch = -60f)
        op.awaitChatContaining("Look at a block within range.", sinceIndex = chatBeforeSky)

        // C12. Area abilities on a 100 HP pig 2.5 blocks away, plus volley and real lightning.
        fun summonPig(): Int {
            op.sendCommand("kill @e[type=minecraft:pig,distance=..20]")
            val mark = op.spawnedEntityCount()
            op.sendCommand("""summon minecraft:pig 0.5 -60 3.0 {NoAI:1b,Silent:1b,Health:100f,attributes:[{id:"minecraft:max_health",base:100}]}""")
            return op.awaitSpawnedEntity("PIG", sinceIndex = mark).id.also { Thread.sleep(500) }
        }
        op.sendCommand("tp @s 0.5 -60 0.5 0 0")
        // With nothing around, an area ability says so and starts no cooldown. Clear every mob nearby, not just pigs:
        // anything left from earlier steps (a zombie on Folia) would take the hit and start the 60 s cooldown.
        op.sendCommand("kill @e[type=!minecraft:player,distance=..20]")
        Thread.sleep(500)
        swordAbility("{ type: aura, effect: poison, level: 2, duration: 5, radius: 5, cooldown: 60 }")
        var chatMark = op.chatCount()
        // A right-click sent while the reload's item refresh lands can go unseen (flaky on Paper): try again.
        run {
            repeat(3) { attempt ->
                op.useHeldItem()
                try {
                    op.awaitChatContaining("Nothing in range.", sinceIndex = chatMark, timeout = Duration.ofSeconds(4))
                    return@run
                } catch (missed: AssertionError) {
                    if (attempt == 2) throw missed
                    Thread.sleep(500)
                }
            }
        }
        // Aura (poison): the pig loses health over time; the user is not poisoned.
        var target = summonPig()
        // No cooldown from here on. A cooldown started by the failed use above would still block this one.
        swordAbility("{ type: aura, effect: poison, level: 2, duration: 5, radius: 5, cooldown: 0 }")
        var healthMark = op.entityHealthCount()
        val ownEffectsBefore = op.effectCount()
        op.useHeldItem()
        op.awaitEntityHealth(target, sinceIndex = healthMark) { it < 100f }
        assertTrue(op.effectCount() == ownEffectsBefore, "[$platform] The aura affected its own user")
        // Freeze: the target is fully frozen (140+ frozen ticks).
        swordAbility("{ type: freeze, duration: 5, radius: 5, cooldown: 0 }")
        val frozenMark = op.entityFrozenCount()
        op.useHeldItem()
        op.awaitEntityFrozen(target, 140, sinceIndex = frozenMark)
        // Drain: a fresh target is hit for 6 and the hurt user heals 50% of it (+3) in one go.
        target = summonPig()
        server.sendConsoleCommand("damage FakeOp 8 minecraft:out_of_world")
        Thread.sleep(700)
        val hurtHealth = op.lastHealth()!!
        swordAbility("{ type: drain, damage: 6, heal-percent: 50, radius: 5, cooldown: 0 }")
        healthMark = op.entityHealthCount()
        val ownHealthMark = op.healthCount()
        op.useHeldItem()
        assertEquals(94f, op.awaitEntityHealth(target, sinceIndex = healthMark) { it < 100f }.health, "[$platform] Drain did not deal 6 damage")
        op.awaitHealth("+3 health from drain", sinceIndex = ownHealthMark, timeout = Duration.ofMillis(1200)) { it >= hurtHealth + 2.9f }
        // Shockwave: the target (south of the user) is pushed further south.
        swordAbility("{ type: shockwave, power: 1.2, radius: 5, cooldown: 0 }")
        val motionMark = op.entityMotionCount()
        op.useHeldItem()
        val push = op.awaitEntityMotion(target, sinceIndex = motionMark) { (_, _, z) -> z > 0.8 }
        assertTrue(push[1] > 0.3, "[$platform] Shockwave did not lift the target: $push")
        // Volley: 5 arrows.
        swordAbility("{ type: volley, count: 5, cooldown: 0 }")
        val arrowMark = op.spawnedEntityCount()
        op.useHeldItem()
        val deadline = System.currentTimeMillis() + 10_000
        while (op.spawnedEntitiesSince(arrowMark).count { it.type == "ARROW" } < 5 && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(5, op.spawnedEntitiesSince(arrowMark).count { it.type == "ARROW" }, "[$platform] Volley did not shoot 5 arrows")
        // Real lightning about a block in front of the user: it strikes, but never hurts or burns its caster.
        op.sendCommand("kill @e[type=minecraft:pig,distance=..20]")
        swordAbility("{ type: lightning, distance: 20, cooldown: 0 }")
        Thread.sleep(500)
        val beforeStrike = op.lastHealth()!!
        val strikeHealthMark = op.healthCount()
        val boltMark = op.spawnedEntityCount()
        op.useHeldItem(pitch = 60f)
        op.awaitSpawnedEntity("LIGHTNING_BOLT", sinceIndex = boltMark)
        Thread.sleep(2000)
        assertTrue(
            op.healthSince(strikeHealthMark).none { it < beforeStrike - 0.01f },
            "[$platform] The lightning ability hurt its own caster: ${op.healthSince(strikeHealthMark)}",
        )

        // C13. Items people already have update on reload, keeping what was added to that copy (an enchantment).
        var mark = op.chatCount()
        op.sendCommand("enchant @s minecraft:sharpness 2")
        op.awaitChatContaining("commands.enchant.success", sinceIndex = mark)
        val itemsFile = pack.resolve("items.yml")
        Files.writeString(
            itemsFile,
            Files.readString(itemsFile)
                .replace("    attack-speed: 2\n", "    attack-speed: 2.5\n    soulbound: true\n" +
                    "    on-hit: { particle: flame, sound: block.amethyst_block.chime, effect: slowness, duration: 2, " +
                    "proc-particle: lava, proc-sound: entity.blaze.shoot, lightning: true }\n")
                .replace("    texture: item/raw_ruby\n", "    texture: item/raw_ruby\n    announce: true\n"),
        )
        // Out-of-date copies stored away (only the item id, no version, like copies made before an items.yml
        // change): one inside a shulker box in the inventory (updated as it arrives) and one in a chest (updated
        // when the chest is opened). Neither has to be taken out. (Folia has no /item or /data, so they are made
        // with /give and /setblock and checked through what FakeOp's client receives.)
        val staleHelmetNbt = """id:"minecraft:diamond_helmet",count:1,components:{"minecraft:custom_data":{PublicBukkitValues:{"femitems:item":"livetest:ruby_helmet"}}}"""
        // Since 2.51.0 the two in the inventory are already updated as they arrive (any slot change), so watch from here.
        val slotsBeforeStale = op.slotUpdateCount()
        server.sendConsoleCommand("""give FakeOp minecraft:shulker_box[minecraft:container=[{slot:0,item:{$staleHelmetNbt}}]]""")
        // ...and one in a bundle inside a bundle (bundles can be nested).
        server.sendConsoleCommand(
            """give FakeOp minecraft:bundle[minecraft:bundle_contents=[{id:"minecraft:bundle",count:1,components:{"minecraft:bundle_contents":[{$staleHelmetNbt}]}}]]""",
        )
        op.sendCommand("setblock 3 -60 -2 minecraft:air")
        op.sendCommand("""setblock 3 -60 -2 minecraft:chest{Items:[{Slot:0b,$staleHelmetNbt}]}""")
        Thread.sleep(700)
        mark = op.chatCount()
        val slotsBeforeRefresh = op.slotUpdateCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
        op.awaitSlotUpdate("the held ruby sword refreshed, still enchanted", sinceIndex = slotsBeforeRefresh) { update ->
            val components = update.item?.dataComponentsPatch?.toString().orEmpty()
            components.contains("livetest:ruby_sword") && Regex("(?<!stored_)enchantments").containsMatchIn(components)
        }
        op.awaitOwnAttribute("minecraft:attack_speed", 2.5) // the new stat reached the copy in hand
        op.awaitSlotUpdate("the shulker box's helmet refreshed to the Ruby Helmet", sinceIndex = slotsBeforeStale) { update ->
            val components = update.item?.dataComponentsPatch?.toString().orEmpty()
            update.containerId == 0 && components.contains("container") && components.contains("Ruby Helmet")
        }
        op.awaitSlotUpdate("the helmet in the bundle inside a bundle refreshed to the Ruby Helmet", sinceIndex = slotsBeforeStale) { update ->
            val components = update.item?.dataComponentsPatch?.toString().orEmpty()
            update.containerId == 0 && components.contains("bundle_contents") && components.contains("Ruby Helmet")
        }
        val refreshScreens = op.openedScreenCount()
        val slotsBeforeChest = op.slotUpdateCount()
        op.useItemOnBlock(3, -60, -2)
        val refreshChest = op.awaitScreenTitleContaining("", sinceIndex = refreshScreens)
        op.awaitSlotUpdate("the chest's helmet refreshed to the Ruby Helmet when opened", sinceIndex = slotsBeforeChest) { update ->
            update.containerId == refreshChest.id && update.slot == 0 && update.item?.dataComponentsPatch?.toString().orEmpty().contains("Ruby Helmet")
        }
        op.closeContainer(refreshChest)
        op.sendCommand("setblock 3 -60 -2 minecraft:air")
        op.sendCommand("kill @e[type=minecraft:item,distance=..10]")
        server.sendConsoleCommand("clear FakeOp minecraft:shulker_box")
        server.sendConsoleCommand("clear FakeOp minecraft:bundle")
        Thread.sleep(500)

        // C14. On-hit: a fully charged hit plays the sound (and slows), and because the effect landed (chance 100)
        //      also the proc sound and a harmless lightning flash; a spam-click right after it adds nothing.
        val hitPig = summonPig()
        Thread.sleep(1000) // full swing
        val soundMark = op.soundCount()
        val pigHealthMark = op.entityHealthCount()
        val onHitBoltMark = op.spawnedEntityCount()
        op.attack(hitPig)
        op.attack(hitPig)
        op.awaitEntityHealth(hitPig, sinceIndex = pigHealthMark) { it < 100f }
        op.awaitSoundContaining("amethyst_block.chime", sinceIndex = soundMark)
        op.awaitSoundContaining("blaze.shoot", sinceIndex = soundMark)
        op.awaitSpawnedEntity("LIGHTNING_BOLT", sinceIndex = onHitBoltMark)
        Thread.sleep(1000)
        assertEquals(
            1, op.soundsSince(soundMark).count { it.name.contains("amethyst_block.chime") },
            "[$platform] Only the fully charged hit should play the on-hit sound",
        )
        assertEquals(
            1, op.soundsSince(soundMark).count { it.name.contains("blaze.shoot") },
            "[$platform] Only the fully charged hit should play the proc sound",
        )
        assertEquals(
            1, op.spawnedEntitiesSince(onHitBoltMark).count { it.type == "LIGHTNING_BOLT" },
            "[$platform] Only the fully charged hit should flash lightning",
        )
        op.sendCommand("kill @e[type=minecraft:pig,distance=..20]")

        // C15. announce: true - a player's kill dropping it is told to everyone, and the killer hears a toast.
        mark = op.chatCount()
        val guestMark = guest.chatCount()
        val toastMark = op.soundCount()
        server.sendConsoleCommand("""execute at FakeOp run summon minecraft:zombie ~ ~ ~2 {Tags:["femitems.test_ruby","femitems.announce"],CustomName:"Ruby Golem",NoAI:1b,Silent:1b}""")
        Thread.sleep(800)
        server.sendConsoleCommand("damage @e[type=minecraft:zombie,tag=femitems.announce,limit=1] 1000 minecraft:player_attack by FakeOp")
        val announcement = "[FemItems] ✦ FakeOp got [Raw Ruby] from Ruby Golem!"
        op.awaitChatContaining(announcement, sinceIndex = mark)
        guest.awaitChatContaining(announcement, sinceIndex = guestMark)
        op.awaitSoundContaining("toast.challenge_complete", sinceIndex = toastMark)

        // C15b. A boss's loot goes to its top damage dealer (FemMobs marks them as femmobs:loot_winner), not the
        // last hit: the announcement and the toast name that player.
        mark = op.chatCount()
        val winnerToast = guest.soundCount()
        val guestId = java.util.UUID.nameUUIDFromBytes("OfflinePlayer:FakeGuest".toByteArray(Charsets.UTF_8))
        server.sendConsoleCommand("""execute at FakeOp run summon minecraft:zombie ~ ~ ~2 {Tags:["femitems.test_ruby","femitems.announce2"],CustomName:"Ruby Golem",NoAI:1b,Silent:1b,BukkitValues:{"femmobs:loot_winner":"$guestId"}}""")
        Thread.sleep(800)
        server.sendConsoleCommand("damage @e[type=minecraft:zombie,tag=femitems.announce2,limit=1] 1000 minecraft:player_attack by FakeOp")
        op.awaitChatContaining("[FemItems] ✦ FakeGuest got [Raw Ruby] from Ruby Golem!", sinceIndex = mark)
        guest.awaitSoundContaining("toast.challenge_complete", sinceIndex = winnerToast)

        // C16. Soulbound (2.51.0: set aside at the very start of the death, so a graves plugin never sees it): the
        //      ruby sword isn't dropped, comes back in its own slot after respawning; ordinary items still drop.
        server.sendConsoleCommand("kill @e[type=minecraft:item]") // nothing left to pick up into the hotbar
        clearInventory(server, op, platform) // until really empty (a just-closed container can hand items back after a clear)
        server.sendConsoleCommand("give FakeOp minecraft:dirt 64") // takes the first free slot, so the sword lands after it
        val dirtDeadline = System.currentTimeMillis() + 10_000
        while (!conditional(op, "execute if items entity @s hotbar.* minecraft:dirt")) {
            if (System.currentTimeMillis() > dirtDeadline) throw AssertionError("[$platform] The dirt never arrived")
            Thread.sleep(250)
        }
        op.sendCommand("femitems give FakeOp livetest:ruby_sword")
        val swordItem = """*[minecraft:item_model="livetest:ruby_sword"]"""
        val swordDeadline = System.currentTimeMillis() + 10_000
        var swordSlot = -1
        while (swordSlot < 0) {
            swordSlot = (1..8).firstOrNull { conditional(op, "execute if items entity @s hotbar.$it $swordItem") } ?: -1
            if (swordSlot < 0 && System.currentTimeMillis() > swordDeadline) throw AssertionError("[$platform] The ruby sword never reached the hotbar after the dirt")
            if (swordSlot < 0) Thread.sleep(250)
        }
        server.sendConsoleCommand("give FakeOp minecraft:dirt 3")
        server.sendConsoleCommand("kill @e[type=minecraft:item]") // only this death's drops on the ground
        Thread.sleep(700)
        val deaths = op.deathCount()
        server.sendConsoleCommand("kill FakeOp")
        val deathDeadline = System.currentTimeMillis() + 10_000
        while (op.deathCount() == deaths && System.currentTimeMillis() < deathDeadline) Thread.sleep(50)
        assertTrue(op.deathCount() > deaths, "[$platform] FakeOp did not die")
        Thread.sleep(1500) // respawned (a dead player's commands are refused)
        // Given back once respawned (on Folia that can take a moment longer).
        val backDeadline = System.currentTimeMillis() + 10_000
        while (!conditional(op, "execute if items entity @s hotbar.$swordSlot $swordItem") && System.currentTimeMillis() < backDeadline) Thread.sleep(250)
        assertTrue(
            conditional(op, "execute if items entity @s hotbar.$swordSlot $swordItem"),
            "[$platform] The soulbound ruby sword didn't come back in its own slot " +
                "(anywhere in the inventory: ${conditional(op, "execute if items entity @s container.* $swordItem")})",
        )
        assertFalse(
            conditional(op, """execute if entity @e[type=minecraft:item,nbt={Item:{components:{"minecraft:item_model":"livetest:ruby_sword"}}}]"""),
            "[$platform] The soulbound ruby sword was dropped as well",
        )
        assertTrue(!conditional(op, "execute if items entity @s container.* minecraft:dirt"), "[$platform] Ordinary items should still drop")
        server.sendConsoleCommand("kill @e[type=minecraft:item]")

        // C16b. A custom item that comes back some other way (a graves plugin, /give) is brought up to date at once:
        //       a bare copy with only FemItems' id gets the ruby's look without being held or picked up.
        server.sendConsoleCommand("clear FakeOp minecraft:paper")
        Thread.sleep(700)
        server.sendConsoleCommand("""give FakeOp minecraft:paper[minecraft:custom_data={PublicBukkitValues:{"femitems:item":"livetest:ruby"}}]""")
        val staleDeadline = System.currentTimeMillis() + 5_000
        while (!conditional(op, """execute if items entity @s container.* minecraft:paper[minecraft:item_model="livetest:ruby"]""")) {
            if (System.currentTimeMillis() > staleDeadline) throw AssertionError("[$platform] A stale ruby given with /give wasn't brought up to date")
            Thread.sleep(250)
        }
        server.sendConsoleCommand("clear FakeOp minecraft:paper")
        Thread.sleep(700)

        // C17. A recipe using a custom item that isn't loaded is skipped and reported; the reload still succeeds.
        val configFile = server.pluginConfigFile()
        val configBeforeGhost = Files.readString(configFile)
        Files.writeString(
            configFile,
            configBeforeGhost.replaceFirst(
                "recipes:\n",
                "recipes:\n  ghost_recipe:\n    type: shapeless\n    ingredients: [livetest:ghost]\n    result: { material: STONE }\n",
            ),
        )
        mark = op.chatCount()
        val logBeforeGhost = server.readLog().length
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
        op.awaitChatContaining("[FemItems] 1 drop(s)/recipe(s) skipped: they use custom items that aren't loaded.", sinceIndex = mark)
        val ghostLog = server.readLog().substring(logBeforeGhost)
        assertTrue(
            ghostLog.contains("recipes.ghost_recipe skipped: Unknown custom item in recipes.ghost_recipe: livetest:ghost"),
            "[$platform] Expected the skipped recipe in the console:\n$ghostLog",
        )
        assertTrue(
            ghostLog.contains("Loaded 1 mob rules and 2 recipes."),
            "[$platform] The other drops and recipes should still load when one recipe is skipped:\n$ghostLog",
        )
        Files.writeString(configFile, configBeforeGhost)
        mark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
        op.selectHotbarSlot(0)

        // C18. Smithing upgrade (like diamond -> netherite): an enchanted netherite helmet plus a ruby, with no
        //      template, becomes the custom Forged Helmet and keeps its enchantment. Custom items can't be pushed
        //      through other upgrades: upgrading the Forged Helmet again (it is a netherite helmet too) or a vanilla
        //      netherite upgrade of the diamond-based ruby helmet gives no result.
        val setsFile = pack.resolve("sets.yml")
        Files.writeString(
            setsFile,
            """
            items:
              forged_helmet:
                name: "&6Forged Helmet"
                material: NETHERITE_HELMET
                texture: item/ruby_helmet
                equipment: ruby
                hide-attributes: true
                category: Forged   # only set pieces: the set is listed under Armor Sets
              masterwork_helmet:
                name: "&dMasterwork Helmet"
                material: NETHERITE_HELMET
                texture: item/ruby_helmet
                equipment: ruby
              tide_helmet:
                name: "&bTide Helmet"
                material: IRON_HELMET
                trim: { pattern: tide, material: lapis }
                glow: true
                prior-work: 2
              ruby_dagger:
                name: "&cRuby Dagger"
                material: DIAMOND_SWORD
                texture: item/ruby_sword
                repair-with: ruby   # only rubies repair it (not diamonds)
                category: Hunter Gear   # the Hunter set's weapon: shown at the end of the set's row (C21b)
              forged_boots:
                name: "&6Forged Boots"
                material: NETHERITE_BOOTS
                texture: item/ruby_helmet
                equipment: ruby
                category: Forged
              hunter_helmet:   # a boss-style set (C24), in a tab with its weapon (like Boss Loot)
                name: "&2Hunter Helmet"
                material: DIAMOND_HELMET
                category: Hunter Gear
              hunter_boots:
                name: "&2Hunter Boots"
                material: DIAMOND_BOOTS
                category: Hunter Gear
              relic_bow:
                name: "&5Relic Bow"
                material: BOW
                replaces:   # old plain copies (C24)
                  - { name: "&5Old Relic", lore: ["Found in a ruin."] }
            sets:
              forged:
                name: "&6Forged"
                pieces: [forged_helmet, forged_boots]
                effects: { regeneration: 1 }
                attributes: { max_health: 6 }
              hunter:
                name: "&2Hunter"
                pieces: [hunter_helmet, hunter_boots]
                immune-to: [poison, freezing]
                when-hit: { effect: slowness, level: 2, duration: 5 }
                heal-on-kill: 4
                with-weapon: { item: ruby_dagger, attributes: { attack_damage: 3 } }
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8,
        )
        val configBeforeSmithing = Files.readString(configFile)
        Files.writeString(
            configFile,
            configBeforeSmithing.replaceFirst(
                "recipes:\n",
                "recipes:\n  forged_helmet:\n    type: smithing\n    template: none\n    base: NETHERITE_HELMET\n" +
                    "    addition: livetest:ruby\n    result: { item: livetest:forged_helmet }\n" +
                    // A custom base (like Platinum -> Reinforced Platinum): the enchanted Forged Helmet is no
                    // exact copy of the template, so it must be matched by its custom id.
                    "  masterwork_helmet:\n    type: smithing\n    template: none\n    base: livetest:forged_helmet\n" +
                    "    addition: DIAMOND\n    result: { item: livetest:masterwork_helmet }\n",
            ),
        )
        mark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded. (1 mob rules, 4 recipes, 12 custom items)", sinceIndex = mark)
        server.sendConsoleCommand("clear FakeOp")
        op.sendCommand("tp @s 0.5 -60 0.5 0 0")
        op.sendCommand("setblock 3 -60 -2 minecraft:smithing_table")
        Thread.sleep(500)
        server.sendConsoleCommand("give FakeOp minecraft:netherite_helmet[minecraft:enchantments={\"minecraft:protection\":4}]")
        Thread.sleep(500)
        fun giveCustom(id: String) {
            val m = op.chatCount()
            op.sendCommand("femitems give FakeOp livetest:$id")
            op.awaitChatContaining("[FemItems] Gave 1x livetest:$id to FakeOp.", sinceIndex = m)
            Thread.sleep(500)
        }
        giveCustom("ruby") // hotbar 1
        fun containing(screen: OpenedScreen, slot: Int, text: String): (SlotUpdate) -> Boolean = { update ->
            update.containerId == screen.id && update.slot == slot && update.item?.dataComponentsPatch?.toString().orEmpty().contains(text)
        }
        screens = op.openedScreenCount()
        op.useItemOnBlock(3, -60, -2)
        val smithy = op.awaitScreenTitleContaining("upgrade", sinceIndex = screens)
        // Smithing screen: 0 template, 1 base, 2 addition, 3 result, 31-39 hotbar.
        var slotMark = op.slotUpdateCount()
        op.clickContainerSlot(smithy, 31) // hotbar 0: the enchanted netherite helmet
        op.clickContainerSlot(smithy, 1)
        op.clickContainerSlot(smithy, 32) // hotbar 1: the ruby
        op.clickContainerSlot(smithy, 2)
        val upgraded = op.awaitSlotUpdate("Forged Helmet in the smithing result slot", sinceIndex = slotMark, predicate = containing(smithy, 3, "livetest:forged_helmet"))
        assertTrue(
            Regex("(?<!stored_)enchantments").containsMatchIn(upgraded.item!!.dataComponentsPatch.toString()),
            "[$platform] The smithing upgrade lost the helmet's enchantment: ${upgraded.item}",
        )
        // hide-attributes: the client is told to hide the attribute lines (the lore lists the stats instead).
        assertTrue(
            upgraded.item!!.dataComponentsPatch!!.get(DataComponentTypes.TOOLTIP_DISPLAY)?.hiddenComponents().orEmpty().isNotEmpty(),
            "[$platform] hide-attributes did not hide the attribute tooltip: ${upgraded.item}",
        )
        slotMark = op.slotUpdateCount()
        op.clickContainerSlot(smithy, 3)  // take it
        op.clickContainerSlot(smithy, 33) // hotbar 2
        op.awaitSlotUpdate("Forged Helmet in the inventory", sinceIndex = slotMark, predicate = containing(smithy, 33, "livetest:forged_helmet"))
        fun assertNoSmithingResult(what: String, since: Int) {
            Thread.sleep(1500)
            val results = op.slotUpdatesSince(since).filter { it.containerId == smithy.id && it.slot == 3 && it.item != null }
            assertTrue(results.isEmpty(), "[$platform] $what gave a smithing result: $results")
        }
        // Ask the server where an item is (the earlier put-back clicks can leave gaps, and a full hotbar sends a give
        // to the main inventory): its smithing screen slot (hotbar 0-8 = 31-39, main inventory 9-35 = 4-30).
        fun smithyHotbarSlot(item: String): Int {
            repeat(20) {
                (0..35).firstOrNull { conditional(op, "execute if items entity @s container.$it $item") }?.let { return if (it < 9) 31 + it else it - 5 }
                Thread.sleep(250)
            }
            throw AssertionError("[$platform] $item never reached FakeOp's inventory: ${describeItems(op)}")
        }
        // The Forged Helmet again, with another ruby: no result.
        giveCustom("ruby") // hotbar 0
        slotMark = op.slotUpdateCount()
        op.clickContainerSlot(smithy, 33)
        op.clickContainerSlot(smithy, 1)
        op.clickContainerSlot(smithy, 31)
        op.clickContainerSlot(smithy, 2)
        op.awaitSlotUpdate("Forged Helmet in the base slot", sinceIndex = slotMark, predicate = containing(smithy, 1, "livetest:forged_helmet"))
        op.awaitSlotUpdate("ruby in the addition slot", sinceIndex = slotMark, predicate = containing(smithy, 2, "livetest:ruby"))
        assertNoSmithingResult("Upgrading the Forged Helmet again", slotMark)
        op.clickContainerSlot(smithy, 1)
        op.clickContainerSlot(smithy, 33) // back to hotbar 2
        op.clickContainerSlot(smithy, 2)
        op.clickContainerSlot(smithy, 31) // back to hotbar 0
        // Both have to be back before the next console give, or that item takes their slot and gets swapped around.
        smithyHotbarSlot("minecraft:netherite_helmet[minecraft:custom_data]")
        smithyHotbarSlot("""*[minecraft:custom_data~{PublicBukkitValues:{"femitems:item":"livetest:ruby"}}]""")
        // A vanilla netherite upgrade of the custom (diamond) ruby helmet: no result.
        // Ask the server where each given item went: a console give can run before the put-back clicks above, so
        // an item can land in a slot those clicks were about to fill (it used to be assumed: flaky on Paper).
        server.sendConsoleCommand("give FakeOp minecraft:netherite_upgrade_smithing_template")
        val templateSlot = smithyHotbarSlot("minecraft:netherite_upgrade_smithing_template")
        server.sendConsoleCommand("give FakeOp minecraft:netherite_ingot")
        val ingotSlot = smithyHotbarSlot("minecraft:netherite_ingot")
        giveCustom("ruby_helmet")
        val rubyHelmetSlot = smithyHotbarSlot("""minecraft:diamond_helmet[minecraft:custom_data~{PublicBukkitValues:{"femitems:item":"livetest:ruby_helmet"}}]""")
        slotMark = op.slotUpdateCount()
        op.clickContainerSlot(smithy, templateSlot)
        op.clickContainerSlot(smithy, 0)
        op.clickContainerSlot(smithy, rubyHelmetSlot)
        op.clickContainerSlot(smithy, 1)
        op.clickContainerSlot(smithy, ingotSlot)
        op.clickContainerSlot(smithy, 2)
        op.awaitSlotUpdate("ruby helmet in the base slot", sinceIndex = slotMark, predicate = containing(smithy, 1, "livetest:ruby_helmet"))
        assertNoSmithingResult("A vanilla netherite upgrade of a custom diamond helmet", slotMark)
        op.clickContainerSlot(smithy, 0)
        op.clickContainerSlot(smithy, templateSlot) // template back where it was
        op.clickContainerSlot(smithy, 1)
        op.clickContainerSlot(smithy, rubyHelmetSlot) // ruby helmet back
        op.clickContainerSlot(smithy, 2)
        op.clickContainerSlot(smithy, ingotSlot) // netherite ingot back
        // Custom base: the enchanted Forged Helmet + a diamond becomes the Masterwork Helmet, still enchanted;
        // a plain netherite helmet + a diamond gives nothing.
        // Wait for each put-back to land before the next console give: a give that came first took the slot, and the
        // put-back click then picked that item up onto the cursor, so it never showed up in the inventory.
        smithyHotbarSlot("minecraft:netherite_ingot")
        server.sendConsoleCommand("give FakeOp minecraft:diamond 2")
        val diamondsSlot = smithyHotbarSlot("minecraft:diamond")
        val forgedSlot = smithyHotbarSlot("minecraft:netherite_helmet[minecraft:custom_data]")
        slotMark = op.slotUpdateCount()
        op.clickContainerSlot(smithy, forgedSlot) // the enchanted Forged Helmet
        op.clickContainerSlot(smithy, 1)
        op.clickContainerSlot(smithy, diamondsSlot)
        op.clickContainerSlot(smithy, 2)
        val masterwork = op.awaitSlotUpdate("Masterwork Helmet in the smithing result slot", sinceIndex = slotMark, predicate = containing(smithy, 3, "livetest:masterwork_helmet"))
        assertTrue(
            Regex("(?<!stored_)enchantments").containsMatchIn(masterwork.item!!.dataComponentsPatch.toString()),
            "[$platform] The custom-base smithing upgrade lost the helmet's enchantment: ${masterwork.item}",
        )
        op.clickContainerSlot(smithy, 1)
        op.clickContainerSlot(smithy, forgedSlot) // Forged Helmet back; the diamonds stay in the addition slot
        smithyHotbarSlot("minecraft:netherite_helmet[minecraft:custom_data]")
        server.sendConsoleCommand("give FakeOp minecraft:netherite_helmet")
        val plainHelmetSlot = smithyHotbarSlot("minecraft:netherite_helmet[!minecraft:custom_data]")
        slotMark = op.slotUpdateCount()
        op.clickContainerSlot(smithy, plainHelmetSlot)
        op.clickContainerSlot(smithy, 1)
        op.awaitSlotUpdate("plain netherite helmet in the base slot", sinceIndex = slotMark) { it.containerId == smithy.id && it.slot == 1 && it.item != null }
        assertNoSmithingResult("A plain netherite helmet in the custom-base recipe", slotMark)
        op.closeContainer(smithy)

        // C19. Set bonus: wearing both Forged pieces gives +3 hearts and Regeneration I and says so in the action
        //      bar; a cleared effect comes back; a reload's new numbers apply; taking a piece off ends it all.
        clearInventory(server, op, platform) // until really empty (a just-closed container can hand items back after a clear)
        // Put on like a player: right-click the piece in hand (Folia has no /item command).
        fun wear(id: String) {
            giveCustom(id) // hotbar 0
            op.selectHotbarSlot(0)
            Thread.sleep(300)
            op.useHeldItem()
            Thread.sleep(500)
        }
        val regeneration: (String) -> Boolean = { it.uppercase().contains("REGENERATION") && it.endsWith(":0") }
        op.awaitOwnAttribute("minecraft:max_health", 20.0)
        mark = op.chatCount()
        val equipSoundMark = guest.soundCount()
        wear("forged_helmet")
        // The ruby equipment has a caption, so putting it on plays the pack's own captioned event.
        guest.awaitSoundContaining("livetest:item.armor.equip.ruby", sinceIndex = equipSoundMark) // FakeGuest stands 7 blocks away
        Thread.sleep(500)
        op.assertNoChatContaining("Set bonus", sinceIndex = mark)
        op.awaitOwnAttribute("minecraft:max_health", 20.0)
        val effectMark = op.effectCount()
        wear("forged_boots")
        op.awaitChatContaining("Set bonus active: Forged", sinceIndex = mark)
        op.awaitOwnAttribute("minecraft:max_health", 26.0)
        op.awaitEffect("Regeneration I from the full set", sinceIndex = effectMark, predicate = regeneration)
        val reapplyMark = op.effectCount()
        server.sendConsoleCommand("effect clear FakeOp minecraft:regeneration")
        op.awaitEffect("Regeneration I back after it was cleared", sinceIndex = reapplyMark, predicate = regeneration)
        Files.writeString(setsFile, Files.readString(setsFile).replace("max_health: 6", "max_health: 8"))
        mark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
        op.awaitOwnAttribute("minecraft:max_health", 28.0)
        mark = op.chatCount()
        val removedMark = op.removedEffectCount()
        server.sendConsoleCommand("clear FakeOp minecraft:netherite_boots")
        op.awaitChatContaining("Set bonus lost: Forged", sinceIndex = mark)
        op.awaitOwnAttribute("minecraft:max_health", 20.0)
        op.awaitEffectRemoved("Regeneration removed with the set", sinceIndex = removedMark) { it.uppercase().contains("REGENERATION") }

        // C20. repair-with: the Ruby Dagger (a diamond sword underneath, `repair-with: ruby`) is repaired by rubies in
        //      an anvil, not by diamonds, and not by combining it with a plain diamond sword.
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        var invMark = op.slotUpdateCount()
        op.sendCommand("femitems give FakeOp livetest:ruby_dagger") // hotbar 0
        op.awaitSlotUpdate("Ruby Dagger in hotbar 0", sinceIndex = invMark) { it.containerId == 0 && it.slot == 36 && it.item != null }
        op.selectHotbarSlot(0)
        val daggerPig = summonPig()
        op.sendCommand("tp @s 0.5 -60 0.5 0 0") // facing the pig, in reach
        Thread.sleep(500)
        invMark = op.slotUpdateCount()
        repeat(3) { // each hit wears the dagger down by 1
            op.attack(daggerPig)
            Thread.sleep(700)
        }
        op.awaitSlotUpdate("worn Ruby Dagger in hotbar 0", sinceIndex = invMark) { update ->
            update.containerId == 0 && update.slot == 36 && update.item?.dataComponentsPatch?.toString().orEmpty().contains("minecraft:damage")
        }
        // One at a time, so each lands in the next free hotbar slot (1, 2, 3).
        for ((slot, give) in listOf(37 to "femitems give FakeOp livetest:ruby 2", 38 to "give FakeOp minecraft:diamond", 39 to "give FakeOp minecraft:diamond_sword")) {
            invMark = op.slotUpdateCount()
            op.sendCommand(give)
            op.awaitSlotUpdate("'$give' in inventory slot $slot", sinceIndex = invMark) { it.containerId == 0 && it.slot == slot && it.item != null }
        }
        op.sendCommand("setblock 3 -60 -2 minecraft:anvil")
        Thread.sleep(500)
        screens = op.openedScreenCount()
        op.useItemOnBlock(3, -60, -2)
        val anvil = op.awaitScreenTitleContaining("repair", sinceIndex = screens)
        // Anvil screen: 0 left, 1 right, 2 result, 30-38 hotbar.
        // The fake client never sends the anvil's name box, which vanilla reads as "remove the custom name": the left
        // item alone already shows a rename result. So check where the result slot ends up, not every update.
        fun assertNoAnvilResult(what: String, since: Int) {
            Thread.sleep(1500)
            val last = op.slotUpdatesSince(since).lastOrNull { it.containerId == anvil.id && it.slot == 2 }
            assertTrue(last == null || last.item == null, "[$platform] $what gave an anvil result: $last")
        }
        op.clickContainerSlot(anvil, 30) // the worn Ruby Dagger
        op.clickContainerSlot(anvil, 0)
        op.typeAnvilName("Ruby Dagger") // what a real client puts in the name box: no rename
        Thread.sleep(300)
        var anvilMark = op.slotUpdateCount()
        op.clickContainerSlot(anvil, 32) // a diamond: the sword's material repair item, but not its repair-with
        op.clickContainerSlot(anvil, 1)
        assertNoAnvilResult("Repairing the Ruby Dagger with a diamond", anvilMark)
        op.clickContainerSlot(anvil, 1)
        op.clickContainerSlot(anvil, 32)
        anvilMark = op.slotUpdateCount()
        op.clickContainerSlot(anvil, 33) // a plain diamond sword
        op.clickContainerSlot(anvil, 1)
        assertNoAnvilResult("Combining the Ruby Dagger with a plain diamond sword", anvilMark)
        op.clickContainerSlot(anvil, 1)
        op.clickContainerSlot(anvil, 33)
        anvilMark = op.slotUpdateCount()
        op.clickContainerSlot(anvil, 31) // the rubies
        op.clickContainerSlot(anvil, 1)
        val repaired = op.awaitSlotUpdate("repaired Ruby Dagger in the anvil result", sinceIndex = anvilMark) { update ->
            update.containerId == anvil.id && update.slot == 2 && update.item?.dataComponentsPatch?.toString().orEmpty().contains("livetest:ruby_dagger")
        }
        assertTrue(
            !repaired.item!!.dataComponentsPatch.toString().contains("minecraft:damage"),
            "[$platform] One ruby should fully repair the lightly worn dagger: ${repaired.item}",
        )
        op.closeContainer(anvil)

        // C21. An item without a texture keeps the vanilla iron helmet icon (no item_model of its own) and comes
        //      with its fixed trim and the enchantment glow.
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        invMark = op.slotUpdateCount()
        op.sendCommand("femitems give FakeOp livetest:tide_helmet")
        val tide = op.awaitSlotUpdate("Tide Helmet in the inventory", sinceIndex = invMark) { update ->
            update.containerId == 0 && update.item?.dataComponentsPatch?.toString().orEmpty().contains("livetest:tide_helmet")
        }
        val tidePatch = tide.item!!.dataComponentsPatch.toString()
        assertTrue("minecraft:trim" in tidePatch, "[$platform] The Tide Helmet has no trim: $tidePatch")
        assertTrue("minecraft:enchantment_glint_override" in tidePatch, "[$platform] The Tide Helmet has no glow: $tidePatch")
        assertTrue("minecraft:item_model" !in tidePatch, "[$platform] The Tide Helmet should keep the vanilla icon: $tidePatch")
        // C21b. /femitems gui: the main menu has a gray pane border; sets with no category of their own are under one
        //       "Armor Sets" entry, one icon each. A set's icon opens its page: the armour in a column (helmet 11,
        //       chestplate 20, leggings 29, boots 38), its weapon beside the chestplate (21), the bonus (24) and a
        //       "Take the whole set" button (33).
        var setScreens = op.openedScreenCount()
        var setSlots = op.slotUpdateCount()
        op.sendCommand("femitems gui")
        val setHome = op.awaitScreenTitleContaining("Custom items", sinceIndex = setScreens)
        val setsEntry = op.awaitSlotUpdate("the Armor Sets entry", sinceIndex = setSlots) { update ->
            update.containerId == setHome.id && update.item?.dataComponentsPatch?.toString().orEmpty().contains("Armor Sets")
        }
        op.awaitSlotUpdate("a gray pane in the border", sinceIndex = setSlots) { update ->
            update.containerId == setHome.id && update.slot == 0 && update.item != null
        }
        setScreens = op.openedScreenCount()
        setSlots = op.slotUpdateCount()
        op.clickContainerSlot(setHome, setsEntry.slot)
        val setsMenu = op.awaitScreenTitleContaining("Armor Sets", sinceIndex = setScreens)
        val forgedIcon = op.awaitSlotUpdate("the Forged set icon", sinceIndex = setSlots) { update ->
            val text = update.item?.dataComponentsPatch?.toString().orEmpty()
            update.containerId == setsMenu.id && update.slot / 9 == 1 && text.contains("Full set bonus") && text.contains("Forged")
        }
        fun openSetPage(menu: OpenedScreen, slot: Int, title: String): Pair<OpenedScreen, Int> {
            val screensMark = op.openedScreenCount()
            val slotsMark = op.slotUpdateCount()
            op.clickContainerSlot(menu, slot)
            return op.awaitScreenTitleContaining(title, sinceIndex = screensMark) to slotsMark
        }
        fun pageSlot(page: OpenedScreen, since: Int, slot: Int, text: String) = op.awaitSlotUpdate("set page slot $slot with $text", sinceIndex = since) { update ->
            update.containerId == page.id && update.slot == slot && update.item?.dataComponentsPatch?.toString().orEmpty().contains(text)
        }
        val (forgedPage, forgedMark) = openSetPage(setsMenu, forgedIcon.slot, "Forged")
        pageSlot(forgedPage, forgedMark, 11, "livetest:forged_helmet")
        pageSlot(forgedPage, forgedMark, 38, "livetest:forged_boots")
        pageSlot(forgedPage, forgedMark, 24, "Full set bonus")
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        mark = op.chatCount()
        op.clickContainerSlot(forgedPage, 33) // Take the whole set
        op.awaitChatContaining("[FemItems] Gave 1x livetest:forged_helmet to FakeOp.", sinceIndex = mark)
        op.awaitChatContaining("[FemItems] Gave 1x livetest:forged_boots to FakeOp.", sinceIndex = mark)
        // Back leads to the Armor Sets page it came from.
        setScreens = op.openedScreenCount()
        op.clickContainerSlot(forgedPage, 45)
        val setsAgain = op.awaitScreenTitleContaining("Armor Sets", sinceIndex = setScreens)
        // A set in a tab with its weapon (like Boss Loot): one set icon, nothing else listed (the weapon is on
        // the set's page, beside the chestplate).
        setScreens = op.openedScreenCount()
        setSlots = op.slotUpdateCount()
        op.clickContainerSlot(setsAgain, 45) // back to the categories
        val setHomeAgain = op.awaitScreenTitleContaining("Custom items", sinceIndex = setScreens)
        val hunterEntry = op.awaitSlotUpdate("the Hunter Gear entry", sinceIndex = setSlots) { update ->
            update.containerId == setHomeAgain.id && update.item?.dataComponentsPatch?.toString().orEmpty().contains("Hunter Gear")
        }
        setScreens = op.openedScreenCount()
        setSlots = op.slotUpdateCount()
        op.clickContainerSlot(setHomeAgain, hunterEntry.slot)
        val hunterTab = op.awaitScreenTitleContaining("Hunter Gear", sinceIndex = setScreens)
        // One set icon, centred on row 1 (slot 13).
        op.awaitSlotUpdate("the Hunter set icon", sinceIndex = setSlots) { update ->
            update.containerId == hunterTab.id && update.slot == 13 && update.item?.dataComponentsPatch?.toString().orEmpty().contains("Full set bonus")
        }
        Thread.sleep(500)
        assertTrue(
            op.slotUpdatesSince(setSlots).none { it.containerId == hunterTab.id && it.slot / 9 in 1..4 && it.slot % 9 in 1..7 && it.slot != 13 && it.item != null },
            "[$platform] The Hunter Gear tab listed the set's pieces or weapon again next to its icon",
        )
        val (hunterPage, hunterMark) = openSetPage(hunterTab, 13, "Hunter")
        pageSlot(hunterPage, hunterMark, 11, "livetest:hunter_helmet")
        pageSlot(hunterPage, hunterMark, 38, "livetest:hunter_boots")
        pageSlot(hunterPage, hunterMark, 21, "livetest:ruby_dagger")
        op.closeContainer(hunterPage)

        // prior-work: 2 = as if anvilled twice: repair cost 3.
        assertTrue(Regex("""repair_cost\), value=3\b""").containsMatchIn(tidePatch), "[$platform] prior-work: 2 should give repair cost 3: $tidePatch")

        // C22. Drops for ordinary mobs (a rule without entity-tag) and their farm safeguards: a plain pig gives a
        //      diamond only when a player really fought it, and at most once an hour (max-per-hour: 1).
        val configBeforeVanillaDrops = Files.readString(configFile)
        assertTrue("mobs:\n" in configBeforeVanillaDrops, "[$platform] The test config has no mobs section")
        Files.writeString(
            configFile,
            configBeforeVanillaDrops.replaceFirst(
                "mobs:\n",
                "mobs:\n  plain_pig:\n    entity: PIG\n    max-per-hour: 1\n    drops:\n      - { material: DIAMOND, chance: 1.0 }\n",
            ),
        )
        mark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded. (2 mob rules,", sinceIndex = mark)
        op.sendCommand("tp @s 0.5 -60 0.5 0 0")
        fun spawnPlainPig(): Int {
            op.sendCommand("kill @e[type=minecraft:pig,distance=..20]")
            val spawnMark = op.spawnedEntityCount()
            op.sendCommand("summon minecraft:pig 0.5 -60 2.0 {NoAI:1b,Silent:1b}")
            return op.awaitSpawnedEntity("PIG", sinceIndex = spawnMark).id.also { Thread.sleep(500) }
        }
        fun diamondDropped(): Boolean {
            Thread.sleep(700)
            op.sendCommand("tp @e[type=minecraft:item,distance=..10] @s") // drops scatter; bring them in
            Thread.sleep(1200)
            return conditional(op, "execute if items entity @s container.* minecraft:diamond")
        }
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        // a) Killed by a command, not a player: nothing.
        spawnPlainPig()
        op.sendCommand("kill @e[type=minecraft:pig,distance=..10]")
        assertTrue(!diamondDropped(), "[$platform] A pig killed by a command gave the bonus drop")
        // b) Hurt almost to death by something else (like a farm's fall), finished by the player: nothing.
        server.sendConsoleCommand("clear FakeOp") // the first pig's porkchops would take hotbar 0
        Thread.sleep(500)
        invMark = op.slotUpdateCount()
        server.sendConsoleCommand("give FakeOp minecraft:netherite_sword") // hotbar 0
        op.awaitSlotUpdate("netherite sword in hotbar 0", sinceIndex = invMark) { it.containerId == 0 && it.slot == 36 && it.item != null }
        op.selectHotbarSlot(0)
        Thread.sleep(700)
        var plainPig = spawnPlainPig()
        op.sendCommand("damage @e[type=minecraft:pig,limit=1,sort=nearest] 9 minecraft:generic")
        Thread.sleep(700)
        op.attack(plainPig)
        assertTrue(!diamondDropped(), "[$platform] A pig the player only finished off gave the bonus drop")
        // c) A real fight (the player deals all the damage): the diamond drops.
        plainPig = spawnPlainPig()
        op.attack(plainPig)
        Thread.sleep(800)
        op.attack(plainPig)
        assertTrue(diamondDropped(), "[$platform] A pig the player fought did not give the bonus drop")
        // d) max-per-hour: 1, so the next real fight gives no bonus drop. The limit only holds back the rule's own
        //    drops: the pig's vanilla drops (porkchops, with Looting III on the sword) still drop.
        server.sendConsoleCommand("clear FakeOp minecraft:diamond")
        server.sendConsoleCommand("clear FakeOp minecraft:porkchop")
        server.sendConsoleCommand("clear FakeOp minecraft:cooked_porkchop")
        server.sendConsoleCommand("clear FakeOp minecraft:netherite_sword")
        Thread.sleep(300)
        invMark = op.slotUpdateCount()
        server.sendConsoleCommand("give FakeOp minecraft:netherite_sword[minecraft:enchantments={looting:3}]") // hotbar 0 again
        op.awaitSlotUpdate("Looting sword in hotbar 0", sinceIndex = invMark) { it.containerId == 0 && it.slot == 36 && it.item != null }
        op.selectHotbarSlot(1)
        op.selectHotbarSlot(0)
        Thread.sleep(700)
        plainPig = spawnPlainPig()
        op.attack(plainPig)
        Thread.sleep(800)
        op.attack(plainPig)
        assertTrue(!diamondDropped(), "[$platform] max-per-hour: 1 still gave a second bonus drop within the hour")
        assertTrue(
            conditional(op, "execute if items entity @s container.* minecraft:porkchop"),
            "[$platform] The hourly limit also held back the pig's vanilla (Looting) drops",
        )

        // C23. A FemItems recipe that wants a plain item doesn't take a custom item made of it: paper -> nether star
        //      works with paper, not with a ruby (paper underneath).
        Files.writeString(
            configFile,
            configBeforeVanillaDrops.replaceFirst(
                "recipes:\n",
                "recipes:\n  paper_star:\n    type: shapeless\n    ingredients: [PAPER]\n    result: { material: NETHER_STAR }\n",
            ),
        )
        mark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
        server.sendConsoleCommand("clear FakeOp")
        Thread.sleep(500)
        for ((slot, give) in listOf(36 to "femitems give FakeOp livetest:ruby", 37 to "give FakeOp minecraft:paper")) {
            invMark = op.slotUpdateCount()
            op.sendCommand(give)
            op.awaitSlotUpdate("'$give' in inventory slot $slot", sinceIndex = invMark) { it.containerId == 0 && it.slot == slot && it.item != null }
        }
        op.sendCommand("setblock 1 -60 -2 minecraft:crafting_table")
        Thread.sleep(500)
        screens = op.openedScreenCount()
        op.useItemOnBlock(1, -60, -2)
        val craftTable = op.awaitScreenTitleContaining("crafting", sinceIndex = screens)
        // Crafting table: 0 result, 1-9 grid, 37-45 hotbar.
        var craftMark = op.slotUpdateCount()
        op.clickContainerSlot(craftTable, 37) // the ruby
        op.clickContainerSlot(craftTable, 1)
        Thread.sleep(1500)
        val rubyResult = op.slotUpdatesSince(craftMark).lastOrNull { it.containerId == craftTable.id && it.slot == 0 }
        assertTrue(rubyResult?.item == null, "[$platform] A ruby crafted the paper recipe: $rubyResult")
        op.clickContainerSlot(craftTable, 1)
        op.clickContainerSlot(craftTable, 37) // ruby back
        craftMark = op.slotUpdateCount()
        op.clickContainerSlot(craftTable, 38) // plain paper
        op.clickContainerSlot(craftTable, 1)
        op.awaitSlotUpdate("nether star from plain paper", sinceIndex = craftMark) { update ->
            update.containerId == craftTable.id && update.slot == 0 && update.item != null
        }
        op.closeContainer(craftTable)
        Files.writeString(configFile, configBeforeVanillaDrops)

        // C24. Boss-style set extras (the Hunter test set): with both pieces on, Poison and freeze damage don't land,
        //      a player hitting the wearer gets Slowness II, a kill heals 2 hearts in one go, and holding the Ruby
        //      Dagger adds 3 attack damage. Plus `replaces:`: an old plain bow with the right name and lore becomes
        //      the custom Relic Bow; one with only the name (an anvil rename) stays plain.
        mark = op.chatCount()
        op.sendCommand("femitems reload") // back to the config without the paper recipe
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
        server.sendConsoleCommand("clear FakeOp")
        server.sendConsoleCommand("effect clear FakeOp") // the start's Resistance would hide the damage checks
        server.sendConsoleCommand("gamemode survival FakeOp")
        op.sendCommand("tp @s 0.5 -60 0.5 0 0")
        Thread.sleep(700)
        fun health(): Float = op.lastHealth() ?: 20f
        // Without the set, freeze damage hurts.
        var hMark = op.healthCount()
        var before = health()
        server.sendConsoleCommand("damage FakeOp 2 minecraft:freeze")
        op.awaitHealth("freeze damage without the set", sinceIndex = hMark) { it <= before - 1.9f }
        mark = op.chatCount()
        wear("hunter_helmet")
        wear("hunter_boots")
        op.awaitChatContaining("Set bonus active: Hunter", sinceIndex = mark)
        // immune-to: poison never lands, freeze damage does nothing.
        val poisonMark = op.effectCount()
        server.sendConsoleCommand("effect give FakeOp minecraft:poison 10 0")
        hMark = op.healthCount()
        before = health()
        server.sendConsoleCommand("damage FakeOp 2 minecraft:freeze")
        Thread.sleep(1500)
        assertTrue(op.effectsSince(poisonMark).none { it.uppercase().contains("POISON") }, "[$platform] Poison landed despite immune-to: ${op.effectsSince(poisonMark)}")
        assertTrue(op.healthSince(hMark).none { it < before - 0.5f }, "[$platform] Freeze damage landed despite immune-to: freezing: ${op.healthSince(hMark)}")
        // with-weapon: +3 attack damage only while the Ruby Dagger is held (a diamond sword: 1 + 6). The client is never
        // sent attack_damage, so it is measured like a player would: hit a 100 HP pig and see how much it loses.
        fun hitDamage(): Float {
            op.sendCommand("kill @e[type=minecraft:pig,distance=..10]")
            val spawnMark = op.spawnedEntityCount()
            op.sendCommand("""summon minecraft:pig 0.5 -60 2.5 {NoAI:1b,Silent:1b,Health:100f,attributes:[{id:"minecraft:max_health",base:100}]}""")
            val target = op.awaitSpawnedEntity("PIG", sinceIndex = spawnMark)
            Thread.sleep(1500) // a full attack charge
            val hitMark = op.entityHealthCount()
            op.attack(target.id)
            return 100f - op.awaitEntityHealth(target.id, sinceIndex = hitMark) { it < 100f }.health
        }
        giveCustom("ruby_dagger") // hotbar 0 (both pieces are worn)
        op.selectHotbarSlot(0)
        assertEquals(10f, hitDamage(), "[$platform] The Ruby Dagger with the Hunter set should hit for 7 + 3")
        op.selectHotbarSlot(1)
        assertEquals(1f, hitDamage(), "[$platform] The weapon bonus stayed after switching to an empty hand")
        op.selectHotbarSlot(0)
        assertEquals(10f, hitDamage(), "[$platform] The weapon bonus did not come back with the dagger in hand")
        op.sendCommand("kill @e[type=minecraft:pig,distance=..10]")
        // when-hit with item-effects.affect-players off (the default): FakeGuest's punch lands, but no Slowness.
        op.sendCommand("tp FakeGuest 0.5 -60 2.0 180 0")
        Thread.sleep(1000)
        var guestEffects = guest.effectCount()
        hMark = op.healthCount()
        before = health()
        guest.attack(op.entityId())
        op.awaitHealth("FakeGuest's punch", sinceIndex = hMark) { it < before }
        Thread.sleep(1500)
        assertTrue(
            guest.effectsSince(guestEffects).none { it.uppercase().contains("SLOWNESS") },
            "[$platform] when-hit slowed a player although item-effects.affect-players is off: ${guest.effectsSince(guestEffects)}",
        )
        // With affect-players: true, FakeGuest punches FakeOp and gets Slowness II back.
        Files.writeString(configFile, configBeforeVanillaDrops + "\nitem-effects:\n  affect-players: true\n")
        mark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
        Thread.sleep(700)
        guestEffects = guest.effectCount()
        guest.attack(op.entityId())
        guest.awaitEffect("Slowness II from hitting the Hunter set", sinceIndex = guestEffects) { it.uppercase().contains("SLOWNESS") && it.endsWith(":1") }
        Files.writeString(configFile, configBeforeVanillaDrops)
        op.sendCommand("tp FakeGuest -6.5 -60 0.5")
        // heal-on-kill: 4 health back in one go (natural regeneration only ever adds a little at a time).
        hMark = op.healthCount()
        server.sendConsoleCommand("damage FakeOp 10 minecraft:out_of_world")
        op.awaitHealth("health after 10 damage", sinceIndex = hMark) { it <= 11f }
        op.sendCommand("kill @e[type=minecraft:pig,distance=..20]")
        val pigMark = op.spawnedEntityCount()
        op.sendCommand("summon minecraft:pig 0.5 -60 2.0 {NoAI:1b,Silent:1b,Health:1f}")
        val weakPig = op.awaitSpawnedEntity("PIG", sinceIndex = pigMark).id
        Thread.sleep(700)
        hMark = op.healthCount()
        op.attack(weakPig)
        val healDeadline = System.currentTimeMillis() + 3000
        fun biggestGain(): Float = op.healthSince(hMark - 1).zipWithNext { a, b -> b - a }.maxOrNull() ?: 0f
        while (biggestGain() < 3.9f && System.currentTimeMillis() < healDeadline) Thread.sleep(100)
        assertTrue(biggestGain() >= 3.9f, "[$platform] heal-on-kill: 4 did not heal 4 at once: ${op.healthSince(hMark - 1)}")
        // replaces: hotbar 1 gets the old look, hotbar 2 a name-only copy. Since 2.51.0 the old look turns into the
        // Relic Bow as it arrives (any slot change), not only when held; the name-only copy stays a plain bow.
        op.sendCommand("kill @e[type=minecraft:item,distance=..10]")
        server.sendConsoleCommand("clear FakeOp minecraft:porkchop") // the pig's drop would take hotbar 1
        Thread.sleep(700)
        val replaceMark = op.slotUpdateCount()
        for ((slot, components) in listOf(
            37 to """custom_name={text:"Old Relic",color:"dark_purple"},lore=["Found in a ruin."]""",
            38 to """custom_name={text:"Old Relic",color:"dark_purple"}""",
        )) {
            invMark = op.slotUpdateCount()
            server.sendConsoleCommand("give FakeOp minecraft:bow[$components]")
            op.awaitSlotUpdate("old bow in slot $slot", sinceIndex = invMark) { it.containerId == 0 && it.slot == slot && it.item != null }
        }
        op.selectHotbarSlot(1)
        op.awaitSlotUpdate("the old bow turned into the Relic Bow", sinceIndex = replaceMark) { update ->
            update.containerId == 0 && update.slot == 37 && update.item?.dataComponentsPatch?.toString().orEmpty().contains("livetest:relic_bow")
        }
        op.selectHotbarSlot(2)
        Thread.sleep(1000)
        assertTrue(
            !conditional(op, "execute if items entity @s hotbar.2 minecraft:bow[minecraft:custom_data]"),
            "[$platform] A bow with only the old name (no lore) was turned into the custom item",
        )
        // Taking a piece off ends the extras: the dagger is back to a plain diamond sword's damage.
        mark = op.chatCount()
        server.sendConsoleCommand("clear FakeOp minecraft:diamond_boots")
        op.awaitChatContaining("Set bonus lost: Hunter", sinceIndex = mark)
        op.selectHotbarSlot(0)
        assertEquals(7f, hitDamage(), "[$platform] The weapon bonus stayed after the set came off")

        server.sendConsoleCommand("clear FakeOp")
        Files.delete(setsFile)

        // C25. blocked-loot: vanilla items are taken out of structure-chest loot (filled when a player opens the
        //      chest) and out of creeper drops. The bonus chest always has an axe and a pickaxe; axes are blocked.
        Files.writeString(configFile, configBeforeSmithing + "\nblocked-loot: [STONE_AXE, WOODEN_AXE, GUNPOWDER]\n")
        mark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
        op.sendCommand("setblock 3 -60 -2 minecraft:air")
        op.sendCommand("""setblock 3 -60 -2 minecraft:chest{LootTable:"minecraft:chests/spawn_bonus_chest"}""")
        Thread.sleep(500)
        val lootScreens = op.openedScreenCount()
        op.useItemOnBlock(3, -60, -2)
        val lootChest = op.awaitScreenTitleContaining("", sinceIndex = lootScreens)
        Thread.sleep(500)
        assertTrue(
            conditional(op, "execute if items block 3 -60 -2 container.* minecraft:stone_pickaxe") ||
                conditional(op, "execute if items block 3 -60 -2 container.* minecraft:wooden_pickaxe"),
            "[$platform] The bonus chest's loot was not generated (no pickaxe)",
        )
        for (axe in listOf("stone_axe", "wooden_axe")) {
            assertFalse(conditional(op, "execute if items block 3 -60 -2 container.* minecraft:$axe"), "[$platform] blocked-loot let a $axe into chest loot")
        }
        op.closeContainer(lootChest)
        op.sendCommand("setblock 3 -60 -2 minecraft:air")
        op.sendCommand("kill @e[type=minecraft:item,distance=..10]")
        repeat(6) { op.sendCommand("summon minecraft:creeper ~ ~ ~3 {NoAI:1b,Silent:1b}") }
        Thread.sleep(500)
        op.sendCommand("kill @e[type=minecraft:creeper]")
        Thread.sleep(1500)
        assertFalse(
            conditional(op, """execute if entity @e[type=minecraft:item,nbt={Item:{id:"minecraft:gunpowder"}}]"""),
            "[$platform] blocked-loot let a creeper drop gunpowder",
        )
        op.sendCommand("kill @e[type=minecraft:item,distance=..10]")

        // C26. model-file: a Blockbench "Java Block/Item" export in models/ becomes the item's model. The built pack
        //      carries the model with its texture copied and re-pointed, and the item gets its own item_model.
        Files.writeString(configFile, configBeforeSmithing)
        val modelsFile = pack.resolve("models.yml")
        Files.writeString(modelsFile, "items:\n  ruby_staff:\n    name: \"&cRuby Staff\"\n    material: STICK\n    model-file: staffs/ruby_staff\n")
        Files.createDirectories(pack.resolve("models/staffs"))
        Files.writeString(
            pack.resolve("models/staffs/ruby_staff.json"),
            """{"credit":"Made with Blockbench","textures":{"0":"Ruby Staff Tex","particle":"minecraft:block/redstone_block"},""" +
                """"elements":[{"from":[7,0,7],"to":[9,16,9],"faces":{"north":{"uv":[0,0,2,16],"texture":"#0"}}}],""" +
                """"display":{"head":{"scale":[1.5,1.5,1.5]}}}""",
        )
        writePng(pack.resolve("models/staffs/Ruby Staff Tex.png"), 16, 16, 0xC0102A)
        mark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
        val staffPackFiles = java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(Files.readAllBytes(builtPack))).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to String(zip.readAllBytes(), StandardCharsets.UTF_8) }
        }
        assertTrue("assets/livetest/textures/block/models/ruby_staff/ruby_staff_tex.png" in staffPackFiles, "[$platform] The model's texture is not in the pack: ${staffPackFiles.keys}")
        val staffModel = staffPackFiles["assets/livetest/models/item/ruby_staff.json"].orEmpty()
        assertTrue(
            staffModel.contains("\"livetest:block/models/ruby_staff/ruby_staff_tex\"") && staffModel.contains("\"elements\"") && staffModel.contains("\"display\""),
            "[$platform] The Blockbench model was not put in the pack as expected: $staffModel",
        )
        assertTrue("assets/livetest/items/ruby_staff.json" in staffPackFiles, "[$platform] The staff has no item model definition")
        mark = op.chatCount()
        op.sendCommand("femitems give FakeOp livetest:ruby_staff")
        Thread.sleep(700)
        assertTrue(
            conditional(op, """execute if items entity @s container.* minecraft:stick[minecraft:item_model="livetest:ruby_staff"]"""),
            "[$platform] The Ruby Staff did not get its own item_model",
        )
        server.sendConsoleCommand("clear FakeOp minecraft:stick")
        Files.delete(modelsFile)

        // C27. 2.38.0 options: a boss trophy (first-kill-chance: sure the first time, then its chance of 0), placed on
        //      a block as a decoration and hit to take it back; an apple's consume-effects; an ability's particle and
        //      sound; a bow's on-hit carried by its arrow.
        val extrasFile = pack.resolve("extras.yml")
        Files.writeString(
            extrasFile,
            """
            items:
              trophy:
                name: "Test Trophy"
                material: PAPER
                texture: item/ruby
                placeable: true
              sun_apple:
                name: "Sun Apple"
                material: GOLDEN_APPLE
                texture: item/ruby
                consume-effects:
                  absorption: { level: 3, duration: 30 }
              war_blade:
                material: IRON_SWORD
                texture: item/ruby
                ability: { type: effect, effect: strength, duration: 3, cooldown: 1, particle: crit, particles: 60, sound: entity.ravager.roar }
                aura: { particle: end_rod, particles: 3, every: 0.5 }
                held-scale: 1.25
              thorn_bow:
                material: BOW
                texture: item/ruby
                on-hit: { sound: entity.blaze.shoot, chance: 100 }
              deep_cap:
                material: IRON_HELMET
                texture: item/ruby
            """.trimIndent() + "\n",
        )
        val configBeforeTrophy = Files.readString(configFile)
        Files.writeString(
            configFile,
            configBeforeTrophy.replaceFirst(
                "mobs:\n",
                "mobs:\n  test_boss:\n    entity: ANY\n    entity-tag: femitems.test_boss\n    drops:\n" +
                    "      - { item: livetest:trophy, chance: 0.0, first-kill-chance: 1.0 }\n",
            ),
        )
        mark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
        // held-scale (2.43.0): the War Blade is drawn 1.25x in the hands; its icon keeps vanilla's size.
        val bladeModel = java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(Files.readAllBytes(builtPack))).use { zip ->
            generateSequence { zip.nextEntry }.firstOrNull { it.name == "assets/livetest/models/item/war_blade.json" }?.let { String(zip.readAllBytes(), StandardCharsets.UTF_8) }
        }.orEmpty()
        assertTrue(
            bladeModel.contains("\"thirdperson_righthand\"") && bladeModel.contains("[1.063,1.063,1.063]") && !bladeModel.contains("\"gui\""),
            "[$platform] held-scale didn't give the War Blade bigger hand poses: $bladeModel",
        )
        server.sendConsoleCommand("gamemode survival FakeOp")
        clearInventory(server, op, platform) // until really empty (a just-closed container can hand items back after a clear)
        op.sendCommand("tp @s 0.5 -60 0.5 0 0")
        val trophyItem = """minecraft:paper[minecraft:item_model="livetest:trophy"]"""
        fun killTestBoss() {
            server.sendConsoleCommand("""execute at FakeOp run summon minecraft:zombie ~ ~ ~2 {Tags:["femitems.test_boss"],NoAI:1b,Silent:1b}""")
            Thread.sleep(800)
            server.sendConsoleCommand("damage @e[type=minecraft:zombie,tag=femitems.test_boss,limit=1] 1000 minecraft:player_attack by FakeOp")
            Thread.sleep(800)
            op.sendCommand("tp @e[type=minecraft:item,distance=..8] @s")
            Thread.sleep(800)
        }
        killTestBoss()
        holdItem(op, trophyItem) // the first kill always gives the trophy
        server.sendConsoleCommand("clear FakeOp minecraft:paper")
        Thread.sleep(700) // the console runs it on its own; let it finish before the next give
        killTestBoss()
        assertFalse(conditional(op, "execute if items entity @s container.* $trophyItem"), "[$platform] The second kill gave the first-kill trophy again")
        val firstKills = server.pluginDataDir().resolve("first-kills.yml")
        val savedDeadline = System.currentTimeMillis() + 45_000 // saved every 30 s
        while (System.currentTimeMillis() < savedDeadline && !(Files.isRegularFile(firstKills) && "livetest:trophy" in Files.readString(firstKills))) Thread.sleep(500)
        assertTrue(Files.isRegularFile(firstKills) && "livetest:trophy" in Files.readString(firstKills), "[$platform] first-kills.yml does not remember the trophy")

        // Place it on top of the block in front (2 blocks south), then hit it to take it back.
        mark = op.chatCount()
        op.sendCommand("femitems give FakeOp livetest:trophy")
        holdItem(op, trophyItem)
        val placeMark = op.spawnedEntityCount()
        op.useItemOnBlock(0, -61, 2)
        op.awaitSpawnedEntity("ITEM_DISPLAY", sinceIndex = placeMark)
        val hitbox = op.awaitSpawnedEntity("INTERACTION", sinceIndex = placeMark)
        Thread.sleep(500)
        assertFalse(conditional(op, "execute if items entity @s container.* $trophyItem"), "[$platform] Placing the trophy did not use it up")
        assertTrue(conditional(op, """execute if entity @e[type=minecraft:item_display,x=0.5,y=-59.5,z=2.5,distance=..0.1]"""), "[$platform] The trophy model is not in the middle of the block space")
        // Placing a second one in the same spot does nothing.
        op.sendCommand("femitems give FakeOp livetest:trophy")
        holdItem(op, trophyItem)
        val secondMark = op.spawnedEntityCount()
        op.useItemOnBlock(0, -61, 2)
        Thread.sleep(1000)
        assertTrue(op.spawnedEntitiesSince(secondMark).none { it.type == "INTERACTION" }, "[$platform] A second trophy was placed in the same block")
        server.sendConsoleCommand("clear FakeOp minecraft:paper")
        Thread.sleep(700) // the console runs it on its own; let it finish before the next give
        op.attack(hitbox.id)
        Thread.sleep(800)
        assertFalse(conditional(op, "execute if entity @e[type=minecraft:interaction,distance=..6]"), "[$platform] The trophy's hitbox is still there after hitting it")
        assertFalse(conditional(op, "execute if entity @e[type=minecraft:item_display,distance=..6]"), "[$platform] The trophy model is still there after hitting it")
        op.sendCommand("tp @e[type=minecraft:item,distance=..8] @s")
        holdItem(op, trophyItem) // it dropped back as an item
        clearInventory(server, op, platform) // until really empty (a just-closed container can hand items back after a clear)

        // consume-effects: the Sun Apple gives Absorption III (amplifier 2), not a golden apple's Absorption I.
        op.sendCommand("femitems give FakeOp livetest:sun_apple")
        holdItem(op, """minecraft:golden_apple[minecraft:item_model="livetest:sun_apple"]""")
        val appleMark = op.effectCount()
        op.useHeldItem()
        op.awaitEffect("Absorption III from the Sun Apple", sinceIndex = appleMark) { it.uppercase().contains("ABSORPTION") && it.endsWith(":2") }
        Thread.sleep(500)
        assertTrue(op.effectsSince(appleMark).none { it.uppercase().contains("REGENERATION") }, "[$platform] The Sun Apple kept the golden apple's own Regeneration")

        // An ability's particles and sound play with it; holding an aura item shows its aura (2.39.0).
        val auraMark = op.particleCount()
        op.sendCommand("femitems give FakeOp livetest:war_blade")
        holdItem(op, """minecraft:iron_sword[minecraft:item_model="livetest:war_blade"]""")
        val aura = op.awaitParticle("END_ROD", sinceIndex = auraMark)
        assertEquals(3, aura.amount, "[$platform] The aura showed the wrong number of particles")
        // /items particles hides them for that player (saved on them) and shows them again (2.40.0).
        mark = op.chatCount()
        op.sendCommand("items particles")
        op.awaitChatContaining("hidden", sinceIndex = mark)
        Thread.sleep(600) // a check already on its way may still arrive
        val hiddenMark = op.particleCount()
        Thread.sleep(2000)
        assertTrue(op.particlesSince(hiddenMark).none { it.type == "END_ROD" }, "[$platform] Auras still showed after /items particles")
        mark = op.chatCount()
        op.sendCommand("items particles")
        op.awaitChatContaining("shown", sinceIndex = mark)
        op.awaitParticle("END_ROD", sinceIndex = op.particleCount())
        val roarMark = op.soundCount()
        val burstMark = op.particleCount()
        val strengthMark = op.effectCount()
        op.useHeldItem()
        op.awaitEffect("Strength from War Cry", sinceIndex = strengthMark) { it.uppercase().contains("STRENGTH") }
        op.awaitSoundContaining("ravager.roar", sinceIndex = roarMark)
        assertEquals(60, op.awaitParticle("CRIT", sinceIndex = burstMark).amount, "[$platform] The ability's particle burst has the wrong size")

        // A custom item made from iron armour doesn't give "Suit Up"; a real iron piece still does (2.41.0).
        for (piece in listOf("helmet", "chestplate", "leggings", "boots")) server.sendConsoleCommand("clear FakeOp minecraft:iron_$piece")
        server.sendConsoleCommand("advancement revoke FakeOp only minecraft:story/obtain_armor")
        Thread.sleep(700)
        val suitUp = "execute if entity @s[advancements={minecraft:story/obtain_armor=true}]"
        op.sendCommand("femitems give FakeOp livetest:deep_cap")
        val helmetDeadline = System.currentTimeMillis() + 10_000
        while (!conditional(op, "execute if items entity @s container.* minecraft:iron_helmet")) {
            if (System.currentTimeMillis() > helmetDeadline) throw AssertionError("[$platform] The custom iron helmet never arrived")
            Thread.sleep(250)
        }
        Thread.sleep(500)
        assertFalse(conditional(op, suitUp), "[$platform] A custom iron helmet gave the Suit Up advancement")
        server.sendConsoleCommand("give FakeOp minecraft:iron_boots")
        val suitUpDeadline = System.currentTimeMillis() + 10_000
        while (!conditional(op, suitUp)) {
            if (System.currentTimeMillis() > suitUpDeadline) throw AssertionError("[$platform] Vanilla iron boots didn't give Suit Up")
            Thread.sleep(250)
        }

        // A bow's on-hit lands through its arrow: a fully drawn shot at a zombie 6 blocks south plays the sound.
        server.sendConsoleCommand("""execute at FakeOp run summon minecraft:zombie 0.5 -60 6.5 {Tags:["femitems.target"],NoAI:1b,Silent:1b,Health:100f,attributes:[{id:"minecraft:max_health",base:100}]}""")
        server.sendConsoleCommand("give FakeOp minecraft:arrow 4")
        op.sendCommand("femitems give FakeOp livetest:thorn_bow")
        holdItem(op, """minecraft:bow[minecraft:item_model="livetest:thorn_bow"]""")
        Thread.sleep(800)
        var shotHit = false
        for (attempt in 1..3) {
            val shotMark = op.soundCount()
            op.useHeldItem(yaw = 0f, pitch = 3f)
            Thread.sleep(1400) // fully drawn
            op.releaseUsedItem()
            shotHit = runCatching { op.awaitSoundContaining("blaze.shoot", sinceIndex = shotMark, timeout = java.time.Duration.ofSeconds(4)) }.isSuccess
            if (shotHit) break
        }
        assertTrue(shotHit, "[$platform] The bow's on-hit did not land through its arrow")
        server.sendConsoleCommand("kill @e[type=minecraft:zombie,tag=femitems.target]")
        server.sendConsoleCommand("kill @e[type=minecraft:arrow]")
        clearInventory(server, op, platform) // until really empty (a just-closed container can hand items back after a clear)
        server.sendConsoleCommand("effect clear FakeOp")
        Files.delete(extrasFile)
        Files.writeString(configFile, configBeforeTrophy)

        mark = op.chatCount()
        op.sendCommand("femitems reload")
        op.awaitChatContaining("[FemItems] Config reloaded.", sinceIndex = mark)
    }

    /**
     * Mob spawners from spawners.yml. Without FemMobs: the command says it's needed, and a placed spawner item (made
     * with /give) gets its settings. With `-Dlive.femmobs.jar`: the whole way from the command to the FemMobs mob.
     */
    private fun runSpawnerSuite(server: LiveServerHarness, op: FakePlayerClient, guest: FakePlayerClient) {
        val platform = server.platform
        val file = server.pluginDataDir().resolve("spawners.yml")
        assertTrue(Files.isRegularFile(file), "[$platform] spawners.yml is written on a first start")
        val original = Files.readString(file)
        fun write(amount: String) = Files.writeString(
            file,
            """
            live_pigs:
              mob: live_pig
              name: "&6Live Pigs"
              delay: 1-2
              amount: $amount
              max-nearby: 5
              player-range: 20
              spawn-range: 3
              ignore-light: true
            live_boss_spawner:
              mob: live_boss
            """.trimIndent() + "\n",
        )
        fun reload(expected: String) {
            val mark = op.chatCount()
            op.sendCommand("femitems reload")
            op.awaitChatContaining(expected, sinceIndex = mark)
        }
        fun awaitSpawnerBlock(nbt: String, what: String) {
            val deadline = System.currentTimeMillis() + 10_000
            while (!conditional(op, "execute if block 0 -60 2 minecraft:spawner$nbt")) {
                assertTrue(System.currentTimeMillis() < deadline, "[$platform] $what (expected $nbt)")
                Thread.sleep(300)
            }
        }
        op.sendCommand("tp @s 0.5 -60 0.5 0 0")
        clearInventory(server, op, platform)
        op.sendCommand("kill @e[type=!minecraft:player,distance=..20]")
        op.sendCommand("setblock 0 -60 2 minecraft:air")
        Thread.sleep(500)

        // With FemMobs: give it a plain pig profile to spawn.
        if (server.femMobsJar != null) {
            val mobs = server.serverDir.resolve("plugins").resolve("FemMobs").resolve("mobs")
            Files.writeString(mobs.resolve("live-test.yml"), "live_pig:\n  entity-type: PIG\n  name: \"Live Pig\"\n  persistent: true\n" +
                "live_boss:\n  entity-type: PIG\n  name: \"Live Boss\"\n  boss:\n    health-bar: RED\n")
            val logMark = server.readLog().length
            server.sendConsoleCommand("femmobs reload")
            server.awaitLog(Regex("(?i)reloaded"), fromOffset = logMark)
        }

        // A mistake names the file and line; the fixed file loads.
        write("none")
        reload("spawners.yml at line 5.")
        write("2")
        reload("[FemItems] Config reloaded.")

        val guestMark = guest.chatCount()
        guest.sendCommand("femitems spawner live_pigs")
        guest.assertNoChatContaining("spawner to", sinceIndex = guestMark)
        val mark = op.chatCount()
        op.sendCommand("femitems spawner nosuch")
        op.awaitChatContaining("[FemItems] There's no spawner called nosuch in spawners.yml.", sinceIndex = mark)
        op.sendCommand("femitems spawner live_pigs")
        if (server.femMobsJar == null) {
            op.awaitChatContaining("[FemItems] Mob spawners need FemMobs", sinceIndex = mark)
            op.sendCommand("""give @s minecraft:spawner[custom_data={PublicBukkitValues:{"femitems:spawner":"live_pigs"}}]""")
        } else {
            op.awaitChatContaining("[FemItems] Gave the live_pigs spawner to FakeOp.", sinceIndex = mark)
            op.sendCommand("femitems spawner live_boss_spawner")
            op.awaitChatContaining("[FemItems] FemMobs has no mob called live_boss that can go in a spawner", sinceIndex = mark)
        }
        holdItem(op, "minecraft:spawner")
        server.sendConsoleCommand("time set midnight") // too dark for a pig without ignore-light
        op.useItemOnBlock(0, -61, 2)
        awaitSpawnerBlock(
            """{SpawnCount:2s,MinSpawnDelay:20s,MaxSpawnDelay:40s,MaxNearbyEntities:5s,RequiredPlayerRange:20s,SpawnRange:3s,PublicBukkitValues:{"femitems:spawner_mob":"live_pig"}}""",
            "The placed spawner doesn't have its settings",
        )

        if (server.femMobsJar != null) {
            awaitSpawnerBlock("""{SpawnData:{entity:{id:"minecraft:pig"}}}""", "The placed spawner doesn't have the mob's type")
            val spawned = "execute if entity @e[type=minecraft:pig,tag=femmobs.profile.live_pig,distance=..12]"
            val deadline = System.currentTimeMillis() + 60_000
            while (!conditional(op, spawned) && System.currentTimeMillis() < deadline) Thread.sleep(1000)
            assertTrue(conditional(op, spawned), "[$platform] The spawner never spawned the FemMobs mob")
            assertFalse(conditional(op, "execute if entity @e[type=minecraft:pig,tag=!femmobs.profile.live_pig,distance=..12]"), "[$platform] The spawner also spawned a plain pig")
        }

        // A reload changes the spawner that's already placed.
        write("3")
        reload("[FemItems] Config reloaded.")
        awaitSpawnerBlock("{SpawnCount:3s}", "A reload didn't change the placed spawner")

        // A Silk Touch pickaxe gives the same spawner back without XP, and it works when placed again.
        val spawnerItem = """execute if items entity @s container.* minecraft:spawner[custom_data~{PublicBukkitValues:{"femitems:spawner":"live_pigs"}}]"""
        fun mineSpawner(pickaxe: String) {
            clearInventory(server, op, platform)
            server.sendConsoleCommand("xp set FakeOp 0 levels")
            server.sendConsoleCommand("xp set FakeOp 0 points")
            server.sendConsoleCommand("give FakeOp $pickaxe")
            holdItem(op, "minecraft:netherite_pickaxe")
            op.breakBlock(0, -60, 2, Duration.ofSeconds(2))
            val deadline = System.currentTimeMillis() + 10_000
            while (!conditional(op, "execute if block 0 -60 2 minecraft:air")) {
                assertTrue(System.currentTimeMillis() < deadline, "[$platform] The spawner was never broken")
                Thread.sleep(300)
            }
            op.sendCommand("tp @s 0.5 -60 2.5 0 0") // onto the drop
            Thread.sleep(3000)
        }
        server.sendConsoleCommand("gamemode survival FakeOp")
        mineSpawner("minecraft:netherite_pickaxe[enchantments={\"minecraft:silk_touch\":1}]")
        assertTrue(conditional(op, spawnerItem), "[$platform] Silk Touch didn't give the spawner back")
        assertTrue(conditional(op, "execute if entity @s[level=0]"), "[$platform] Silk Touch also gave the spawner's XP")
        op.sendCommand("tp @s 0.5 -60 0.5 0 0")
        op.sendCommand("kill @e[type=!minecraft:player,distance=..20]")
        Thread.sleep(500)
        holdItem(op, "minecraft:spawner")
        op.useItemOnBlock(0, -61, 2)
        awaitSpawnerBlock("{SpawnCount:3s}", "The spawner from Silk Touch doesn't work when it's placed again")
        mineSpawner("minecraft:netherite_pickaxe")
        assertFalse(conditional(op, spawnerItem), "[$platform] A spawner dropped without Silk Touch")
        op.sendCommand("tp @s 0.5 -60 0.5 0 0")

        op.sendCommand("setblock 0 -60 2 minecraft:air")
        Thread.sleep(300)
        op.sendCommand("kill @e[type=!minecraft:player,distance=..20]")
        server.sendConsoleCommand("time set noon")
        clearInventory(server, op, platform)
        Files.writeString(file, original)
        reload("[FemItems] Config reloaded.")
    }

    /**
     * Leak soak: fresh players repeatedly join, use per-player features (music, shuffle, GUI volume) and leave.
     * Every per-player store reported by `/femitems stats` must return to its baseline afterwards.
     */
    private fun runSoakTest(server: LiveServerHarness, op: FakePlayerClient) {
        val platform = server.platform
        fun stats(): String {
            val mark = op.chatCount()
            op.sendCommand("femitems stats")
            return op.awaitChatContaining("[FemItems] State:", sinceIndex = mark)
        }
        op.sendCommand("femjukebox stop") // op's own playback must not change during the measurement
        Thread.sleep(1000)
        val baseline = stats()

        repeat(8) { round ->
            FakePlayerClient(username = "Soak$round", port = server.port).use { visitor ->
                visitor.connectAndAwaitSpawn()
                server.sendConsoleCommand("effect give Soak$round minecraft:resistance infinite 4 true")
                // Personal music needs femjukebox.personal; there's no permission plugin here, so op (admin) them.
                val logBeforeOp = server.readLog().length
                server.sendConsoleCommand("op Soak$round")
                server.awaitLog(Regex("""Made Soak$round a server operator"""), fromOffset = logBeforeOp)
                if (round == 0) {
                    // Loaded recipes are unlocked in a joining player's recipe book.
                    val logBeforeUnlockCheck = server.readLog().length
                    server.sendConsoleCommand("recipe take Soak0 femitems:ruby_sword")
                    server.awaitLog(Regex("""Took 1 recipe\(s\) from Soak0"""), fromOffset = logBeforeUnlockCheck)
                }
                val chat = visitor.chatCount()
                val sounds = visitor.soundCount()
                visitor.sendCommand("femjukebox play livelong")
                visitor.awaitChatContaining("[FemJukebox] Now playing: Live Long Tune", sinceIndex = chat)
                visitor.sendCommand("femjukebox shuffle")
                visitor.awaitChatContaining("[FemJukebox] Shuffle is on.", sinceIndex = chat)
                val screens = visitor.openedScreenCount()
                visitor.sendCommand("femjukebox gui")
                val gui = visitor.awaitScreenTitleContaining("Jukebox • home", sinceIndex = screens)
                visitor.clickContainerSlot(gui, 17)
                visitor.awaitChatContaining("[FemJukebox] Volume: 110%", sinceIndex = chat)
                visitor.awaitSoundContaining("note_block.harp", sinceIndex = sounds) // listener sets are populated
            } // disconnects while playing, with shuffle on and a custom volume
            server.sendConsoleCommand("deop Soak$round")
        }

        Thread.sleep(2000)
        assertEquals(baseline, stats(), "[$platform] Per-player state did not return to baseline after 8 join/play/leave cycles")
    }
}
