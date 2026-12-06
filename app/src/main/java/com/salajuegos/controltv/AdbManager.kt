package com.salajuegos.controltv

import android.content.Context
import android.util.Base64
import com.tananaev.adblib.AdbBase64
import com.tananaev.adblib.AdbConnection
import com.tananaev.adblib.AdbCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
                socket.soTimeout = 2000
                socket.connect(InetSocketAddress(ip, 5555), 1400)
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
    
    suspend fun instalarApkRemoto(context: Context, ip: String, apkLocal: File): Boolean = withContext(Dispatchers.IO) {
        val mutex = candadosPorIp.getOrPut(ip) { Mutex() }
        mutex.withLock {
            var socket: Socket? = null
            var conn: AdbConnection? = null
            try {
                socket = Socket().apply {
                    tcpNoDelay = true
                    soTimeout = 15000
                    connect(InetSocketAddress(ip, 5555), 2500)
                }
                conn = AdbConnection.create(socket, obtenerCrypto(context))
                conn.connect()

                // 1. Transferir el APK al TV vía shell base64/cat
                val rutaRemota = "/data/local/tmp/ejoc_update.apk"
                val bytesApk = apkLocal.readBytes()
                val base64Str = Base64.encodeToString(bytesApk, Base64.NO_WRAP)

                val streamSubida = conn.open("shell:rm -f $rutaRemota; base64 -d > $rutaRemota")
                val chunkSize = 16384
                var offset = 0
                while (offset < base64Str.length) {
                    val end = minOf(offset + chunkSize, base64Str.length)
                    streamSubida.write(base64Str.substring(offset, end).toByteArray())
                    offset = end
                }
                streamSubida.close()

                // 2. Instalar sobre la versión actual (-r reemplaza conservando permisos de Overlay)
                val streamInstall = conn.open("shell:pm install -r -g $rutaRemota && rm -f $rutaRemota && am startservice -n com.salajuegos.ejocoverlay/.OverlayService")
                val salida = StringBuilder()
                while (!streamInstall.isClosed) {
                    try {
                        val b = streamInstall.read()
                        if (b != null) salida.append(String(b))
                    } catch (_: Exception) { break }
                }
                salida.toString().contains("Success", ignoreCase = true)
            } catch (_: Exception) {
                false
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
        val claveUri = "${ip}_hdmi1_uri"

        var uriHdmi1 = if (forzarRedeteccion) null else prefs.getString(claveUri, null)

        if (uriHdmi1.isNullOrBlank()) {
            val salida = ejecutar(
                context = context,
                ip = ip,
                comando = "dumpsys tv_input",
                esAccionManual = true
            )

            if (!salida.isNullOrBlank()) {
                val inputId = detectarIdHdmi1(salida)
                if (!inputId.isNullOrBlank()) {
                    val codificado = URLEncoder.encode(inputId, "UTF-8")
                    uriHdmi1 = "content://android.media.tv/passthrough/$codificado"
                    prefs.edit().putString(claveUri, uriHdmi1).apply()
                }
            }
        }

        // Salto directo a HDMI 1 (TIF estándar + fallback DEFAULT + KEYCODE_TV_INPUT_HDMI_1 = 243)
        val comandoCambio = if (!uriHdmi1.isNullOrBlank()) {
            "am start -a android.intent.action.VIEW -d \"$uriHdmi1\" -f 0x10000000 2>/dev/null || " +
            "am start -a android.intent.action.VIEW -c android.intent.category.DEFAULT -d \"$uriHdmi1\" -f 0x10000000 2>/dev/null; " +
            "input keyevent 243"
        } else {
            "input keyevent 243"
        }

        val primerIntento = ejecutar(context, ip, comandoCambio, esAccionManual = true) != null
        delay(1800)
        ejecutar(context, ip, comandoCambio, esAccionManual = true)
        return primerIntento
    }

    private fun detectarIdHdmi1(salidaTvInput: String): String? {
        data class Entrada(val id: String, val puerto: Int, val ordenHW: Int)
        val entradas = mutableListOf<Entrada>()

        val lineas = salidaTvInput.lines()
        for (i in lineas.indices) {
            val linea = lineas[i]
            if (!linea.contains("TvInputInfo{", ignoreCase = true)) continue

            val idMatch = Regex("""id=([^\s,}]+)""").find(linea)?.groupValues?.getOrNull(1) ?: continue
            val contexto = lineas.subList(maxOf(0, i - 2), minOf(lineas.size, i + 7)).joinToString(" ")

            val esHdmi = linea.contains("hdmi", ignoreCase = true) ||
                    linea.contains("HW", ignoreCase = true) ||
                    contexto.contains("TYPE_HDMI", ignoreCase = true) ||
                    contexto.contains("type=1007", ignoreCase = true)

            if (!esHdmi) continue

            val puerto = Regex("""hdmi_port=(\d+)""", RegexOption.IGNORE_CASE)
                .find(contexto)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: Regex("""[Hh][Dd][Mm][Ii][_\s]?(\d+)""").find(idMatch)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: 0

            val ordenHW = Regex("""HW(\d+)""", RegexOption.IGNORE_CASE)
                .find(idMatch)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: 99

            entradas.add(Entrada(idMatch, puerto, ordenHW))
        }

        // Prioridad absoluta al puerto 1 (sin importar si está conectado o apagado)
        val hdmi1 = entradas.firstOrNull { it.puerto == 1 }
            ?: entradas.filter { it.puerto == 0 }.minByOrNull { it.ordenHW }
            ?: entradas.minByOrNull { if (it.puerto > 0) it.puerto else it.ordenHW }

        if (hdmi1 != null) return hdmi1.id

        // Fallback genérico por orden alfabético/HW si el fabricante oculta etiquetas
        return Regex("""([a-zA-Z0-9._]+/\.?[a-zA-Z0-9._]*(?:[Hh][Dd][Mm][Ii]|HW)[a-zA-Z0-9._/]*)""")
            .findAll(salidaTvInput)
            .map { it.groupValues[1] }
            .distinct()
            .sorted()
            .firstOrNull()
    }


    fun limpiarCacheHdmi(context: Context, ip: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_HDMI, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith("${ip}_hdmi_") }.forEach { editor.remove(it) }
        editor.apply()
    }
}
