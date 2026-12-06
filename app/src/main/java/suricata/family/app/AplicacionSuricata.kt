package suricata.family.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.SesionBloqueo
import suricata.family.app.seguridad.ActividadBloqueoPin
import suricata.family.app.sincronizacion.GestorInicioAutomatico

/**
 * Punto de entrada del proceso de Suricata Family.
 * - Restaura la sincronización cifrada en segundo plano al arrancar o recrearse el proceso.
 * - Supervisa el paso a segundo plano para exigir el PIN al volver si la protección está activada.
 */
class AplicacionSuricata : Application() {

    private var actividadesIniciadas = 0
    private var cambiandoConfiguracion = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(GestorIdioma.aplicarContexto(base))
    }

    override fun onCreate() {
        super.onCreate()
        registrarControlBloqueoPin()

        val prefs = PreferenciasSeguras(this)
        if (prefs.iniciarConSistema && prefs.servicioActivo && prefs.tieneFamiliaConfigurada()) {
            GestorInicioAutomatico.asegurarClienteActivo(
                context = this,
                origen = "Inicio del proceso",
                forzarServicioPrimerPlano = false
            )
        }
    }

    private fun registrarControlBloqueoPin() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                val volviendoDeFondo = actividadesIniciadas == 0 && !cambiandoConfiguracion
                actividadesIniciadas++

                if (activity is ActividadSplash || activity is ActividadBloqueoPin) {
                    return
                }

                val prefs = PreferenciasSeguras(activity)
                if (volviendoDeFondo && SesionBloqueo.estaEnFlujoExterno()) {
                    SesionBloqueo.finalizarFlujoExterno()
                    return
                }

                if (SesionBloqueo.requiereDesbloqueo(prefs)) {
                    val intent = ActividadBloqueoPin.crearIntent(
                        context = activity,
                        modo = ActividadBloqueoPin.MODO_DESBLOQUEAR,
                        abrirPrincipal = false
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    activity.startActivity(intent)
                } else {
                    SesionBloqueo.registrarActividad()
                }
            }

            override fun onActivityStopped(activity: Activity) {
                cambiandoConfiguracion = activity.isChangingConfigurations
                actividadesIniciadas = (actividadesIniciadas - 1).coerceAtLeast(0)
                if (actividadesIniciadas == 0 && !cambiandoConfiguracion) {
                    SesionBloqueo.registrarPasoASegundoPlano()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
