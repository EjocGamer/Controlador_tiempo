package com.salajuegos.controltv

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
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
import kotlin.math.ceil
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var contenedorTvs: LinearLayout
    private val tarjetasExpandidas = HashSet<Int>()
    private val maxVolumenTv = HashMap<Int, Int>()
    private val estadoMuteTv = HashMap<Int, Boolean>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#090D16")) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(22), dp(16), dp(36))
        }

        // Cabecera minimalista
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

        val btnReportes = crearPillBoton("📊  Reportes", "#131C2E", 13.5f, "#26344D", 20f).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            minHeight = dp(40)
            minimumHeight = dp(40)
            setOnClickListener { mostrarDialogoReportes() }
        }

        topBar.addView(bloqueTitulo)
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
        sincronizarAhoraEnParalelo()
    }

    private fun dp(valor: Int): Int {
        return (valor * resources.displayMetrics.density).toInt()
    }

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

    private fun obtenerTarifa15(id: Int): Int {
        return getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getInt("tarifa_15_$id", 1500)
    }

    private fun obtenerTarifa30(id: Int): Int {
        return getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getInt("tarifa_30_$id", 2500)
    }

    private fun obtenerTarifa45(id: Int): Int {
        return getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getInt("tarifa_45_$id", 3500)
    }

    private fun obtenerTarifa60(id: Int): Int {
        return getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getInt("tarifa_60_$id", 4500)
    }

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
        if (ipAnterior != ip) {
            AdbManager.limpiarCacheHdmi(this, ipAnterior)
        }
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).edit()
            .putString("nombre_$id", nombre.ifBlank { "Estación $id" })
            .putString("ip_$id", ip)
            .putInt("tarifa_15_$id", t15)
            .putInt("tarifa_30_$id", t30)
            .putInt("tarifa_45_$id", t45)
            .putInt("tarifa_60_$id", t60)
            .apply()
    }

    private fun eliminarEstacion(id: Int) {
        val ipAnterior = obtenerIp(id)
        AdbManager.limpiarCacheHdmi(this, ipAnterior)

        val actuales = EstadoSala.obtenerIdsEstaciones(this).toMutableList()
        actuales.remove(id)
        EstadoSala.guardarIdsEstaciones(this, actuales)

        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).edit()
            .remove("nombre_$id")
            .remove("ip_$id")
            .remove("puerto_hdmi_$id")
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
        tarjetasExpandidas.remove(id)
        maxVolumenTv.remove(id)
        estadoMuteTv.remove(id)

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

    private fun estaBloqueada(id: Int): Boolean {
        return getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getBoolean("bloqueada_$id", false)
    }

    private fun esVentanaGracia(id: Int): Boolean {
        return getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getBoolean("libre_es_gracia_$id", false)
    }

    private fun setVentanaGracia(id: Int, esGracia: Boolean) {
        getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).edit()
            .putBoolean("libre_es_gracia_$id", esGracia)
            .apply()
    }

    private fun obtenerMinutosAcumulados(id: Int): Int {
        return getSharedPreferences("sala_tvs", Context.MODE_PRIVATE).getInt("mins_acumulados_$id", 0)
    }

    private fun sumarMinutosAcumulados(id: Int, mins: Int) {
        val prefs = getSharedPreferences("sala_tvs", Context.MODE_PRIVATE)
        val actual = prefs.getInt("mins_acumulados_$id", 0)
        prefs.edit().putInt("mins_acumulados_$id", actual + mins).apply()
    }

    private fun limpiarMinutosAcumulados(id: Int) {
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

            // 1. FILA COMPACTA PRINCIPAL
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

            // 2. PANEL DESPLEGABLE MINIMALISTA
            val panelDesplegable = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (expandida) View.VISIBLE else View.GONE
                setPadding(0, dp(14), 0, dp(2))
                tag = "extra_$i"
            }

            // Barra discreta superior: [IP] | [⏹ Quitar] [🔒 Candado] [⚙️ Config]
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

            // Cuadrícula 2x2 de tiempo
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

            // Fila de 4 tarjetas cuadradas: [✕ Cerrar] [🕒 Tiempo Libre] [🔇 Aviso Ruido] [⏻ Encender/Apagar]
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

            // Barra inferior de volumen: [Botón Mute con estado visual] + [Deslizador SeekBar]
            val filaVolumen = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }

            val estaMuteado = estadoMuteTv[i] == true
            val btnMuteIcono = TextView(this).apply {
                text = if (estaMuteado) "🔇" else "🔊"
                textSize = 17f
                gravity = Gravity.CENTER
                background = crearFondoRedondeado(
                    if (estaMuteado) "#451A1E" else "#1E293B",
                    10f,
                    if (estaMuteado) "#EF4444" else "#334155"
                )
                setPadding(dp(10), dp(6), dp(10), dp(6))
                tag = "mute_$i"
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(10), 0) }
                setOnClickListener { alternarMuteTv(i) }
            }

            val sliderVolumen = SeekBar(this).apply {
                max = 100
                progress = 50
                tag = "vol_$i"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    progressTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
                    thumbTintList = ColorStateList.valueOf(Color.parseColor("#E2E8F0"))
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        val porcentaje = seekBar?.progress ?: 50
                        establecerVolumenPorcentaje(i, porcentaje)
                    }
                })
            }

            filaVolumen.addView(btnMuteIcono)
            filaVolumen.addView(sliderVolumen)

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
                    sincronizarVolumenActualTv(i)
                }
            }

            card.addView(headerCompacto)
            card.addView(panelDesplegable)
            contenedorTvs.addView(card)
            pintarTarjeta(i)
            if (expandida) {
                sincronizarVolumenActualTv(i)
            }
        }
    }

    // ==================== CONTROL DE VOLUMEN Y MUTE ====================

    private fun actualizarEstiloBotonMute(id: Int, muteado: Boolean) {
        estadoMuteTv[id] = muteado
        val btnMute = contenedorTvs.findViewWithTag<TextView>("mute_$id") ?: return
        btnMute.text = if (muteado) "🔇" else "🔊"
        btnMute.background = crearFondoRedondeado(
            if (muteado) "#451A1E" else "#1E293B",
            10f,
            if (muteado) "#EF4444" else "#334155"
        )
    }

    private fun alternarMuteTv(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val nuevoMute = !(estadoMuteTv[id] ?: false)
            val ajusteCmd = if (nuevoMute) "mute" else "unmute"
            val cmd = "cmd media_session volume --stream 3 --adj $ajusteCmd 2>/dev/null; input keyevent 164"
            val res = AdbManager.ejecutar(this@MainActivity, ip, cmd, esAccionManual = true)
            if (res != null) {
                EstadoSala.online[id] = true
                actualizarEstiloBotonMute(id, nuevoMute)
                pintarTarjeta(id)
            } else {
                EstadoSala.online[id] = false
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "${obtenerNombre(id)} sin conexión", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun sincronizarVolumenActualTv(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val cmd = "dumpsys audio | awk '/- STREAM_MUSIC:/,/- STREAM_/' | grep -E 'Muted:|Current:|Max:' | head -n 6"
            val salida = AdbManager.ejecutar(this@MainActivity, ip, cmd, esAccionManual = true) ?: return@launch

            val muteMatch = Regex("Muted:\\s*(true|false)", RegexOption.IGNORE_CASE).find(salida)?.groupValues?.getOrNull(1)
            if (muteMatch != null) {
                actualizarEstiloBotonMute(id, muteMatch.equals("true", ignoreCase = true))
            }

            val maxMatch = Regex("Max:\\s*(\\d+)").find(salida)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val curMatch = Regex("Current:.*?(\\d+)").find(salida)?.groupValues?.getOrNull(1)?.toIntOrNull()

            if (maxMatch != null && maxMatch > 0) {
                maxVolumenTv[id] = maxMatch
                if (curMatch != null) {
                    val porcentaje = ((curMatch.coerceIn(0, maxMatch) * 100f) / maxMatch).roundToInt()
                    val slider = contenedorTvs.findViewWithTag<SeekBar>("vol_$id")
                    slider?.progress = porcentaje
                }
            }
        }
    }

    private fun establecerVolumenPorcentaje(id: Int, porcentaje: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val pct = porcentaje.coerceIn(0, 100)

            var maxVol = maxVolumenTv[id] ?: 0
            if (maxVol <= 0) {
                val info = AdbManager.ejecutar(
                    this@MainActivity,
                    ip,
                    "dumpsys audio | awk '/- STREAM_MUSIC:/,/- STREAM_/' | grep 'Max:' | head -n 1",
                    esAccionManual = true
                )
                maxVol = Regex("Max:\\s*(\\d+)").find(info ?: "")?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 30
                if (maxVol > 0) maxVolumenTv[id] = maxVol
            }

            val nivelReal = ((pct / 100f) * maxVol).roundToInt().coerceIn(0, maxVol)
            val cmd = """
                cmd media_session volume --stream 3 --set $nivelReal 2>/dev/null
                media volume --stream 3 --set $nivelReal 2>/dev/null
                service call audio 10 i32 3 i32 $nivelReal i32 1 2>/dev/null
                service call audio 11 i32 3 i32 $nivelReal i32 1 2>/dev/null
            """.trimIndent().replace("\n", "; ")

            val res = AdbManager.ejecutar(this@MainActivity, ip, cmd, esAccionManual = true)

            if (res != null) {
                EstadoSala.online[id] = true
                if (pct > 0 && estadoMuteTv[id] == true) {
                    actualizarEstiloBotonMute(id, false)
                }
                pintarTarjeta(id)
            } else {
                EstadoSala.online[id] = false
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "${obtenerNombre(id)} sin conexión", Toast.LENGTH_SHORT).show()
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
            }

            if (registros.isNotEmpty()) {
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

    // ==================== FIN PANTALLA DE REPORTES ====================

    private fun sincronizarAhoraEnParalelo() {
        lifecycleScope.launch {
            val ids = EstadoSala.obtenerIdsEstaciones(this@MainActivity)
            ids.map { id ->
                async {
                    val ip = obtenerIp(id)
                    val salida = AdbManager.ejecutar(
                        this@MainActivity,
                        ip,
                        "cat /sdcard/Download/sala_fin.txt 2>/dev/null; echo '|'; cat /sdcard/Download/sala_libre.txt 2>/dev/null; echo '|'; date +%s",
                        esAccionManual = true
                    )
                    if (salida != null) {
                        EstadoSala.online[id] = true
                        val partes = salida.split("|")
                        val ahora = partes.getOrNull(2)?.trim()?.toLongOrNull() ?: 0L
                        val inicioLibre = partes.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L
                        val fin = partes.getOrNull(0)?.trim()?.toLongOrNull() ?: 0L

                        if (ahora > 1700000000L && inicioLibre > 1700000000L && ahora >= inicioLibre) {
                            EstadoSala.esLibre[id] = true
                            EstadoSala.segundos[id] = (ahora - inicioLibre).toInt()
                        } else if (ahora > 1700000000L && fin > ahora) {
                            EstadoSala.esLibre[id] = false
                            EstadoSala.segundos[id] = (fin - ahora).toInt()
                        } else {
                            EstadoSala.esLibre[id] = false
                            EstadoSala.segundos[id] = 0
                        }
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
                    .setPositiveButton("Sí, eliminar") { _, _ ->
                        eliminarEstacion(id)
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }

        builder.show()
    }

    private fun enviarAvisoRuido(id: Int) {
        lifecycleScope.launch {
            val cmd = "am startservice -n com.salajuegos.ejocoverlay/.OverlayService --es accion RUIDO 2>/dev/null"
            val res = AdbManager.ejecutar(this@MainActivity, obtenerIp(id), cmd, esAccionManual = true)
            if (res != null) {
                EstadoSala.online[id] = true
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "🔇 Aviso de ruido enviado a ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
            } else {
                EstadoSala.online[id] = false
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "${obtenerNombre(id)} sin conexión", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun alternarEnergiaTv(id: Int) {
        if (EstadoSala.online[id] == true) {
            apagarTvAhora(id)
        } else {
            encenderTv(id)
        }
    }

    private fun encenderTv(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val cmd = "am startservice -n com.salajuegos.ejocoverlay/.OverlayService --es accion PERMITIR 2>/dev/null; input keyevent 224"
            val res = AdbManager.ejecutar(this@MainActivity, ip, cmd, esAccionManual = true)
            if (res != null) {
                EstadoSala.online[id] = true
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "Encendiendo ${obtenerNombre(id)}...", Toast.LENGTH_SHORT).show()
                delay(3200)
                AdbManager.cambiarAHdmiUniversal(this@MainActivity, ip)
            } else {
                Toast.makeText(this@MainActivity, "TV en reposo profundo (usa el control físico)", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun quitarTimerTv(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val estabaEnLibre = EstadoSala.esLibre[id] == true
            if (estabaEnLibre) {
                val cmd = "rm -f /sdcard/Download/sala_fin.txt /sdcard/Download/sala_pid.txt /sdcard/Download/sala_libre.txt; am startservice -n com.salajuegos.ejocoverlay/.OverlayService --es accion CLEAR 2>/dev/null"
                val res = AdbManager.ejecutar(this@MainActivity, ip, cmd, esAccionManual = true)
                if (res != null) {
                    EstadoSala.online[id] = true
                    EstadoSala.esLibre[id] = false
                    EstadoSala.segundos[id] = 0
                    setVentanaGracia(id, false)
                    pintarTarjeta(id)
                    Toast.makeText(this@MainActivity, "Tiempo Libre detenido en ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Sin conexión con ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
                }
            } else {
                val cmd = "rm -f /sdcard/Download/sala_fin.txt /sdcard/Download/sala_pid.txt; T=\$(date +%s); echo \$T > /sdcard/Download/sala_libre.txt; am startservice -n com.salajuegos.ejocoverlay/.OverlayService --es accion ESPERA --el ts \$T 2>/dev/null"
                val res = AdbManager.ejecutar(this@MainActivity, ip, cmd, esAccionManual = true)
                if (res != null) {
                    EstadoSala.online[id] = true
                    EstadoSala.esLibre[id] = true
                    EstadoSala.segundos[id] = 0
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
            val cmd = "rm -f /sdcard/Download/sala_fin.txt /sdcard/Download/sala_pid.txt /sdcard/Download/sala_libre.txt; am startservice -n com.salajuegos.ejocoverlay/.OverlayService --es accion CLEAR 2>/dev/null; input keyevent 26"
            val res = AdbManager.ejecutar(this@MainActivity, ip, cmd, esAccionManual = true)
            if (res != null) {
                EstadoSala.online[id] = false
                EstadoSala.esLibre[id] = false
                EstadoSala.segundos[id] = 0
                limpiarMinutosAcumulados(id)
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "Apagando ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@MainActivity, "Sin conexión con ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun iniciarTiempoLibre(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val cmd = "rm -f /sdcard/Download/sala_fin.txt /sdcard/Download/sala_pid.txt; T=\$(date +%s); echo \$T > /sdcard/Download/sala_libre.txt; am startservice -n com.salajuegos.ejocoverlay/.OverlayService --es accion LIBRE --el ts \$T 2>/dev/null"
            val res = AdbManager.ejecutar(this@MainActivity, ip, cmd, esAccionManual = true)
            if (res != null) {
                EstadoSala.online[id] = true
                EstadoSala.esLibre[id] = true
                EstadoSala.segundos[id] = 0
                setVentanaGracia(id, false)
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "⏱️ Tiempo Libre iniciado en ${obtenerNombre(id)}", Toast.LENGTH_SHORT).show()
            } else {
                EstadoSala.online[id] = false
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "${obtenerNombre(id)} sin conexión", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun cerrarSesionCompleta(id: Int) {
        lifecycleScope.launch {
            val ip = obtenerIp(id)
            val nombreEstacion = obtenerNombre(id)
            val salida = AdbManager.ejecutar(
                this@MainActivity,
                ip,
                "cat /sdcard/Download/sala_libre.txt 2>/dev/null; echo '|'; date +%s",
                esAccionManual = true
            )
            if (salida == null) {
                Toast.makeText(this@MainActivity, "$nombreEstacion sin conexión", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val partes = salida.split("|")
            val inicioLibre = partes.getOrNull(0)?.trim()?.toLongOrNull() ?: 0L
            val ahora = partes.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L
            val minsPrevios = obtenerMinutosAcumulados(id)
            val esGracia = esVentanaGracia(id)

            if (inicioLibre > 1700000000L && ahora >= inicioLibre) {
                val segLibre = (ahora - inicioLibre).toInt()
                val minCobroLibre = if (esGracia) 0 else redondearBloques15Min(segLibre)
                val totalFinalMins = minsPrevios + minCobroLibre
                val totalValor = calcularValorSesion(id, totalFinalMins)

                if (totalFinalMins <= 0 && esGracia) {
                    AdbManager.ejecutar(this@MainActivity, ip, "rm -f /sdcard/Download/sala_libre.txt /sdcard/Download/sala_fin.txt; am startservice -n com.salajuegos.ejocoverlay/.OverlayService --es accion CLEAR 2>/dev/null", esAccionManual = true)
                    EstadoSala.esLibre[id] = false
                    EstadoSala.segundos[id] = 0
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
                            AdbManager.ejecutar(this@MainActivity, ip, "rm -f /sdcard/Download/sala_libre.txt /sdcard/Download/sala_fin.txt; am startservice -n com.salajuegos.ejocoverlay/.OverlayService --es accion CLEAR 2>/dev/null", esAccionManual = true)
                            HistorialManager.registrarCierre(this@MainActivity, id, nombreEstacion, totalFinalMins, totalValor)
                            EstadoSala.esLibre[id] = false
                            EstadoSala.segundos[id] = 0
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
                            AdbManager.ejecutar(this@MainActivity, ip, "rm -f /sdcard/Download/sala_libre.txt /sdcard/Download/sala_fin.txt; am startservice -n com.salajuegos.ejocoverlay/.OverlayService --es accion CLEAR 2>/dev/null", esAccionManual = true)
                            HistorialManager.registrarCierre(this@MainActivity, id, nombreEstacion, minsPrevios, totalValor)
                            EstadoSala.esLibre[id] = false
                            EstadoSala.segundos[id] = 0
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
            val salida = AdbManager.ejecutar(
                this@MainActivity,
                ip,
                "cat /sdcard/Download/sala_fin.txt 2>/dev/null; echo '|'; cat /sdcard/Download/sala_libre.txt 2>/dev/null; echo '|'; date +%s",
                esAccionManual = true
            )
            if (salida == null) {
                EstadoSala.online[id] = false
                pintarTarjeta(id)
                Toast.makeText(this@MainActivity, "${obtenerNombre(id)} sin conexión", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val partes = salida.split("|")
            val finActual = partes.getOrNull(0)?.trim()?.toLongOrNull() ?: 0L
            val inicioLibre = partes.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L
            val ahora = partes.getOrNull(2)?.trim()?.toLongOrNull() ?: 0L

            val baseSegundos = if (ahora > 1700000000L && finActual > ahora) (finActual - ahora).toInt() else 0

            val segYaJugadosEnLibre = if (ahora > 1700000000L && inicioLibre > 1700000000L && ahora >= inicioLibre) {
                (ahora - inicioLibre).toInt()
            } else {
                0
            }

            val segSolicitados = minutosExtra * 60
            val totalSeg = (baseSegundos + segSolicitados - segYaJugadosEnLibre).coerceAtLeast(0)

            val cmd = "rm -f /sdcard/Download/sala_libre.txt; FIN=\$((\$(date +%s) + $totalSeg)); echo \$FIN > /sdcard/Download/sala_fin.txt; am startservice -n com.salajuegos.ejocoverlay/.OverlayService --es accion TIMER --el ts \$FIN 2>/dev/null"
            val res = AdbManager.ejecutar(this@MainActivity, ip, cmd, esAccionManual = true)
            if (res != null) {
                if (minutosExtra > 1) {
                    sumarMinutosAcumulados(id, minutosExtra)
                }
                setVentanaGracia(id, false)
                EstadoSala.online[id] = true
                EstadoSala.esLibre[id] = false
                EstadoSala.segundos[id] = totalSeg
                pintarTarjeta(id)
                val acum = obtenerMinutosAcumulados(id)
                val valorAcum = calcularValorSesion(id, acum)
                val notaDescuento = if (segYaJugadosEnLibre >= 60) {
                    " (-${segYaJugadosEnLibre / 60}m ya jugados)"
                } else {
                    ""
                }
                Toast.makeText(
                    this@MainActivity,
                    "+${minutosExtra}m$notaDescuento • Total: ${formatearEnHoras(acum)} (${formatearMoneda(valorAcum)})",
                    Toast.LENGTH_SHORT
                ).show()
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

        txtTitulo.text = nombre

        if (EstadoSala.online[id] != true) {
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
