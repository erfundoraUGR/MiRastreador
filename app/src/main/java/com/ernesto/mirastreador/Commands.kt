package com.ernesto.mirastreador

import android.content.Context

/**
 * Un comando SMS.
 * {p} se sustituye por la contraseña del rastreador.
 * {arg} se sustituye por el dato que pida el comando (número, APN, huso horario…).
 */
data class TrackerCommand(
    val id: String,
    val label: String,
    val template: String,
    val help: String,
    val danger: Boolean = false,
    val argHint: String? = null,
    val argDefault: String = ""
)

/**
 * Comandos predefinidos según el manual del rastreador.
 * La sintaxis varía según el firmware, por eso cada uno se puede editar
 * manteniéndolo pulsado en la pantalla de comandos.
 */
object Commands {
    val all = listOf(
        // Comandos principales de la app.
        TrackerCommand("locate", "Pedir ubicación", "smslink{p}",
            "El rastreador responde con sus coordenadas y un enlace de mapa. Si tu modelo usa otro comando, edítalo manteniéndolo pulsado."),

        // Comandos del manual.
        TrackerCommand("admin", "Añadir número de administrador", "admin {p} {arg}",
            "El rastreador admite hasta 5 números de administrador. Escribe el número tal como lo pide el manual (con prefijo si hace falta).",
            argHint = "Número de teléfono del administrador"),
        TrackerCommand("noadmin", "Quitar número de administrador", "noadmin {p} {arg}",
            "Deja de recibir los avisos en ese número.",
            argHint = "Número de teléfono del administrador"),
        TrackerCommand("apn", "Configurar APN", "APN{p} {arg}",
            "Nombre del punto de acceso (APN) de la tarjeta SIM del rastreador. Ejemplos: internet, movistar, cubacel.",
            argHint = "Nombre del APN"),
        TrackerCommand("timezone", "Configurar zona horaria", "time zone{p} {arg}",
            "1 = este 1, -1 = oeste 1. En Cuba se suele usar -4, el mismo que el panel web. Normalmente no hace falta cambiarla.",
            argHint = "Huso horario", argDefault = "-4"),
        TrackerCommand("timezone_half", "Configurar zona horaria y media", "Time zone {p} {arg}",
            "Para husos con media hora. Ejemplo del manual: 8 30 = este 8:30. Normalmente no hace falta cambiarla.",
            argHint = "Huso y minutos (p. ej. 8 30)", argDefault = "8 30"),
        TrackerCommand("fix", "Intervalo de rastreo", "fix030s***n{p}",
            "fix030s***n{p}: el rastreador reporta cada 30 segundos. Cambia 030 por los segundos que quieras (060, 120…)."),
        TrackerCommand("acc", "Activar alarma ACC", "acc {p}",
            "Avisa cuando cambia el contacto (ACC) del vehículo."),
        TrackerCommand("noacc", "Desactivar alarma ACC", "Noacc {p}",
            "Deja de avisar de los cambios de contacto (ACC)."),
        TrackerCommand("cut", "Cortar combustible o corriente", "Cut{p}",
            "Requiere el relé instalado. El manual recomienda usarlo con el vehículo a menos de 20 km/h.",
            danger = true),
        TrackerCommand("stop", "Detener el vehículo", "Stop {p}",
            "Corte rápido de combustible o corriente. Requiere el relé. Úsalo SOLO con el vehículo detenido o a baja velocidad.",
            danger = true),
        TrackerCommand("resume", "Restablecer combustible o corriente", "resume {p}",
            "Vuelve a permitir el arranque y la marcha del vehículo."),

        // Comandos que ya tenía la app y no aparecen en esta página del manual.
        TrackerCommand("status", "Estado del equipo", "check{p}",
            "Batería, señal GSM y GPS."),
        TrackerCommand("params", "Ver configuración", "param{p}",
            "APN, servidor, intervalos y números configurados."),
        TrackerCommand("balance", "Consultar saldo de la SIM", "balance{p} *222#",
            "Pide al rastreador que consulte el saldo de su SIM (*222# en Cubacel) y te reenvíe la respuesta. No todos los modelos lo admiten."),
        TrackerCommand("reset", "Reiniciar rastreador", "reset{p}",
            "Reinicia el equipo. No borra la configuración.")
    )

    fun byId(id: String): TrackerCommand = all.first { it.id == id }

    /** Plantilla actual (la editada por el usuario o la predeterminada). */
    fun template(ctx: Context, cmd: String): String =
        TrackerStore.commandTemplate(ctx, cmd) ?: byId(cmd).template

    /** Texto final listo para enviar al rastreador indicado. */
    fun text(
        ctx: Context,
        cmd: String,
        trackerId: String = TrackerStore.currentId(ctx),
        arg: String? = null
    ): String {
        var text = TrackerStore.fillCommand(ctx, template(ctx, cmd), trackerId)
        if (arg != null) text = text.replace("{arg}", arg.trim())
        return text
    }

    /** Texto que se muestra en la lista, con el dato pendiente entre corchetes. */
    fun preview(ctx: Context, cmd: TrackerCommand): String {
        val value = if (template(ctx, cmd.id).contains("{arg}"))
            "[${(cmd.argHint ?: "dato").lowercase()}]" else ""
        return text(ctx, cmd.id, arg = value)
    }
}
