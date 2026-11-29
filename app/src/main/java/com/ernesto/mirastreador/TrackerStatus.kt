package com.ernesto.mirastreador

/**
 * Datos de estado del rastreador que muestra el panel del proveedor en su
 * globo de información: batería, cobertura GSM, contacto (ACC), tensión de
 * alimentación y dirección.
 *
 * Los valores se guardan como texto ya formateado porque el dispositivo puede
 * enviarlos como porcentaje, voltios o códigos según el firmware.
 */
data class TrackerStatus(
    val battery: String? = null,
    val signal: String? = null,
    val acc: String? = null,
    val voltage: String? = null,
    val address: String? = null,
    val mileage: String? = null,
    val accuracy: String? = null,
    val positioning: String? = null,
    val source: String = "",
    val at: Long = System.currentTimeMillis()
) {
    fun hasData(): Boolean =
        !battery.isNullOrBlank() || !signal.isNullOrBlank() || !acc.isNullOrBlank() ||
            !voltage.isNullOrBlank() || !address.isNullOrBlank()

    companion object {
        private fun number(v: Any?): Pair<String, String>? {
            val s = v?.toString()?.trim().takeUnless { it.isNullOrBlank() } ?: return null
            val clean = s.replace(Regex("""(?i)\s*(?:mv|v|%)$"""), "").trim()
            return s to clean
        }

        fun battery(v: Any?): String? {
            val (raw, clean) = number(v) ?: return null
            val n = clean.toDoubleOrNull() ?: return raw.take(40)
            return if (n in 0.0..100.0) "${n.toInt()}%" else raw.take(40)
        }

        /** Extrae el porcentaje de batería de un valor ya formateado. */
        fun batteryPercent(v: String?): Int? {
            val s = v?.trim()?.removeSuffix("%") ?: return null
            val n = s.toDoubleOrNull() ?: return null
            return if (n in 0.0..100.0) n.toInt() else null
        }

        fun signal(v: Any?): String? {
            val s = v?.toString()?.trim().takeUnless { it.isNullOrBlank() } ?: return null
            val n = s.toDoubleOrNull() ?: return s.take(40)
            return "Nivel ${n.toInt()}"
        }

        fun acc(v: Any?): String? {
            val s = v?.toString()?.trim()?.lowercase() ?: return null
            if (s.isBlank()) return null
            return when {
                s in setOf("1", "true", "on", "encendido", "encendida", "si", "yes", "acc_on") -> "Encendido"
                s in setOf("0", "false", "off", "apagado", "apagada", "no", "acc_off") -> "Apagado"
                else -> s.take(40)
            }
        }

        fun voltage(v: Any?): String? {
            val (raw, clean) = number(v) ?: return null
            if (raw.contains('%')) return raw.take(40)
            val n = clean.toDoubleOrNull() ?: return raw.take(40)
            // Algunos firmware informan en milivoltios.
            return if (n > 100) String.format(java.util.Locale.US, "%.2f V", n / 1000.0)
            else String.format(java.util.Locale.US, "%.2f V", n)
        }

        fun address(v: Any?): String? = v?.toString()?.trim()?.takeIf { it.isNotBlank() }?.take(200)
    }
}
