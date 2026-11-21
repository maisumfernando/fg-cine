package com.fgcine.feature.video

import android.Manifest
import android.content.Context
import android.os.PowerManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.fgcine.core.capabilities.DeviceOverrides
import com.fgcine.core.capabilities.DeviceProfileStore
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * As chaves do fabricante pelo caminho real de gravação. Só roda em aparelho que tem essas chaves
 * no ajuste. As medidas vão para o logcat com a marca FGEXP.
 */
@RunWith(AndroidJUnit4::class)
class KeepRateInstrumentedTest {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var overrides: DeviceOverrides

    @Before
    fun deviceHasTheKeys() {
        overrides = DeviceProfileStore(context).overrides()
        assumeTrue(overrides.videoFpsTag != null)
    }

    private fun thermal() = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus

    private fun record(fps: Int, withKey: Boolean = true, seconds: Long = 8): ClipResult = runBlocking {
        val store = DeviceProfileStore(context)
        val profile = store.load()
        val camera = checkNotNull(profile.mainBack)
        val measured = overrides.measuredRates[camera.id].orEmpty()
        val settings = VideoOptions.coerce(VideoSettings(fps = fps), profile, camera, measured)
        assertEquals(fps, settings.fps)
        val direct = VideoOptions.usesDirectPath(settings, measured)
        val engine = VideoEngine(context)
        val result = try {
            engine.startCamera(camera.id, settings, 1f, overrides.videoFpsTag.takeIf { withKey }, direct, if (direct) overrides.directSessionTags else emptyMap())
            delay(1_500)
            val bitrate = VideoOptions.bitrateBps(settings, VideoOptions.maxBitrateBps(profile, settings.mime))
            engine.startRecording(settings, bitrate, "Testes", 901 to (System.currentTimeMillis() % 900).toInt(), true, 0)
            delay(seconds * 1_000)
            checkNotNull(engine.stopRecording())
        } finally {
            engine.stopCamera()
            engine.release()
        }
        result.uri?.let { context.contentResolver.delete(it, null, null) }
        val label = if (withKey) "com a chave" else "sem a chave"
        Log.i(TAG, "4K$fps $label, ${if (direct) "direto" else "GPU"} | N${thermal()} | ${"%.2f".format(Locale.ROOT, result.averageFps)} fps | ${result.gaps} saltos")
        delay(1_000)
        result
    }

    private fun assertHolds(fps: Int, result: ClipResult) {
        assertTrue("4K$fps: ${result.averageFps} fps", result.averageFps > fps * 0.985)
        assertEquals("4K$fps: saltos", 0, result.gaps)
    }

    @Test
    fun theKeyHolds24And30ThroughTheGpu() {
        assertHolds(30, record(30))
        assertHolds(24, record(24))
    }

    @Test
    fun sixtyHoldsThroughTheDirectPath() {
        assertHolds(60, record(60))
    }

    private companion object {
        const val TAG = "FGEXP"
    }
}
