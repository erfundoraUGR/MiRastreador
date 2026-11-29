package com.ernesto.mirastreador

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import java.util.Locale

/** Lee los SMS que llegan de cualquiera de los rastreadores, aunque la app esté cerrada. */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return

        val pending = goAsync()
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        executor.execute {
            try {
                process(ctx.applicationContext, parts.map { it.originatingAddress to (it.messageBody ?: "") })
            } finally {
                pending.finish()
                executor.shutdown()
            }
        }
    }

    private fun process(ctx: Context, parts: List<Pair<String?, String>>) {
        val id = TrackerStore.findByPhone(ctx, parts.firstOrNull()?.first) ?: return
        val body = parts.joinToString("") { it.second }
        val now = System.currentTimeMillis()
        val name = TrackerStore.name(ctx, id)

        TrackerStore.setLastReply(ctx, body, now, id)
        val status = SmsParser.status(body)
        if (status != null) TrackerStore.setStatus(ctx, status, id)
        // El rastreador respondió: se reanuda el seguimiento si estaba pausado
        TrackerStore.setMisses(ctx, 0, id)
        if (TrackerStore.autoPaused(ctx, id)) TrackerStore.setAutoPaused(ctx, false, id)

        val pos = SmsParser.parse(body, now)
        if (pos != null) TrackerStore.add(ctx, pos, id)

        var notified = false
        var startVigil = false

        // 1. Alarmas que envía el propio rastreador
        SmsParser.alarmKind(body)?.let { kind ->
            Alerts.alarm(ctx, "¡$kind! · $name", body.take(300), id)
            AlertEngine.log(ctx, id, kind, now)
            notified = true
            if (kind != "Batería baja") startVigil = true
        }

        // 2. Saldo de la SIM
        SmsParser.balance(body)?.let { b ->
            TrackerStore.setBalance(ctx, b, now, id)
            val min = TrackerStore.balanceMin(ctx, id)
            if (min > 0 && b < min) {
                Alerts.alarm(ctx, "Saldo bajo · $name",
                    String.format(Locale.US, "La SIM del rastreador tiene %.2f de saldo (aviso por debajo de %.2f).", b, min), id)
                AlertEngine.log(ctx, id, "Saldo bajo", now)
                notified = true
            } else if (!notified && pos == null) {
                Alerts.info(ctx, "Saldo de la SIM · $name",
                    String.format(Locale.US, "Saldo: %.2f", b), Alerts.ID_REPLY, id)
                notified = true
            }
        }

        // 3. Reglas compartidas con el panel (geocercas, velocidad, batería, ACC)
        if (AlertEngine.evaluate(ctx, id, pos = pos, status = status, now = now)) notified = true

        if (pos != null && !notified) {
            Alerts.info(ctx, "Nueva posición de $name",
                String.format(Locale.US, "%.5f, %.5f · %.1f km/h", pos.lat, pos.lon, pos.speedKmh),
                Alerts.ID_POSITION, id)
        } else if (pos == null && !notified) {
            Alerts.info(ctx, "Respuesta de $name", body.take(300), Alerts.ID_REPLY, id)
        }

        // 4. Modo vigilancia tras una alarma
        if (startVigil && TrackerStore.vigilOn(ctx, id)) {
            VigilanceWorker.start(ctx, id, sendNow = pos == null)
        }

        ctx.sendBroadcast(Intent(TrackerStore.ACTION_UPDATE).setPackage(ctx.packageName))
        TrackerWidget.updateAll(ctx)
    }
}
