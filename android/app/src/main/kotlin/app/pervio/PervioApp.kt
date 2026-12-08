package app.pervio

import android.app.Application
import app.pervio.core.ssh.SshOnAndroid
import app.pervio.data.MenuStore
import app.pervio.net.ComputerLink
import app.pervio.push.PushManager

class PervioApp : Application() {
    lateinit var push: PushManager
        private set
    /** The connection every page shares. */
    lateinit var link: ComputerLink
        private set
    /** The model menus, as the computers list them. */
    lateinit var menus: MenuStore
        private set

    lateinit var settings: app.pervio.data.AppSettings
        private set

    /** What each computer says it has: agents, providers, sign-ins. */
    val engines = app.pervio.data.EngineStore()

    /** Every string the app makes — a page's, or a line a view model writes — is in the language chosen in Settings. */
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(app.pervio.data.AppSettings.localized(base))

    override fun onCreate() {
        super.onCreate()
        SshOnAndroid.prepare()
        settings = app.pervio.data.AppSettings(this)
        link = ComputerLink(this)
        menus = MenuStore(this)
        push = PushManager(this)
        // The kept pictures of reports are tidied once per start, off the main thread: old ones first, then the least looked at.
        Thread({ runCatching { app.pervio.ui.ReportImages.trim(cacheDir) } }, "pervio-figures-trim").apply { isDaemon = true }.start()
    }
}
