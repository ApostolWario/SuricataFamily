package suricata.family.app.sincronizacion

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import suricata.family.app.R
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.datos.MensajeChat
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.red.ActividadChat

/**
 * Muestra notificaciones locales para mensajes nuevos de chat cifrado E2EE (grupal o 1-a-1)
 * recibidos durante la sincronización en segundo plano.
 */
object NotificadorChat {

    private const val CANAL_ID = "suricata_chat_mensajes"
    private const val ID_BASE_NOTIF = 8200

    fun cancelarNotificacion(context: Context, conversacionId: String) {
        val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val notifId = ID_BASE_NOTIF + (conversacionId.hashCode() and 0x0FFF)
        try {
            nm.cancel(notifId)
        } catch (_: Exception) {
        }
    }

    fun tienePermisoNotificaciones(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    fun notificarNuevosMensajes(context: Context, nuevos: List<MensajeChat>) {
        if (nuevos.isEmpty()) return
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.notificacionesChatActivas) return
        if (!tienePermisoNotificaciones(appCtx)) return

        val ctx = GestorIdioma.aplicarContexto(appCtx)
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        asegurarCanal(ctx, nm)

        val db = BaseDatosSync.obtener(appCtx)
        val porConv = nuevos.groupBy { it.conversacionId }

        for ((convId, lista) in porConv) {
            if (ActividadChat.conversacionAbiertaActual == convId) continue
            val ultimo = lista.maxByOrNull { it.timestampMs } ?: continue
            val nombreRemitente = db.obtenerDispositivoPorIdRemoto(ultimo.remitenteId)?.nombre
                ?: ctx.getString(R.string.detalle_titulo_cliente)

            val titulo = if (convId.isEmpty()) {
                ctx.getString(R.string.chat_grupo_titulo)
            } else {
                nombreRemitente
            }

            val cuerpoMensaje = when {
                ultimo.texto.isNotBlank() && ultimo.tieneUbicacion() -> "📍 ${ultimo.texto}"
                ultimo.tieneUbicacion() -> ctx.getString(R.string.chat_ubicacion_compartida)
                else -> ultimo.texto
            }
            val textoFinal = if (convId.isEmpty()) "$nombreRemitente: $cuerpoMensaje" else cuerpoMensaje

            val intent = Intent(appCtx, ActividadChat::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(ActividadChat.EXTRA_CONVERSACION_ID, convId)
            }
            val notifId = ID_BASE_NOTIF + (convId.hashCode() and 0x0FFF)
            val pi = PendingIntent.getActivity(
                appCtx,
                notifId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(appCtx, CANAL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(appCtx)
            }

            val notif = builder
                .setSmallIcon(R.drawable.ic_nube_discreta)
                .setContentTitle(titulo)
                .setContentText(textoFinal)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()

            try {
                nm.notify(notifId, notif)
            } catch (_: Exception) {
            }
        }
    }

    private fun asegurarCanal(ctx: Context, nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (nm.getNotificationChannel(CANAL_ID) != null) return
        val canal = NotificationChannel(
            CANAL_ID,
            ctx.getString(R.string.chat_notif_canal),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = ctx.getString(R.string.chat_notif_canal_desc)
        }
        nm.createNotificationChannel(canal)
    }
}
