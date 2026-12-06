package suricata.family.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.SesionBloqueo
import suricata.family.app.seguridad.ActividadBloqueoPin

/**
 * Pantalla de bienvenida (Splash) con el logo de Suricata Family.
 * Muestra una animación breve y redirige a la pantalla de PIN (si está activa) o a ActividadPrincipal.
 */
class ActividadSplash : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var navegacionLanzada = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(GestorIdioma.aplicarContexto(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Tema_Splash)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.actividad_splash)

        val imgLogo = findViewById<View>(R.id.imgLogoSplash)
        val txtTitulo = findViewById<View>(R.id.txtTituloSplash)
        val txtSubtitulo = findViewById<View>(R.id.txtSubtituloSplash)

        imgLogo.alpha = 0f
        imgLogo.scaleX = 0.84f
        imgLogo.scaleY = 0.84f
        txtTitulo.alpha = 0f
        txtTitulo.translationY = 18f
        txtSubtitulo.alpha = 0f
        txtSubtitulo.translationY = 14f

        val interp = DecelerateInterpolator()
        imgLogo.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(420L)
            .setInterpolator(interp)
            .start()

        txtTitulo.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(140L)
            .setDuration(360L)
            .setInterpolator(interp)
            .start()

        txtSubtitulo.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(240L)
            .setDuration(360L)
            .setInterpolator(interp)
            .start()

        handler.postDelayed({ avanzarSiguientePantalla() }, DURACION_SPLASH_MS)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun avanzarSiguientePantalla() {
        if (navegacionLanzada || isFinishing || isDestroyed) return
        navegacionLanzada = true

        val prefs = PreferenciasSeguras(this)
        val siguiente = if (SesionBloqueo.requiereDesbloqueo(prefs)) {
            ActividadBloqueoPin.crearIntent(
                context = this,
                modo = ActividadBloqueoPin.MODO_DESBLOQUEAR,
                abrirPrincipal = true
            )
        } else {
            Intent(this, ActividadPrincipal::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        }
        startActivity(siguiente)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    companion object {
        private const val DURACION_SPLASH_MS = 950L
    }
}
