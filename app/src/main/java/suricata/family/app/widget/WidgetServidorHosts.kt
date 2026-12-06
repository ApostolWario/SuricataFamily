package suricata.family.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import suricata.family.app.ActividadPrincipal
import suricata.family.app.R
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.DispositivoConfianza
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.red.ActividadDetalleCliente
import suricata.family.app.red.ClienteNubeSuricata
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Widget exclusivo del APK Servidor que muestra los Clientes vinculados con su esfera verde/roja
 * según el túnel activo en tiempo real, botón de refresco y acceso directo al panel de control.
 */
class WidgetServidorHosts : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACCION_REFRESCAR_HOSTS) {
            val appCtx = context.applicationContext
            val pendingResult = goAsync()
            ejecutorRefresco.execute {
                try {
                    actualizarTodos(appCtx, sondeando = true)
                    sondearClientesDesdeWidget(appCtx)
                    actualizarTodos(appCtx, sondeando = false)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val appCtx = context.applicationContext
        for (appWidgetId in appWidgetIds) {
            actualizarInstancia(appCtx, appWidgetManager, appWidgetId, sondeando = false)
        }
        val pendingResult = goAsync()
        ejecutorRefresco.execute {
            try {
                sondearClientesDesdeWidget(appCtx)
                actualizarTodos(appCtx, sondeando = false)
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        actualizarTodos(context.applicationContext, sondeando = false)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        actualizarInstancia(context.applicationContext, appWidgetManager, appWidgetId, sondeando = false)
    }

    companion object {
        const val ACCION_REFRESCAR_HOSTS = "suricata.family.app.widget.ACCION_REFRESCAR_HOSTS"

        private val ejecutorRefresco = Executors.newSingleThreadExecutor()
        private val ejecutorSondeo = Executors.newFixedThreadPool(4)

        private data class FilaHostIds(
            val contenedor: Int,
            val esfera: Int,
            val nombre: Int,
            val estado: Int
        )

        private val FILAS_HOST = listOf(
            FilaHostIds(R.id.filaWidgetHost1, R.id.imgWidgetHostEsfera1, R.id.txtWidgetHostNombre1, R.id.txtWidgetHostEstado1),
            FilaHostIds(R.id.filaWidgetHost2, R.id.imgWidgetHostEsfera2, R.id.txtWidgetHostNombre2, R.id.txtWidgetHostEstado2),
            FilaHostIds(R.id.filaWidgetHost3, R.id.imgWidgetHostEsfera3, R.id.txtWidgetHostNombre3, R.id.txtWidgetHostEstado3),
            FilaHostIds(R.id.filaWidgetHost4, R.id.imgWidgetHostEsfera4, R.id.txtWidgetHostNombre4, R.id.txtWidgetHostEstado4),
            FilaHostIds(R.id.filaWidgetHost5, R.id.imgWidgetHostEsfera5, R.id.txtWidgetHostNombre5, R.id.txtWidgetHostEstado5)
        )

        fun actualizarTodos(context: Context, sondeando: Boolean = false) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, WidgetServidorHosts::class.java))
            if (ids.isEmpty()) return
            for (id in ids) {
                actualizarInstancia(context, manager, id, sondeando)
            }
        }

        private fun sondearClientesDesdeWidget(context: Context) {
            try {
                ClienteNubeSuricata.obtenerUbicacionesFamilia(context)
            } catch (_: Exception) {
            }
        }

        private fun actualizarInstancia(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            sondeando: Boolean
        ) {
            val ctx = GestorIdioma.aplicarContexto(context)
            val vistas = RemoteViews(context.packageName, R.layout.widget_servidor_hosts)
            val hora = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            vistas.setTextViewText(R.id.btnWidgetServidorRefrescar, ctx.getString(R.string.btn_actualizar))

            val intentPrincipal = Intent(context, ActividadPrincipal::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(ActividadPrincipal.EXTRA_TAB_INICIAL, ActividadPrincipal.TAB_CLIENTES_SERVIDOR)
            }
            val piPrincipal = PendingIntent.getActivity(
                context,
                appWidgetId + 2500,
                intentPrincipal,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            vistas.setOnClickPendingIntent(R.id.widgetServidorCabecera, piPrincipal)
            vistas.setOnClickPendingIntent(R.id.txtWidgetServidorVacio, piPrincipal)
            vistas.setOnClickPendingIntent(R.id.txtWidgetServidorMas, piPrincipal)

            val intentRefresco = Intent(context, WidgetServidorHosts::class.java).apply {
                action = ACCION_REFRESCAR_HOSTS
            }
            val piRefresco = PendingIntent.getBroadcast(
                context,
                appWidgetId + 2600,
                intentRefresco,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            vistas.setOnClickPendingIntent(R.id.btnWidgetServidorRefrescar, piRefresco)

            val clientes = BaseDatosSync.obtener(context).listarDispositivosConfianza()

            val ordenados: List<Pair<DispositivoConfianza, Boolean>> = clientes
                .map { peer -> peer to (ClienteNubeSuricata.estaDispositivoEnLinea(peer.idDispositivo) || peer.enLinea) }
                .sortedWith(compareByDescending<Pair<DispositivoConfianza, Boolean>> { it.second }.thenBy { it.first.nombre.lowercase() })

            val enLinea = ordenados.count { it.second }
            val resumen = when {
                sondeando -> ctx.getString(R.string.servidor_comprobando)
                ordenados.isEmpty() -> "${ctx.getString(R.string.mapa_sin_miembros)} · $hora"
                else -> "${ctx.getString(R.string.widget_resumen, enLinea, ordenados.size)} · $hora"
            }
            vistas.setTextViewText(R.id.txtWidgetServidorResumen, resumen)

            if (ordenados.isEmpty()) {
                vistas.setTextViewText(
                    R.id.txtWidgetServidorVacio,
                    ctx.getString(R.string.widget_vacio)
                )
                vistas.setViewVisibility(R.id.txtWidgetServidorVacio, View.VISIBLE)
                vistas.setViewVisibility(R.id.txtWidgetServidorMas, View.GONE)
                for (fila in FILAS_HOST) {
                    vistas.setViewVisibility(fila.contenedor, View.GONE)
                }
            } else {
                vistas.setViewVisibility(R.id.txtWidgetServidorVacio, View.GONE)
                val colorConectado = context.getColor(R.color.verde_ok)
                val colorDesconectado = context.getColor(R.color.tinta_suave)

                for (i in FILAS_HOST.indices) {
                    val fila = FILAS_HOST[i]
                    if (i < ordenados.size) {
                        val (peer, conectado) = ordenados[i]
                        vistas.setViewVisibility(fila.contenedor, View.VISIBLE)
                        vistas.setImageViewResource(
                            fila.esfera,
                            if (conectado) R.drawable.esfera_conectado else R.drawable.esfera_desconectado
                        )
                        vistas.setTextViewText(fila.nombre, peer.nombre)
                        val textoEstado = ctx.getString(
                            if (conectado) R.string.estado_en_linea else R.string.estado_sin_actividad
                        )
                        vistas.setTextViewText(fila.estado, textoEstado)
                        vistas.setTextColor(fila.estado, if (conectado) colorConectado else colorDesconectado)

                        val intentHost = Intent(context, ActividadDetalleCliente::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            putExtra(ActividadDetalleCliente.EXTRA_ID_CLIENTE, peer.idDispositivo)
                        }
                        val piHost = PendingIntent.getActivity(
                            context,
                            appWidgetId * 10 + i + 3000,
                            intentHost,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        vistas.setOnClickPendingIntent(fila.contenedor, piHost)
                    } else {
                        vistas.setViewVisibility(fila.contenedor, View.GONE)
                    }
                }

                val restantes = ordenados.size - FILAS_HOST.size
                if (restantes > 0) {
                    vistas.setTextViewText(R.id.txtWidgetServidorMas, "+$restantes host(s) más en Suricata Family")
                    vistas.setViewVisibility(R.id.txtWidgetServidorMas, View.VISIBLE)
                } else {
                    vistas.setViewVisibility(R.id.txtWidgetServidorMas, View.GONE)
                }
            }

            manager.updateAppWidget(appWidgetId, vistas)
        }
    }
}
