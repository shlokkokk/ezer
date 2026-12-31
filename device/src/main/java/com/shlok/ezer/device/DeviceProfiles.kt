package com.shlok.ezer.device

import android.os.Build
import com.shlok.ezer.core.device.DeviceIdentity
import com.shlok.ezer.core.engine.device.PhoneIdentityResolver
import com.shlok.ezer.core.device.DeviceProfile
import com.shlok.ezer.core.device.VendorFamily
import java.util.concurrent.TimeUnit

object DeviceProfiles {
    private const val PROPERTY_TIMEOUT_MS = 500L

    
    val family: VendorFamily by lazy { PhoneIdentityResolver.family(Build.MANUFACTURER, Build.BRAND, Build.PRODUCT) }

    
    val current: DeviceProfile by lazy {
        PhoneIdentityResolver.resolve(Build.MANUFACTURER, Build.BRAND, Build.PRODUCT, Build.DISPLAY, Build.VERSION.INCREMENTAL, ::readProperty)
    }

    
    val identity: DeviceIdentity by lazy {
        DeviceIdentity(Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.toList())
    }

    private fun readProperty(name: String): String? = runCatching {
        val process = ProcessBuilder("/system/bin/getprop", name).start()
        try {
            if (!process.waitFor(PROPERTY_TIMEOUT_MS, TimeUnit.MILLISECONDS) || process.exitValue() != 0) return@runCatching null
            process.inputStream.bufferedReader().use { it.readLine() }
        } finally {
            process.destroy()
        }
    }.getOrNull()
}
