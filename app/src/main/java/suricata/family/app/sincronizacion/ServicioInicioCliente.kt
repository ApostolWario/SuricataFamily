package suricata.family.app.sincronizacion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import suricata.family.app.ActividadPrincipal
import suricata.family.app.AvisosUi
import suricata.family.app.R
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.datos.PreferenciasSeguras
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Servicio persistente de Suricata Family (`START_STICKY`, `stopWithTask="false"`).
 * Publica periódicamente la ubicación cifrada (AES-256-GCM) cada 60 s en el backend Cloudflare
 * y sincroniza el estado familiar en segundo plano.
 */
class ServicioInicioCliente : Service() {

    private var callbackRed: ConnectivityManager.NetworkCallback? = null
    private var planificador: ScheduledExecutorService? = null

    override fun onCreate() {
        super.onCreate()
        enEjecucion.set(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            promoverAPrimerPlanoSeguro()
        }
        registrarObservadorRed()
        iniciarCicloPeriodico()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            promoverAPrimerPlanoSeguro()
        }

        val prefs = PreferenciasSeguras(this)
        if (!prefs.iniciarConSistema || !prefs.servicioActivo || !prefs.tieneFamiliaConfigurada() || !prefs.servicioPrimerPlanoPersistente) {
            detencionIntencional.set(true)
            stopSelf()
            return START_NOT_STICKY
        }

        detencionIntencional.set(false)
        enEjecucion.set(true)

        if (intent == null) {
            BaseDatosSync.obtener(this).registrarEvento(
                "INICIO",
                "Servicio de Suricata Family restaurado automáticamente."
            )
        }

        GestorInicioAutomatico.programarVigilanciaPeriodica(this)
        GestorInicioAutomatico.arrancarComponentesRedEnFondo(this)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val prefs = PreferenciasSeguras(this)
        if (!detencionIntencional.get() && prefs.iniciarConSistema && prefs.servicioActivo && prefs.tieneFamiliaConfigurada() && prefs.servicioPrimerPlanoPersistente) {
            GestorInicioAutomatico.programarVigilanciaPeriodica(this)
            GestorInicioAutomatico.programarRecuperacionRapida(this, incluirAlarma = true)
        }
    }

    override fun onDestroy() {
        enEjecucion.set(false)
        desregistrarObservadorRed()
        detenerCicloPeriodico()
        if (!detencionIntencional.get()) {
            val prefs = PreferenciasSeguras(this)
            if (prefs.iniciarConSistema && prefs.servicioActivo && prefs.tieneFamiliaConfigurada() && prefs.servicioPrimerPlanoPersistente) {
                GestorInicioAutomatico.programarVigilanciaPeriodica(this)
                GestorInicioAutomatico.programarRecuperacionRapida(this, incluirAlarma = true)
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun iniciarCicloPeriodico() {
        detenerCicloPeriodico()
        val exec = Executors.newSingleThreadScheduledExecutor()
        planificador = exec
        exec.scheduleWithFixedDelay(
            {
                val prefs = PreferenciasSeguras(applicationContext)
                if (!prefs.servicioActivo || !prefs.tieneFamiliaConfigurada() || !prefs.servicioPrimerPlanoPersistente) {
                    detencionIntencional.set(true)
                    stopSelf()
                    return@scheduleWithFixedDelay
                }
                GestorInicioAutomatico.arrancarComponentesRedEnFondo(applicationContext)
            },
            INTERVALO_PUBLICACION_FONDO_SEG,
            INTERVALO_PUBLICACION_FONDO_SEG,
            TimeUnit.SECONDS
        )
    }

    private fun detenerCicloPeriodico() {
        try {
            planificador?.shutdownNow()
        } catch (_: Exception) {
        } finally {
            planificador = null
        }
    }

    private fun promoverAPrimerPlanoSeguro() {
        try {
            val notificacion = construirNotificacionDiscreta()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    ID_NOTIFICACION,
                    notificacion,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(ID_NOTIFICACION, notificacion)
            }
        } catch (_: Exception) {
        }
    }

    private fun construirNotificacionDiscreta(): Notification {
        val ctx = GestorIdioma.aplicarContexto(this)
        val titulo = ctx.getString(R.string.servicio_notif_titulo)
        val texto = ctx.getString(R.string.servicio_notif_texto)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm != null && nm.getNotificationChannel(CANAL_ID) == null) {
                val canal = NotificationChannel(
                    CANAL_ID,
                    ctx.getString(R.string.servicio_notif_canal),
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description = texto
                    setShowBadge(false)
                    setSound(null, null)
                    enableLights(false)
                    enableVibration(false)
                }
                nm.createNotificationChannel(canal)
            }
        }

        val intentAbrir = Intent(this, ActividadPrincipal::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val piAbrir = PendingIntent.getActivity(
            this,
            0,
            intentAbrir,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CANAL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setPriority(Notification.PRIORITY_MIN)
        }

        return builder
            .setSmallIcon(R.drawable.ic_nube_discreta)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(piAbrir)
            .build()
    }

    private fun registrarObservadorRed() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                GestorInicioAutomatico.arrancarComponentesRedEnFondo(applicationContext)
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            callbackRed = cb
        } catch (_: Exception) {
        }
    }

    private fun desregistrarObservadorRed() {
        val cb = callbackRed ?: return
        callbackRed = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            cm.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        }
    }

    companion object {
        const val EXTRA_ORIGEN = "origen_inicio"
        private const val CANAL_ID = "suricata_cliente_persistencia"
        private const val ID_NOTIFICACION = 7410
        private const val INTERVALO_PUBLICACION_FONDO_SEG = 60L

        private val enEjecucion = AtomicBoolean(false)
        private val detencionIntencional = AtomicBoolean(false)

        fun estaEnEjecucion(): Boolean = enEjecucion.get()

        fun marcarDetencionIntencional(valor: Boolean) {
            detencionIntencional.set(valor)
        }
    }
}

