package suricata.family.app

import android.content.Context
import android.content.Intent
import suricata.family.app.widget.WidgetServidorHosts

/**
 * Aviso interno (broadcast de paquete) para que la interfaz abierta se refresque
 * y el widget de dispositivos en línea se actualice cuando cambia la red o los vínculos.
 */
object AvisosUi {

    const val ACCION_ACTUALIZAR_UI = "suricata.family.app.ACCION_ACTUALIZAR_UI"

    fun notificarCambiosUi(context: Context) {
        val intent = Intent(ACCION_ACTUALIZAR_UI).setPackage(context.packageName)
        context.sendBroadcast(intent)
        WidgetServidorHosts.actualizarTodos(context)
    }
}
