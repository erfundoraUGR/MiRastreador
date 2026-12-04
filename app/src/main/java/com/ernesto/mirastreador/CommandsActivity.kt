package com.ernesto.mirastreador

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Panel de comandos SMS. Tocar = enviar (con confirmación). Mantener pulsado = editar. */
class CommandsActivity : SecureActivity() {

    private lateinit var list: LinearLayout
    private lateinit var tvReply: TextView
    private val fmt = SimpleDateFormat("dd/MM HH:mm", Locale("es"))

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = showReply()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_commands)
        setupBar("Comandos · ${TrackerStore.name(this)}")

        list = findViewById(R.id.commandList)
        tvReply = findViewById(R.id.tvReply)
        findViewById<MaterialButton>(R.id.btnCustom).setOnClickListener { customDialog() }
        buildRows()
    }

    override fun onResume() {
        super.onResume()
        ContextCompat.registerReceiver(
            this, receiver, IntentFilter(TrackerStore.ACTION_UPDATE), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        showReply()
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildRows() {
        list.removeAllViews()
        val semibold = ResourcesCompat.getFont(this, R.font.inter_semibold)
        Commands.all.forEach { cmd ->
            val row = LinearLayout(this)
            row.orientation = LinearLayout.VERTICAL
            row.background = ContextCompat.getDrawable(this, R.drawable.bg_row)
            row.setPadding(dp(16), dp(14), dp(16), dp(14))
            row.isClickable = true
            row.isFocusable = true

            val title = TextView(this)
            title.text = cmd.label
            title.textSize = 15f
            title.typeface = semibold
            title.setTextColor(ContextCompat.getColor(this, if (cmd.danger) R.color.danger else R.color.ink))

            val sms = TextView(this)
            sms.text = Commands.preview(this, cmd)
            sms.textSize = 13f
            sms.typeface = android.graphics.Typeface.MONOSPACE
            sms.setTextColor(ContextCompat.getColor(this, R.color.muted))
            sms.setPadding(0, dp(3), 0, 0)

            row.addView(title)
            row.addView(sms)
            row.setOnClickListener { confirmSend(cmd) }
            row.setOnLongClickListener { editTemplate(cmd); true }

            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8)
            list.addView(row, lp)
        }
    }

    private fun needsArg(cmd: TrackerCommand): Boolean =
        Commands.template(this, cmd.id).contains("{arg}")

    private fun confirmSend(cmd: TrackerCommand) {
        if (needsArg(cmd)) askArg(cmd) else confirmSend(cmd, null)
    }

    private fun askArg(cmd: TrackerCommand) {
        val hint = cmd.argHint ?: "Dato del comando"
        val input = EditText(this)
        input.setText(cmd.argDefault)
        input.hint = hint
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        AlertDialog.Builder(this)
            .setTitle(cmd.label)
            .setMessage("${cmd.help}\n\nEscribe ${hint.lowercase()}.")
            .setView(padded(input))
            .setPositiveButton("Continuar") { _, _ ->
                val arg = input.text.toString().trim()
                if (arg.isEmpty()) {
                    Toast.makeText(this, "Falta el dato: $hint", Toast.LENGTH_LONG).show()
                } else {
                    confirmSend(cmd, arg)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmSend(cmd: TrackerCommand, arg: String?) {
        val text = Commands.text(this, cmd.id, arg = arg)
        val msg = StringBuilder()
        if (cmd.help.isNotBlank()) msg.append(cmd.help).append("\n\n")
        msg.append("Se enviará este SMS a ${TrackerStore.name(this)}:\n\n").append(text)
        val d = AlertDialog.Builder(this)
            .setTitle(cmd.label)
            .setMessage(msg.toString())
            .setPositiveButton(if (cmd.danger) "Sí, enviar" else "Enviar") { _, _ -> send(text) }
            .setNegativeButton("Cancelar", null)
        if (cmd.danger) d.setIcon(android.R.drawable.ic_dialog_alert)
        d.show()
    }

    private fun send(text: String) {
        val err = SmsSender.send(this, text)
        if (err == null) {
            Toast.makeText(this, "Enviado: $text", Toast.LENGTH_LONG).show()
        } else if (!SmsPermission.canSend(this)) {
            SmsPermission.help(this)
        } else {
            Toast.makeText(this, err, Toast.LENGTH_LONG).show()
        }
        showReply()
    }

    private fun editTemplate(cmd: TrackerCommand) {
        val input = EditText(this)
        input.setText(Commands.template(this, cmd.id))
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        AlertDialog.Builder(this)
            .setTitle("Editar: ${cmd.label}")
            .setMessage("Escribe el comando tal como lo pide el manual de tu rastreador. {p} se sustituye por la contraseña y {arg} por el dato que escribas al enviarlo.\n\nPredeterminado: ${cmd.template}")
            .setView(padded(input))
            .setPositiveButton("Guardar") { _, _ ->
                TrackerStore.setCommandTemplate(this, cmd.id, input.text.toString())
                buildRows()
            }
            .setNeutralButton("Restaurar") { _, _ ->
                TrackerStore.setCommandTemplate(this, cmd.id, null)
                buildRows()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun customDialog() {
        val input = EditText(this)
        input.hint = "p. ej. acc {p}"
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        AlertDialog.Builder(this)
            .setTitle("Comando personalizado")
            .setMessage("{p} se sustituye por la contraseña del rastreador.")
            .setView(padded(input))
            .setPositiveButton("Enviar") { _, _ ->
                val t = input.text.toString().trim()
                if (t.isNotEmpty()) send(TrackerStore.fillCommand(this, t))
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showReply() {
        val req = TrackerStore.lastRequestAt(this)
        val r = TrackerStore.lastReply(this)
        val err = TrackerStore.smsError(this)
        val reply = when {
            err.isNotBlank() -> err
            r == null && req == 0L -> "Todavía no ha llegado ninguna respuesta."
            r == null -> "Esperando respuesta del rastreador…"
            req > r.second -> "Esperando respuesta del rastreador…\n\nAnterior (${fmt.format(Date(r.second))}):\n${r.first}"
            else -> "${fmt.format(Date(r.second))}\n\n${r.first}"
        }
        val last = TrackerStore.commandHistory(this).lastOrNull()
        val correlated = if (last == null) "" else
            "\n\nÚltimo comando enviado (${fmt.format(Date(last.second))}):\n${last.first}" +
                if (r != null && last.second <= r.second) "\nEstado: respondido después del envío." else "\nEstado: sin respuesta todavía."
        tvReply.text = reply + correlated
    }

    private fun padded(v: android.view.View): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(v)
        return box
    }
}
