package com.meshcentral.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Keeps the device connected to its server, with the app closed and from the moment it starts.
 * Mantiene el aparato conectado a su servidor, con la app cerrada y desde que se enciende.
 */
class MeshAgentService : Service(), MeshAgentHost {
    private val main = Handler(Looper.getMainLooper())
    private val backoff = Backoff()
    private val retry = Runnable { connect() }
    private var network: Network? = null

    override val context: Context get() = this

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { meshAgent?.batteryStateChanged() }
    }

    // A socket belongs to its network: with another one, a new socket, unless someone is in a session, which goes on while
    // the old line lives. / Un socket es de su red: con otra, un socket nuevo, salvo que haya alguien en una sesión, que sigue
    // mientras viva la línea vieja.
    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(available: Network) {
            main.post {
                val changed = (network != null) && (network != available)
                network = available
                backoff.reset()
                if (changed && meshAgent?.people().isNullOrEmpty()) drop()
                connect()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AgentSettings.load(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.connection), NotificationManager.IMPORTANCE_LOW))
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION, notification(), type)
        ContextCompat.registerReceiver(this, battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networks)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AgentSettings.load(this)
        when (intent?.action) {
            CONNECT -> { AgentSettings.pause(this, false); connectionFault = null; backoff.reset() }
            DISCONNECT -> AgentSettings.pause(this, true)
            END_SESSIONS -> meshAgent?.tunnels?.toList()?.forEach { it.Stop() }
        }
        if (!AgentSettings.wantsConnection) {
            drop()
            changed()
            stopSelf()
            return START_NOT_STICKY
        }
        // Another server than the one in use. / Otro servidor distinto del que se usa.
        if ((meshAgent != null) && (meshAgent?.link != AgentSettings.server)) drop()
        connect()
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(battery)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks)
        drop()
        changed()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun connect() {
        main.removeCallbacks(retry)
        val link = AgentSettings.server
        if ((meshAgent != null) || !AgentSettings.wantsConnection || (link == null)) return
        val host = getServerHostFromLink(link)
        val hash = getServerHashFromLink(link)
        val group = getDevGroupFromLink(link)
        if ((host == null) || (hash == null) || (group == null)) return
        AgentCertificateManager.ensureAgentCertificate(this)?.let { error ->
            val key = "conexion/verificar-identidad/dependencia-caida"
            if (connectionFault != key) Faults.report(key, error)
            connectionFault = key
            main.postDelayed(retry, backoff.next())
            changed()
            return
        }
        meshAgent = MeshAgent(this, host, hash, group, link).also { it.Start() }
        changed()
    }

    private fun drop() {
        main.removeCallbacks(retry)
        val agent = meshAgent
        meshAgent = null
        agent?.Stop()
    }

    override fun agentStateChanged() {
        main.post {
            when (meshAgent?.state) {
                3 -> backoff.reset()
                0 -> {
                    meshAgent = null
                    if (AgentSettings.wantsConnection) {
                        val wait = backoff.next()
                        Log.i(TAG, "Disconnected, trying again in ${wait / 1000} s")
                        main.removeCallbacks(retry)
                        main.postDelayed(retry, wait)
                    }
                }
            }
            changed()
        }
    }

    override fun refreshInfo() { main.post { changed() } }

    private fun changed() {
        if (AgentSettings.wantsConnection) getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification())
        onChange?.invoke()
    }

    private fun notification(): Notification {
        val people = meshAgent?.people() ?: emptyList()
        val server = getServerHostFromLink(AgentSettings.server) ?: ""
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_message)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setPriority(NotificationCompat.PRIORITY_LOW).setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true)
        if (people.isEmpty()) {
            builder.setContentTitle(getString(if (meshAgent?.state == 3) R.string.connected else R.string.connecting)).setContentText(server)
        } else {
            builder.setContentTitle(peopleText(this, people)).setContentText(server)
                .addAction(0, getString(R.string.end_sessions), PendingIntent.getService(this, 1, intent(this, END_SESSIONS), PendingIntent.FLAG_IMMUTABLE))
        }
        return builder.build()
    }

    override fun showAlertMessage(title: String, msg: String) = Question.tell(this, title, msg)

    override fun showToastMessage(msg: String) { main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() } }

    // The smooth way when it needs no dialog (PROJECT_MEDIA allowed), then screenshots, and the system dialog as a last resort.
    // La vía fluida si no pide aviso; si no, capturas; y el aviso del sistema como último recurso.
    override fun startProjection() {
        if (g_ScreenCaptureService != null) return
        if (!isProjectMediaAllowed(this) && ScreenCaptureService.screenshotsAvailable()) startService(ScreenCaptureService.getScreenshotsIntent(this))
        else launchActivity(Intent(this, ProjectionActivity::class.java))
    }

    override fun stopProjection() { if (g_ScreenCaptureService != null) startService(ScreenCaptureService.getStopIntent(this)) }

    override fun runOnUiThread(action: () -> Unit) { main.post(action) }

    override fun launchActivity(intent: Intent) = startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    companion object {
        private const val TAG = "MeshAgentService"
        private const val NOTIFICATION = 2001
        private const val CHANNEL = "MeshAgentServiceChannel"
        private const val CONNECT = "connect"
        private const val DISCONNECT = "disconnect"
        private const val END_SESSIONS = "end-sessions"

        /** Told of every change, while the main screen is open. / Se entera de cada cambio, con la pantalla principal abierta. */
        var onChange: (() -> Unit)? = null

        private fun intent(context: Context, action: String?) = Intent(context, MeshAgentService::class.java).setAction(action)

        /** Starts it if the device should be connected. / Lo arranca si el aparato debe estar conectado. */
        fun start(context: Context) { if (AgentSettings.wantsConnection) ContextCompat.startForegroundService(context, intent(context, null)) }
        fun connect(context: Context) = ContextCompat.startForegroundService(context, intent(context, CONNECT))
        fun disconnect(context: Context) = ContextCompat.startForegroundService(context, intent(context, DISCONNECT))
        fun endSessions(context: Context) = ContextCompat.startForegroundService(context, intent(context, END_SESSIONS))

        fun peopleText(context: Context, people: List<String>): String =
            if (people.size == 1) context.getString(R.string.session_started, people[0])
            else context.resources.getQuantityString(R.plurals.sessions, people.size, people.size)
    }
}
