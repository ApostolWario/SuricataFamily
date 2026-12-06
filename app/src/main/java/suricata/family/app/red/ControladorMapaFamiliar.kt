package suricata.family.app.red

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import suricata.family.app.R
import suricata.family.app.datos.AvatarMiembro
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.MiembroFamiliaUbicacion
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.SesionBloqueo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Controlador del mapa familiar en vivo embebido en la pestaña «Mapa» de ActividadPrincipal.
 * Publica la ubicación propia cifrada (AES-256-GCM) y descarga las posiciones cifradas de toda la familia
 * desde Cloudflare Workers + D1, descifrándolas exclusivamente en el dispositivo.
 */
class ControladorMapaFamiliar(
    private val activity: Activity,
    private val db: BaseDatosSync,
    private val prefs: PreferenciasSeguras,
    private val webMapa: WebView,
    private val progreso: ProgressBar,
    private val txtEstadoMapa: TextView,
    private val btnAlternarEnVivo: TextView,
    private val txtResumenMapa: TextView,
    private val contenedorChips: LinearLayout,
    private val txtMiembroSeleccionado: TextView,
    private val txtDetalleSeleccionado: TextView,
    private val btnZoomMas: Button,
    private val btnZoomMenos: Button,
    private val btnCentrar: Button,
    private val btnRefrescar: Button,
    private val btnAbrirMaps: Button
) {

    private data class EstadoPin(
        val idDispositivo: String,
        val nombre: String,
        val esAdmin: Boolean,
        val esLocal: Boolean,
        val colorHex: String,
        val avatar: AvatarMiembro,
        val ubicacion: UbicacionRemotaCliente? = null,
        val enLinea: Boolean = false,
        val error: String = "",
        val mensajeEstado: String = ""
    )

    private val estadosPorId = LinkedHashMap<String, EstadoPin>()
    private var idSeleccionado: String = ""

    private val ejecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val consultandoAhora = AtomicBoolean(false)

    private var mapaListo: Boolean = false
    private var encuadreInicialHecho: Boolean = false
    private var enVivoActivo: Boolean = true
    private var visibleYActivo: Boolean = false

    private val tareaEnVivo = Runnable {
        if (!activity.isFinishing && !activity.isDestroyed && visibleYActivo && enVivoActivo) {
            solicitarUbicacionesAsync(encuadrarAlTerminar = false)
        }
    }

    fun inicializar() {
        configurarWebView()
        configurarBotones()
        actualizarBotonEnVivo()
        pintarChips()
        actualizarDetalleSeleccionado()
    }

    fun activar(forzarConsulta: Boolean = true) {
        visibleYActivo = true
        if (forzarConsulta) {
            solicitarUbicacionesAsync(encuadrarAlTerminar = !encuadreInicialHecho)
        } else {
            programarSiguienteCiclo()
        }
    }

    fun pausar() {
        visibleYActivo = false
        handler.removeCallbacks(tareaEnVivo)
    }

    fun refrescarAhora(encuadrar: Boolean = false) {
        solicitarUbicacionesAsync(encuadrarAlTerminar = encuadrar)
    }

    fun refrescarAvataresLocales() {
        if (estadosPorId.isEmpty()) return
        val idLocal = prefs.idDispositivoLocal
        val actualizados = LinkedHashMap<String, EstadoPin>()
        for ((id, est) in estadosPorId) {
            val av = if (id == idLocal) {
                prefs.avatarLocalEfectivo()
            } else {
                val enDb = db.obtenerDispositivoPorIdRemoto(id)
                enDb?.avatarEfectivo() ?: est.avatar
            }
            val estadoMsg = if (id == idLocal) {
                prefs.mensajeBurbujaLocal
            } else {
                val enDb = db.obtenerDispositivoPorIdRemoto(id)
                enDb?.mensajeEstado ?: est.mensajeEstado
            }
            actualizados[id] = est.copy(avatar = av, colorHex = av.colorFondo, mensajeEstado = estadoMsg)
        }
        estadosPorId.clear()
        estadosPorId.putAll(actualizados)
        pintarChips()
        actualizarDetalleSeleccionado()
        if (estadosPorId.values.any { it.ubicacion != null }) {
            pintarMarcadoresEnMapa(encuadrarTodos = false)
        }
    }

    fun destruir() {
        visibleYActivo = false
        handler.removeCallbacksAndMessages(null)
        ejecutor.shutdownNow()
        try {
            webMapa.removeJavascriptInterface("AndroidMapa")
            webMapa.destroy()
        } catch (_: Exception) {
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configurarWebView() {
        webMapa.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            cacheMode = WebSettings.LOAD_DEFAULT
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = "SuricataFamily/1.0 (Android; https://github.com/ApostolWario/SuricataFamily)"
        }
        webMapa.addJavascriptInterface(PuenteJs(), "AndroidMapa")
        webMapa.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                mapaListo = true
                if (estadosPorId.values.any { it.ubicacion != null }) {
                    pintarMarcadoresEnMapa(encuadrarTodos = !encuadreInicialHecho)
                    encuadreInicialHecho = true
                }
            }
        }
        webMapa.loadDataWithBaseURL(
            "https://tile.openstreetmap.org/",
            ActividadMapaCliente.HTML_MAPA_OSM,
            "text/html",
            "UTF-8",
            null
        )
    }

    private fun configurarBotones() {
        btnAlternarEnVivo.setOnClickListener {
            enVivoActivo = !enVivoActivo
            actualizarBotonEnVivo()
            if (enVivoActivo && visibleYActivo) {
                solicitarUbicacionesAsync(encuadrarAlTerminar = false)
            } else {
                handler.removeCallbacks(tareaEnVivo)
            }
        }

        btnZoomMas.setOnClickListener {
            if (mapaListo) webMapa.evaluateJavascript("window.zoomMapa(1);", null)
        }

        btnZoomMenos.setOnClickListener {
            if (mapaListo) webMapa.evaluateJavascript("window.zoomMapa(-1);", null)
        }

        btnCentrar.setOnClickListener {
            if (mapaListo) webMapa.evaluateJavascript("window.centrarMapa();", null)
        }

        btnRefrescar.setOnClickListener {
            refrescarAhora(encuadrar = false)
        }

        btnAbrirMaps.setOnClickListener {
            val estado = estadosPorId[idSeleccionado] ?: return@setOnClickListener
            val u = estado.ubicacion ?: return@setOnClickListener
            val etiqueta = Uri.encode(estado.nombre)
            val uri = Uri.parse(
                String.format(
                    Locale.US,
                    "geo:%.6f,%.6f?q=%.6f,%.6f(%s)",
                    u.latitud,
                    u.longitud,
                    u.latitud,
                    u.longitud,
                    etiqueta
                )
            )
            SesionBloqueo.iniciarFlujoExterno()
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (_: Exception) {
                val webUri = Uri.parse(
                    String.format(
                        Locale.US,
                        "https://www.openstreetmap.org/?mlat=%.6f&mlon=%.6f#map=16/%.6f/%.6f",
                        u.latitud,
                        u.longitud,
                        u.latitud,
                        u.longitud
                    )
                )
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, webUri))
                } catch (_: Exception) {
                    Toast.makeText(activity, activity.getString(R.string.mapa_sin_app_mapas), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun actualizarBotonEnVivo() {
        if (enVivoActivo) {
            btnAlternarEnVivo.text = activity.getString(R.string.mapa_en_vivo)
            btnAlternarEnVivo.setBackgroundResource(R.drawable.fondo_pill_estado_verde)
            btnAlternarEnVivo.setTextColor(activity.getColor(R.color.verde_ok))
        } else {
            btnAlternarEnVivo.text = activity.getString(R.string.mapa_pausado)
            btnAlternarEnVivo.setBackgroundResource(R.drawable.fondo_tab_inactiva)
            btnAlternarEnVivo.setTextColor(activity.getColor(R.color.tinta_suave))
        }
    }

    private fun programarSiguienteCiclo() {
        handler.removeCallbacks(tareaEnVivo)
        if (visibleYActivo && enVivoActivo && !activity.isFinishing && !activity.isDestroyed) {
            handler.postDelayed(tareaEnVivo, INTERVALO_EN_VIVO_MS)
        }
    }

    private fun solicitarUbicacionesAsync(encuadrarAlTerminar: Boolean) {
        if (!consultandoAhora.compareAndSet(false, true)) return
        handler.removeCallbacks(tareaEnVivo)

        progreso.visibility = View.VISIBLE
        btnRefrescar.isEnabled = false
        val yaTieneLectura = estadosPorId.values.any { it.ubicacion != null }
        if (!yaTieneLectura) {
            txtEstadoMapa.visibility = View.VISIBLE
            txtEstadoMapa.text = activity.getString(R.string.mapa_actualizando_familia)
            txtEstadoMapa.setTextColor(activity.getColor(R.color.tinta))
        }

        val appCtx = activity.applicationContext
        val idLocal = prefs.idDispositivoLocal

        ejecutor.execute {
            val nuevos = LinkedHashMap<String, EstadoPin>()
            var errorGeneral = ""

            // 1. Intentar leer GPS local y, si hay familia configurada y ubicación compartida, subir cifrada a Cloudflare
            var locLocal: UbicacionRemotaCliente? = null
            var errorLocal = ""
            if (UbicacionLocal.tienePermisoUbicacion(appCtx)) {
                try {
                    locLocal = if (prefs.tieneFamiliaConfigurada() && prefs.compartirUbicacionConServidor) {
                        ClienteNubeSuricata.publicarUbicacionActual(appCtx, forzarSinValidarCompartir = false)
                    } else {
                        UbicacionLocal.obtenerUbicacion(appCtx, validarCompartirHabilitado = false)
                    }
                } catch (e: Exception) {
                    errorLocal = e.message ?: "Sin señal GPS local"
                }
            } else {
                errorLocal = "Concede permiso de ubicación"
            }

            // 2. Si pertenece a una familia en Cloudflare, descargar todos los miembros cifrados y descifrar localmente
            var miembrosNube: List<MiembroFamiliaUbicacion>? = null
            if (prefs.tieneFamiliaConfigurada()) {
                try {
                    miembrosNube = ClienteNubeSuricata.obtenerUbicacionesFamilia(appCtx)
                } catch (e: Exception) {
                    errorGeneral = e.message ?: "Sin conexión con el servidor"
                }
            }

            val nombreLocalEtiqueta = activity.getString(R.string.mapa_tu_etiqueta, prefs.nombreDispositivoLocal)
            val prevLocal = estadosPorId[idLocal]
            val avatarLocal = prefs.avatarLocalEfectivo()
            val pinLocal = EstadoPin(
                idDispositivo = idLocal,
                nombre = nombreLocalEtiqueta,
                esAdmin = prefs.esAdminFamiliar,
                esLocal = true,
                colorHex = avatarLocal.colorFondo,
                avatar = avatarLocal,
                ubicacion = locLocal ?: prevLocal?.ubicacion,
                enLinea = true,
                error = if (locLocal != null) "" else errorLocal,
                mensajeEstado = prefs.mensajeBurbujaLocal
            )
            nuevos[idLocal] = pinLocal

            if (miembrosNube != null) {
                for (m in miembrosNube) {
                    if (m.idDispositivo == idLocal) {
                        if (nuevos[idLocal]?.ubicacion == null && m.ubicacion != null) {
                            nuevos[idLocal] = pinLocal.copy(ubicacion = m.ubicacion, error = "")
                        }
                        continue
                    }
                    val prev = estadosPorId[m.idDispositivo]
                    val enDb = db.obtenerDispositivoPorIdRemoto(m.idDispositivo)
                    val avatarEfectivo = enDb?.avatarEfectivo()
                        ?: AvatarMiembro.desdeJson(m.avatarJson, m.idDispositivo, m.nombre)
                    val etiqueta = if (m.esAdmin) "${m.nombre} (Admin)" else m.nombre
                    nuevos[m.idDispositivo] = EstadoPin(
                        idDispositivo = m.idDispositivo,
                        nombre = etiqueta,
                        esAdmin = m.esAdmin,
                        esLocal = false,
                        colorHex = avatarEfectivo.colorFondo,
                        avatar = avatarEfectivo,
                        ubicacion = m.ubicacion ?: prev?.ubicacion,
                        enLinea = m.enLinea,
                        error = m.error,
                        mensajeEstado = m.mensajeEstado
                    )
                }
            } else {
                // Conservar caché previa de miembros si falló temporalmente la red
                for ((k, v) in estadosPorId) {
                    if (k != idLocal) {
                        val enDb = db.obtenerDispositivoPorIdRemoto(k)
                        val av = enDb?.avatarEfectivo() ?: v.avatar
                        nuevos[k] = v.copy(enLinea = false, avatar = av, colorHex = av.colorFondo)
                    }
                }
            }

            activity.runOnUiThread {
                consultandoAhora.set(false)
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread

                progreso.visibility = View.GONE
                btnRefrescar.isEnabled = true

                estadosPorId.clear()
                estadosPorId.putAll(nuevos)
                if (!estadosPorId.containsKey(idSeleccionado) || estadosPorId[idSeleccionado]?.ubicacion == null) {
                    idSeleccionado = estadosPorId.values.firstOrNull { it.ubicacion != null }?.idDispositivo
                        ?: estadosPorId.keys.firstOrNull().orEmpty()
                }

                val ubicados = estadosPorId.values.count { it.ubicacion != null }
                val hora = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                txtResumenMapa.text = if (prefs.tieneFamiliaConfigurada()) {
                    activity.getString(R.string.mapa_resumen_ubicados, ubicados, estadosPorId.size, hora)
                } else {
                    activity.getString(R.string.mapa_resumen_sin_familia, hora)
                }

                if (ubicados > 0) {
                    txtEstadoMapa.visibility = View.GONE
                    val debeEncuadrar = encuadrarAlTerminar || !encuadreInicialHecho
                    pintarMarcadoresEnMapa(encuadrarTodos = debeEncuadrar)
                    if (mapaListo) encuadreInicialHecho = true
                } else {
                    txtEstadoMapa.visibility = View.VISIBLE
                    txtEstadoMapa.text = errorGeneral.ifBlank {
                        errorLocal.ifBlank { activity.getString(R.string.mapa_crea_o_unete) }
                    }
                    txtEstadoMapa.setTextColor(activity.getColor(R.color.tinta))
                }

                pintarChips()
                actualizarDetalleSeleccionado()
                programarSiguienteCiclo()
            }
        }
    }

    private fun pintarChips() {
        contenedorChips.removeAllViews()
        val density = activity.resources.displayMetrics.density
        val ubicadosTotal = estadosPorId.values.count { it.ubicacion != null }

        val chipTodos = TextView(activity).apply {
            text = activity.getString(R.string.mapa_todos_chip, ubicadosTotal)
            setTextColor(activity.getColor(R.color.menta_neon))
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.fondo_pill_estado_verde)
            setPadding((10 * density).toInt(), (5 * density).toInt(), (10 * density).toInt(), (5 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (6 * density).toInt()
            }
            setOnClickListener {
                if (mapaListo) webMapa.evaluateJavascript("window.centrarMapa();", null)
            }
        }
        contenedorChips.addView(chipTodos)

        for (estado in estadosPorId.values) {
            val seleccionado = estado.idDispositivo == idSeleccionado
            val colorPin = try {
                Color.parseColor(estado.colorHex)
            } catch (_: Exception) {
                activity.getColor(R.color.menta_neon)
            }

            val chip = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(if (seleccionado) Color.parseColor("#2A2256") else Color.parseColor("#1C1A35"))
                    setStroke(
                        (if (seleccionado) 1.5f * density else 1f * density).toInt(),
                        if (seleccionado) colorPin else Color.parseColor("#353060")
                    )
                    cornerRadius = 16 * density
                }
                setPadding((10 * density).toInt(), (5 * density).toInt(), (10 * density).toInt(), (5 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (6 * density).toInt()
                }
                setOnClickListener {
                    seleccionarMiembro(estado.idDispositivo, enfocar = true)
                }
            }

            val pxChipAvatar = (22 * density).toInt().coerceAtLeast(32)
            val imgAvatarChip = ImageView(activity).apply {
                setImageBitmap(estado.avatar.generarBitmapCircular(pxChipAvatar, estado.nombre))
                scaleType = ImageView.ScaleType.FIT_CENTER
                alpha = if (estado.ubicacion != null) 1f else 0.55f
                layoutParams = LinearLayout.LayoutParams(pxChipAvatar, pxChipAvatar).apply {
                    marginEnd = (6 * density).toInt()
                }
            }

            val sufijo = when {
                estado.ubicacion != null && estado.enLinea -> "✓"
                estado.ubicacion != null -> activity.getString(R.string.mapa_sufijo_ult)
                !estado.enLinea -> activity.getString(R.string.mapa_sufijo_offline)
                estado.error.contains("permiso", ignoreCase = true) -> activity.getString(R.string.mapa_sufijo_sin_permiso)
                else -> "…"
            }

            val txt = TextView(activity).apply {
                text = "${estado.nombre} · $sufijo"
                setTextColor(if (seleccionado) activity.getColor(R.color.tinta) else activity.getColor(R.color.tinta_suave))
                textSize = 11.5f
                setTypeface(null, if (seleccionado) Typeface.BOLD else Typeface.NORMAL)
            }

            chip.addView(imgAvatarChip)
            chip.addView(txt)
            contenedorChips.addView(chip)
        }
    }

    private fun seleccionarMiembro(id: String, enfocar: Boolean) {
        if (!estadosPorId.containsKey(id)) return
        idSeleccionado = id
        pintarChips()
        actualizarDetalleSeleccionado()
        pintarMarcadoresEnMapa(encuadrarTodos = false)
        val estado = estadosPorId[id]
        if (enfocar && mapaListo && estado?.ubicacion != null) {
            webMapa.evaluateJavascript("window.enfocarCliente(${JSONObject.quote(id)});", null)
        } else if (enfocar && estado != null && estado.ubicacion == null) {
            Toast.makeText(
                activity,
                "${estado.nombre}: ${estado.error.ifBlank { "sin ubicación todavía" }}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun actualizarDetalleSeleccionado() {
        val estado = estadosPorId[idSeleccionado] ?: estadosPorId.values.firstOrNull()
        if (estado == null) {
            txtMiembroSeleccionado.text = activity.getString(R.string.mapa_sin_miembros)
            txtDetalleSeleccionado.text = activity.getString(R.string.mapa_crea_o_unete)
            btnAbrirMaps.isEnabled = false
            btnAbrirMaps.alpha = 0.45f
            return
        }
        val u = estado.ubicacion
        if (u == null) {
            txtMiembroSeleccionado.text = estado.nombre
            txtDetalleSeleccionado.text = estado.error.ifBlank { activity.getString(R.string.mapa_esperando_ubicaciones) }
            btnAbrirMaps.isEnabled = false
            btnAbrirMaps.alpha = 0.45f
            return
        }

        btnAbrirMaps.isEnabled = true
        btnAbrirMaps.alpha = 1f
        val hora = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(u.timestampUbicacion))
        val acc = if (u.precisionMetros > 0f) "±${u.precisionMetros.toInt()} m" else "GPS"
        val linea = activity.getString(if (estado.enLinea) R.string.estado_en_linea else R.string.mapa_ultima_lectura)
        txtMiembroSeleccionado.text = estado.nombre
        val prefijoBurbuja = if (estado.mensajeEstado.isNotBlank()) "💬 ${estado.mensajeEstado} · " else ""
        txtDetalleSeleccionado.text = "$prefijoBurbuja$linea · $acc · $hora"
    }

    private fun pintarMarcadoresEnMapa(encuadrarTodos: Boolean) {
        if (!mapaListo) return
        val arr = JSONArray()
        for (estado in estadosPorId.values) {
            val u = estado.ubicacion ?: continue
            arr.put(
                JSONObject().apply {
                    put("id", estado.idDispositivo)
                    put("name", estado.nombre)
                    put("lat", u.latitud)
                    put("lon", u.longitud)
                    put("acc", u.precisionMetros.coerceAtLeast(0f).toDouble())
                    put("color", estado.avatar.colorFondo)
                    put("borderColor", estado.avatar.colorBorde)
                    put("avatarType", estado.avatar.tipo)
                    put("avatarText", estado.avatar.textoVisible(estado.nombre))
                    put("avatarTextColor", estado.avatar.colorTextoContraste())
                    put("avatarImg", estado.avatar.aDataUriFoto())
                    put("status", estado.mensajeEstado)
                    put("selected", estado.idDispositivo == idSeleccionado)
                    put("online", estado.enLinea)
                }
            )
        }
        webMapa.evaluateJavascript("window.setMarcadores(${arr}, ${if (encuadrarTodos) "true" else "false"});", null)
    }

    private inner class PuenteJs {
        @JavascriptInterface
        fun seleccionarCliente(idCliente: String?) {
            val limpio = idCliente?.trim().orEmpty()
            if (limpio.isEmpty()) return
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    seleccionarMiembro(limpio, enfocar = true)
                }
            }
        }
    }

    companion object {
        private const val INTERVALO_EN_VIVO_MS = 15_000L
    }
}
