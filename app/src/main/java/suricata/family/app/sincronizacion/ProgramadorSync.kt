package suricata.family.app.sincronizacion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.widget.WidgetServidorHosts

/**
 * Restaura el servicio de publicación de ubicación cifrada tras reiniciar el teléfono o actualizar la app.
 */
class ReceptorArranque : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val accion = intent?.action ?: return
        val esEventoArranque = accion == Intent.ACTION_BOOT_COMPLETED ||
            accion == Intent.ACTION_MY_PACKAGE_REPLACED ||
            accion == Intent.ACTION_REBOOT ||
            accion == ACCION_QUICKBOOT_ANDROID ||
            accion == ACCION_QUICKBOOT_HTC
        if (!esEventoArranque) return

        WidgetServidorHosts.actualizarTodos(context)
        val prefs = PreferenciasSeguras(context)
        if (prefs.tienePausaTemporalUbicacionActiva) {
            GestorInicioAutomatico.programarReanudacionUbicacion(context, prefs.pausaUbicacionHastaMs)
        }
        if (!prefs.iniciarConSistema || !prefs.servicioActivo || !prefs.tieneFamiliaConfigurada()) return

        val etiquetaOrigen = when (accion) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> "Actualización de app"
            else -> "Inicio del dispositivo"
        }
        GestorInicioAutomatico.alRecibirEventoSistema(context, etiquetaOrigen)
    }

    companion object {
        private const val ACCION_QUICKBOOT_ANDROID = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACCION_QUICKBOOT_HTC = "com.htc.intent.action.QUICKBOOT_POWERON"
    }
}
