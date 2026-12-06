package suricata.family.app

import android.app.Application
import android.content.Context
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.sincronizacion.GestorInicioAutomatico

/**
 * Punto de entrada del proceso de Suricata Family.
 * Restaura la publicación cifrada de ubicación en segundo plano al arrancar o recrearse el proceso.
 */
class AplicacionSuricata : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(GestorIdioma.aplicarContexto(base))
    }

    override fun onCreate() {
        super.onCreate()
        val prefs = PreferenciasSeguras(this)
        if (prefs.iniciarConSistema && prefs.servicioActivo && prefs.tieneFamiliaConfigurada()) {
            GestorInicioAutomatico.asegurarClienteActivo(
                context = this,
                origen = "Inicio del proceso",
                forzarServicioPrimerPlano = false
            )
        }
    }
}
