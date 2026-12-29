package com.donnydon.musimax.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.donnydon.musimax.system.LinuxBus
import com.donnydon.musimax.system.NativeSystem
import com.donnydon.musimax.system.PortalSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.jetbrains.skiko.Library

/** What Java doesn't know about Linux desktops: whether they are dark, and how large everything should be. */
object LinuxLook {
    /** Skiko finds out the desktop's scale, of which Java takes only the whole part. This is what remains. */
    val zoom: Float by lazy {
        if (NativeSystem.windows) return@lazy 1f
        // This is when Skiko looks, which has to be before the first window.
        Library.load()
        val scale = System.getProperty("sun.java2d.uiScale")?.toFloatOrNull() ?: 1f
        if (scale <= 1f) 1f else scale / scale.toInt()
    }

    private const val APPEARANCE = "org.freedesktop.appearance"
    private const val SCHEME = "color-scheme"

    /** Calls [onChange] now and whenever it changes. Suspends for ever. */
    private suspend fun followDark(onChange: (Boolean) -> Unit) = withContext(Dispatchers.IO) {
        val bus = LinuxBus.connection ?: return@withContext
        fun isDark(v: Any?): Boolean = if (v is Variant<*>) isDark(v.value) else (v as? UInt32)?.toInt() == 1
        val listening = runCatching {
            onChange(isDark(bus.getRemoteObject("org.freedesktop.portal.Desktop", "/org/freedesktop/portal/desktop", PortalSettings::class.java).Read(APPEARANCE, SCHEME)))
            bus.addSigHandler(PortalSettings.SettingChanged::class.java, DBusSigHandler { if (it.namespace == APPEARANCE && it.key == SCHEME) onChange(isDark(it.value)) })
        }.getOrNull() ?: return@withContext
        try {
            awaitCancellation()
        } finally {
            listening.close()
        }
    }

    /** Around everything in a window. */
    @OptIn(InternalComposeUiApi::class)
    @Composable
    fun Apply(content: @Composable () -> Unit) {
        if (NativeSystem.windows) return content()
        val dark by produceState<Boolean?>(null) { followDark { value = it } }
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalSystemTheme provides when (dark) { null -> LocalSystemTheme.current; true -> SystemTheme.Dark; false -> SystemTheme.Light },
            LocalDensity provides Density(density.density * zoom, density.fontScale),
            content = content,
        )
    }
}
