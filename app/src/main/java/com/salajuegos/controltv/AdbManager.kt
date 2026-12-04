package com.salajuegos.controltv

import android.content.Context
import android.util.Base64
import com.tananaev.adblib.AdbBase64
import com.tananaev.adblib.AdbConnection
import com.tananaev.adblib.AdbCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

object AdbManager {
    private const val PREFS_HDMI = "ejoc_hdmi_cache"

    private var crypto: AdbCrypto? = null
    private val candadosPorIp = ConcurrentHashMap<String, Mutex>()
    private val pausaReconexionHasta = ConcurrentHashMap<String, Long>()

    @Synchronized
    private fun obtenerCrypto(context: Context): AdbCrypto {
        crypto?.let { return it }
        val base64 = AdbBase64 { data -> Base64.encodeToString(data, Base64.NO_WRAP) }
        val appCtx = context.applicationContext
        val pubFile = File(appCtx.filesDir, "adb_pub.key")
        val privFile = File(appCtx.filesDir, "adb_priv.key")
        val instancia = if (pubFile.exists() && privFile.exists()) {
            AdbCrypto.loadAdbKeyPair(base64, privFile, pubFile)
        } else {
            AdbCrypto.generateAdbKeyPair(base64).apply { saveAdbKeyPair(privFile, pubFile) }
        }
        crypto = instancia
        return instancia
    }

    suspend fun ejecutar(
        context: Context,
        ip: String,
        comando: String,
        esAccionManual: Boolean = false
    ): String? = withContext(Dispatchers.IO) {
        val mutex = candadosPorIp.getOrPut(ip) { Mutex() }
        mutex.withLock {
            val ahora = System.currentTimeMillis()
            val pausadoHasta = pausaReconexionHasta[ip] ?: 0L
            if (!esAccionManual && ahora < pausadoHasta) {
                return@withContext null
            }

            var socket: Socket? = null
            var conn: AdbConnection? = null
            try {
                socket = Socket()
                socket.soTimeout = 1800
                socket.connect(InetSocketAddress(ip, 5555), 1300)
                conn = AdbConnection.create(socket, obtenerCrypto(context))
                conn.connect()

                pausaReconexionHasta.remove(ip)

                val stream = conn.open("shell:$comando")
                val salida = StringBuilder()
                while (!stream.isClosed) {
                    try {
                        val bytes = stream.read()
                        if (bytes != null) salida.append(String(bytes))
                    } catch (_: Exception) {
                        break
                    }
                }
                salida.toString()
            } catch (_: Exception) {
                pausaReconexionHasta[ip] = System.currentTimeMillis() + 4_000L
                null
            } finally {
                try { conn?.close() } catch (_: Exception) {}
                try { socket?.close() } catch (_: Exception) {}
            }
        }
    }

