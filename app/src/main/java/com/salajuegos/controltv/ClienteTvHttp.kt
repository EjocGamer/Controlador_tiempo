package com.salajuegos.controltv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

data class RespuestaTv(
    val ok: Boolean,
    val encendida: Boolean,
    val modo: String,
    val segundos: Int,
    val mute: Boolean,
    val volumen: Int,
    val bloqueoVisible: Boolean,
    val otaEstado: String = "IDLE",
    val otaDetalle: String = "",
    val hdmiUri: String = "",
    val mac: String = ""
)

object ClienteTvHttp {
    private const val PUERTO_TV = 8765
    private val candadosPorIp = ConcurrentHashMap<String, Mutex>()

    private fun obtenerMutex(ip: String): Mutex {
        return candadosPorIp.getOrPut(ip) { Mutex() }
    }

    suspend fun consultarEstado(ip: String, esManual: Boolean = false): RespuestaTv? =
        withContext(Dispatchers.IO) {
            ejecutarConReintento(
                ip = ip,
                ruta = "/estado",
                metodo = "GET",
                payload = null,
                intentos = if (esManual) 2 else 1,
                timeoutMs = if (esManual) 2000 else 1800
            )
        }

    suspend fun enviarAccion(
        ip: String,
        accion: String,
        minutos: Int = 0,
        porcentaje: Int = -1,
        ts: Long = 0L,
        url: String = "",
        intentos: Int = 2,
        timeoutMs: Int = 2000
    ): RespuestaTv? = withContext(Dispatchers.IO) {
        val json = JSONObject().apply {
            put("accion", accion)
            if (minutos != 0) put("minutos", minutos)
            if (porcentaje in 0..100) put("porcentaje", porcentaje)
            if (ts > 0L) put("ts", ts)
            if (url.isNotBlank()) put("url", url)
        }
        ejecutarConReintento(
            ip = ip,
            ruta = "/accion",
            metodo = "POST",
            payload = json.toString(),
            intentos = intentos,
            timeoutMs = timeoutMs
        )
    }

    private suspend fun ejecutarConReintento(
        ip: String,
        ruta: String,
        metodo: String,
        payload: String?,
        intentos: Int,
        timeoutMs: Int
    ): RespuestaTv? {
        return obtenerMutex(ip).withLock {
            for (intento in 1..intentos) {
                val respuesta = ejecutarHttpUnico(
                    ip = ip,
                    ruta = ruta,
                    metodo = metodo,
                    payload = payload,
                    timeoutMs = timeoutMs
                )
                if (respuesta != null) {
                    return@withLock respuesta
                }
                if (intento < intentos) {
                    delay(180L * intento)
                }
            }
            null
        }
    }

    private fun ejecutarHttpUnico(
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
                bloqueoVisible = obj.optBoolean("bloqueoVisible", false),
                otaEstado = obj.optString("otaEstado", "IDLE"),
                otaDetalle = obj.optString("otaDetalle", ""),
                hdmiUri = obj.optString("hdmiUri", ""),
                mac = obj.optString("mac", "")
            )
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
