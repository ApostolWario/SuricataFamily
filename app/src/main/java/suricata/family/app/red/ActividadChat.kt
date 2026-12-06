package suricata.family.app.red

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
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import suricata.family.app.AvisosUi
import suricata.family.app.R
import suricata.family.app.datos.AvatarMiembro
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.datos.MensajeChat
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.SesionBloqueo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pantalla de conversación cifrada E2EE:
 * - Si `EXTRA_CONVERSACION_ID` está vacío: chat grupal familiar (AES-256-GCM con clave familiar).
 * - Si contiene el `idDispositivo` de un miembro: chat privado 1-a-1 (ECDH P-256 + AES-256-GCM).
 * Permite texto ligero y compartir la ubicación actual con un toque.
 */
class ActividadChat : Activity() {

    private lateinit var prefs: PreferenciasSeguras
    private lateinit var db: BaseDatosSync

    private var conversacionId: String = ""
    private var ultimoConteoPintado: Int = -1
    private var ultimoIdPintado: String = ""

    private lateinit var imgAvatar: ImageView
    private lateinit var txtTitulo: TextView
    private lateinit var txtSubtitulo: TextView
    private lateinit var scrollMensajes: ScrollView
    private lateinit var contenedorMensajes: LinearLayout
    private lateinit var edtMensaje: EditText
    private lateinit var btnEnviar: Button
    private lateinit var btnUbicacion: Button

    private val ejecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val sincronizandoAhora = AtomicBoolean(false)

