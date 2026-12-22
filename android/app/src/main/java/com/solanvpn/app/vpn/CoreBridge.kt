package com.solanvpn.app.vpn

import android.content.Context
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray

/**
 * Native Xray entry. Only the :vpn process may call this object.
 * Loading it pulls in libgojni, so the UI process must not reference it.
 */
object CoreBridge {
    @Volatile private var ready = false

    fun ensure(context: Context) {
        if (ready) return
        synchronized(this) {
            if (ready) return
            Libv2ray.initCoreEnv(context.filesDir.absolutePath, "")
            ready = true
        }
    }

    fun open(callback: CoreCallbackHandler): CoreController {
        return Libv2ray.newCoreController(callback)
    }
}
