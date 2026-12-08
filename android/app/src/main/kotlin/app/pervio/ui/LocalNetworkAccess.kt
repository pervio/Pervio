package app.pervio.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Android 17's permission to reach addresses on the local network. Older systems have no such gate. */
object LocalNetworkAccess {
    const val PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK

    val needed: Boolean get() = Build.VERSION.SDK_INT >= 37

    fun granted(context: Context): Boolean =
        !needed || context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
}
