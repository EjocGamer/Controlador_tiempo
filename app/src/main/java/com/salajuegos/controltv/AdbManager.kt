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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

object AdbManager {
    private var crypto: AdbCrypto? = null
    private val candadosPorIp = ConcurrentHashMap<String, Mutex>()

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

    /**
     * Despierta el transceptor Wi-Fi/Ethernet del TV antes del handshake TCP:
     * 1) Envía datagrama UDP directo para forzar resolución ARP y despertar DTIM.
     * 2) Si se conoce la MAC, envía paquete mágico Wake-on-LAN (6x FF + 16x MAC).
     */
    suspend fun despertarInterfazRed(ip: String, mac: String) = withContext(Dispatchers.IO) {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply { broadcast = true }
            val pingBytes = byteArrayOf(0x57, 0x41, 0x4B, 0x45)
            val addrTv = InetAddress.getByName(ip)
            socket.send(DatagramPacket(pingBytes, pingBytes.size, addrTv, 8765))

            val macLimpia = mac.replace(":", "").replace("-", "").trim()
            if (macLimpia.length == 12) {
                val macBytes = ByteArray(6) { i ->
                    macLimpia.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                }
                val wolBytes = ByteArray(102)
                for (i in 0..5) wolBytes[i] = 0xFF.toByte()
                for (i in 1..16) System.arraycopy(macBytes, 0, wolBytes, i * 6, 6)

                val broadcastAddr = InetAddress.getByName("255.255.255.255")
                socket.send(DatagramPacket(wolBytes, wolBytes.size, broadcastAddr, 9))
                socket.send(DatagramPacket(wolBytes, wolBytes.size, addrTv, 9))
            }
        } catch (_: Exception) {
        } finally {
            try { socket?.close() } catch (_: Exception) {}
        }
    }

    suspend fun ejecutar(
        context: Context,
        ip: String,
        comando: String,
        connectTimeoutMs: Int = 1400,
        readTimeoutMs: Int = 2200
    ): String? = withContext(Dispatchers.IO) {
        val mutex = candadosPorIp.getOrPut(ip) { Mutex() }
        mutex.withLock {
            var socket: Socket? = null
            var conn: AdbConnection? = null
            try {
                socket = Socket().apply {
                    tcpNoDelay = true
                    soTimeout = readTimeoutMs
                    connect(InetSocketAddress(ip, 5555), connectTimeoutMs)
                }
                conn = AdbConnection.create(socket, obtenerCrypto(context))
                conn.connect()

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
                null
            } finally {
                try { conn?.close() } catch (_: Exception) {}
                try { socket?.close() } catch (_: Exception) {}
            }
        }
    }

    fun construirComandoCambioHdmi1(hdmiUri: String): String {
        val uriSegura = hdmiUri.replace("\"", "").trim()
        return if (uriSegura.isNotBlank()) {
            "am start -a android.intent.action.VIEW -d \"$uriSegura\" -f 0x10000000 2>/dev/null || " +
            "am start -a android.intent.action.VIEW -c android.intent.category.DEFAULT -d \"$uriSegura\" -f 0x10000000 2>/dev/null || " +
            "input keyevent 243"
        } else {
            "input keyevent 243"
        }
    }
}