class ServicioVigilanciaCliente : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        val prefs = PreferenciasSeguras(this)
        if (!prefs.iniciarConSistema || !prefs.servicioActivo || !prefs.tieneFamiliaConfigurada()) {
            GestorInicioAutomatico.cancelarTrabajosYAlarmas(this)
            jobFinished(params, false)
            return false
        }

        if (!prefs.servicioPrimerPlanoPersistente) {
            GestorInicioAutomatico.programarSondeoSilencioso(applicationContext)
            GestorInicioAutomatico.arrancarComponentesRedEnFondo(applicationContext) {
                jobFinished(params, false)
            }
            return true
        }

        val origen = if (params?.jobId == GestorInicioAutomatico.JOB_ID_RECUPERACION_RAPIDA) {
            "Recuperación tras cierre"
        } else {
            "Vigilancia programada"
        }

        GestorInicioAutomatico.asegurarClienteActivo(
            context = applicationContext,
            origen = origen,
            forzarServicioPrimerPlano = false
        )
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        return PreferenciasSeguras(this).let {
            it.iniciarConSistema && it.servicioActivo && it.tieneFamiliaConfigurada()
        }
    }
}

class ReceptorRecuperacionCliente : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val accion = intent?.action ?: return
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)

        if (accion == GestorInicioAutomatico.ACCION_REANUDAR_UBICACION) {
            // Al consultar compartirUbicacionConServidor se reactiva automáticamente si ya venció la pausa
            val activa = prefs.compartirUbicacionConServidor
            if (!activa && prefs.tienePausaTemporalUbicacionActiva) {
                // Si el reloj despertó unos ms antes, reprogramar por el resto
                GestorInicioAutomatico.programarReanudacionUbicacion(appCtx, prefs.pausaUbicacionHastaMs)
                return
            }
            AvisosUi.notificarCambiosUi(appCtx)
            if (activa && prefs.servicioActivo && prefs.tieneFamiliaConfigurada()) {
                val pending = goAsync()
                GestorInicioAutomatico.arrancarComponentesRedEnFondo(appCtx) {
                    try {
                        pending.finish()
                    } catch (_: Exception) {
                    }
                }
            }
            return
        }

        if (accion != GestorInicioAutomatico.ACCION_RECUPERAR_CLIENTE) return
        if (!prefs.iniciarConSistema || !prefs.servicioActivo || !prefs.tieneFamiliaConfigurada()) return

        if (!prefs.servicioPrimerPlanoPersistente) {
            val pending = goAsync()
            GestorInicioAutomatico.programarVigilanciaPeriodica(appCtx)
            GestorInicioAutomatico.programarSondeoSilencioso(appCtx)
            GestorInicioAutomatico.arrancarComponentesRedEnFondo(appCtx) {
                try {
                    pending.finish()
                } catch (_: Exception) {
                }
            }
            return
        }

        GestorInicioAutomatico.alRecibirEventoSistema(appCtx, "Recuperación automática")
    }
}
