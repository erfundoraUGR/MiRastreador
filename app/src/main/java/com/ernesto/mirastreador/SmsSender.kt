package com.ernesto.mirastreador

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat

object SmsSender {

    const val ACTION_SENT = "com.ernesto.mirastreador.SMS_SENT"

    /** Envía un SMS al rastreador. Devuelve null si se aceptó para envío, o el motivo del fallo. */
    fun send(ctx: Context, text: String, trackerId: String = TrackerStore.currentId(ctx)): String? {
        val phone = TrackerStore.phone(ctx, trackerId)
        if (phone.isBlank()) return "Configura primero el número del rastreador"
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED)
            return "Falta el permiso de SMS. Actívalo en Ajustes → Aplicaciones → Mi Rastreador → Permisos → SMS"
        return try {
            // El chip «esperando respuesta» solo se activa cuando el sistema confirma
            // que el SMS salió; antes podía quedarse colgado si Fallia el envío.
            val code = (text.hashCode() and 0xFFFF) xor (System.currentTimeMillis() and 0xFFFF).toInt()
            val intent = Intent(ACTION_SENT)
                .setPackage(ctx.packageName)
                .putExtra(Alerts.EXTRA_TRACKER, trackerId)
                .putExtra("text", text)
            val sent = PendingIntent.getBroadcast(
                ctx, code, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager(ctx).sendTextMessage(phone, null, text, sent, null)
            TrackerStore.addCommand(ctx, text, trackerId)
            TrackerWidget.updateAll(ctx)
            null
        } catch (e: Exception) {
            "No se pudo enviar el SMS: ${e.message}"
        }
    }

    @Suppress("DEPRECATION")
    private fun manager(ctx: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java)
        else SmsManager.getDefault()
}
