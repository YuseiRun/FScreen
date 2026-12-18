package org.fscreen.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Android 17+ gates local network traffic (mDNS, LAN sockets) behind
 * ACCESS_LOCAL_NETWORK. Older releases do not need it.
 */
object LocalNetworkAccess {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 37

    fun isGranted(context: Context): Boolean =
        !isSupported() ||
            ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED
}
