package com.donnydon.musimax

import com.donnydon.musimax.data.settings.AppSettings
import com.donnydon.musimax.data.settings.ResumePoint
import com.donnydon.musimax.data.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The settings file, also when it's damaged. */
class SettingsTest {
    private val file = File.createTempFile("musimax", ".preferences_pb").apply { delete() }

    @AfterTest
    fun clean() {
        file.delete()
    }

    /** Opens the settings as the app does when it starts, and closes them again. */
    private fun <T> opened(block: suspend (Settings) -> T): T = runBlocking {
        val job = Job()
        try {
            withTimeout(6_000) { block(Settings.open(file.path, CoroutineScope(job + Dispatchers.Default))) }
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun Settings.loaded() = state.first { it.loaded }

    private fun saveSome() = opened {
        it.update { s -> s.copy(widgetOpacity = 40, minSeconds = 30) }
        it.setResumePoint(ResumePoint(3, 5000))
    }

    @Test
    fun settingsAreKept() {
        saveSome()
        opened {
            assertEquals(40 to 30, it.loaded().run { widgetOpacity to minSeconds })
            assertEquals(ResumePoint(3, 5000), it.resumePoint())
        }
    }

    @Test
    fun aDamagedFileStartsAgainWithTheDefaults() {
        saveSome()
        val good = file.readBytes()
        val damaged = mapOf(
            "empty" to ByteArray(0),
            "only zeros" to ByteArray(good.size),
            "cut off" to good.copyOf(good.size / 2),
            "rubbish" to ByteArray(300) { (it * 37 + 11).toByte() },
        )
        for ((what, bytes) in damaged) {
            file.writeBytes(bytes)
            opened {
                assertEquals(AppSettings(loaded = true), it.loaded(), what)
                assertEquals(ResumePoint(), it.resumePoint(), what)
                it.update { s -> s.copy(widgetOpacity = 70) }
            }
            opened { assertEquals(70, it.loaded().widgetOpacity, "$what, after a restart") }
        }
    }
}
