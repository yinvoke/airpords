package com.yin.podsdroid

import android.bluetooth.BluetoothSocketException
import androidx.test.filters.SdkSuppress
import com.yin.podsdroid.feedback.Diagnostics
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

@SdkSuppress(minSdkVersion = 34)
class SocketFailureTest {
    @Test fun platformErrorsKeepCodesWithoutLeakingExceptionText() {
        val trace = Diagnostics()
        for ((code, reason) in listOf(
            BluetoothSocketException.L2CAP_NO_PSM_AVAILABLE to "NO_PSM",
            BluetoothSocketException.L2CAP_INSUFFICIENT_AUTHENTICATION to "AUTHENTICATION",
            BluetoothSocketException.L2CAP_INSUFFICIENT_ENCRYPTION to "ENCRYPTION",
            BluetoothSocketException.L2CAP_TIMEOUT to "TIMEOUT",
        )) {
            trace.socketFailure(1, IOException(BluetoothSocketException(code, "private headset")))
            assertTrue("reason=$reason code=$code" in trace.snapshot())
        }
        assertFalse("private headset" in trace.snapshot())
    }
}
