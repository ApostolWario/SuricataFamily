package suricata.family.app.red

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import suricata.family.app.R
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.DispositivoConfianza
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.RolRemoto
import suricata.family.app.datos.SesionBloqueo
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Pantalla exclusiva del APK Servidor para mostrar en un mapa interactivo (OpenStreetMap)
 * la ubicación en tiempo real de un Cliente concreto o de todos los Clientes conectados
 * simultáneamente, con auto-refresco configurable, encuadre automático y selección por chip o pin.
 */
class ActividadMapaCliente : Activity() {

    private data class EstadoUbicacionMapa(
        val cliente: DispositivoConfianza,
        val colorHex: String,
        val ubicacion: UbicacionRemotaCliente? = null,
        val enLinea: Boolean = false,
        val error: String = "",
        val ultimaConsultaMs: Long = 0L,
        val esLocal: Boolean = false
    )

    private lateinit var db: BaseDatosSync
    private var modoTodos: Boolean = false
    private var clientesObjetivo: List<DispositivoConfianza> = emptyList()
    private val estadosPorId = LinkedHashMap<String, EstadoUbicacionMapa>()
    private var idClienteSeleccionado: String = ""

    private lateinit var txtTitulo: TextView
    private lateinit var txtSubtitulo: TextView
    private lateinit var btnAlternarEnVivo: TextView
    private lateinit var progreso: ProgressBar
    private lateinit var webMapa: WebView
    private lateinit var txtEstadoMapa: TextView
    private lateinit var scrollChipsClientes: HorizontalScrollView
    private lateinit var contenedorChipsClientes: LinearLayout
    private lateinit var txtCoordenadas: TextView
    private lateinit var txtDetalleUbicacion: TextView
    private lateinit var btnActualizar: Button
    private lateinit var btnAbrirMaps: Button

    private val coordinador = Executors.newSingleThreadExecutor()
    private val poolConsultas = Executors.newFixedThreadPool(4)
    private val handler = Handler(Looper.getMainLooper())
    private val consultandoAhora = AtomicBoolean(false)

    private var mapaListo: Boolean = false
    private var encuadreInicialHecho: Boolean = false
    private var enVivoActivo: Boolean = true

