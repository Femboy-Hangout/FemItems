package dev.femitems.plugin.crossplay

import com.viaversion.viaversion.api.Via
import java.util.UUID

/**
 * Isolated ViaVersion API bridge. Loaded only by [CrossplaySupport] after the `ViaVersion` plugin is
 * confirmed enabled, so FemItems runs cleanly on servers without ViaVersion installed.
 */
internal object ViaVersionBridge {
    private val probeUuid = UUID(0L, 0L)

    /**
     * Probes ViaVersion once at startup. Returns `true` when ready, `false` when ViaVersion is still
     * initializing its API, or throws on linkage/API incompatibility.
     */
    fun probe(): Boolean {
        val api = try {
            Via.getAPI()
        } catch (_: IllegalArgumentException) {
            return false
        } ?: return false
        api.getPlayerVersion(probeUuid)
        return true
    }

    fun protocolVersion(uuid: UUID): Int {
        val api = Via.getAPI()
        val version = runCatching { api.getPlayerProtocolVersion(uuid) }.getOrNull()
        if (version != null && version.isKnown) return version.version
        return api.getPlayerVersion(uuid)
    }

    fun protocolName(uuid: UUID): String? {
        val version = runCatching { Via.getAPI().getPlayerProtocolVersion(uuid) }.getOrNull() ?: return null
        return if (version.isKnown) version.name else null
    }
}
