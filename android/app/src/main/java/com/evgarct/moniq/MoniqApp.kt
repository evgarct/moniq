package com.evgarct.moniq

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import com.evgarct.moniq.data.Net
import com.evgarct.moniq.data.Repo
import com.evgarct.moniq.data.SessionStore
import com.evgarct.moniq.wallet.CaptureStore
import com.evgarct.moniq.wallet.Notifier
import com.evgarct.moniq.wallet.WalletNotificationListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MoniqApp : Application() {
    lateinit var sessions: SessionStore
        private set
    lateinit var net: Net
        private set
    lateinit var repo: Repo
        private set
    lateinit var captures: CaptureStore
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        sessions = SessionStore(this)
        net = Net(sessions)
        repo = Repo(this, net, sessions)
        captures = CaptureStore(this)
        Notifier.ensureChannel(this)
        // Fires at process start and whenever the default network changes, including the VPN coming up.
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = resumeCaptures()
            },
        )
    }

    /** Send payments that are only waiting out a retry backoff. */
    fun resumeCaptures() {
        scope.launch { runCatching { WalletNotificationListenerService.resumeDrain(this@MoniqApp) } }
    }
}
