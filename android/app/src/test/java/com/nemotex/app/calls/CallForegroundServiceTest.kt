package com.nemotex.app.calls

import android.content.pm.ServiceInfo
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Test

class CallForegroundServiceTest {
    @Test
    fun noServiceTypeBeforeAndroid11() {
        assertEquals(0, CallForegroundService.foregroundTypesFor(video = false, sdk = Build.VERSION_CODES.Q))
        assertEquals(0, CallForegroundService.foregroundTypesFor(video = true, sdk = Build.VERSION_CODES.Q))
    }

    @Test
    fun audioCallsUseMicrophoneOnly() {
        val types = CallForegroundService.foregroundTypesFor(video = false, sdk = Build.VERSION_CODES.R)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, types)
    }

    @Test
    fun videoCallsUseMicrophoneAndCamera() {
        val types = CallForegroundService.foregroundTypesFor(video = true, sdk = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
            types,
        )
    }
}