    suspend fun cambiarAHdmiUniversal(
        context: Context,
        ip: String,
        forzarRedeteccion: Boolean = false
    ): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_HDMI, Context.MODE_PRIVATE)
        val claveUri = "${ip}_hdmi_auto_uri"
        val clavePuerto = "${ip}_hdmi_auto_port"

        var uriGuardada = if (forzarRedeteccion) null else prefs.getString(claveUri, null)
        var puertoDetectado = if (forzarRedeteccion) 0 else prefs.getInt(clavePuerto, 0)

        if (uriGuardada.isNullOrBlank()) {
            val salida = ejecutar(
                context = context,
                ip = ip,
                comando = "dumpsys tv_input; echo '===HDMI_CTL==='; dumpsys hdmi_control 2>/dev/null",
                esAccionManual = true
            )

            if (!salida.isNullOrBlank()) {
                val (inputId, puerto) = detectarHdmiActivo(salida)
                puertoDetectado = puerto
                if (!inputId.isNullOrBlank()) {
                    val codificado = URLEncoder.encode(inputId, "UTF-8")
                    uriGuardada = "content://android.media.tv/passthrough/$codificado"
                    prefs.edit()
                        .putString(claveUri, uriGuardada)
                        .putInt(clavePuerto, puertoDetectado)
                        .apply()
                }
            }
        }

        if (!uriGuardada.isNullOrBlank()) {
            val cmdUri = "am start -a android.intent.action.VIEW -d \"$uriGuardada\" --activity-clear-top --activity-single-top"
            val ok = ejecutar(context, ip, cmdUri, esAccionManual = true) != null
            if (ok) return true
        }

        val keycode = when (puertoDetectado) {
            2 -> "KEYCODE_TV_INPUT_HDMI_2"
            3 -> "KEYCODE_TV_INPUT_HDMI_3"
            4 -> "KEYCODE_TV_INPUT_HDMI_4"
            else -> "KEYCODE_TV_INPUT_HDMI_1"
        }
        return ejecutar(context, ip, "input keyevent $keycode", esAccionManual = true) != null
    }

    private fun detectarHdmiActivo(salidaDumpsys: String): Pair<String?, Int> {
        val bloquesTvInput = salidaDumpsys.substringBefore("===HDMI_CTL===")
        val bloqueHdmiCtl = salidaDumpsys.substringAfter("===HDMI_CTL===", "")

        // 1. Buscar puerto con consola físicamente conectada en hdmi_control (port_id: X, ... connected: true)
        var puertoConectado = 0
        val regexPuertoConectado = Regex("""port_id:\s*(\d+).*?connected:\s*true""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        regexPuertoConectado.find(bloqueHdmiCtl)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            if (it in 1..4) puertoConectado = it
        }

        // 2. Extraer todos los TvInputInfo de tipo HDMI en el sistema
        data class EntradaHdmi(val id: String, val puerto: Int, val conectado: Boolean)
        val entradas = mutableListOf<EntradaHdmi>()

        val lineas = bloquesTvInput.lines()
        for (i in lineas.indices) {
            val linea = lineas[i]
            if (!linea.contains("TvInputInfo{", ignoreCase = true)) continue
            if (!linea.contains("hdmi", ignoreCase = true) && !linea.contains("HW", ignoreCase = true)) continue

            val idMatch = Regex("""id=([^\s,}]+)""").find(linea)?.groupValues?.getOrNull(1) ?: continue
            val ventanaContexto = lineas.subList(maxOf(0, i - 2), minOf(lineas.size, i + 6)).joinToString(" ")

            val puerto = Regex("""hdmi_port=(\d+)""", RegexOption.IGNORE_CASE)
                .find(ventanaContexto)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: Regex("""[Hh][Dd][Mm][Ii][_\s]?(\d+)""").find(idMatch)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: 0

            val conectado = ventanaContexto.contains("isConnected=true", ignoreCase = true) ||
                    ventanaContexto.contains("mIsConnected=true", ignoreCase = true) ||
                    ventanaContexto.contains("status=CONNECTED", ignoreCase = true) ||
                    ventanaContexto.contains("state=0", ignoreCase = true) ||
                    (puertoConectado > 0 && puerto == puertoConectado)

            entradas.add(EntradaHdmi(idMatch, puerto, conectado))
        }

        val elegida = entradas.firstOrNull { it.conectado }
            ?: entradas.firstOrNull { it.puerto == puertoConectado && puertoConectado > 0 }
            ?: entradas.minByOrNull { if (it.puerto > 0) it.puerto else 99 }

        if (elegida != null) {
            return Pair(elegida.id, if (elegida.puerto > 0) elegida.puerto else puertoConectado.coerceAtLeast(1))
        }

        // 3. Respaldo genérico si el fabricante usa otro formato de línea
        val regexIdFallback = Regex("""([a-zA-Z0-9._]+/\.?[a-zA-Z0-9._]*[Hh][Dd][Mm][Ii][a-zA-Z0-9._/]*)""")
        val fallbackId = regexIdFallback.findAll(bloquesTvInput)
            .map { it.groupValues[1] }
            .distinct()
            .sorted()
            .firstOrNull()

        return Pair(fallbackId, puertoConectado.coerceAtLeast(1))
    }

    fun limpiarCacheHdmi(context: Context, ip: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_HDMI, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith("${ip}_hdmi_") }.forEach { editor.remove(it) }
        editor.apply()
    }
}
