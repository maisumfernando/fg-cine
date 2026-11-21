package com.fgcine.core.audio

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MicRouterTest {
    @Test
    fun usbAndBluetoothAreRecognized() {
        assertEquals(MicKind.USB, MicRouter.kindOf(AudioDeviceInfo.TYPE_USB_DEVICE))
        assertEquals(MicKind.USB, MicRouter.kindOf(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertEquals(MicKind.BLUETOOTH, MicRouter.kindOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        assertEquals(MicKind.BLUETOOTH, MicRouter.kindOf(AudioDeviceInfo.TYPE_BLE_HEADSET))
        assertEquals(MicKind.WIRED, MicRouter.kindOf(AudioDeviceInfo.TYPE_WIRED_HEADSET))
        assertEquals(MicKind.INTERNAL, MicRouter.kindOf(AudioDeviceInfo.TYPE_BUILTIN_MIC))
    }

    @Test
    fun telephonyAndInternalCaptureAreNotMicrophones() {
        assertNull(MicRouter.kindOf(AudioDeviceInfo.TYPE_TELEPHONY))
        assertNull(MicRouter.kindOf(AudioDeviceInfo.TYPE_REMOTE_SUBMIX))
        assertNull(MicRouter.kindOf(AudioDeviceInfo.TYPE_FM_TUNER))
    }
}
