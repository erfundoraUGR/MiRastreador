package com.ernesto.mirastreador

import org.json.JSONObject

/** Ficha del dispositivo, construida solo con campos que envió el panel. */
class DeviceInfo(val json: JSONObject) {
    fun lines(): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = json.opt(k)?.toString().orEmpty().trim()
            if (v.isNotBlank() && v != "null") {
                val label = LABELS[k] ?: k.replaceFirstChar { it.uppercase() }
                out += label to v.take(120)
            }
        }
        return out
    }

    override fun toString(): String = lines().joinToString("\n") { "${it.first}: ${it.second}" }

    companion object {
        private val LABELS = mapOf(
            "imei" to "IMEI", "deviceId" to "IMEI", "sim" to "SIM", "iccid" to "ICCID",
            "plateNumber" to "Matrícula", "plate" to "Matrícula", "vin" to "VIN",
            "model" to "Modelo", "expire_date" to "Vencimiento", "expireDate" to "Vencimiento",
            "userName" to "Usuario", "user_name" to "Usuario", "authList" to "Autorizados",
            "phone" to "Teléfono", "contact" to "Contacto", "apn" to "APN",
            "positioning" to "Posicionamiento", "workMode" to "Modo de trabajo"
        )
    }
}
