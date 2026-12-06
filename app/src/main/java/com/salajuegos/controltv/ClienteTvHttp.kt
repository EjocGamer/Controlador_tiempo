package com.salajuegos.controltv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

data class RespuestaTv(
    val ok: Boolean,
    val encendida: Boolean,
    val modo: String,
    val segundos: Int,
    val mute: Boolean,
    val volumen: Int,
    val bloqueoVisible: Boolean
)

object ClienteTvHttp {
    private const val PUERTO_TV = 8765

    suspend fun consultarEstado(ip: String, esManual: Boolean = false): RespuestaTv? =
        withContext(Dispatchers.IO) {
            ejecutarHttp(
                ip = ip,
                ruta = "/estado",
                metodo = "GET",
                payload = null,
                timeoutMs = if (esManual) 750 else 500
            )
        }

    suspend fun enviarAccion(
        ip: String,
        accion: String,
        minutos: Int = 0,
        porcentaje: Int = -1,
        ts: Long = 0L
    ): RespuestaTv? = withContext(Dispatchers.IO) {
        val json = JSONObject().apply {
            put("accion", accion)
            if (minutos != 0) put("minutos", minutos)
            if (porcentaje in 0..100) put("porcentaje", porcentaje)
            if (ts > 0L) put("ts", ts)
        }
        ejecutarHttp(
            ip = ip,
            ruta = "/accion",
            metodo = "POST",
            payload = json.toString(),
            timeoutMs = 850
        )
    }

    private fun ejecutarHttp(
        ip: String,
        ruta: String,
        metodo: String,
        payload: String?,
        timeoutMs: Int
    ): RespuestaTv? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("http://$ip:$PUERTO_TV$ruta")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = metodo
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
                setRequestProperty("Connection", "close")
                if (payload != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }

            if (payload != null) {
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                    writer.write(payload)
                    writer.flush()
                }
            }

            if (conn.responseCode != 200) return null

            val texto = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val obj = JSONObject(texto)
            if (!obj.optBoolean("ok", false)) return null

            RespuestaTv(
                ok = true,
                encendida = obj.optBoolean("encendida", false),
                modo = obj.optString("modo", "NONE"),
                segundos = obj.optInt("segundos", 0),
                mute = obj.optBoolean("mute", false),
                volumen = obj.optInt("volumen", 50).coerceIn(0, 100),
                bloqueoVisible = obj.optBoolean("bloqueoVisible", false)
            )
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
