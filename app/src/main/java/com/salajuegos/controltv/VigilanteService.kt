package com.salajuegos.controltv

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import java.util.concurrent.ConcurrentHashMap

class VigilanteService : Service() {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var jobVigilancia: Job? = null
    private val fallosConsecutivos = ConcurrentHashMap<Int, Int>()

    override fun onCreate() {
        super.onCreate()
        iniciarNotificacion()
        iniciarBucleVigilancia()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (jobVigilancia?.isActive != true) {
            iniciarBucleVigilancia()
        }
        return START_STICKY
    }

    private fun iniciarNotificacion() {
        val channelId = "ejoc_vigilante_sala"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Vigilante de Sala EjocGame's",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notif = NotificationCompat.Builder(this, channelId)
            .setContentTitle("EjocGame's Timer activo")
            .setContentText("Monitoreando estaciones por red local")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .build()
        startForeground(201, notif)
    }

    private fun iniciarBucleVigilancia() {
        jobVigilancia?.cancel()
        jobVigilancia = scope.launch {
            val prefs = getSharedPreferences("sala_tvs", Context.MODE_PRIVATE)
            while (isActive) {
                val ids = EstadoSala.obtenerIdsEstaciones(this@VigilanteService)
                ids.mapIndexed { index, id ->
                    async {
                        if (index > 0) delay(index * 80L)
                        val ip = prefs.getString("ip_$id", "192.168.1.${100 + id}") ?: "192.168.1.${100 + id}"
                        val resp = ClienteTvHttp.consultarEstado(ip, esManual = false)
                        if (resp != null) {
                            fallosConsecutivos[id] = 0
                            EstadoSala.aplicarRespuesta(this@VigilanteService, id, resp)
                        } else {
                            val fallos = (fallosConsecutivos[id] ?: 0) + 1
                            fallosConsecutivos[id] = fallos
                            if (fallos >= 2) {
                                EstadoSala.online[id] = false
                            }
                        }
                    }
                }.awaitAll()

                val haySesionActiva = ids.any { id ->
                    EstadoSala.online[id] == true && ((EstadoSala.segundos[id] ?: 0) > 0 || EstadoSala.esLibre[id] == true)
                }

                val intervalo = when {
                    EstadoSala.appEnPrimerPlano -> 3000L
                    haySesionActiva -> 8000L
                    else -> 15000L
                }
                delay(intervalo)
            }
        }
    }

    override fun onDestroy() {
        jobVigilancia?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

object EstadoSala {
    val online = ConcurrentHashMap<Int, Boolean>()
    val segundos = ConcurrentHashMap<Int, Int>()
    val esLibre = ConcurrentHashMap<Int, Boolean>()
    val esEspera = ConcurrentHashMap<Int, Boolean>()
    val mute = ConcurrentHashMap<Int, Boolean>()
    val volumen = ConcurrentHashMap<Int, Int>()

    @Volatile
    var appEnPrimerPlano: Boolean = true

    fun aplicarRespuesta(context: Context, id: Int, resp: RespuestaTv) {
        online[id] = resp.encendida
        mute[id] = resp.mute
        volumen[id] = resp.volumen

        if (resp.hdmiUri.isNotBlank() || resp.mac.isNotBlank()) {
            val prefs = context.applicationContext.getSharedPreferences("sala_tvs", Context.MODE_PRIVATE)
            val prevUri = prefs.getString("hdmi_uri_$id", "") ?: ""
            val prevMac = prefs.getString("mac_$id", "") ?: ""
            if ((resp.hdmiUri.isNotBlank() && resp.hdmiUri != prevUri) ||
                (resp.mac.isNotBlank() && resp.mac != prevMac)
            ) {
                prefs.edit().apply {
                    if (resp.hdmiUri.isNotBlank()) putString("hdmi_uri_$id", resp.hdmiUri)
                    if (resp.mac.isNotBlank()) putString("mac_$id", resp.mac)
                }.apply()
            }
        }

        when (resp.modo) {
            "ESPERA" -> {
                esLibre[id] = true
                esEspera[id] = true
                segundos[id] = resp.segundos
            }
            "LIBRE" -> {
                esLibre[id] = true
                esEspera[id] = false
                segundos[id] = resp.segundos
            }
            "TIMER" -> {
                esLibre[id] = false
                esEspera[id] = false
                segundos[id] = resp.segundos
            }
            else -> {
                esLibre[id] = false
                esEspera[id] = false
                segundos[id] = 0
            }
        }
    }

    fun obtenerHdmiUriCacheada(context: Context, id: Int): String =
        context.applicationContext.getSharedPreferences("sala_tvs", Context.MODE_PRIVATE)
            .getString("hdmi_uri_$id", "") ?: ""

    fun obtenerMacCacheada(context: Context, id: Int): String =
        context.applicationContext.getSharedPreferences("sala_tvs", Context.MODE_PRIVATE)
            .getString("mac_$id", "") ?: ""

    fun obtenerIdsEstaciones(context: Context): List<Int> {
        val prefs = context.getSharedPreferences("sala_tvs", Context.MODE_PRIVATE)
        val raw = prefs.getString("lista_ids", null)
        if (raw == null) {
            val existentes = mutableListOf<Int>()
            for (id in 1..6) {
                if (prefs.contains("nombre_$id") || prefs.contains("ip_$id")) {
                    existentes.add(id)
                }
            }
            val iniciales = if (existentes.isNotEmpty()) existentes else listOf(1)
            guardarIdsEstaciones(context, iniciales)
            return iniciales
        }
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.trim().toIntOrNull() }
    }

    fun guardarIdsEstaciones(context: Context, ids: List<Int>) {
        context.getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).edit()
            .putString("lista_ids", ids.joinToString(","))
            .apply()
    }
}