    private val tareaSondeo = Runnable {
        if (!isFinishing && !isDestroyed) {
            sincronizarAsync(scrollSiHayNuevos = true)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(GestorIdioma.aplicarContexto(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Tema_Servidor)
        super.onCreate(savedInstanceState)

        prefs = PreferenciasSeguras(this)
        db = BaseDatosSync.obtener(this)
        conversacionId = intent?.getStringExtra(EXTRA_CONVERSACION_ID)?.trim().orEmpty()

        setContentView(R.layout.actividad_chat)
        enlazarVistas()
        aplicarWindowInsets()
        configurarCabecera()
        configurarEventos()

        db.marcarConversacionLeida(conversacionId)
        AvisosUi.notificarCambiosUi(applicationContext)
        pintarMensajesLocales(forzarScrollAbajo = true)
    }

    override fun onResume() {
        super.onResume()
        conversacionAbiertaActual = conversacionId
        db.marcarConversacionLeida(conversacionId)
        sincronizarAsync(scrollSiHayNuevos = false)
    }

    override fun onPause() {
        if (conversacionAbiertaActual == conversacionId) {
            conversacionAbiertaActual = null
        }
        handler.removeCallbacks(tareaSondeo)
        super.onPause()
    }

    override fun onDestroy() {
        if (conversacionAbiertaActual == conversacionId) {
            conversacionAbiertaActual = null
        }
        handler.removeCallbacksAndMessages(null)
        ejecutor.shutdownNow()
        super.onDestroy()
    }

    private fun enlazarVistas() {
        imgAvatar = findViewById(R.id.imgAvatarChat)
        txtTitulo = findViewById(R.id.txtTituloChat)
        txtSubtitulo = findViewById(R.id.txtSubtituloChat)
        scrollMensajes = findViewById(R.id.scrollMensajesChat)
        contenedorMensajes = findViewById(R.id.contenedorMensajesChat)
        edtMensaje = findViewById(R.id.edtMensajeChat)
        btnEnviar = findViewById(R.id.btnEnviarChat)
        btnUbicacion = findViewById(R.id.btnCompartirUbicacionChat)
    }

    private fun aplicarWindowInsets() {
        val raiz = findViewById<View>(R.id.raizChat)
        val cabecera = findViewById<View>(R.id.cabeceraChat)
        val barraEnvio = findViewById<View>(R.id.barraEnvioChat)
        val padTopBase = cabecera.paddingTop
        val padBottomBase = barraEnvio.paddingBottom
        raiz.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                top = sys.top
                bottom = sys.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            cabecera.setPadding(cabecera.paddingLeft, padTopBase + top, cabecera.paddingRight, cabecera.paddingBottom)
            barraEnvio.setPadding(barraEnvio.paddingLeft, barraEnvio.paddingTop, barraEnvio.paddingRight, padBottomBase + bottom)
            insets
        }
        raiz.requestApplyInsets()
    }

    private fun configurarCabecera() {
        val px = (38 * resources.displayMetrics.density).toInt().coerceAtLeast(64)
        if (conversacionId.isEmpty()) {
            txtTitulo.text = getString(R.string.chat_grupo_titulo)
            txtSubtitulo.text = getString(R.string.chat_sub_grupal)
            val avGrupo = AvatarMiembro(
                tipo = AvatarMiembro.TIPO_EMOJI,
                texto = "💬",
                colorFondo = "#8344F2",
                colorBorde = "#5CE6A0"
            )
            imgAvatar.setImageBitmap(avGrupo.generarBitmapCircular(px, "F"))
        } else {
            val miembro = db.obtenerDispositivoPorIdRemoto(conversacionId)
            val nombre = miembro?.nombre ?: getString(R.string.detalle_titulo_cliente)
            txtTitulo.text = nombre
            val tieneEcdh = !miembro?.clavePublicaEcdh.isNullOrBlank()
            txtSubtitulo.text = getString(
                if (tieneEcdh) R.string.chat_sub_privado_ecdh else R.string.chat_sub_privado_e2ee
            )
            val av = miembro?.avatarEfectivo() ?: AvatarMiembro.porDefecto(conversacionId, nombre)
            imgAvatar.setImageBitmap(av.generarBitmapCircular(px, nombre))
        }
    }

    private fun configurarEventos() {
        findViewById<Button>(R.id.btnVolverChat).setOnClickListener { finish() }

        btnEnviar.setOnClickListener {
            val texto = edtMensaje.text.toString().trim()
            if (texto.isEmpty()) return@setOnClickListener
            enviarMensajeAsync(texto = texto, incluirUbicacion = false)
        }

        btnUbicacion.setOnClickListener {
            if (!UbicacionLocal.tienePermisoUbicacion(this)) {
                Toast.makeText(this, getString(R.string.ajustes_ubicacion_sin_permiso), Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val textoOpcional = edtMensaje.text.toString().trim()
            enviarMensajeAsync(texto = textoOpcional, incluirUbicacion = true)
        }
    }

    private fun enviarMensajeAsync(texto: String, incluirUbicacion: Boolean) {
        btnEnviar.isEnabled = false
        btnUbicacion.isEnabled = false
        ejecutor.execute {
            val res = try {
                var lat: Double? = null
                var lon: Double? = null
                if (incluirUbicacion) {
                    val loc = UbicacionLocal.obtenerUbicacion(applicationContext, validarCompartirHabilitado = false)
                    lat = loc.latitud
                    lon = loc.longitud
                }
                val enviado = ClienteNubeSuricata.enviarMensajeChat(
                    context = applicationContext,
                    destinatarioId = conversacionId,
                    texto = texto,
                    latitud = lat,
                    longitud = lon
                )
                Result.success(enviado)
            } catch (e: Exception) {
                Result.failure(e)
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnEnviar.isEnabled = true
                btnUbicacion.isEnabled = true
                res.onSuccess {
                    edtMensaje.setText("")
                    pintarMensajesLocales(forzarScrollAbajo = true)
                }.onFailure { err ->
                    val msg = if (err is ClienteNubeSuricata.ChatNoDisponibleException) {
                        getString(R.string.chat_worker_desactualizado)
                    } else {
                        err.message ?: getString(R.string.chat_error_envio)
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun sincronizarAsync(scrollSiHayNuevos: Boolean) {
        if (!sincronizandoAhora.compareAndSet(false, true)) return
        handler.removeCallbacks(tareaSondeo)
        ejecutor.execute {
            try {
                ClienteNubeSuricata.sincronizarMensajesChat(
                    context = applicationContext,
                    conversacionAbierta = conversacionId
                )
            } catch (_: Exception) {
            }
            runOnUiThread {
                sincronizandoAhora.set(false)
                if (isFinishing || isDestroyed) return@runOnUiThread
                db.marcarConversacionLeida(conversacionId)
                configurarCabecera()
                pintarMensajesLocales(forzarScrollAbajo = scrollSiHayNuevos)
                handler.postDelayed(tareaSondeo, INTERVALO_SONDEO_MS)
            }
        }
    }

    private fun pintarMensajesLocales(forzarScrollAbajo: Boolean) {
        val lista = db.listarMensajesConversacion(conversacionId, 200)
        val ultimoId = lista.lastOrNull()?.id.orEmpty()
        if (!forzarScrollAbajo && lista.size == ultimoConteoPintado && ultimoId == ultimoIdPintado) {
            return
        }
        val habiaNuevos = lista.size > ultimoConteoPintado
        ultimoConteoPintado = lista.size
        ultimoIdPintado = ultimoId

        contenedorMensajes.removeAllViews()
        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        if (lista.isEmpty()) {
            val vacio = TextView(this).apply {
                text = getString(R.string.chat_sin_mensajes)
                setTextColor(getColor(R.color.tinta_suave))
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(48), dp(16), dp(16))
            }
            contenedorMensajes.addView(vacio)
            return
        }

        val idLocal = prefs.idDispositivoLocal
        val nombresPorId = db.listarDispositivosConfianza().associate { it.idDispositivo to it.nombre }
        val fmtHora = SimpleDateFormat("HH:mm", Locale.getDefault())
        val colorPropio = getColor(R.color.violeta)
        val colorAjeno = getColor(R.color.superficie_tarjeta)
        val colorBorde = getColor(R.color.borde_tarjeta)
        val colorMenta = getColor(R.color.menta_neon)
        val colorTinta = getColor(R.color.tinta)
        val colorSuave = getColor(R.color.tinta_suave)

        for (msg in lista) {
            val esMio = msg.remitenteId == idLocal

            val fila = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (esMio) Gravity.END else Gravity.START
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val burbuja = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(if (esMio) colorPropio else colorAjeno)
                    if (!esMio) setStroke(dp(1), colorBorde)
                    cornerRadius = dp(14).toFloat()
                }
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (esMio) marginStart = dp(52) else marginEnd = dp(52)
                }
            }

            // En chat grupal mostrar nombre del remitente ajeno
            if (conversacionId.isEmpty() && !esMio) {
                val nombreRem = nombresPorId[msg.remitenteId] ?: msg.remitenteId.take(6)
                val tvRem = TextView(this).apply {
                    text = nombreRem
                    setTextColor(colorMenta)
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                }
                burbuja.addView(tvRem)
            }

            if (msg.texto.isNotBlank()) {
                val tvTexto = TextView(this).apply {
                    text = msg.texto
                    setTextColor(if (esMio) Color.WHITE else colorTinta)
                    textSize = 13.5f
                    setTextIsSelectable(true)
                }
                burbuja.addView(tvTexto)
            }

            if (msg.tieneUbicacion()) {
                val lat = msg.latitud!!
                val lon = msg.longitud!!
                val btnMapa = TextView(this).apply {
                    text = "📍 ${getString(R.string.chat_ver_ubicacion_maps)} (${String.format(Locale.US, "%.4f, %.4f", lat, lon)})"
                    setTextColor(if (esMio) Color.WHITE else colorMenta)
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    background = GradientDrawable().apply {
                        setColor(if (esMio) Color.parseColor("#33000000") else getColor(R.color.superficie_input))
                        cornerRadius = dp(8).toFloat()
                    }
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = if (msg.texto.isNotBlank()) dp(6) else 0 }
                    setOnClickListener { abrirUbicacionEnMaps(lat, lon) }
                }
                burbuja.addView(btnMapa)
            }

            val candado = if (msg.cifradoEcdh) "🔐 " else ""
            val tvHora = TextView(this).apply {
                text = "$candado${fmtHora.format(Date(msg.timestampMs))}"
                setTextColor(if (esMio) Color.parseColor("#D8CAFF") else colorSuave)
                textSize = 10f
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.END
                    topMargin = dp(3)
                }
            }
            burbuja.addView(tvHora)

            fila.addView(burbuja)
            contenedorMensajes.addView(fila)
        }

        if (forzarScrollAbajo || habiaNuevos) {
            scrollMensajes.post {
                scrollMensajes.fullScroll(View.FOCUS_DOWN)
            }
        }
    }

    private fun abrirUbicacionEnMaps(lat: Double, lon: Double) {
        val uri = Uri.parse(String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f", lat, lon, lat, lon))
        SesionBloqueo.iniciarFlujoExterno()
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            val webUri = Uri.parse(
                String.format(Locale.US, "https://www.openstreetmap.org/?mlat=%.6f&mlon=%.6f#map=16/%.6f/%.6f", lat, lon, lat, lon)
            )
            try {
                startActivity(Intent(Intent.ACTION_VIEW, webUri))
            } catch (_: Exception) {
                Toast.makeText(this, getString(R.string.mapa_sin_app_mapas), Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        const val EXTRA_CONVERSACION_ID = "extra_chat_conversacion_id"
        private const val INTERVALO_SONDEO_MS = 4_000L

        @Volatile
        var conversacionAbiertaActual: String? = null
    }
}
