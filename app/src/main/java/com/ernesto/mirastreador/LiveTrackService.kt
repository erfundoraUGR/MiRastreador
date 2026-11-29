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
    private var failures = 0

    private val tick = object : Runnable {
        override fun run() {
            val id = TrackerStore.currentId(this@LiveTrackService)
            if (!TrackerStore.webLiveOn(this@LiveTrackService, id) ||
                !TrackerStore.webOn(this@LiveTrackService, id)
            ) {
                stopSelf()
                return
            }
            // Solo el servicio sondea mientras el vivo está activo: el worker se salta.
            val r = WebSync.sync(this@LiveTrackService, id)
            failures = r.failCount
            val delay = if (r.ok) INTERVAL_MS else WebSync.backoffMs(failures)
            try {
                startForeground(NOTIF_ID, notification(r.ok, r.reason))
            } catch (_: Exception) {
            }
            handler.postDelayed(this, delay)
        }
    }

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("web-live").apply { start() }
        handler = Handler(thread.looper)
        startForeground(NOTIF_ID, notification(true, ""))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val id = TrackerStore.currentId(this)
            TrackerStore.setWebLive(this, false, id)
            stopSelf()
            return START_NOT_STICKY
        }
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

    private fun notification(ok: Boolean, reason: String): android.app.Notification {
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
        val stop = PendingIntent.getService(
            this, 1, Intent(this, LiveTrackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (ok) "Consultando el panel cada ${INTERVAL_MS / 1000} s"
        else "Sin conexión: reintentando. ${reason.take(60)}"
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(if (ok) "Mi Rastreador · en vivo" else "Mi Rastreador · reconectando")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Detener", stop)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val CHANNEL = "web_live"
        private const val NOTIF_ID = 77
        const val INTERVAL_MS = 45_000L
        const val ACTION_STOP = "com.ernesto.mirastreador.STOP_LIVE"

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, LiveTrackService::class.java))
        }

        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, LiveTrackService::class.java))
    }
}
