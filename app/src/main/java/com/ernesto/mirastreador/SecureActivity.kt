package com.ernesto.mirastreador

import android.content.Context
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat

/** Bloqueo con huella, rostro o el PIN/patrón del teléfono. */
object LockHelper {
    private val AUTH = BiometricManager.Authenticators.BIOMETRIC_WEAK or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL

    fun available(ctx: Context): Boolean =
        BiometricManager.from(ctx).canAuthenticate(AUTH) == BiometricManager.BIOMETRIC_SUCCESS

    fun info(): BiometricPrompt.PromptInfo = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Mi Rastreador")
        .setSubtitle("Desbloquea para continuar")
        .setAllowedAuthenticators(AUTH)
        .build()
}

/**
 * Base de todas las pantallas: pide desbloqueo al abrir la app o al volver
 * tras más de un minuto fuera, si el bloqueo está activado.
 */
open class SecureActivity : AppCompatActivity() {

    private var lockDialog: AlertDialog? = null

    override fun onResume() {
        super.onResume()
        checkLock()
    }

    override fun onPause() {
        super.onPause()
        if (!prompting && lockDialog?.isShowing != true) lastActive = System.currentTimeMillis()
    }

    override fun onDestroy() {
        lockDialog?.dismiss()
        lockDialog = null
        super.onDestroy()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    /** Barra superior clara para las pantallas secundarias. */
    protected fun setupBar(title: String) {
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.elevation = 0f
        supportActionBar?.title = title
    }

    /**
     * Si el desbloqueo falla o el usuario lo cancela, la app ya no se cierra:
     * se queda bloqueada y ofrece reintentar o salir de forma explícita.
     */
    private fun showLockDialog(errorCode: Int, errString: CharSequence) {
        if (isFinishing || isDestroyed || lockDialog?.isShowing == true) return
        val message = when (errorCode) {
            BiometricPrompt.ERROR_LOCKOUT ->
                "Demasiados intentos. Puedes reintentar o desbloquear con el PIN/patrón del teléfono."
            BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                "El sensor está bloqueado. Desbloquea con el PIN/patrón del teléfono."
            BiometricPrompt.ERROR_USER_CANCELED,
            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
            BiometricPrompt.ERROR_CANCELED ->
                "La app sigue bloqueada. Pulsa «Reintentar» para desbloquear o «Salir» para cerrarla."
            else ->
                "No se pudo desbloquear: $errString\n\nPuedes reintentar o salir."
        }
        lockDialog = AlertDialog.Builder(this)
            .setTitle("Mi Rastreador bloqueado")
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton("Reintentar") { _, _ ->
                lockDialog = null
                checkLock()
            }
            .setNegativeButton("Salir") { _, _ ->
                lockDialog = null
                finishAffinity()
            }
            .show()
    }

    private fun checkLock() {
        if (!TrackerStore.lockOn(this) || prompting) return
        if (unlocked && System.currentTimeMillis() - lastActive < GRACE_MS) return
        if (!LockHelper.available(this)) return

        val content = findViewById<View>(android.R.id.content)
        content.visibility = View.INVISIBLE
        prompting = true
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    prompting = false
                    unlocked = true
                    lastActive = System.currentTimeMillis()
                    lockDialog?.dismiss()
                    lockDialog = null
                    content.visibility = View.VISIBLE
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    prompting = false
                    unlocked = false
                    // Antes se cerraba la app ante cualquier error (incluido cancelar
                    // o girar la pantalla). Ahora se mantiene bloqueada y se ofrece
                    // reintentar o salir de forma explícita.
                    showLockDialog(errorCode, errString)
                }
            })
        prompt.authenticate(LockHelper.info())
    }

    companion object {
        private const val GRACE_MS = 60_000L
        private var unlocked = false
        private var prompting = false
        private var lastActive = 0L
    }
}
