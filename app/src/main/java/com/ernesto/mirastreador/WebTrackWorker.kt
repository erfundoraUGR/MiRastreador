package com.ernesto.mirastreador

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Sondeo del panel del proveedor cuando la app está cerrada.
 * 15 minutos es el intervalo mínimo fiable de WorkManager en Android.
 * No gasta SMS: el rastreador ya reporta por GPRS a dagps.net.
 *
 * Si el modo en vivo está activo, este trabajo se salta: sería un doble sondeo
 * sobre la misma sesión y con dos hilos distintos.
 */
class WebTrackWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    override fun doWork(): Result {
        val ctx = applicationContext
        TrackerStore.ids(ctx).forEach { id ->
            if (!TrackerStore.webOn(ctx, id) || TrackerStore.webLiveOn(ctx, id)) return@forEach
            WebSync.sync(ctx, id)
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "web_sync"

        fun scheduleAll(ctx: Context) {
            if (TrackerStore.ids(ctx).none {
                    TrackerStore.webOn(ctx, it) && !TrackerStore.webLiveOn(ctx, it)
                }
            ) {
                cancelAll(ctx)
                return
            }
            val req = PeriodicWorkRequestBuilder<WebTrackWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(ctx)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun cancelAll(ctx: Context) = WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
    }
}
