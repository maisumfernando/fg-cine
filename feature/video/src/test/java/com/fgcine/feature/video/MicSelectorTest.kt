package com.fgcine.feature.video

import com.fgcine.core.audio.MicInput
import com.fgcine.core.audio.MicKind
import com.fgcine.core.capabilities.options.MicChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MicSelectorTest {
    private val internal = MicInput(1, MicKind.INTERNAL, "LMR-LX9")
    private val usb = MicInput(2, MicKind.USB, "Lark M2")
    private val wired = MicInput(3, MicKind.WIRED, "")
    private val bluetooth = MicInput(4, MicKind.BLUETOOTH, "FreeBuds Pro 4")

    @Test
    fun aPluggedUsbMicTakesOverInAutomatic() {
        assertEquals(internal, MicSelector.choose(listOf(internal), MicChoice.AUTOMATICO))
        assertEquals(usb, MicSelector.choose(listOf(internal, usb), MicChoice.AUTOMATICO))
        assertEquals(usb, MicSelector.choose(listOf(internal, wired, usb), MicChoice.AUTOMATICO))
        assertEquals(wired, MicSelector.choose(listOf(internal, wired), MicChoice.AUTOMATICO))
    }

    @Test
    fun earbudsDoNotTakeOverUnlessChosen() {
        assertEquals(internal, MicSelector.choose(listOf(internal, bluetooth), MicChoice.AUTOMATICO))
        assertEquals(bluetooth, MicSelector.choose(listOf(internal, bluetooth), MicChoice.BLUETOOTH))
    }

    @Test
    fun choosingTheInternalMicIgnoresWhatIsPlugged() {
        assertEquals(internal, MicSelector.choose(listOf(internal, usb, bluetooth), MicChoice.CELULAR))
    }

    @Test
    fun bluetoothChosenWithoutEarbudsFallsBackToTheInternalMic() {
        assertEquals(internal, MicSelector.choose(listOf(internal, usb), MicChoice.BLUETOOTH))
    }

    @Test
    fun noInputsIsNotACrash() {
        assertNull(MicSelector.choose(emptyList(), MicChoice.AUTOMATICO))
    }

    @Test
    fun theNoticeNamesTheMicAndWhatHappened() {
        val plugged = checkNotNull(MicSelector.changeNotice(internal, usb))
        assertTrue(plugged, plugged.startsWith("Microfone USB (Lark M2) conectado"))
        val unplugged = checkNotNull(MicSelector.changeNotice(usb, internal))
        assertTrue(unplugged, unplugged.startsWith("Microfone USB (Lark M2) desconectado"))
        assertTrue(unplugged, unplugged.contains("microfone do celular"))
        assertNull(MicSelector.changeNotice(internal, internal))
    }

    @Test
    fun theInternalMicIsNotShownByItsTechnicalName() {
        assertEquals("microfone do celular", MicSelector.describe(internal))
        assertEquals("microfone USB (Lark M2)", MicSelector.describe(usb))
        assertEquals("microfone com fio", MicSelector.describe(wired))
    }
}
