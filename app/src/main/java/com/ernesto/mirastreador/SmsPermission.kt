package com.ernesto.mirastreador

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat

/** Ayuda para conceder los permisos de SMS, incluido el bloqueo de Android 13+. */
object SmsPermission {

    fun canSend(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED

    fun granted(ctx: Context): Boolean =
        canSend(ctx) &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECEIVE_SMS) ==
            PackageManager.PERMISSION_GRANTED

    fun openSettings(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            // Si el fabricante no expone esta pantalla, el usuario aún puede
            // llegar por Ajustes → Aplicaciones → Mi Rastreador.
        }
    }

    /**
     * Explica cómo activar el permiso cuando Android ya no muestra el diálogo:
     * suele pasar tras denegarlo dos veces o en APK instalados fuera de Play.
     */
    fun help(activity: Activity) {
        val message = if (Build.VERSION.SDK_INT >= 33) {
            "Android puede bloquear los permisos de SMS en apps instaladas fuera de Play Store.\n\n" +
                "1. Abre Ajustes → Aplicaciones → Mi Rastreador.\n" +
                "2. Toca el menú ⋮ (arriba a la derecha) y elige «Permitir configuración restringida».\n" +
                "3. Entra en Permisos → SMS y activa «Enviar y ver mensajes SMS».\n\n" +
                "Vuelve a la app y prueba de nuevo."
        } else {
            "Abre Ajustes → Aplicaciones → Mi Rastreador → Permisos → SMS y activa " +
                "«Enviar y ver mensajes SMS».\n\nVuelve a la app y prueba de nuevo."
        }
        AlertDialog.Builder(activity)
            .setTitle("Permiso de SMS")
            .setMessage(message)
            .setPositiveButton("Abrir Ajustes") { _, _ -> openSettings(activity) }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
