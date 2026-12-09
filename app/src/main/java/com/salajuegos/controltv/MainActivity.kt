package com.salajuegos.controltv

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.method.DigitsKeyListener
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

class MainActivity : AppCompatActivity() {

    private lateinit var contenedorTvs: LinearLayout
    private val tarjetasExpandidas = HashSet<Int>()
    private val protegerEnergiaHasta = HashMap<Int, Long>()
    private val estadoEnergiaEsperado = HashMap<Int, Boolean>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#090D16")) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(22), dp(16), dp(36))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(20))
        }

        val bloqueTitulo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titulo = TextView(this).apply {
            text = "EjocGame's\nTimer"
            textSize = 26f
            setLineSpacing(0f, 0.95f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        bloqueTitulo.addView(titulo)

        val btnOta = crearPillBoton("🔄", "#131C2E", 14f, "#26344D", 20f).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            minHeight = dp(40)
            minimumHeight = dp(40)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(8), 0) }
            setOnClickListener { mostrarDialogoActualizacionesOta() }
        }

        val btnReportes = crearPillBoton("📊  Reportes", "#131C2E", 13.5f, "#26344D", 20f).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            minHeight = dp(40)
            minimumHeight = dp(40)
            setOnClickListener { mostrarDialogoReportes() }
        }

        topBar.addView(bloqueTitulo)
        topBar.addView(btnOta)
        topBar.addView(btnReportes)
        root.addView(topBar)

        contenedorTvs = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(contenedorTvs)

        val btnAgregarEstacion = crearPillBoton("+  Agregar Estación", "#111927", 14f, "#223047", 16f).apply {
            setTextColor(Color.parseColor("#64748B"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(16)) }
            setOnClickListener { mostrarDialogoNuevaEstacion() }
        }
        root.addView(btnAgregarEstacion)

        scroll.addView(root)
        setContentView(scroll)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        val svcIntent = Intent(this, VigilanteService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svcIntent)
        } else {
            startService(svcIntent)
        }

        construirTarjetas()
        iniciarRefrescoVisual()
    }

    override fun onResume() {
        super.onResume()
        EstadoSala.appEnPrimerPlano = true
        sincronizarAhoraEnParalelo()
    }

    override fun onPause() {
        super.onPause()
        EstadoSala.appEnPrimerPlano = false
    }

    private fun dp(valor: Int): Int = (valor * resources.displayMetrics.density).toInt()

    private fun crearFondoRedondeado(colorHex: String, radioDp: Float, bordeHex: String? = null): GradientDrawable {
        val density = resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radioDp * density
            setColor(Color.parseColor(colorHex))
            if (bordeHex != null) {
                setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.parseColor(bordeHex))
            }
        }
    }

    private fun crearPillBoton(
        texto: String,
        colorHex: String,
        textoSize: Float = 14f,
        bordeHex: String? = "#3B4A63",
        radioDp: Float = 24f
    ): Button {
        return Button(this).apply {
            text = texto
            textSize = textoSize
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = crearFondoRedondeado(colorHex, radioDp, bordeHex)
            setPadding(dp(6), dp(10), dp(6), dp(10))
            minHeight = dp(46)
            minimumHeight = dp(46)
            minWidth = 0
            minimumWidth = 0
        }
    }

    private fun obtenerNombre(id: Int): String {
        val prefs = getSharedPreferences("sala_tvs", Context.MODE_PRIVATE)
        return prefs.getString("nombre_$id", "Estación $id") ?: "Estación $id"
    }

    private fun obtenerIp(id: Int): String {
        val prefs = getSharedPreferences("sala_tvs", Context.MODE_PRIVATE)
        return prefs.getString("ip_$id", "192.168.1.${100 + id}") ?: "192.168.1.${100 + id}"
    }

    private fun obtenerTarifa15(id: Int): Int =
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getInt("tarifa_15_$id", 1500)

    private fun obtenerTarifa30(id: Int): Int =
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getInt("tarifa_30_$id", 2500)

    private fun obtenerTarifa45(id: Int): Int =
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getInt("tarifa_45_$id", 3500)

    private fun obtenerTarifa60(id: Int): Int =
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getInt("tarifa_60_$id", 4500)

    private fun guardarConfig(
        id: Int,
        nombre: String,
        ip: String,
        t15: Int,
        t30: Int,
        t45: Int,
        t60: Int
    ) {
        val ipAnterior = obtenerIp(id)
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).edit().apply {
            putString("nombre_$id", nombre.ifBlank { "Estación $id" })
            putString("ip_$id", ip)
            putInt("tarifa_15_$id", t15)
            putInt("tarifa_30_$id", t30)
            putInt("tarifa_45_$id", t45)
            putInt("tarifa_60_$id", t60)
            if (ipAnterior != ip) {
                remove("hdmi_uri_$id")
                remove("mac_$id")
            }
        }.apply()
    }

    private fun eliminarEstacion(id: Int) {
        val actuales = EstadoSala.obtenerIdsEstaciones(this).toMutableList()
        actuales.remove(id)
        EstadoSala.guardarIdsEstaciones(this, actuales)

        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).edit()
            .remove("nombre_$id")
            .remove("ip_$id")
            .remove("hdmi_uri_$id")
            .remove("mac_$id")
            .remove("tarifa_15_$id")
            .remove("tarifa_30_$id")
            .remove("tarifa_45_$id")
            .remove("tarifa_60_$id")
            .remove("bloqueada_$id")
            .remove("mins_acumulados_$id")
            .remove("libre_es_gracia_$id")
            .apply()

        EstadoSala.online.remove(id)
        EstadoSala.segundos.remove(id)
        EstadoSala.esLibre.remove(id)
        EstadoSala.esEspera.remove(id)
        EstadoSala.mute.remove(id)
        EstadoSala.volumen.remove(id)
        tarjetasExpandidas.remove(id)
        protegerEnergiaHasta.remove(id)
        estadoEnergiaEsperado.remove(id)

        construirTarjetas()
        Toast.makeText(this, "Estación eliminada", Toast.LENGTH_SHORT).show()
    }

    private fun calcularValorSesion(id: Int, totalMinutos: Int): Int {
        if (totalMinutos <= 0) return 0
        val p15 = obtenerTarifa15(id)
        val p30 = obtenerTarifa30(id)
        val p45 = obtenerTarifa45(id)
        val p60 = obtenerTarifa60(id)

        val horasCompletas = totalMinutos / 60
        val restoMinutos = totalMinutos % 60

        val valorResto = when {
            restoMinutos == 0 -> 0
            restoMinutos <= 15 -> p15
            restoMinutos <= 30 -> p30
            restoMinutos <= 45 -> p45
            else -> p60
        }
        return (horasCompletas * p60) + valorResto
    }

    private fun redondearBloques15Min(segundos: Int): Int {
        val bloques15 = ceil(segundos.coerceAtLeast(1) / 900.0).toInt().coerceAtLeast(1)
        return bloques15 * 15
    }

    private fun formatearMoneda(valor: Int): String {
        val formato = NumberFormat.getNumberInstance(Locale("es", "CO"))
        return "$${formato.format(valor)}"
    }

    private fun formatearEnHoras(totalMins: Int): String {
        if (totalMins <= 0) return "0h"
        val h = totalMins / 60
        val m = totalMins % 60
        return when {
            h == 0 -> "${m}m"
            m == 0 -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }

    private fun estaBloqueada(id: Int): Boolean =
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getBoolean("bloqueada_$id", false)

    private fun esVentanaGracia(id: Int): Boolean =
        EstadoSala.esEspera[id] ?: getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getBoolean("libre_es_gracia_$id", false)

    private fun setVentanaGracia(id: Int, esGracia: Boolean) {
        EstadoSala.esEspera[id] = esGracia
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).edit()
            .putBoolean("libre_es_gracia_$id", esGracia)
            .apply()
    }

    private fun obtenerMinutosAcumulados(id: Int): Int =
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getInt("mins_acumulados_$id", 0)

    private fun sumarMinutosAcumulados(id: Int, mins: Int) {
        val prefs = getSharedPreferences("sala_tvs", Context.MODE_PRIVATE)
        val actual = prefs.getInt("mins_acumulados_$id", 0)
        prefs.edit().putInt("mins_acumulados_$id", actual + mins).apply()
    }

    private fun limpiarMinutosAcumulados(id: Int) {
        EstadoSala.esEspera[id] = false
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).edit()
            .putInt("mins_acumulados_$id", 0)
            .putBoolean("libre_es_gracia_$id", false)
            .apply()
    }

    private fun alternarBloqueo(id: Int) {
        val nuevoEstado = !estaBloqueada(id)
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).edit()
            .putBoolean("bloqueada_$id", nuevoEstado)
            .apply()
        construirTarjetas()
        pintarTarjeta(id)
        val msg = if (nuevoEstado) "🔒 ${obtenerNombre(id)} bloqueada" else "🔓 ${obtenerNombre(id)} desbloqueada"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun crearBotonTiempoMinimal(id: Int, mins: Int, etiqueta: String, bloqueada: Boolean): Button {
        return crearPillBoton(
            etiqueta,
            if (bloqueada) "#131B2B" else "#334155",
            17f,
            if (bloqueada) "#1E293B" else "#52637D",
            26f
        ).apply {
            alpha = if (bloqueada) 0.4f else 1.0f
            minHeight = dp(52)
            minimumHeight = dp(52)
            setOnClickListener {
                if (estaBloqueada(id)) {
                    Toast.makeText(this@MainActivity, "🔒 Estación bloqueada.", Toast.LENGTH_SHORT).show()
                } else {
                    sumarTiempoTv(id, mins)
                }
            }
        }
    }

    private fun construirTarjetas() {
        contenedorTvs.removeAllViews()
        val ids = EstadoSala.obtenerIdsEstaciones(this)

        if (ids.isEmpty()) {
            val vacio = TextView(this).apply {
                text = "No hay estaciones configuradas.\nToca '+ Agregar Estación' para crear la primera."
                textSize = 14.5f
                setTextColor(Color.parseColor("#64748B"))
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(36), dp(16), dp(36))
            }
            contenedorTvs.addView(vacio)
            return
        }

        for (i in ids) {
            val bloqueada = estaBloqueada(i)
            val expandida = tarjetasExpandidas.contains(i)

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = crearFondoRedondeado(
                    if (bloqueada) "#181624" else "#121A2A",
                    20f,
                    if (bloqueada) "#B45309" else "#233047"
                )
                setPadding(dp(16), dp(14), dp(16), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(12)) }
                tag = "card_$i"
            }

            val headerCompacto = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(44)
            }

            val puntoEstado = View(this).apply {
                background = crearFondoRedondeado("#EF4444", 10f)
                layoutParams = LinearLayout.LayoutParams(dp(11), dp(11)).apply {
                    setMargins(0, 0, dp(12), 0)
                }
                tag = "dot_$i"
            }

            val colNombre = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val txtNombre = TextView(this).apply {
                text = obtenerNombre(i)
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                tag = "titulo_$i"
            }
            val txtSubEstado = TextView(this).apply {
                text = "Apagado"
                textSize = 12.5f
                setTextColor(Color.parseColor("#64748B"))
                tag = "subip_$i"
            }
            colNombre.addView(txtNombre)
            colNombre.addView(txtSubEstado)

            val txtReloj = TextView(this).apply {
                text = "00:00:00"
                textSize = 23f
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(Color.parseColor("#64748B"))
                setPadding(dp(8), 0, dp(10), 0)
                tag = "reloj_$i"
            }

            val txtFlecha = TextView(this).apply {
                text = if (expandida) "⌃" else "⌄"
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#94A3B8"))
                tag = "flecha_$i"
            }

            headerCompacto.addView(puntoEstado)
            headerCompacto.addView(colNombre)
            headerCompacto.addView(txtReloj)
            headerCompacto.addView(txtFlecha)

            val panelDesplegable = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (expandida) View.VISIBLE else View.GONE
                setPadding(0, dp(14), 0, dp(2))
                tag = "extra_$i"
            }

            val barraHerramientas = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(12))
            }

            val txtIpDiscreta = TextView(this).apply {
                text = "IP ${obtenerIp(i)}"
                textSize = 12f
                setTextColor(Color.parseColor("#64748B"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val btnQuitar = crearPillBoton(
                "⏹ Quitar",
                if (bloqueada) "#131B2B" else "#1E293B",
                12f,
                "#334155",
                12f
            ).apply {
                alpha = if (bloqueada) 0.4f else 1.0f
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(dp(10), dp(4), dp(10), dp(4))
                minHeight = dp(34)
                minimumHeight = dp(34)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(6), 0) }
                setOnClickListener {
                    if (estaBloqueada(i)) {
                        Toast.makeText(this@MainActivity, "🔒 Estación bloqueada.", Toast.LENGTH_SHORT).show()
                    } else {
                        quitarTimerTv(i)
                    }
                }
            }

            val btnCandado = crearPillBoton(
                if (bloqueada) "🔒" else "🔓",
                if (bloqueada) "#78350F" else "#1E293B",
                13f,
                if (bloqueada) "#F59E0B" else "#334155",
                12f
            ).apply {
                setPadding(dp(10), dp(4), dp(10), dp(4))
                minHeight = dp(34)
                minimumHeight = dp(34)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(6), 0) }
                setOnClickListener { alternarBloqueo(i) }
            }

            val btnConfig = crearPillBoton("⚙️", "#1E293B", 13f, "#334155", 12f).apply {
                setPadding(dp(10), dp(4), dp(10), dp(4))
                minHeight = dp(34)
                minimumHeight = dp(34)
                setOnClickListener { mostrarDialogoConfig(i, esNueva = false) }
            }

            barraHerramientas.addView(txtIpDiscreta)
            barraHerramientas.addView(btnQuitar)
            barraHerramientas.addView(btnCandado)
            barraHerramientas.addView(btnConfig)

            val filaTiempos1 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(10))
            }
            val btn15 = crearBotonTiempoMinimal(i, 15, "+15m", bloqueada).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(0, 0, dp(6), 0)
                }
            }
            val btn30 = crearBotonTiempoMinimal(i, 30, "+30m", bloqueada).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(6), 0, 0, 0)
                }
            }
            filaTiempos1.addView(btn15)
            filaTiempos1.addView(btn30)

            val filaTiempos2 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(14))
            }
            val btn45 = crearBotonTiempoMinimal(i, 45, "+45m", bloqueada).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(0, 0, dp(6), 0)
                }
            }
            val btn60 = crearBotonTiempoMinimal(i, 60, "+1h", bloqueada).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(6), 0, 0, 0)
                }
            }
            filaTiempos2.addView(btn45)
            filaTiempos2.addView(btn60)

            val filaAcciones = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(14))
            }

            val btnCerrar = crearPillBoton(
                "✕\nCerrar",
                if (bloqueada) "#1A151B" else "#2B1920",
                12f,
                if (bloqueada) "#2D2228" else "#6E2E3A",
                14f
            ).apply {
                alpha = if (bloqueada) 0.45f else 1.0f
                setTextColor(Color.parseColor("#FDA4AF"))
                minHeight = dp(64)
                minimumHeight = dp(64)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(0, 0, dp(4), 0)
                }
                setOnClickListener {
                    if (estaBloqueada(i)) {
                        Toast.makeText(this@MainActivity, "🔒 Estación bloqueada.", Toast.LENGTH_SHORT).show()
                    } else {
                        cerrarSesionCompleta(i)
                    }
                }
            }

            val btnLibre = crearPillBoton(
                "🕒\nTiempo Libre",
                if (bloqueada) "#131B2B" else "#1D283A",
                11.5f,
                "#33445E",
                14f
            ).apply {
                alpha = if (bloqueada) 0.45f else 1.0f
                setTextColor(Color.parseColor("#E2E8F0"))
                minHeight = dp(64)
                minimumHeight = dp(64)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
                setOnClickListener {
                    if (estaBloqueada(i)) {
                        Toast.makeText(this@MainActivity, "🔒 Estación bloqueada.", Toast.LENGTH_SHORT).show()
                    } else {
                        iniciarTiempoLibre(i)
                    }
                }
            }

            val btnRuido = crearPillBoton(
                "🔇\nAviso Ruido",
                "#1D283A",
                11.5f,
                "#33445E",
                14f
            ).apply {
                setTextColor(Color.parseColor("#E2E8F0"))
                minHeight = dp(64)
                minimumHeight = dp(64)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
                setOnClickListener { enviarAvisoRuido(i) }
            }

            val btnEnergiaUnico = crearPillBoton(
                "⏻\nEncender",
                "#1D283A",
                11.5f,
                "#33445E",
                14f
            ).apply {
                setTextColor(Color.parseColor("#E2E8F0"))
                minHeight = dp(64)
                minimumHeight = dp(64)
                tag = "energia_$i"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), 0, 0, 0)
                }
                setOnClickListener { alternarEnergiaTv(i) }
            }

            filaAcciones.addView(btnCerrar)
            filaAcciones.addView(btnLibre)
            filaAcciones.addView(btnRuido)
            filaAcciones.addView(btnEnergiaUnico)

            val filaVolumen = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(2))
            }

            val btnVolMenos = crearPillBoton("🔉  Vol -", "#1E293B", 13f, "#334155", 12f).apply {
                setTextColor(Color.parseColor("#E2E8F0"))
                minHeight = dp(42)
                minimumHeight = dp(42)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(0, 0, dp(6), 0)
                }
                setOnClickListener { ajustarVolumenPaso(i, subir = false) }
            }

            val estaMuteado = EstadoSala.mute[i] == true
            val btnMute = crearPillBoton(
                if (estaMuteado) "🔇  Mute" else "🔊  Sonido",
                if (estaMuteado) "#451A1E" else "#1E293B",
                13f,
                if (estaMuteado) "#EF4444" else "#334155",
                12f
            ).apply {
                setTextColor(if (estaMuteado) Color.parseColor("#FCA5A5") else Color.parseColor("#E2E8F0"))
                minHeight = dp(42)
                minimumHeight = dp(42)
                tag = "mute_$i"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
                setOnClickListener { alternarMuteTv(i) }
            }

            val btnVolMas = crearPillBoton("🔊  Vol +", "#1E293B", 13f, "#334155", 12f).apply {
                setTextColor(Color.parseColor("#E2E8F0"))
                minHeight = dp(42)
                minimumHeight = dp(42)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(6), 0, 0, 0)
                }
                setOnClickListener { ajustarVolumenPaso(i, subir = true) }
            }

            filaVolumen.addView(btnVolMenos)
            filaVolumen.addView(btnMute)
            filaVolumen.addView(btnVolMas)

            panelDesplegable.addView(barraHerramientas)
            panelDesplegable.addView(filaTiempos1)
            panelDesplegable.addView(filaTiempos2)
            panelDesplegable.addView(filaAcciones)
            panelDesplegable.addView(filaVolumen)

            headerCompacto.setOnClickListener {
                val ahoraExpandida = if (tarjetasExpandidas.contains(i)) {
                    tarjetasExpandidas.remove(i)
                    false
                } else {
                    tarjetasExpandidas.add(i)
                    true
                }
                panelDesplegable.visibility = if (ahoraExpandida) View.VISIBLE else View.GONE
                txtFlecha.text = if (ahoraExpandida) "⌃" else "⌄"
                if (ahoraExpandida) {
                    sincronizarEstacionIndividual(i)
                }
            }

            card.addView(headerCompacto)
            card.addView(panelDesplegable)
            contenedorTvs.addView(card)
            pintarTarjeta(i)
        }
    }

    // ==================== CONTROL DE AUDIO ====================

    private fun alternarMuteTv(id: Int) {
        lifecycleScope.launch {
            val resp = ClienteTvHttp.enviarAccion(obtenerIp(id), "MUTE")
            if (resp != null) {
                EstadoSala.aplicarRespuesta(this@MainActivity, id, resp)
                pintarTarjeta(id)
            } else {
                Toast.makeText(this@MainActivity, "${obtenerNombre(id)} sin conexión", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun ajustarVolumenPaso(id: Int, subir: Boolean) {
        lifecycleScope.launch {
            val accion = if (subir) "VOL_UP" else "VOL_DOWN"
            val resp = ClienteTvHttp.enviarAccion(obtenerIp(id), accion)
            if (resp != null) {
                EstadoSala.aplicarRespuesta(this@MainActivity, id, resp)
            }
        }
    }

    // ==================== ACTUALIZACIONES OTA (HTTP + INSTALACIÓN ADB) ====================

    private fun mostrarDialogoActualizacionesOta() {
        val contenedor = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        val txtEstadoGeneral = TextView(this).apply {
            text = "Consultando últimas versiones en GitHub..."
            textSize = 13.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(12))
        }

        val txtDetalleTvs = TextView(this).apply {
            text = ""
            textSize = 12.5f
            setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(10), dp(8), dp(10), dp(12))
            visibility = View.GONE
        }

        val btnActualizarCelular = crearPillBoton(
            "📱  Actualizar App Celular",
            "#0284C7",
            14f,
            "#38BDF8",
            12f
        ).apply {
            isEnabled = false
            alpha = 0.5f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
        }

        val btnActualizarTvs = crearPillBoton(
            "📺  Actualizar Todos los TVs",
            "#1E293B",
            14f,
            "#475569",
            12f
        ).apply {
            isEnabled = false
            alpha = 0.5f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        contenedor.addView(txtEstadoGeneral)
        contenedor.addView(btnActualizarCelular)
        contenedor.addView(btnActualizarTvs)
        contenedor.addView(txtDetalleTvs)

        val dialog = AlertDialog.Builder(this)
            .setTitle("🔄 Centro de Actualizaciones OTA")
            .setView(contenedor)
            .setNegativeButton("Cerrar", null)
            .show()

        var releaseCelular: InfoReleaseGithub? = null
        var releaseOverlay: InfoReleaseGithub? = null

        lifecycleScope.launch {
            val defCelular = async { ActualizadorOta.consultarUltimaRelease(esOverlayTv = false) }
            val defOverlay = async { ActualizadorOta.consultarUltimaRelease(esOverlayTv = true) }
            releaseCelular = defCelular.await()
            releaseOverlay = defOverlay.await()

            val tagCel = releaseCelular?.versionTag ?: "No disponible"
            val tagTv = releaseOverlay?.versionTag ?: "No disponible"
            txtEstadoGeneral.text = "Última versión disponible:\n• App Celular: $tagCel\n• Overlay TVs: $tagTv"

            if (releaseCelular != null) {
                btnActualizarCelular.isEnabled = true
                btnActualizarCelular.alpha = 1.0f
                btnActualizarCelular.text = "📱  Instalar App Celular ($tagCel)"
            }

            if (releaseOverlay != null) {
                btnActualizarTvs.isEnabled = true
                btnActualizarTvs.alpha = 1.0f
                btnActualizarTvs.text = "📺  Actualizar Estaciones ($tagTv)"
            }
        }

        btnActualizarCelular.setOnClickListener {
            val info = releaseCelular ?: return@setOnClickListener
            btnActualizarCelular.isEnabled = false
            btnActualizarTvs.isEnabled = false
            txtEstadoGeneral.text = "Descargando ${info.versionTag} para el celular..."

            lifecycleScope.launch {
                val apk = ActualizadorOta.descargarApk(
                    this@MainActivity,
                    info.urlApk,
                    "control_tiempo_${info.versionTag}.apk"
                )
                if (apk != null) {
                    txtEstadoGeneral.text = "Descarga completa. Abriendo instalador..."
                    ActualizadorOta.instalarApkEnEsteCelular(this@MainActivity, apk)
                    dialog.dismiss()
                } else {
                    txtEstadoGeneral.text = "❌ Error al descargar el APK del celular. Verifica tu internet."
                    btnActualizarCelular.isEnabled = true
                    btnActualizarTvs.isEnabled = releaseOverlay != null
                }
            }
        }

        btnActualizarTvs.setOnClickListener {
            val info = releaseOverlay ?: return@setOnClickListener
            val ids = EstadoSala.obtenerIdsEstaciones(this)
            if (ids.isEmpty()) {
                Toast.makeText(this, "No hay estaciones configuradas", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            btnActualizarCelular.isEnabled = false
            btnActualizarTvs.isEnabled = false
            txtDetalleTvs.visibility = View.VISIBLE

            lifecycleScope.launch {
                val estadosPorId = ConcurrentHashMap<Int, String>()
                ids.forEach { id -> estadosPorId[id] = "⏳ ${obtenerNombre(id)}: descargando..." }

                fun refrescarLogTvs() {
                    txtDetalleTvs.text = ids.joinToString("\n") { id -> estadosPorId[id] ?: "" }
                }
                refrescarLogTvs()

                ids.mapIndexed { index, id ->
                    async {
                        if (index > 0) delay(index * 80L)
                        val ip = obtenerIp(id)
                        val respOrden = ClienteTvHttp.enviarAccion(
                            ip = ip,
                            accion = "ACTUALIZAR_OTA",
                            url = info.urlApk
                        )
                        if (respOrden == null) {
                            estadosPorId[id] = "❌ ${obtenerNombre(id)}: TV sin conexión"
                            withContext(Dispatchers.Main) { refrescarLogTvs() }
                            return@async
                        }

                        var terminado = false
                        for (ciclo in 1..25) {
                            delay(1500L)
                            val st = ClienteTvHttp.consultarEstado(ip, esManual = true) ?: continue
                            when (st.otaEstado) {
                                "DESCARGANDO" -> {
                                    estadosPorId[id] = "⬇️ ${obtenerNombre(id)}: ${st.otaDetalle}"
                                    withContext(Dispatchers.Main) { refrescarLogTvs() }
                                }
                                "DESCARGADO" -> {
                                    estadosPorId[id] = "⚙️ ${obtenerNombre(id)}: Instalando..."
                                    withContext(Dispatchers.Main) { refrescarLogTvs() }
                                    val cmdInstall = "pm install -r -g /sdcard/Download/ejoc_overlay_update.apk && rm -f /sdcard/Download/ejoc_overlay_update.apk && (am start-foreground-service -n com.salajuegos.ejocoverlay/.OverlayService || am startservice -n com.salajuegos.ejocoverlay/.OverlayService)"
                                    val out = AdbManager.ejecutar(this@MainActivity, ip, cmdInstall, connectTimeoutMs = 3000, readTimeoutMs = 20000)
                                    estadosPorId[id] = if (out?.contains("Success", ignoreCase = true) == true) {
                                        "✅ ${obtenerNombre(id)}: Actualizado"
                                    } else {
                                        "⚠️ ${obtenerNombre(id)}: APK listo en Download"
                                    }
                                    withContext(Dispatchers.Main) { refrescarLogTvs() }
                                    terminado = true
                                    break
                                }
                                "ERROR" -> {
                                    estadosPorId[id] = "❌ ${obtenerNombre(id)}: ${st.otaDetalle}"
                                    withContext(Dispatchers.Main) { refrescarLogTvs() }
                                    terminado = true
                                    break
                                }
                            }
                        }
                        if (!terminado) {
                            estadosPorId[id] = "⚠️ ${obtenerNombre(id)}: Tiempo de espera agotado"
                            withContext(Dispatchers.Main) { refrescarLogTvs() }
                        }
                    }
                }.awaitAll()

                btnActualizarCelular.isEnabled = releaseCelular != null
                btnActualizarTvs.isEnabled = true
                Toast.makeText(this@MainActivity, "Actualización de TVs finalizada", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ==================== PANTALLA DE REPORTES INTEGRADA ====================

    private fun mostrarDialogoReportes() {
        var periodoActual = "HOY"

        val contenedorPrincipal = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        val filaFiltros = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(12))
        }

        val scrollContenido = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(430)
            )
        }
        val cuerpoReporte = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollContenido.addView(cuerpoReporte)

        val botonesFiltro = mutableMapOf<String, Button>()

        fun renderizarReporte(periodo: String) {
            periodoActual = periodo
            botonesFiltro.forEach { (clave, btn) ->
                val activo = clave == periodo
                btn.background = crearFondoRedondeado(
                    if (activo) "#0284C7" else "#1E293B",
                    8f,
                    if (activo) "#38BDF8" else "#334155"
                )
                btn.setTextColor(if (activo) Color.WHITE else Color.parseColor("#94A3B8"))
            }

            cuerpoReporte.removeAllViews()
            val registros = HistorialManager.filtrarPorPeriodo(this, periodo)
            val totalDinero = registros.sumOf { it.valor }
            val totalMinutos = registros.sumOf { it.minutos }
            val ranking = HistorialManager.calcularRankingConsolas(registros)

            val cardTotales = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = crearFondoRedondeado("#162032", 14f, "#26354D")
                setPadding(dp(14), dp(14), dp(14), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(14)) }
            }

            val tituloPeriodo = when (periodo) {
                "HOY" -> "Resumen de Hoy"
                "AYER" -> "Resumen de Ayer"
                "MES_ACTUAL" -> "Acumulado Este Mes"
                "MES_ANTERIOR" -> "Acumulado Mes Anterior"
                else -> "Resumen"
            }

            cardTotales.addView(TextView(this).apply {
                text = tituloPeriodo
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#38BDF8"))
                setPadding(0, 0, 0, dp(6))
            })

            cardTotales.addView(TextView(this).apply {
                text = "💵 Total Recaudado: ${formatearMoneda(totalDinero)}"
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#22C55E"))
                setPadding(0, 0, 0, dp(4))
            })

            cardTotales.addView(TextView(this).apply {
                text = "⏱️ Horas jugadas: ${formatearEnHoras(totalMinutos)}  •  🎮 Sesiones: ${registros.size}"
                textSize = 14f
                setTextColor(Color.parseColor("#E2E8F0"))
            })

            cuerpoReporte.addView(cardTotales)

            cuerpoReporte.addView(TextView(this).apply {
                text = "🏆 Consolas Más Jugadas (Mayor a Menor)"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, dp(4), 0, dp(8))
            })

            if (ranking.isEmpty()) {
                cuerpoReporte.addView(TextView(this).apply {
                    text = "Aún no hay cierres de tiempo registrados en este período."
                    textSize = 13.5f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, 0, 0, dp(14))
                })
            } else {
                ranking.forEachIndexed { idx, est ->
                    val porcentaje = if (totalMinutos > 0) (est.minutosTotales * 100) / totalMinutos else 0
                    val filaEst = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = crearFondoRedondeado("#1E293B", 10f, "#334155")
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, 0, 0, dp(8)) }
                    }

                    val colIzq = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    colIzq.addView(TextView(this).apply {
                        text = "#${idx + 1}  ${est.nombreEstacion}"
                        textSize = 15f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.WHITE)
                    })
                    colIzq.addView(TextView(this).apply {
                        text = "Uso: ${formatearEnHoras(est.minutosTotales)} ($porcentaje%) • ${est.sesiones} turno(s)"
                        textSize = 12.5f
                        setTextColor(Color.parseColor("#94A3B8"))
                    })

                    val txtValorEst = TextView(this).apply {
                        text = formatearMoneda(est.valorTotal)
                        textSize = 15f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.parseColor("#38BDF8"))
                    }

                    filaEst.addView(colIzq)
                    filaEst.addView(txtValorEst)
                    cuerpoReporte.addView(filaEst)
                }
            }

            if (registros.isNotEmpty()) {
                cuerpoReporte.addView(TextView(this).apply {
                    text = "🧾 Detalle de Cierres (${registros.size})"
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    setPadding(0, dp(10), 0, dp(8))
                })

                registros.forEach { reg ->
                    val lineaReg = TextView(this).apply {
                        val etiquetaFecha = if (periodo == "HOY" || periodo == "AYER") reg.hora else "${reg.fecha} ${reg.hora}"
                        text = "• [$etiquetaFecha] ${reg.nombreEstacion}: ${formatearEnHoras(reg.minutos)} → ${formatearMoneda(reg.valor)}"
                        textSize = 13f
                        setTextColor(Color.parseColor("#CBD5E1"))
                        setPadding(dp(4), dp(4), dp(4), dp(4))
                    }
                    cuerpoReporte.addView(lineaReg)
                }

                val btnCompartirOpcional = crearPillBoton("📤 Compartir Resumen (Opcional)", "#1E293B", 13f, "#475569", 10f).apply {
                    setTextColor(Color.parseColor("#CBD5E1"))
                    minHeight = dp(40)
                    minimumHeight = dp(40)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(14), 0, dp(4)) }
                    setOnClickListener {
                        compartirResumenTexto(tituloPeriodo, totalDinero, totalMinutos, ranking, registros)
                    }
                }
                cuerpoReporte.addView(btnCompartirOpcional)
            }
        }

        listOf(
            "HOY" to "Hoy",
            "AYER" to "Ayer",
            "MES_ACTUAL" to "Este Mes",
            "MES_ANTERIOR" to "Mes Ant."
        ).forEachIndexed { idx, (clave, etiqueta) ->
            val btn = crearPillBoton(etiqueta, "#1E293B", 12.5f, "#334155", 8f).apply {
                minHeight = dp(38)
                minimumHeight = dp(38)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(if (idx == 0) 0 else dp(3), 0, if (idx == 3) 0 else dp(3), 0)
                }
                setOnClickListener { renderizarReporte(clave) }
            }
            botonesFiltro[clave] = btn
            filaFiltros.addView(btn)
        }

        contenedorPrincipal.addView(filaFiltros)
        contenedorPrincipal.addView(scrollContenido)
        renderizarReporte(periodoActual)

        AlertDialog.Builder(this)
            .setTitle("📊 Caja y Estadísticas • EjocGame's")
            .setView(contenedorPrincipal)
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun compartirResumenTexto(
        tituloPeriodo: String,
        totalDinero: Int,
        totalMinutos: Int,
        ranking: List<EstadisticaEstacion>,
        registros: List<RegistroSesion>
    ) {
        val sb = StringBuilder()
        sb.append("🎮 *EjocGame's Timer - $tituloPeriodo*\n")
        sb.append("💵 Total: *${formatearMoneda(totalDinero)}*\n")
        sb.append("⏱️ Horas: *${formatearEnHoras(totalMinutos)}* (${registros.size} sesiones)\n\n")
        sb.append("🏆 *Ranking por uso:*\n")
        ranking.forEachIndexed { idx, est ->
            sb.append("${idx + 1}. ${est.nombreEstacion}: ${formatearEnHoras(est.minutosTotales)} (${formatearMoneda(est.valorTotal)})\n")
        }

        val intentShare = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Reporte EjocGames - $tituloPeriodo")
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(Intent.createChooser(intentShare, "Compartir resumen opcional"))
    }

    // ==================== SINCRONIZACIÓN RÁPIDA HTTP ====================

    private fun sincronizarEstacionIndividual(id: Int) {
        lifecycleScope.launch {
            val resp = ClienteTvHttp.consultarEstado(obtenerIp(id), esManual = true)
            if (resp != null) {
                EstadoSala.aplicarRespuesta(this@MainActivity, id, resp)
            } else {
                EstadoSala.online[id] = false
            }
            pintarTarjeta(id)
        }
    }

    private fun sincronizarAhoraEnParalelo() {
        lifecycleScope.launch {
            val ids = EstadoSala.obtenerIdsEstaciones(this@MainActivity)
            ids.mapIndexed { index, id ->
                async {
                    if (index > 0) delay(index * 60L)
                    val resp = ClienteTvHttp.consultarEstado(obtenerIp(id), esManual = true)
                    if (resp != null) {
                        EstadoSala.aplicarRespuesta(this@MainActivity, id, resp)
                    } else {
                        EstadoSala.online[id] = false
                    }
                    pintarTarjeta(id)
                }
            }.awaitAll()
        }
    }

    private fun mostrarDialogoNuevaEstacion() {
        val ids = EstadoSala.obtenerIdsEstaciones(this)
        val nuevoId = (ids.maxOrNull() ?: 0) + 1
        mostrarDialogoConfig(nuevoId, esNueva = true)
    }

    private fun mostrarDialogoConfig(id: Int, esNueva: Boolean) {
        val scrollDialog = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(8))
        }

        val lblNombre = TextView(this).apply {
            text = "Nombre de la estación (ej. PS5 - $id):"
            setTypeface(null, Typeface.BOLD)
        }
        val inputNombre = EditText(this).apply {
            setText(if (esNueva) "Estación $id" else obtenerNombre(id))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }

        val lblIp = TextView(this).apply {
            text = "Dirección IP del TV:"
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(12), 0, 0)
        }
        val inputIp = EditText(this).apply {
            setText(if (esNueva) "192.168.1.${100 + id}" else obtenerIp(id))
            inputType = InputType.TYPE_CLASS_NUMBER
            keyListener = DigitsKeyListener.getInstance("0123456789.")
        }

        val lblTarifasTitulo = TextView(this).apply {
            text = "💰 Tarifas de esta estación (en pesos):"
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(16), 0, dp(6))
        }

        val lbl15 = TextView(this).apply { text = "Valor 15 minutos:" }
        val input15 = EditText(this).apply {
            setText(obtenerTarifa15(id).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }

        val lbl30 = TextView(this).apply {
            text = "Valor 30 minutos:"
            setPadding(0, dp(8), 0, 0)
        }
        val input30 = EditText(this).apply {
            setText(obtenerTarifa30(id).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }

        val lbl45 = TextView(this).apply {
            text = "Valor 45 minutos:"
            setPadding(0, dp(8), 0, 0)
        }
        val input45 = EditText(this).apply {
            setText(obtenerTarifa45(id).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }

        val lbl60 = TextView(this).apply {
            text = "Valor 1 Hora (60 min):"
            setPadding(0, dp(8), 0, 0)
        }
        val input60 = EditText(this).apply {
            setText(obtenerTarifa60(id).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }

        layout.addView(lblNombre)
        layout.addView(inputNombre)
        layout.addView(lblIp)
        layout.addView(inputIp)
        layout.addView(lblTarifasTitulo)
        layout.addView(lbl15)
        layout.addView(input15)
        layout.addView(lbl30)
        layout.addView(input30)
        layout.addView(lbl45)
        layout.addView(input45)
        layout.addView(lbl60)
        layout.addView(input60)
        scrollDialog.addView(layout)

        val builder = AlertDialog.Builder(this)
            .setTitle(if (esNueva) "➕ Nueva Estación" else "⚙️ Configurar ${obtenerNombre(id)}")
            .setView(scrollDialog)
            .setPositiveButton("Guardar") { _, _ ->
                val t15 = input15.text.toString().trim().toIntOrNull() ?: obtenerTarifa15(id)
                val t30 = input30.text.toString().trim().toIntOrNull() ?: obtenerTarifa30(id)
                val t45 = input45.text.toString().trim().toIntOrNull() ?: obtenerTarifa45(id)
                val t60 = input60.text.toString().trim().toIntOrNull() ?: obtenerTarifa60(id)

                if (esNueva) {
                    val actuales = EstadoSala.obtenerIdsEstaciones(this).toMutableList()
                    actuales.add(id)
                    EstadoSala.guardarIdsEstaciones(this, actuales)
                }

                guardarConfig(
                    id,
                    inputNombre.text.toString().trim(),
                    inputIp.text.toString().trim(),
                    t15,
                    t30,
                    t45,
                    t60
                )
                construirTarjetas()
                sincronizarAhoraEnParalelo()
            }
            .setNegativeButton("Cancelar", null)

        if (!esNueva) {
            builder.setNeutralButton("🗑️ Eliminar") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("Eliminar ${obtenerNombre(id)}")
                    .setMessage("¿Seguro que deseas eliminar esta estación de la lista?")
                    .setPositiveButton("Sí, eliminar") { _, _ -> eliminarEstacion(id) }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }

        builder.show()
    }

    // ==================== ACCIONES DE CONTROL DE SALA ====================

    private fun enviarAvisoRuido(id: Int) {
        lifecycleScope.launch {
            val resp = ClienteTvHttp.enviarAccion(obtenerIp(id), "RUIDO")
            if (resp != null) {
                EstadoSala.aplicarRespuesta(this@MainActivity, id, resp)
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "🔇 Aviso de ruido enviado a ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@MainActivity, "${obtenerNombre(id)} sin conexión", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun alternarEnergiaTv(id: Int) {
        val estaEncendido = if (System.currentTimeMillis() < (protegerEnergiaHasta[id] ?: 0L)) {
            estadoEnergiaEsperado[id] ?: (EstadoSala.online[id] == true)
        } else {
            EstadoSala.online[id] == true
        }

        if (estaEncendido) {
            apagarTvAhora(id)
        } else {
            encenderTv(id)
        }
    }

    private fun encenderTv(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val macCacheada = EstadoSala.obtenerMacCacheada(this@MainActivity, id)
            var hdmiUri = EstadoSala.obtenerHdmiUriCacheada(this@MainActivity, id)

            protegerEnergiaHasta[id] = System.currentTimeMillis() + 8000L
            estadoEnergiaEsperado[id] = true
            EstadoSala.online[id] = true
            pintarTarjeta(id)

            // 1. Despertar chip Wi-Fi/Ethernet a nivel de hardware (UDP WoL + ARP)
            AdbManager.despertarInterfazRed(ip, macCacheada)

            // 2. Ejecutar encendido físico + salto a HDMI 1 por ADB EN PARALELO con HTTP ENCENDER
            val cmdHdmi = AdbManager.construirComandoCambioHdmi1(hdmiUri)
            val cmdAdbEncender = "input keyevent 224; $cmdHdmi"

            val jobHttp = async {
                ClienteTvHttp.enviarAccion(ip, "ENCENDER", intentos = 2, timeoutMs = 1500)
            }
            val jobAdb = async {
                AdbManager.ejecutar(this@MainActivity, ip, cmdAdbEncender, connectTimeoutMs = 1400, readTimeoutMs = 2000)
            }

            val respHttp = jobHttp.await()
            val resAdb = jobAdb.await()

            if (respHttp != null) {
                EstadoSala.aplicarRespuesta(this@MainActivity, id, respHttp)
                if (respHttp.hdmiUri.isNotBlank()) hdmiUri = respHttp.hdmiUri
            }

            if (respHttp != null || resAdb != null) {
                Toast.makeText(this@MainActivity, "Encendiendo ${obtenerNombre(id)}...", Toast.LENGTH_SHORT).show()
                // Refuerzo de salto a HDMI 1 una vez que el panel HDMI termina su handshake (1.8s)
                delay(1800L)
                AdbManager.ejecutar(
                    this@MainActivity,
                    ip,
                    AdbManager.construirComandoCambioHdmi1(hdmiUri),
                    connectTimeoutMs = 1200,
                    readTimeoutMs = 1500
                )
            } else {
                protegerEnergiaHasta.remove(id)
                EstadoSala.online[id] = false
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "TV en reposo profundo (usa el control físico)", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun quitarTimerTv(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val estabaEnLibre = EstadoSala.esLibre[id] == true
            if (estabaEnLibre) {
                val resp = ClienteTvHttp.enviarAccion(ip, "CLEAR")
                if (resp != null) {
                    EstadoSala.aplicarRespuesta(this@MainActivity, id, resp)
                    setVentanaGracia(id, false)
                    pintarTarjeta(id)
                    Toast.makeText(this@MainActivity, "Tiempo Libre detenido en ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Sin conexión con ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
                }
            } else {
                val resp = ClienteTvHttp.enviarAccion(ip, "ESPERA")
                if (resp != null) {
                    EstadoSala.aplicarRespuesta(this@MainActivity, id, resp)
                    setVentanaGracia(id, true)
                    pintarTarjeta(id)
                    val acum = obtenerMinutosAcumulados(id)
                    val msgAcum = if (acum > 0) " (Mantiene ${formatearEnHoras(acum)})" else ""
                    Toast.makeText(this@MainActivity, "🛡️ Ventana de seguridad activa$msgAcum", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Sin conexión con ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun apagarTvAhora(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            protegerEnergiaHasta[id] = System.currentTimeMillis() + 8000L
            estadoEnergiaEsperado[id] = false
            EstadoSala.online[id] = false
            EstadoSala.esLibre[id] = false
            EstadoSala.esEspera[id] = false
            EstadoSala.segundos[id] = 0
            limpiarMinutosAcumulados(id)
            pintarTarjeta(id)

            val jobHttp = async { ClienteTvHttp.enviarAccion(ip, "APAGAR", intentos = 1, timeoutMs = 1400) }
            val jobAdb = async { AdbManager.ejecutar(this@MainActivity, ip, "input keyevent 26", connectTimeoutMs = 1400, readTimeoutMs = 1800) }

            val respHttp = jobHttp.await()
            val resAdb = jobAdb.await()

            if (respHttp != null || resAdb != null) {
                Toast.makeText(this@MainActivity, "Apagando ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
            } else {
                protegerEnergiaHasta.remove(id)
                Toast.makeText(this@MainActivity, "Sin conexión con ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun iniciarTiempoLibre(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val resp = ClienteTvHttp.enviarAccion(ip, "LIBRE")
            if (resp != null) {
                EstadoSala.aplicarRespuesta(this@MainActivity, id, resp)
                setVentanaGracia(id, false)
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "⏱️ Tiempo Libre iniciado en ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@MainActivity, "${obtenerNombre(id)} sin conexión", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun cerrarSesionCompleta(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val nombreEstacion = obtenerNombre(id)
            val resp = ClienteTvHttp.consultarEstado(ip, esManual = true)
            if (resp == null) {
                Toast.makeText(this@MainActivity, "$nombreEstacion sin conexión", Toast.LENGTH_SHORT).show()
                return@launch
            }

            EstadoSala.aplicarRespuesta(this@MainActivity, id, resp)
            val minsPrevios = obtenerMinutosAcumulados(id)
            val esGracia = esVentanaGracia(id)

            if (resp.modo == "LIBRE" || resp.modo == "ESPERA") {
                val segLibre = resp.segundos
                val minCobroLibre = if (esGracia) 0 else redondearBloques15Min(segLibre)
                val totalFinalMins = minsPrevios + minCobroLibre
                val totalValor = calcularValorSesion(id, totalFinalMins)

                if (totalFinalMins <= 0 && esGracia) {
                    ClienteTvHttp.enviarAccion(ip, "CLEAR")?.let { EstadoSala.aplicarRespuesta(this@MainActivity, id, it) }
                    limpiarMinutosAcumulados(id)
                    pintarTarjeta(id)
                    Toast.makeText(this@MainActivity, "Ventana de seguridad cerrada sin cobro pendiente", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                val detalleLibre = if (esGracia) {
                    "Ventana de seguridad (${segLibre / 60}m sin costo adicional)\n"
                } else {
                    val detallePrevio = if (minsPrevios > 0) "Tiempo previo: ${formatearEnHoras(minsPrevios)}\n" else ""
                    "${detallePrevio}Tiempo Libre redondeado (15m): ${formatearEnHoras(minCobroLibre)}\n"
                }

                AlertDialog.Builder(this@MainActivity)
                    .setTitle("💰 Cerrar Tiempo • $nombreEstacion")
                    .setMessage(
                        "${detalleLibre}\n" +
                        "⏱️ Tiempo total sesión: ${formatearEnHoras(totalFinalMins)}\n" +
                        "💵 TOTAL A COBRAR: ${formatearMoneda(totalValor)}\n\n" +
                        "¿Confirmar cierre de sesión y registrar en reportes?"
                    )
                    .setPositiveButton("Confirmar y Cerrar") { _, _ ->
                        lifecycleScope.launch {
                            ClienteTvHttp.enviarAccion(ip, "CLEAR")?.let { EstadoSala.aplicarRespuesta(this@MainActivity, id, it) }
                            HistorialManager.registrarCierre(this@MainActivity, id, nombreEstacion, totalFinalMins, totalValor)
                            limpiarMinutosAcumulados(id)
                            pintarTarjeta(id)
                            Toast.makeText(this@MainActivity, "✅ Registrado: ${formatearEnHoras(totalFinalMins)} • ${formatearMoneda(totalValor)}", Toast.LENGTH_LONG).show()
                        }
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
                return@launch
            }

            if (minsPrevios > 0) {
                val totalValor = calcularValorSesion(id, minsPrevios)
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("💰 Cerrar Tiempo • $nombreEstacion")
                    .setMessage(
                        "⏱️ Tiempo total sesión: ${formatearEnHoras(minsPrevios)}\n" +
                        "💵 TOTAL A COBRAR: ${formatearMoneda(totalValor)}\n\n" +
                        "¿Confirmar cierre y registrar en reportes?"
                    )
                    .setPositiveButton("Confirmar y Cerrar") { _, _ ->
                        lifecycleScope.launch {
                            ClienteTvHttp.enviarAccion(ip, "CLEAR")?.let { EstadoSala.aplicarRespuesta(this@MainActivity, id, it) }
                            HistorialManager.registrarCierre(this@MainActivity, id, nombreEstacion, minsPrevios, totalValor)
                            limpiarMinutosAcumulados(id)
                            pintarTarjeta(id)
                            Toast.makeText(this@MainActivity, "✅ Registrado: ${formatearEnHoras(minsPrevios)} • ${formatearMoneda(totalValor)}", Toast.LENGTH_LONG).show()
                        }
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            } else {
                Toast.makeText(this@MainActivity, "$nombreEstacion no tiene tiempo acumulado activo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun sumarTiempoTv(id: Int, minutosExtra: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val estabaEnLibre = EstadoSala.esLibre[id] == true
            val segYaJugadosEnLibre = if (estabaEnLibre) (EstadoSala.segundos[id] ?: 0) else 0

            val resp = ClienteTvHttp.enviarAccion(ip, "SUMAR", minutos = minutosExtra)
            if (resp != null) {
                if (minutosExtra > 1) {
                    sumarMinutosAcumulados(id, minutosExtra)
                }
                setVentanaGracia(id, false)
                EstadoSala.aplicarRespuesta(this@MainActivity, id, resp)
                pintarTarjeta(id)

                val acum = obtenerMinutosAcumulados(id)
                val valorAcum = calcularValorSesion(id, acum)
                val notaDescuento = if (estabaEnLibre && segYaJugadosEnLibre >= 60) {
                    " (-${segYaJugadosEnLibre / 60}m ya jugados)"
                } else {
                    ""
                }
                Toast.makeText(
                    this@MainActivity,
                    "+${minutosExtra}m$notaDescuento • Total: ${formatearEnHoras(acum)} (${formatearMoneda(valorAcum)})",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(this@MainActivity, "${obtenerNombre(id)} sin conexión", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun pintarTarjeta(id: Int) {
        val nombre = obtenerNombre(id)
        val bloqueada = estaBloqueada(id)
        val acum = obtenerMinutosAcumulados(id)
        val esGracia = esVentanaGracia(id)

        val puntoEstado = contenedorTvs.findViewWithTag<View>("dot_$id")
        val txtReloj = contenedorTvs.findViewWithTag<TextView>("reloj_$id") ?: return
        val txtTitulo = contenedorTvs.findViewWithTag<TextView>("titulo_$id") ?: return
        val txtSubEstado = contenedorTvs.findViewWithTag<TextView>("subip_$id")
        val btnEnergia = contenedorTvs.findViewWithTag<Button>("energia_$id")
        val btnMute = contenedorTvs.findViewWithTag<Button>("mute_$id")

        txtTitulo.text = nombre

        val muteado = EstadoSala.mute[id] == true
        btnMute?.apply {
            text = if (muteado) "🔇  Mute" else "🔊  Sonido"
            background = crearFondoRedondeado(
                if (muteado) "#451A1E" else "#1E293B",
                12f,
                if (muteado) "#EF4444" else "#334155"
            )
            setTextColor(if (muteado) Color.parseColor("#FCA5A5") else Color.parseColor("#E2E8F0"))
        }

        val encendidoReal = if (System.currentTimeMillis() < (protegerEnergiaHasta[id] ?: 0L)) {
            estadoEnergiaEsperado[id] ?: (EstadoSala.online[id] == true)
        } else {
            EstadoSala.online[id] == true
        }

        if (!encendidoReal) {
            puntoEstado?.background = crearFondoRedondeado("#EF4444", 10f)
            txtSubEstado?.text = if (bloqueada) "Apagado • 🔒 Bloqueada" else "Apagado"
            txtReloj.text = "00:00:00"
            txtReloj.setTextColor(Color.parseColor("#64748B"))
            btnEnergia?.apply {
                text = "⏻\nEncender"
                background = crearFondoRedondeado("#1D283A", 14f, "#33445E")
                setTextColor(Color.parseColor("#E2E8F0"))
            }
            return
        }

        btnEnergia?.apply {
            text = "⏻\nApagar"
            background = crearFondoRedondeado("#2A181E", 14f, "#6E2E3A")
            setTextColor(Color.parseColor("#FDA4AF"))
        }

        val seg = EstadoSala.segundos[id] ?: 0
        val h = seg / 3600
        val m = (seg % 3600) / 60
        val s = seg % 60
        txtReloj.text = String.format("%02d:%02d:%02d", h, m, s)

        if (EstadoSala.esLibre[id] == true) {
            if (esGracia) {
                val valorPrevio = calcularValorSesion(id, acum)
                val infoPrevio = if (acum > 0) "${formatearEnHoras(acum)} (${formatearMoneda(valorPrevio)})" else "En espera"
                puntoEstado?.background = crearFondoRedondeado("#F59E0B", 10f)
                txtSubEstado?.text = if (bloqueada) "🔒 $infoPrevio" else infoPrevio
                txtReloj.setTextColor(Color.parseColor("#F59E0B"))
            } else {
                val minCobro = redondearBloques15Min(seg)
                val totalEstMins = acum + minCobro
                val valorEst = calcularValorSesion(id, totalEstMins)
                puntoEstado?.background = crearFondoRedondeado("#38BDF8", 10f)
                txtSubEstado?.text = if (bloqueada) {
                    "🔒 Libre • ${formatearEnHoras(totalEstMins)} (${formatearMoneda(valorEst)})"
                } else {
                    "Tiempo libre • ${formatearEnHoras(totalEstMins)} (${formatearMoneda(valorEst)})"
                }
                txtReloj.setTextColor(Color.parseColor("#38BDF8"))
            }
        } else {
            val infoAcum = if (acum > 0) {
                "${formatearEnHoras(acum)} (${formatearMoneda(calcularValorSesion(id, acum))})"
            } else {
                "En línea"
            }
            txtSubEstado?.text = if (bloqueada) "🔒 $infoAcum" else infoAcum

            when {
                seg == 0 -> {
                    puntoEstado?.background = crearFondoRedondeado("#22C55E", 10f)
                    txtReloj.setTextColor(Color.parseColor("#94A3B8"))
                }
                seg <= 120 -> {
                    puntoEstado?.background = crearFondoRedondeado("#F59E0B", 10f)
                    txtReloj.setTextColor(Color.parseColor("#F59E0B"))
                }
                else -> {
                    puntoEstado?.background = crearFondoRedondeado("#22C55E", 10f)
                    txtReloj.setTextColor(Color.parseColor("#4ADE80"))
                }
            }
        }
    }

    private fun iniciarRefrescoVisual() {
        lifecycleScope.launch {
            while (isActive) {
                val ids = EstadoSala.obtenerIdsEstaciones(this@MainActivity)
                for (i in ids) {
                    if (EstadoSala.online[i] == true) {
                        val segActual = EstadoSala.segundos[i] ?: 0
                        if (EstadoSala.esLibre[i] == true) {
                            EstadoSala.segundos[i] = segActual + 1
                        } else if (segActual > 0) {
                            EstadoSala.segundos[i] = segActual - 1
                        }
                    }
                    pintarTarjeta(i)
                }
                delay(1000)
            }
        }
    }
}
