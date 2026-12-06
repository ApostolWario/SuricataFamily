package suricata.family.app.seguridad

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import suricata.family.app.ActividadPrincipal
import suricata.family.app.R
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.SesionBloqueo

/**
 * Pantalla de bloqueo y configuración de PIN (4 dígitos, PBKDF2-HMAC-SHA256).
 * Soporta desbloqueo al abrir la app, configuración inicial, cambio de PIN y desactivación.
 */
class ActividadBloqueoPin : Activity() {

    private lateinit var prefs: PreferenciasSeguras
    private lateinit var txtTitulo: TextView
    private lateinit var txtSubtitulo: TextView
    private lateinit var txtError: TextView
    private lateinit var btnCancelar: Button
    private lateinit var contenedorPuntos: View
    private lateinit var puntos: List<View>

    private var modo: String = MODO_DESBLOQUEAR
    private var abrirPrincipalAlDesbloquear: Boolean = false

    // Pasos internos para configurar / cambiar PIN
    private var pasoActual: Int = PASO_VERIFICAR_ACTUAL
    private var pinTemporalNuevo: String = ""
    private val entrada = StringBuilder()

    private var intentosFallidos: Int = 0
    private var bloqueadoHastaMs: Long = 0L
    private val handler = Handler(Looper.getMainLooper())

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(GestorIdioma.aplicarContexto(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Tema_Servidor)
        super.onCreate(savedInstanceState)
        // Evita capturas de pantalla mientras se introduce el PIN
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        prefs = PreferenciasSeguras(this)
        modo = intent?.getStringExtra(EXTRA_MODO)?.ifBlank { MODO_DESBLOQUEAR } ?: MODO_DESBLOQUEAR
        abrirPrincipalAlDesbloquear = intent?.getBooleanExtra(EXTRA_ABRIR_PRINCIPAL, false) == true

        // Si se abrió en modo desbloqueo pero no hay PIN configurado, salir limpiamente
        if (modo == MODO_DESBLOQUEAR && !prefs.tienePinActivo) {
            SesionBloqueo.marcarDesbloqueada()
            finalizarDesbloqueo()
            return
        }

        setContentView(R.layout.actividad_bloqueo_pin)
        aplicarWindowInsets()
        enlazarVistas()
        configurarPasoInicial()
        actualizarIndicadores()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (modo == MODO_DESBLOQUEAR) {
            // Impedir saltar la pantalla de PIN con el botón Atrás
            finishAffinity()
        } else {
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    private fun aplicarWindowInsets() {
        val raiz = findViewById<View>(R.id.raizBloqueoPin)
        val padTopBase = raiz.paddingTop
        val padBottomBase = raiz.paddingBottom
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
            raiz.setPadding(raiz.paddingLeft, padTopBase + top, raiz.paddingRight, padBottomBase + bottom)
            insets
        }
        raiz.requestApplyInsets()
    }

    private fun enlazarVistas() {
        txtTitulo = findViewById(R.id.txtTituloPin)
        txtSubtitulo = findViewById(R.id.txtSubtituloPin)
        txtError = findViewById(R.id.txtErrorPin)
        btnCancelar = findViewById(R.id.btnCancelarPin)
        contenedorPuntos = findViewById(R.id.contenedorPuntosPin)
        puntos = listOf(
            findViewById(R.id.puntoPin1),
            findViewById(R.id.puntoPin2),
            findViewById(R.id.puntoPin3),
            findViewById(R.id.puntoPin4)
        )

        if (modo == MODO_DESBLOQUEAR) {
            btnCancelar.visibility = View.INVISIBLE
        } else {
            btnCancelar.visibility = View.VISIBLE
            btnCancelar.setOnClickListener {
                setResult(RESULT_CANCELED)
                finish()
            }
        }

        val botonesDigitos = listOf(
            R.id.teclaPin0 to '0',
            R.id.teclaPin1 to '1',
            R.id.teclaPin2 to '2',
            R.id.teclaPin3 to '3',
            R.id.teclaPin4 to '4',
            R.id.teclaPin5 to '5',
            R.id.teclaPin6 to '6',
            R.id.teclaPin7 to '7',
            R.id.teclaPin8 to '8',
            R.id.teclaPin9 to '9'
        )
        for ((idBtn, digito) in botonesDigitos) {
            findViewById<Button>(idBtn).setOnClickListener { alPulsarDigito(digito) }
        }
        findViewById<Button>(R.id.teclaPinBorrar).setOnClickListener { alPulsarBorrar() }
    }

    private fun configurarPasoInicial() {
        entrada.clear()
        pinTemporalNuevo = ""
        txtError.text = ""
        pasoActual = when (modo) {
            MODO_CONFIGURAR -> PASO_CREAR_NUEVO
            MODO_CAMBIAR, MODO_DESACTIVAR, MODO_DESBLOQUEAR -> PASO_VERIFICAR_ACTUAL
            else -> PASO_VERIFICAR_ACTUAL
        }
        actualizarTextosPaso()
    }

    private fun actualizarTextosPaso() {
        when (pasoActual) {
            PASO_VERIFICAR_ACTUAL -> {
                txtTitulo.text = when (modo) {
                    MODO_DESACTIVAR -> getString(R.string.pin_titulo_desactivar)
                    MODO_CAMBIAR -> getString(R.string.pin_titulo_cambiar)
                    else -> getString(R.string.pin_titulo_desbloquear)
                }
                txtSubtitulo.text = when (modo) {
                    MODO_DESACTIVAR -> getString(R.string.pin_subtitulo_actual_desactivar)
                    MODO_CAMBIAR -> getString(R.string.pin_subtitulo_actual_cambiar)
                    else -> getString(R.string.pin_subtitulo_desbloquear)
                }
            }
            PASO_CREAR_NUEVO -> {
                txtTitulo.text = getString(R.string.pin_titulo_crear)
                txtSubtitulo.text = getString(R.string.pin_subtitulo_crear)
            }
            PASO_CONFIRMAR_NUEVO -> {
                txtTitulo.text = getString(R.string.pin_titulo_confirmar)
                txtSubtitulo.text = getString(R.string.pin_subtitulo_confirmar)
            }
        }
    }

    private fun alPulsarDigito(digito: Char) {
        val ahora = SystemClock.elapsedRealtime()
        if (ahora < bloqueadoHastaMs) {
            val segs = ((bloqueadoHastaMs - ahora + 999L) / 1000L).toInt().coerceAtLeast(1)
            txtError.text = getString(R.string.pin_error_espera, segs)
            sacudirPuntos()
            return
        }
        if (entrada.length >= PreferenciasSeguras.LONGITUD_PIN) return

        txtError.text = ""
        entrada.append(digito)
        actualizarIndicadores()

        if (entrada.length == PreferenciasSeguras.LONGITUD_PIN) {
            val pinIntroducido = entrada.toString()
            handler.postDelayed({ procesarPinCompleto(pinIntroducido) }, 110L)
        }
    }

    private fun alPulsarBorrar() {
        if (entrada.isNotEmpty()) {
            entrada.deleteCharAt(entrada.length - 1)
            txtError.text = ""
            actualizarIndicadores()
        }
    }

    private fun actualizarIndicadores() {
        for (i in puntos.indices) {
            puntos[i].setBackgroundResource(
                if (i < entrada.length) R.drawable.punto_pin_lleno else R.drawable.punto_pin_vacio
            )
        }
    }

    private fun procesarPinCompleto(pin: String) {
        if (isFinishing || isDestroyed) return
        when (pasoActual) {
            PASO_VERIFICAR_ACTUAL -> {
                if (prefs.verificarPin(pin)) {
                    intentosFallidos = 0
                    bloqueadoHastaMs = 0L
                    when (modo) {
                        MODO_DESBLOQUEAR -> {
                            SesionBloqueo.marcarDesbloqueada()
                            finalizarDesbloqueo()
                        }
                        MODO_DESACTIVAR -> {
                            prefs.desactivarPin()
                            SesionBloqueo.marcarDesbloqueada()
                            Toast.makeText(this, getString(R.string.pin_toast_desactivado), Toast.LENGTH_SHORT).show()
                            setResult(RESULT_OK)
                            finish()
                        }
                        MODO_CAMBIAR -> {
                            entrada.clear()
                            pasoActual = PASO_CREAR_NUEVO
                            actualizarTextosPaso()
                            actualizarIndicadores()
                        }
                    }
                } else {
                    intentosFallidos++
                    entrada.clear()
                    actualizarIndicadores()
                    sacudirPuntos()
                    if (intentosFallidos >= MAX_INTENTOS_SIN_ESPERA) {
                        bloqueadoHastaMs = SystemClock.elapsedRealtime() + ESPERA_BLOQUEO_MS
                        txtError.text = getString(R.string.pin_error_espera, (ESPERA_BLOQUEO_MS / 1000L).toInt())
                    } else {
                        txtError.text = getString(R.string.pin_error_incorrecto)
                    }
                }
            }

            PASO_CREAR_NUEVO -> {
                pinTemporalNuevo = pin
                entrada.clear()
                pasoActual = PASO_CONFIRMAR_NUEVO
                actualizarTextosPaso()
                actualizarIndicadores()
            }

            PASO_CONFIRMAR_NUEVO -> {
                if (pin == pinTemporalNuevo) {
                    prefs.establecerPin(pin)
                    SesionBloqueo.marcarDesbloqueada()
                    Toast.makeText(this, getString(R.string.pin_toast_guardado), Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                    finish()
                } else {
                    pinTemporalNuevo = ""
                    entrada.clear()
                    pasoActual = PASO_CREAR_NUEVO
                    actualizarTextosPaso()
                    actualizarIndicadores()
                    sacudirPuntos()
                    txtError.text = getString(R.string.pin_error_no_coincide)
                }
            }
        }
    }

    private fun finalizarDesbloqueo() {
        if (abrirPrincipalAlDesbloquear) {
            val intentPrincipal = Intent(this, ActividadPrincipal::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(intentPrincipal)
        }
        setResult(RESULT_OK)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun sacudirPuntos() {
        contenedorPuntos.animate().cancel()
        contenedorPuntos.translationX = 0f
        contenedorPuntos.animate()
            .translationX(-16f)
            .setDuration(55L)
            .withEndAction {
                contenedorPuntos.animate()
                    .translationX(16f)
                    .setDuration(55L)
                    .withEndAction {
                        contenedorPuntos.animate()
                            .translationX(-10f)
                            .setDuration(50L)
                            .withEndAction {
                                contenedorPuntos.animate()
                                    .translationX(0f)
                                    .setDuration(45L)
                                    .start()
                            }
                            .start()
                    }
                    .start()
            }
            .start()
    }

    companion object {
        const val EXTRA_MODO = "extra_modo_pin"
        const val EXTRA_ABRIR_PRINCIPAL = "extra_abrir_principal_pin"

        const val MODO_DESBLOQUEAR = "desbloquear"
        const val MODO_CONFIGURAR = "configurar"
        const val MODO_CAMBIAR = "cambiar"
        const val MODO_DESACTIVAR = "desactivar"

        private const val PASO_VERIFICAR_ACTUAL = 0
        private const val PASO_CREAR_NUEVO = 1
        private const val PASO_CONFIRMAR_NUEVO = 2

        private const val MAX_INTENTOS_SIN_ESPERA = 5
        private const val ESPERA_BLOQUEO_MS = 15_000L

        fun crearIntent(context: Context, modo: String, abrirPrincipal: Boolean = false): Intent {
            return Intent(context, ActividadBloqueoPin::class.java).apply {
                putExtra(EXTRA_MODO, modo)
                putExtra(EXTRA_ABRIR_PRINCIPAL, abrirPrincipal)
            }
        }
    }
}
