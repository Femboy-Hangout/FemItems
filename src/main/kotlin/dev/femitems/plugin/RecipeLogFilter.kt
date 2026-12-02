package dev.femitems.plugin

import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.core.Filter
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.LoggerContext
import org.apache.logging.log4j.core.filter.AbstractFilter

/**
 * Hides vanilla's "Tried to load unrecognized recipe: ResourceKey[minecraft:recipe / femitems:...] removed now."
 * console errors. A player's recipe book still lists FemItems recipes that were renamed or turned off since they
 * last played; vanilla drops them from the player's data as it logs this, so the line is harmless noise. Lines about
 * other namespaces are left alone.
 */
class RecipeLogFilter(private val namespace: String) : AbstractFilter(Filter.Result.DENY, Filter.Result.NEUTRAL) {
    override fun filter(event: LogEvent?): Filter.Result {
        val text = event?.message?.formattedMessage ?: return Filter.Result.NEUTRAL
        return if (matches(text, namespace)) onMatch else onMismatch
    }

    companion object {
        private const val PREFIX = "Tried to load unrecognized recipe"

        fun matches(text: String, namespace: String): Boolean =
            text.startsWith(PREFIX) && text.contains(" $namespace:")

        /** Adds the filter to the server's root logger; null when the server's logging isn't Log4j 2 core. */
        fun install(namespace: String): RecipeLogFilter? = runCatching {
            val context = LogManager.getContext(false) as? LoggerContext ?: return null
            val filter = RecipeLogFilter(namespace)
            filter.start()
            context.configuration.rootLogger.addFilter(filter)
            filter
        }.getOrNull()

        fun uninstall(filter: RecipeLogFilter?) {
            if (filter == null) return
            runCatching {
                (LogManager.getContext(false) as? LoggerContext)?.configuration?.rootLogger?.removeFilter(filter)
                filter.stop()
            }
        }
    }
}
