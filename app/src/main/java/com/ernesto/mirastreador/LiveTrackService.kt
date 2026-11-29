package com.ernesto.mirastreador

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Modo "en vivo": mantiene la app consultando el panel del proveedor con la
 * pantalla apagada. Es un servicio en primer plano con notificación persistente;
 * sin ella Android detiene el proceso en cuanto se bloquea el teléfono.
 *
 * Sigue sin haber SMS ni servidor propio: solo se lee el servidor de dagps.net
 * con las credenciales del usuario.
 */
class LiveTrackService : Service() {

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var started = false

    private val tick = object : Runnable {
        override fun run() {
            val id = TrackerStore.currentId(this@LiveTrackService)
            if (!TrackerStore.webLiveOn(this@LiveTrackService) ||
                !TrackerStore.webOn(this@LiveTrackService, id)
            ) {
                stopSelf()
                return
            }
            WebSync.sync(this@LiveTrackService, id)
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("web-live").apply { start() }
        handler = Handler(thread.looper)
        startForeground(NOTIF_ID, notification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!started) {
            started = true
            handler.post(tick) // primera consulta inmediata
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        thread.quit()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): android.app.Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL, "Seguimiento en vivo", NotificationManager.IMPORTANCE_LOW
                    ).apply { description = "Consulta del panel del rastreador en segundo plano" }
                )
            }
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Mi Rastreador · en vivo")
            .setContentText("Consultando el panel cada ${INTERVAL_MS / 1000} s")
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val CHANNEL = "web_live"
        private const val NOTIF_ID = 77
        const val INTERVAL_MS = 45_000L

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, LiveTrackService::class.java))
        }

        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, LiveTrackService::class.java))
    }
}
