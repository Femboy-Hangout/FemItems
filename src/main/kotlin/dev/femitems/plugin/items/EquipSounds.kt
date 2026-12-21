package dev.femitems.plugin.items

import io.papermc.paper.datacomponent.item.Equippable
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import net.kyori.adventure.key.Key
import java.lang.reflect.Method

/**
 * An `Equippable` component's equip sound on Paper 26.3 and on 26.4 / 26.4.1. In 26.3 it is a `Key`
 * (`equipSound(Key)`, `Key equipSound()`); 26.4 replaced both with `org.bukkit.Sound`, so a jar built against 26.3
 * that called them directly threw NoSuchMethodError on 26.4. This picks the method the running server has, so one jar
 * works on both. FemItems itself only ever deals in keys.
 */
internal object EquipSounds {
    private val getter: Method = Equippable::class.java.getMethod("equipSound")
    private val setter: Method = Equippable.Builder::class.java.methods.first { it.name == "equipSound" && it.parameterCount == 1 }

    /** The component's equip sound as a key; null when it has none. */
    fun of(equippable: Equippable): Key? = keyOf(getter.invoke(equippable))

    internal fun keyOf(sound: Any?): Key? = when (sound) {
        null -> null
        is Key -> sound // 26.3
        is net.kyori.adventure.key.Keyed -> sound.key() // 26.4+: org.bukkit.Sound
        else -> null
    }

    /** Sets the equip sound to [key]. */
    fun set(builder: Equippable.Builder, key: Key): Equippable.Builder {
        val type = setter.parameterTypes[0]
        val argument: Any = if (type.isInstance(key)) key else sound(type, key)
        return setter.invoke(builder, argument) as Equippable.Builder
    }

    /**
     * 26.4+: the registered sound for a vanilla key; for anything else (a resource-pack sound, such as an equipment's
     * captioned equip sound) an inline one, `Sound.create(key, null)`.
     */
    private fun sound(soundType: Class<*>, key: Key): Any {
        val registered = runCatching { RegistryAccess.registryAccess().getRegistry(RegistryKey.SOUND_EVENT).get(key) }.getOrNull()
        if (registered != null && soundType.isInstance(registered)) return registered
        return soundType.getMethod("create", Key::class.java, java.lang.Float::class.java).invoke(null, key, null)
            ?: error("Sound.create($key) returned nothing")
    }
}