    private val tareaEnVivo = Runnable {
        if (!isFinishing && !isDestroyed && enVivoActivo) {
            solicitarUbicacionesAsync(encuadrarAlTerminar = false)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(GestorIdioma.aplicarContexto(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Tema_Servidor)
        super.onCreate(savedInstanceState)

        db = BaseDatosSync.obtener(this)
        val idExtra = intent?.getStringExtra(EXTRA_ID_CLIENTE).orEmpty().trim()
        modoTodos = intent?.getBooleanExtra(EXTRA_MODO_TODOS, false) == true || idExtra.isEmpty()

        if (modoTodos) {
            clientesObjetivo = construirListaObjetivosGlobales()
            if (clientesObjetivo.isEmpty()) {
                Toast.makeText(this, "No hay dispositivos vinculados ni permiso de ubicación activo.", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
        } else {
            val encontrado = db.obtenerDispositivoPorIdRemoto(idExtra)
            if (encontrado == null) {
                Toast.makeText(this, "Dispositivo no encontrado.", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            clientesObjetivo = listOf(encontrado)
            idClienteSeleccionado = encontrado.idDispositivo
        }

        inicializarEstadosClientes()
        setContentView(R.layout.actividad_mapa_cliente)
        enlazarVistas()
        configurarMapa()
        configurarEventos()
        actualizarBotonEnVivo()
        pintarChipsClientes()
        actualizarPanelInferiorSeleccionado()
    }

    override fun onResume() {
        super.onResume()
        if (modoTodos) {
            sincronizarListaClientesActivos()
        }
        solicitarUbicacionesAsync(encuadrarAlTerminar = !encuadreInicialHecho)
    }

    override fun onPause() {
        handler.removeCallbacks(tareaEnVivo)
        super.onPause()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        SesionBloqueo.registrarActividad()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        coordinador.shutdownNow()
        poolConsultas.shutdownNow()
        try {
            webMapa.removeJavascriptInterface("AndroidMapa")
            webMapa.destroy()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun construirDispositivoLocal(): DispositivoConfianza {
        val prefs = PreferenciasSeguras(this)
        return DispositivoConfianza(
            idDispositivo = ID_DISPOSITIVO_LOCAL_MAPA,
            nombre = getString(R.string.mapa_tu_etiqueta, prefs.nombreDispositivoLocal),
            activo = true,
            enLinea = true,
            avatarLocalJson = prefs.avatarLocalJson,
            mensajeEstado = prefs.mensajeBurbujaLocal
        )
    }

    private fun construirListaObjetivosGlobales(): List<DispositivoConfianza> {
        val prefs = PreferenciasSeguras(this)
        val remotos = db.listarDispositivosActivos()
        val incluirLocal = prefs.compartirUbicacionConServidor && UbicacionLocal.tienePermisoUbicacion(this)
        return if (incluirLocal || remotos.isEmpty()) {
            listOf(construirDispositivoLocal()) + remotos
        } else {
            remotos
        }
    }

    private fun inicializarEstadosClientes() {
        estadosPorId.clear()
        clientesObjetivo.forEach { cli ->
            val esLocal = cli.idDispositivo == ID_DISPOSITIVO_LOCAL_MAPA
            val color = cli.avatarEfectivo().colorFondo
            estadosPorId[cli.idDispositivo] = EstadoUbicacionMapa(
                cliente = cli,
                colorHex = color,
                enLinea = if (esLocal) true else (ClienteNubeSuricata.estaDispositivoEnLinea(cli.idDispositivo) || cli.enLinea),
                esLocal = esLocal
            )
        }
        if (idClienteSeleccionado.isBlank() && clientesObjetivo.isNotEmpty()) {
            idClienteSeleccionado = clientesObjetivo.first().idDispositivo
        }
    }

    private fun sincronizarListaClientesActivos() {
        val actuales = construirListaObjetivosGlobales()
        if (actuales.isEmpty()) return
        clientesObjetivo = actuales
        val nuevos = LinkedHashMap<String, EstadoUbicacionMapa>()
        actuales.forEach { cli ->
            val esLocal = cli.idDispositivo == ID_DISPOSITIVO_LOCAL_MAPA
            val previo = estadosPorId[cli.idDispositivo]
            val color = cli.avatarEfectivo().colorFondo
            nuevos[cli.idDispositivo] = (previo ?: EstadoUbicacionMapa(cli, color, esLocal = esLocal)).copy(
                cliente = cli,
                colorHex = color,
                enLinea = if (esLocal) true else (ClienteNubeSuricata.estaDispositivoEnLinea(cli.idDispositivo) || cli.enLinea),
                esLocal = esLocal
            )
        }
        estadosPorId.clear()
        estadosPorId.putAll(nuevos)
        if (!estadosPorId.containsKey(idClienteSeleccionado)) {
            idClienteSeleccionado = actuales.first().idDispositivo
        }
    }

    private fun enlazarVistas() {
        txtTitulo = findViewById(R.id.txtTituloMapaCliente)
        txtSubtitulo = findViewById(R.id.txtSubtituloMapaCliente)
        btnAlternarEnVivo = findViewById(R.id.btnAlternarEnVivoMapa)
        progreso = findViewById(R.id.progresoMapaCliente)
        webMapa = findViewById(R.id.webMapaCliente)
        txtEstadoMapa = findViewById(R.id.txtEstadoMapaCliente)
        scrollChipsClientes = findViewById(R.id.scrollChipsClientesMapa)
        contenedorChipsClientes = findViewById(R.id.contenedorChipsClientesMapa)
        txtCoordenadas = findViewById(R.id.txtCoordenadasMapa)
        txtDetalleUbicacion = findViewById(R.id.txtDetalleUbicacionMapa)
        btnActualizar = findViewById(R.id.btnActualizarUbicacionMapa)
        btnAbrirMaps = findViewById(R.id.btnAbrirEnMapsExterno)

        if (modoTodos) {
            txtTitulo.text = getString(R.string.mapa_titulo_familiar, clientesObjetivo.size)
            txtSubtitulo.text = getString(R.string.mapa_subtitulo_osm)
            scrollChipsClientes.visibility = View.VISIBLE
        } else {
            val unico = clientesObjetivo.first()
            txtTitulo.text = getString(R.string.mapa_titulo_ubicacion, unico.nombre)
            txtSubtitulo.text = getString(R.string.mapa_subtitulo_osm)
            scrollChipsClientes.visibility = View.GONE
        }

        val raiz = findViewById<View>(R.id.raizMapaCliente)
        val cabecera = findViewById<View>(R.id.cabeceraMapaCliente)
        val panelInf = findViewById<View>(R.id.panelInfoMapaCliente)
        val padTopBase = cabecera.paddingTop
        val padBottomBase = panelInf.paddingBottom
        raiz.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = sys.top
                bottom = sys.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            cabecera.setPadding(cabecera.paddingLeft, padTopBase + top, cabecera.paddingRight, cabecera.paddingBottom)
            panelInf.setPadding(panelInf.paddingLeft, panelInf.paddingTop, panelInf.paddingRight, padBottomBase + bottom)
            insets
        }
        raiz.requestApplyInsets()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configurarMapa() {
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
        webMapa.addJavascriptInterface(PuenteJsMapa(), "AndroidMapa")
        webMapa.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                mapaListo = true
                val tieneAlguno = estadosPorId.values.any { it.ubicacion != null }
                if (tieneAlguno) {
                    pintarMarcadoresEnMapa(encuadrarTodos = !encuadreInicialHecho)
                    encuadreInicialHecho = true
                }
            }
        }
        webMapa.loadDataWithBaseURL("https://tile.openstreetmap.org/", HTML_MAPA_OSM, "text/html", "UTF-8", null)
    }

    private fun configurarEventos() {
        findViewById<Button>(R.id.btnVolverMapaCliente).setOnClickListener { finish() }

        btnAlternarEnVivo.setOnClickListener {
            enVivoActivo = !enVivoActivo
            actualizarBotonEnVivo()
            if (enVivoActivo) {
                solicitarUbicacionesAsync(encuadrarAlTerminar = false)
            } else {
                handler.removeCallbacks(tareaEnVivo)
            }
        }

        btnActualizar.setOnClickListener {
            solicitarUbicacionesAsync(encuadrarAlTerminar = false)
        }

        findViewById<Button>(R.id.btnZoomMasMapa).setOnClickListener {
            if (mapaListo) webMapa.evaluateJavascript("window.zoomMapa(1);", null)
        }

        findViewById<Button>(R.id.btnZoomMenosMapa).setOnClickListener {
            if (mapaListo) webMapa.evaluateJavascript("window.zoomMapa(-1);", null)
        }

        findViewById<Button>(R.id.btnCentrarMapa).setOnClickListener {
            if (mapaListo) webMapa.evaluateJavascript("window.centrarMapa();", null)
        }

        btnAbrirMaps.setOnClickListener {
            val estado = estadosPorId[idClienteSeleccionado] ?: return@setOnClickListener
            val u = estado.ubicacion ?: return@setOnClickListener
            val etiqueta = Uri.encode(estado.cliente.nombre)
            val uri = Uri.parse(
                String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(%s)", u.latitud, u.longitud, u.latitud, u.longitud, etiqueta)
            )
            SesionBloqueo.iniciarFlujoExterno()
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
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
                    startActivity(Intent(Intent.ACTION_VIEW, webUri))
                } catch (_: Exception) {
                    Toast.makeText(this, getString(R.string.mapa_sin_app_mapas), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun actualizarBotonEnVivo() {
        if (enVivoActivo) {
            btnAlternarEnVivo.text = getString(R.string.mapa_en_vivo)
            btnAlternarEnVivo.setBackgroundResource(R.drawable.fondo_pill_estado_verde)
            btnAlternarEnVivo.setTextColor(getColor(R.color.verde_ok))
        } else {
            btnAlternarEnVivo.text = getString(R.string.mapa_pausado)
            btnAlternarEnVivo.setBackgroundResource(R.drawable.fondo_tab_inactiva)
            btnAlternarEnVivo.setTextColor(getColor(R.color.tinta_suave))
        }
    }

    private fun programarSiguienteCicloEnVivo() {
        handler.removeCallbacks(tareaEnVivo)
        if (enVivoActivo && !isFinishing && !isDestroyed) {
            handler.postDelayed(tareaEnVivo, INTERVALO_EN_VIVO_MS)
        }
    }

    private fun solicitarUbicacionesAsync(encuadrarAlTerminar: Boolean) {
        if (!consultandoAhora.compareAndSet(false, true)) return
        handler.removeCallbacks(tareaEnVivo)

        progreso.visibility = View.VISIBLE
        btnActualizar.isEnabled = false
        btnActualizar.text = getString(R.string.mapa_actualizando)
        val yaTieneLectura = estadosPorId.values.any { it.ubicacion != null }
        if (!yaTieneLectura) {
            txtEstadoMapa.visibility = View.VISIBLE
            txtEstadoMapa.text = getString(R.string.mapa_consultando_dispositivos)
            txtEstadoMapa.setTextColor(getColor(R.color.tinta))
        }

        val appCtx = applicationContext
        val prefs = PreferenciasSeguras(appCtx)

        coordinador.execute {
            val resultados = ConcurrentHashMap<String, EstadoUbicacionMapa>()
            val ordenDinamico = mutableListOf<String>()
            val ahora = System.currentTimeMillis()
            val idLocal = prefs.idDispositivoLocal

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
            }

            var miembrosNube: List<suricata.family.app.datos.MiembroFamiliaUbicacion>? = null
            var errorNube = ""
            if (prefs.tieneFamiliaConfigurada()) {
                try {
                    miembrosNube = ClienteNubeSuricata.obtenerUbicacionesFamilia(appCtx)
                } catch (e: Exception) {
                    errorNube = e.message ?: "Sin conexión con el servidor"
                }
            }

            if (modoTodos) {
                val localPrev = estadosPorId[ID_DISPOSITIVO_LOCAL_MAPA]
                    ?: EstadoUbicacionMapa(construirDispositivoLocal(), PALETA_COLORES[0], esLocal = true)
                ordenDinamico.add(ID_DISPOSITIVO_LOCAL_MAPA)
                resultados[ID_DISPOSITIVO_LOCAL_MAPA] = localPrev.copy(
                    ubicacion = locLocal ?: localPrev.ubicacion,
                    enLinea = true,
                    error = if (locLocal != null) "" else errorLocal,
                    ultimaConsultaMs = ahora
                )

                miembrosNube?.forEach { m ->
                    if (m.idDispositivo == idLocal) return@forEach
                    val etiquetaNombre = if (m.esAdmin) "${m.nombre} (Admin)" else m.nombre
                    val enDb = db.obtenerDispositivoPorIdRemoto(m.idDispositivo)
                    val disp = DispositivoConfianza(
                        idDispositivo = m.idDispositivo,
                        nombre = etiquetaNombre,
                        rolRemoto = if (m.esAdmin) RolRemoto.SERVIDOR else RolRemoto.CLIENTE,
                        activo = true,
                        ultimaConexion = m.ultimaVezMs,
                        enLinea = m.enLinea,
                        avatarJson = m.avatarJson,
                        avatarLocalJson = enDb?.avatarLocalJson.orEmpty(),
                        mensajeEstado = m.mensajeEstado,
                        clavePublicaEcdh = m.clavePublicaEcdh
                    )
                    val previo = estadosPorId[m.idDispositivo]
                    val color = disp.avatarEfectivo().colorFondo
                    resultados[m.idDispositivo] = EstadoUbicacionMapa(
                        cliente = disp,
                        colorHex = color,
                        ubicacion = m.ubicacion ?: previo?.ubicacion,
                        enLinea = m.enLinea,
                        error = m.error,
                        ultimaConsultaMs = ahora,
                        esLocal = false
                    )
                    ordenDinamico.add(m.idDispositivo)
                }
            } else {
                val objetivoBase = clientesObjetivo.first()
                val objetivo = db.obtenerDispositivoPorIdRemoto(objetivoBase.idDispositivo) ?: objetivoBase
                ordenDinamico.add(objetivo.idDispositivo)
                val prev = estadosPorId[objetivo.idDispositivo]
                    ?: EstadoUbicacionMapa(objetivo, objetivo.avatarEfectivo().colorFondo, esLocal = false)
                val encontrado = miembrosNube?.firstOrNull { it.idDispositivo == objetivo.idDispositivo }
                if (encontrado != null) {
                    val actualizado = objetivo.copy(
                        avatarJson = encontrado.avatarJson.ifBlank { objetivo.avatarJson },
                        mensajeEstado = encontrado.mensajeEstado
                    )
                    resultados[objetivo.idDispositivo] = prev.copy(
                        cliente = actualizado,
                        colorHex = actualizado.avatarEfectivo().colorFondo,
                        ubicacion = encontrado.ubicacion ?: prev.ubicacion,
                        enLinea = encontrado.enLinea,
                        error = encontrado.error,
                        ultimaConsultaMs = ahora
                    )
                } else {
                    resultados[objetivo.idDispositivo] = prev.copy(
                        cliente = objetivo,
                        colorHex = objetivo.avatarEfectivo().colorFondo,
                        enLinea = false,
                        error = errorNube.ifBlank { "Sin datos de ubicación para ${objetivo.nombre}" },
                        ultimaConsultaMs = ahora
                    )
                }
            }

            runOnUiThread {
                consultandoAhora.set(false)
                if (isFinishing || isDestroyed) return@runOnUiThread

                progreso.visibility = View.GONE
                btnActualizar.isEnabled = true
                btnActualizar.text = getString(R.string.mapa_actualizar_ahora)

                if (ordenDinamico.isNotEmpty()) {
                    val nuevosMapa = LinkedHashMap<String, EstadoUbicacionMapa>()
                    for (id in ordenDinamico) {
                        resultados[id]?.let { nuevosMapa[id] = it }
                    }
                    if (nuevosMapa.isNotEmpty()) {
                        estadosPorId.clear()
                        estadosPorId.putAll(nuevosMapa)
                    }
                }

                // Si el cliente seleccionado no tiene ubicación pero otro sí, seleccionamos uno ubicado automáticamente.
                val selActual = estadosPorId[idClienteSeleccionado]
                if (selActual?.ubicacion == null) {
                    estadosPorId.values.firstOrNull { it.ubicacion != null }?.let {
                        idClienteSeleccionado = it.cliente.idDispositivo
                    }
                }

                val ubicados = estadosPorId.values.count { it.ubicacion != null }
                val enLinea = estadosPorId.values.count { it.enLinea }
                val hora = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

                if (modoTodos) {
                    txtTitulo.text = getString(R.string.mapa_titulo_en_vivo_conteo, ubicados, estadosPorId.size)
                    txtSubtitulo.text = getString(R.string.mapa_subtitulo_en_linea, enLinea, hora)
                } else {
                    val unico = estadosPorId.values.firstOrNull()
                    txtSubtitulo.text = if (unico?.enLinea == true) {
                        getString(R.string.mapa_subtitulo_unico_online, hora)
                    } else {
                        getString(R.string.mapa_subtitulo_unico_offline, hora)
                    }
                }

                if (ubicados > 0) {
                    txtEstadoMapa.visibility = View.GONE
                    val debeEncuadrar = encuadrarAlTerminar || !encuadreInicialHecho
                    pintarMarcadoresEnMapa(encuadrarTodos = debeEncuadrar)
                    if (mapaListo) {
                        encuadreInicialHecho = true
                    }
                } else {
                    txtEstadoMapa.visibility = View.VISIBLE
                    val primerError = estadosPorId.values.firstOrNull { it.error.isNotBlank() }?.error
                        ?: "Ningún dispositivo respondió con ubicación todavía."
                    txtEstadoMapa.text = if (modoTodos) {
                        "Sin ubicaciones activas ($enLinea/${estadosPorId.size} en línea).\n$primerError"
                    } else {
                        primerError
                    }
                    txtEstadoMapa.setTextColor(getColor(R.color.rojo_alerta))
                }

                pintarChipsClientes()
                actualizarPanelInferiorSeleccionado()
                programarSiguienteCicloEnVivo()
            }
        }
    }

    private fun pintarChipsClientes() {
        if (!modoTodos) return
        contenedorChipsClientes.removeAllViews()
        val density = resources.displayMetrics.density

        val ubicadosTotal = estadosPorId.values.count { it.ubicacion != null }
        val chipTodos = TextView(this).apply {
            text = getString(R.string.mapa_todos_chip, ubicadosTotal)
            setTextColor(getColor(R.color.verde_servidor))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.fondo_pill_estado_verde)
            setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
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
        contenedorChipsClientes.addView(chipTodos)

        for (estado in estadosPorId.values) {
            val seleccionado = estado.cliente.idDispositivo == idClienteSeleccionado
            val colorPin = try {
                Color.parseColor(estado.colorHex)
            } catch (_: Exception) {
                getColor(R.color.verde_servidor)
            }

            val chip = LinearLayout(this).apply {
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
                setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (6 * density).toInt()
                }
                setOnClickListener {
                    seleccionarClienteEnMapa(estado.cliente.idDispositivo, enfocar = true)
                }
            }

            val pxAvatarChip = (22 * density).toInt().coerceAtLeast(32)
            val imgAvatarChip = ImageView(this).apply {
                setImageBitmap(estado.cliente.avatarEfectivo().generarBitmapCircular(pxAvatarChip, estado.cliente.nombre))
                scaleType = ImageView.ScaleType.FIT_CENTER
                alpha = if (estado.ubicacion != null) 1f else 0.55f
                layoutParams = LinearLayout.LayoutParams(pxAvatarChip, pxAvatarChip).apply {
                    marginEnd = (6 * density).toInt()
                }
            }

            val sufijo = when {
                estado.ubicacion != null && estado.enLinea -> "✓"
                estado.ubicacion != null -> getString(R.string.mapa_sufijo_ult)
                !estado.enLinea -> getString(R.string.mapa_sufijo_offline)
                estado.error.contains("desactivada", ignoreCase = true) ||
                    estado.error.contains("permiso", ignoreCase = true) -> getString(R.string.mapa_sufijo_sin_permiso)
                estado.error.isNotBlank() -> getString(R.string.mapa_sufijo_sin_gps)
                else -> "…"
            }

            val txt = TextView(this).apply {
                text = "${estado.cliente.nombre} · $sufijo"
                setTextColor(
                    if (seleccionado) getColor(R.color.tinta) else getColor(R.color.tinta_suave)
                )
                textSize = 12f
                setTypeface(null, if (seleccionado) Typeface.BOLD else Typeface.NORMAL)
            }

            chip.addView(imgAvatarChip)
            chip.addView(txt)
            contenedorChipsClientes.addView(chip)
        }
    }

    private fun seleccionarClienteEnMapa(idCliente: String, enfocar: Boolean) {
        if (!estadosPorId.containsKey(idCliente)) return
        idClienteSeleccionado = idCliente
        pintarChipsClientes()
        actualizarPanelInferiorSeleccionado()
        pintarMarcadoresEnMapa(encuadrarTodos = false)
        val estado = estadosPorId[idCliente]
        if (enfocar && mapaListo && estado?.ubicacion != null) {
            webMapa.evaluateJavascript("window.enfocarCliente(${JSONObject.quote(idCliente)});", null)
        } else if (enfocar && estado?.ubicacion == null && estado != null) {
            Toast.makeText(
                this,
                "${estado.cliente.nombre}: ${estado.error.ifBlank { "sin ubicación disponible" }}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun actualizarPanelInferiorSeleccionado() {
        val estado = estadosPorId[idClienteSeleccionado] ?: estadosPorId.values.firstOrNull()
        if (estado == null) {
            txtCoordenadas.text = "Sin clientes seleccionados"
            txtDetalleUbicacion.text = ""
            btnAbrirMaps.isEnabled = false
            btnAbrirMaps.alpha = 0.5f
            return
        }
        val u = estado.ubicacion
        if (u == null) {
            txtCoordenadas.text = estado.cliente.nombre
            txtDetalleUbicacion.text = estado.error.ifBlank { getString(R.string.mapa_esperando_ubicaciones) }
            btnAbrirMaps.isEnabled = false
            btnAbrirMaps.alpha = 0.5f
            return
        }

        btnAbrirMaps.isEnabled = true
        btnAbrirMaps.alpha = 1f
        val coords = String.format(Locale.US, "%.6f, %.6f", u.latitud, u.longitud)
        val hora = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()).format(Date(u.timestampUbicacion))
        val precisionTxt = if (u.precisionMetros > 0f) "±${u.precisionMetros.toInt()} m" else "GPS"
        val estadoLinea = getString(if (estado.enLinea) R.string.estado_en_linea else R.string.mapa_ultima_lectura_conocida)

        txtCoordenadas.text = if (modoTodos) "${estado.cliente.nombre} · $coords" else coords
        txtDetalleUbicacion.text = "$estadoLinea · $precisionTxt · ${u.proveedor} · $hora"
    }

    private fun pintarMarcadoresEnMapa(encuadrarTodos: Boolean) {
        if (!mapaListo) return
        val arr = JSONArray()
        for (estado in estadosPorId.values) {
            val u = estado.ubicacion ?: continue
            val avatar = estado.cliente.avatarEfectivo()
            arr.put(
                JSONObject().apply {
                    put("id", estado.cliente.idDispositivo)
                    put("name", estado.cliente.nombre)
                    put("lat", u.latitud)
                    put("lon", u.longitud)
                    put("acc", u.precisionMetros.coerceAtLeast(0f).toDouble())
                    put("color", avatar.colorFondo)
                    put("borderColor", avatar.colorBorde)
                    put("avatarType", avatar.tipo)
                    put("avatarText", avatar.textoVisible(estado.cliente.nombre))
                    put("avatarTextColor", avatar.colorTextoContraste())
                    put("avatarImg", avatar.aDataUriFoto())
                    put("status", estado.cliente.mensajeEstado)
                    put("selected", estado.cliente.idDispositivo == idClienteSeleccionado)
                    put("online", estado.enLinea)
                }
            )
        }
        val js = "window.setMarcadores(${arr}, ${if (encuadrarTodos) "true" else "false"});"
        webMapa.evaluateJavascript(js, null)
    }

    private inner class PuenteJsMapa {
        @JavascriptInterface
        fun seleccionarCliente(idCliente: String?) {
            val limpio = idCliente?.trim().orEmpty()
            if (limpio.isEmpty()) return
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    seleccionarClienteEnMapa(limpio, enfocar = true)
                }
            }
        }
    }

    companion object {
        const val EXTRA_ID_CLIENTE = "id_cliente"
        const val EXTRA_MODO_TODOS = "modo_todos"

        private const val ID_DISPOSITIVO_LOCAL_MAPA = "__LOCAL_SELF__"
        private const val INTERVALO_EN_VIVO_MS = 10_000L

        internal val PALETA_COLORES = listOf(
            "#5CE6A0",
            "#8B5CF6",
            "#60A5FA",
            "#F472B6",
            "#FB923C",
            "#2DD4BF",
            "#A78BFA",
            "#FACC15"
        )

        internal const val HTML_MAPA_OSM = """<!DOCTYPE html>
<html lang="es">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
<style>
  html, body, #map {
    margin: 0; padding: 0; width: 100%; height: 100%;
    overflow: hidden; background: #E9F4EF; touch-action: none;
    font-family: sans-serif;
  }
  #tiles { position: absolute; inset: 0; pointer-events: none; }
  .tile { position: absolute; width: 256px; height: 256px; image-rendering: auto; }
  #overlay { position: absolute; inset: 0; pointer-events: none; }
  #accuracy {
    position: absolute; border-radius: 50%;
    background: rgba(18, 140, 92, 0.14);
    border: 1.5px solid rgba(18, 140, 92, 0.55);
    transform: translate(-50%, -50%); display: none;
    pointer-events: none;
  }
  .pin-wrap {
    position: absolute; transform: translate(-50%, -50%);
    pointer-events: auto; cursor: pointer;
    z-index: 2;
  }
  .pin-wrap.selected { z-index: 5; }
  .pin-halo {
    position: absolute; left: 50%; top: 50%; width: 52px; height: 52px;
    margin-left: -26px; margin-top: -26px; border-radius: 50%;
    animation: pulso 1.8s infinite ease-out;
    pointer-events: none;
  }
  .pin-dot {
    position: relative; width: 36px; height: 36px; border-radius: 50%;
    border: 3px solid #FFFFFF;
    box-shadow: 0 3px 8px rgba(0,0,0,0.42);
    transition: transform 0.2s ease;
    display: flex; align-items: center; justify-content: center;
    overflow: hidden; box-sizing: border-box;
  }
  .pin-avatar-img {
    width: 100%; height: 100%; object-fit: cover; display: none;
    border-radius: 50%; pointer-events: none;
  }
  .pin-avatar-txt {
    font-size: 13px; font-weight: 800; line-height: 1;
    letter-spacing: -0.2px; user-select: none; pointer-events: none;
  }
  .pin-wrap.selected .pin-dot {
    transform: scale(1.18);
    box-shadow: 0 4px 12px rgba(0,0,0,0.52);
  }
  .pin-wrap.offline .pin-dot {
    opacity: 0.72;
  }
  .pin-label {
    position: absolute; left: 50%; bottom: 42px; transform: translateX(-50%);
    background: rgba(23, 21, 34, 0.88); color: #FFFFFF;
    padding: 3px 8px; border-radius: 8px; font-size: 11px; font-weight: 700;
    white-space: nowrap; box-shadow: 0 2px 5px rgba(0,0,0,0.28);
    pointer-events: auto;
  }
  .pin-wrap.selected .pin-label {
    background: #128C5C;
  }
  .pin-bubble {
    position: absolute; left: 50%; bottom: 68px; transform: translateX(-50%);
    background: rgba(28, 26, 53, 0.95); color: #F5F3FF;
    border: 1.5px solid #5CE6A0;
    padding: 4px 9px; border-radius: 12px; font-size: 10.5px; font-weight: 600;
    line-height: 1.25; max-width: 176px; width: max-content;
    text-align: center; white-space: normal; word-wrap: break-word;
    box-shadow: 0 3px 10px rgba(0,0,0,0.38);
    pointer-events: auto; display: none;
  }
  .pin-bubble::after {
    content: "";
    position: absolute; left: 50%; top: 100%; transform: translateX(-50%);
    border-width: 5px 5px 0 5px; border-style: solid;
    border-color: #5CE6A0 transparent transparent transparent;
  }
  .pin-wrap.selected .pin-bubble {
    z-index: 6;
    border-color: #FFFFFF;
  }
  @keyframes pulso {
    0% { transform: scale(0.7); opacity: 0.85; }
    100% { transform: scale(1.95); opacity: 0; }
  }
  #attrib {
    position: absolute; left: 8px; bottom: 8px;
    background: rgba(255,255,255,0.85); color: #333;
    padding: 2px 7px; border-radius: 6px; font-size: 10px;
    pointer-events: none;
  }
</style>
</head>
<body>
<div id="map">
  <div id="tiles"></div>
  <div id="overlay">
    <div id="accuracy"></div>
    <div id="markersLayer"></div>
  </div>
  <div id="attrib">© OpenStreetMap contributors</div>
</div>
<script>
(function() {
  var mapEl = document.getElementById('map');
  var tilesEl = document.getElementById('tiles');
  var markersLayer = document.getElementById('markersLayer');
  var accEl = document.getElementById('accuracy');

  var zoom = 3;
  var centerLat = 20.0;
  var centerLon = 0.0;
  var markers = [];
  var pinDom = {};
  var tileCache = {};

  function lat2tileY(lat, z) {
    var rad = lat * Math.PI / 180;
    return (1 - Math.log(Math.tan(rad) + 1 / Math.cos(rad)) / Math.PI) / 2 * Math.pow(2, z);
  }
  function lon2tileX(lon, z) {
    return (lon + 180) / 360 * Math.pow(2, z);
  }
  function tileY2lat(y, z) {
    var n = Math.PI - 2 * Math.PI * y / Math.pow(2, z);
    return 180 / Math.PI * Math.atan(0.5 * (Math.exp(n) - Math.exp(-n)));
  }
  function tileX2lon(x, z) {
    return x / Math.pow(2, z) * 360 - 180;
  }

  function crearElementoPin(m) {
    var wrap = document.createElement('div');
    wrap.className = 'pin-wrap';
    var halo = document.createElement('div');
    halo.className = 'pin-halo';
    var dot = document.createElement('div');
    dot.className = 'pin-dot';
    var avImg = document.createElement('img');
    avImg.className = 'pin-avatar-img';
    var avTxt = document.createElement('span');
    avTxt.className = 'pin-avatar-txt';
    dot.appendChild(avImg);
    dot.appendChild(avTxt);
    var label = document.createElement('div');
    label.className = 'pin-label';
    var bubble = document.createElement('div');
    bubble.className = 'pin-bubble';
    wrap.appendChild(halo);
    wrap.appendChild(dot);
    wrap.appendChild(label);
    wrap.appendChild(bubble);

    wrap.addEventListener('click', function(ev) {
      ev.stopPropagation();
      if (window.AndroidMapa && window.AndroidMapa.seleccionarCliente) {
        window.AndroidMapa.seleccionarCliente(m.id);
      }
    });

    markersLayer.appendChild(wrap);
    return { wrap: wrap, halo: halo, dot: dot, avImg: avImg, avTxt: avTxt, label: label, bubble: bubble };
  }

  function render() {
    var w = mapEl.clientWidth || 360;
    var h = mapEl.clientHeight || 480;
    var maxT = Math.pow(2, zoom);
    var cx = lon2tileX(centerLon, zoom) * 256;
    var cy = lat2tileY(centerLat, zoom) * 256;
    var leftPx = cx - w / 2;
    var topPx = cy - h / 2;

    var minTx = Math.floor(leftPx / 256) - 1;
    var maxTx = Math.floor((leftPx + w) / 256) + 1;
    var minTy = Math.max(0, Math.floor(topPx / 256) - 1);
    var maxTy = Math.min(maxT - 1, Math.floor((topPx + h) / 256) + 1);

    var visibles = {};
    for (var tx = minTx; tx <= maxTx; tx++) {
      var wrapTx = ((tx % maxT) + maxT) % maxT;
      for (var ty = minTy; ty <= maxTy; ty++) {
        var key = zoom + '/' + tx + '/' + ty;
        visibles[key] = true;
        var img = tileCache[key];
        if (!img) {
          img = document.createElement('img');
          img.className = 'tile';
          img.src = 'https://tile.openstreetmap.org/' + zoom + '/' + wrapTx + '/' + ty + '.png';
          tilesEl.appendChild(img);
          tileCache[key] = img;
        }
        img.style.left = Math.round(tx * 256 - leftPx) + 'px';
        img.style.top = Math.round(ty * 256 - topPx) + 'px';
      }
    }
    for (var k in tileCache) {
      if (!visibles[k]) {
        tilesEl.removeChild(tileCache[k]);
        delete tileCache[k];
      }
    }

    var activos = {};
    var seleccionado = null;
    for (var i = 0; i < markers.length; i++) {
      var m = markers[i];
      activos[m.id] = true;
      var dom = pinDom[m.id];
      if (!dom) {
        dom = crearElementoPin(m);
        pinDom[m.id] = dom;
      }
      var mx = lon2tileX(m.lon, zoom) * 256 - leftPx;
      var my = lat2tileY(m.lat, zoom) * 256 - topPx;
      dom.wrap.style.left = mx + 'px';
      dom.wrap.style.top = my + 'px';
      dom.wrap.className = 'pin-wrap' + (m.selected ? ' selected' : '') + (m.online ? '' : ' offline');
      var bgCol = m.color || '#8344F2';
      var bdCol = m.borderColor || '#FFFFFF';
      dom.dot.style.background = bgCol;
      dom.dot.style.borderColor = bdCol;
      if (m.avatarImg && m.avatarImg.indexOf('data:image/jpeg;base64,') === 0) {
        if (dom.avImg.src !== m.avatarImg) dom.avImg.src = m.avatarImg;
        dom.avImg.style.display = 'block';
        dom.avTxt.style.display = 'none';
      } else {
        dom.avImg.style.display = 'none';
        dom.avTxt.style.display = 'inline';
        dom.avTxt.textContent = m.avatarText || '';
        dom.avTxt.style.color = m.avatarTextColor || '#FFFFFF';
        dom.avTxt.style.fontSize = (m.avatarType === 'emoji') ? '18px' : '13px';
      }
      dom.halo.style.background = bgCol + '44';
      dom.halo.style.display = (m.online || m.selected) ? 'block' : 'none';
      dom.label.textContent = m.name || '';
      var st = (m.status || '').trim();
      if (st.length > 0) {
        dom.bubble.textContent = st;
        dom.bubble.style.display = 'block';
      } else {
        dom.bubble.textContent = '';
        dom.bubble.style.display = 'none';
      }
      if (m.selected) {
        dom.label.style.background = bgCol;
        dom.label.style.color = m.avatarTextColor || '#FFFFFF';
        seleccionado = { m: m, mx: mx, my: my };
      } else {
        dom.label.style.background = 'rgba(23, 21, 34, 0.88)';
        dom.label.style.color = '#FFFFFF';
      }
    }
    for (var id in pinDom) {
      if (!activos[id]) {
        markersLayer.removeChild(pinDom[id].wrap);
        delete pinDom[id];
      }
    }

    if (seleccionado && seleccionado.m.acc > 0) {
      var mpp = 156543.03392 * Math.cos(seleccionado.m.lat * Math.PI / 180) / Math.pow(2, zoom);
      var diam = Math.max(24, Math.min(480, (seleccionado.m.acc / mpp) * 2));
      accEl.style.display = 'block';
      accEl.style.left = seleccionado.mx + 'px';
      accEl.style.top = seleccionado.my + 'px';
      accEl.style.width = diam + 'px';
      accEl.style.height = diam + 'px';
    } else {
      accEl.style.display = 'none';
    }
  }

  function ajustarEncuadreTodos() {
    if (!markers || markers.length === 0) return;
    if (markers.length === 1) {
      centerLat = markers[0].lat;
      centerLon = markers[0].lon;
      zoom = 16;
      render();
      return;
    }
    var minLat = 90, maxLat = -90, minLon = 180, maxLon = -180;
    for (var i = 0; i < markers.length; i++) {
      var m = markers[i];
      if (m.lat < minLat) minLat = m.lat;
      if (m.lat > maxLat) maxLat = m.lat;
      if (m.lon < minLon) minLon = m.lon;
      if (m.lon > maxLon) maxLon = m.lon;
    }
    centerLat = (minLat + maxLat) / 2;
    centerLon = (minLon + maxLon) / 2;

    var w = (mapEl.clientWidth || 360) * 0.72;
    var h = (mapEl.clientHeight || 480) * 0.68;
    var mejorZ = 16;
    for (var z = 17; z >= 3; z--) {
      var spanX = Math.abs(lon2tileX(maxLon, z) - lon2tileX(minLon, z)) * 256;
      var spanY = Math.abs(lat2tileY(minLat, z) - lat2tileY(maxLat, z)) * 256;
      if (spanX <= w && spanY <= h) {
        mejorZ = z;
        break;
      }
      mejorZ = z;
    }
    zoom = Math.max(3, Math.min(16, mejorZ));
    render();
  }

  var dragging = false;
  var lastX = 0, lastY = 0;
  var pinchDist = 0;

  mapEl.addEventListener('touchstart', function(e) {
    if (e.touches.length === 1) {
      dragging = true;
      lastX = e.touches[0].clientX;
      lastY = e.touches[0].clientY;
    } else if (e.touches.length === 2) {
      dragging = false;
      var dx = e.touches[0].clientX - e.touches[1].clientX;
      var dy = e.touches[0].clientY - e.touches[1].clientY;
      pinchDist = Math.hypot(dx, dy);
    }
  }, { passive: true });

  mapEl.addEventListener('touchmove', function(e) {
    if (dragging && e.touches.length === 1) {
      var nx = e.touches[0].clientX;
      var ny = e.touches[0].clientY;
      var dx = nx - lastX;
      var dy = ny - lastY;
      lastX = nx; lastY = ny;
      var cx = lon2tileX(centerLon, zoom) * 256 - dx;
      var cy = lat2tileY(centerLat, zoom) * 256 - dy;
      var maxPx = Math.pow(2, zoom) * 256;
      cy = Math.max(0, Math.min(maxPx, cy));
      centerLon = tileX2lon(cx / 256, zoom);
      if (centerLon > 180) centerLon -= 360;
      if (centerLon < -180) centerLon += 360;
      centerLat = Math.max(-85, Math.min(85, tileY2lat(cy / 256, zoom)));
      render();
    } else if (e.touches.length === 2 && pinchDist > 0) {
      var d = Math.hypot(
        e.touches[0].clientX - e.touches[1].clientX,
        e.touches[0].clientY - e.touches[1].clientY
      );
      if (d > pinchDist * 1.28) {
        pinchDist = d;
        window.zoomMapa(1);
      } else if (d < pinchDist * 0.78) {
        pinchDist = d;
        window.zoomMapa(-1);
      }
    }
  }, { passive: true });

  mapEl.addEventListener('touchend', function() {
    dragging = false;
    pinchDist = 0;
  }, { passive: true });

  window.addEventListener('resize', render);

  window.setMarcadores = function(lista, encuadrarTodos) {
    markers = lista || [];
    if (encuadrarTodos) {
      ajustarEncuadreTodos();
    } else {
      render();
    }
  };

  window.enfocarCliente = function(id) {
    for (var i = 0; i < markers.length; i++) {
      if (markers[i].id === id) {
        centerLat = markers[i].lat;
        centerLon = markers[i].lon;
        if (zoom < 15) zoom = 16;
        render();
        return;
      }
    }
  };

  window.zoomMapa = function(delta) {
    var nuevo = Math.max(3, Math.min(19, zoom + delta));
    if (nuevo !== zoom) {
      zoom = nuevo;
      render();
    }
  };

  window.centrarMapa = function() {
    ajustarEncuadreTodos();
  };

  render();
})();
</script>
</body>
</html>"""
    }
}
