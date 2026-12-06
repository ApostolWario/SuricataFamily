package suricata.family.app.sincronizacion

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.SesionBloqueo
import suricata.family.app.red.ClienteNubeSuricata
import suricata.family.app.red.UbicacionLocal
import suricata.family.app.seguridad.GestorPermisosAlmacenamiento
import java.util.concurrent.Executors

/**
 * Coordina el inicio automático y la recuperación resiliente de Suricata Family Cliente:
 * 1) Servicio persistente en segundo plano (`ServicioInicioCliente`, START_STICKY, stopWithTask=false).
 * 2) Vigilancia periódica persistida tras reinicios mediante `JobScheduler` (`ServicioVigilanciaCliente`).
 * 3) Recuperación rápida ante cierres desde el gestor de apps/recientes (`JobScheduler` + `AlarmManager`).
 * 4) Acceso directo a los ajustes de «Inicio automático» del fabricante (Xiaomi/HyperOS, Samsung, Oppo, Vivo, Huawei, etc.).
 */
object GestorInicioAutomatico {

    const val JOB_ID_VIGILANCIA_PERIODICA = 7401
    const val JOB_ID_RECUPERACION_RAPIDA = 7402
    const val ACCION_RECUPERAR_CLIENTE = "suricata.family.app.ACCION_RECUPERAR_CLIENTE"
    const val ACCION_REANUDAR_UBICACION = "suricata.family.app.ACCION_REANUDAR_UBICACION"

    private const val REQ_ALARMA_RECUPERACION = 7409
    private const val REQ_ALARMA_REANUDAR_UBICACION = 7415
    private const val INTERVALO_VIGILANCIA_MS = 15L * 60L * 1000L
    private const val INTERVALO_SONDEO_SILENCIOSO_MS = 3L * 60L * 1000L
    private const val RETARDO_RECUPERACION_JOB_MS = 2_000L
    private const val LIMITE_RECUPERACION_JOB_MS = 8_000L
    private const val RETARDO_ALARMA_RECUPERACION_MS = 4_000L

    private val ejecutorFondo = Executors.newSingleThreadExecutor()

    /**
     * Activa o asegura que el Cliente quede protegido con servicio + vigilancia + túnel.
     * Nunca lanza excepciones si Android 12–16 restringe el inicio de servicio en segundo plano:
     * en ese caso cae limpiamente a `JobScheduler` + reconexión directa del túnel.
     */
    fun asegurarClienteActivo(
        context: Context,
        origen: String,
        forzarServicioPrimerPlano: Boolean = true
    ) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.iniciarConSistema || !prefs.servicioActivo || !prefs.tieneFamiliaConfigurada()) return

        programarVigilanciaPeriodica(appCtx)

        // Modo silencioso por defecto: sin Foreground Service ni notificación fija "Suricata Family activo".
        if (!prefs.servicioPrimerPlanoPersistente) {
            if (ServicioInicioCliente.estaEnEjecucion()) {
                detenerSoloServicioPrimerPlano(appCtx)
            }
            programarSondeoSilencioso(appCtx)
            arrancarComponentesRedEnFondo(appCtx)
            return
        }

        val puedeIniciarFgs = forzarServicioPrimerPlano ||
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            GestorPermisosAlmacenamiento.estaBateriaSinRestricciones(appCtx)

        var servicioArrancado = false
        if (puedeIniciarFgs) {
            servicioArrancado = intentarIniciarServicio(appCtx, origen)
        }

        if (!servicioArrancado) {
            // Respaldo inmediato en proceso + trabajo rápido para asegurar continuidad sin fallos
            arrancarComponentesRedEnFondo(appCtx)
            if (origen != "Vigilancia programada") {
                programarRecuperacionRapida(appCtx, incluirAlarma = false)
            }
        }
    }

    /**
     * Se invoca desde `ReceptorArranque` o `ReceptorRecuperacionCliente` al encender el teléfono,
     * actualizar la app o recuperarse tras ser cerrada por el gestor de aplicaciones.
     */
    fun alRecibirEventoSistema(context: Context, origen: String) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.iniciarConSistema || !prefs.servicioActivo || !prefs.tieneFamiliaConfigurada()) return

        programarVigilanciaPeriodica(appCtx)

        if (!prefs.servicioPrimerPlanoPersistente) {
            if (ServicioInicioCliente.estaEnEjecucion()) {
                detenerSoloServicioPrimerPlano(appCtx)
            }
            programarSondeoSilencioso(appCtx)
            arrancarComponentesRedEnFondo(appCtx)
            return
        }

        val servicioOk = intentarIniciarServicio(appCtx, origen)
        if (!servicioOk) {
            arrancarComponentesRedEnFondo(appCtx)
            programarRecuperacionRapida(appCtx, incluirAlarma = false)
            BaseDatosSync.obtener(appCtx).registrarEvento(
                "INICIO",
                "$origen: vigilancia automática armada (activa «Batería sin restricciones» para arranque inmediato)."
            )
        } else {
            BaseDatosSync.obtener(appCtx).registrarEvento(
                "INICIO",
                "$origen: Suricata Family iniciado automáticamente."
            )
        }
    }

    /**
     * Detiene únicamente el servicio en primer plano (y elimina su notificación fija),
     * manteniendo la sincronización silenciosa programada si sigue activa.
     */
    fun detenerSoloServicioPrimerPlano(context: Context) {
        val appCtx = context.applicationContext
        ServicioInicioCliente.marcarDetencionIntencional(true)
        try {
            appCtx.stopService(Intent(appCtx, ServicioInicioCliente::class.java))
        } catch (_: Exception) {
        }
    }

    /**
     * Detiene explícitamente el servicio y cancela toda vigilancia/recuperación cuando el usuario
     * desactiva el inicio automático o apaga el túnel del Cliente.
     */
    fun detenerPorUsuario(context: Context, cancelarVigilancia: Boolean = true) {
        val appCtx = context.applicationContext
        ServicioInicioCliente.marcarDetencionIntencional(true)
        try {
            appCtx.stopService(Intent(appCtx, ServicioInicioCliente::class.java))
        } catch (_: Exception) {
        }
        if (cancelarVigilancia) {
            cancelarTrabajosYAlarmas(appCtx)
        }
    }

    fun estaVigilanciaProgramada(context: Context): Boolean {
        val scheduler = context.applicationContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            ?: return false
        return scheduler.allPendingJobs.any { it.id == JOB_ID_VIGILANCIA_PERIODICA }
    }

    fun programarVigilanciaPeriodica(context: Context) {
        val appCtx = context.applicationContext
        val scheduler = appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return

        if (scheduler.allPendingJobs.any { it.id == JOB_ID_VIGILANCIA_PERIODICA }) {
            return
        }

        val componente = ComponentName(appCtx, ServicioVigilanciaCliente::class.java)
        val info = JobInfo.Builder(JOB_ID_VIGILANCIA_PERIODICA, componente)
            .setPeriodic(INTERVALO_VIGILANCIA_MS)
            .setPersisted(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        try {
            scheduler.schedule(info)
        } catch (_: Exception) {
        }
    }

    fun programarRecuperacionRapida(context: Context, incluirAlarma: Boolean = true) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.iniciarConSistema || !prefs.servicioActivo || !prefs.tieneFamiliaConfigurada()) return

        val scheduler = appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        if (scheduler != null) {
            val componente = ComponentName(appCtx, ServicioVigilanciaCliente::class.java)
            val info = JobInfo.Builder(JOB_ID_RECUPERACION_RAPIDA, componente)
                .setMinimumLatency(RETARDO_RECUPERACION_JOB_MS)
                .setOverrideDeadline(LIMITE_RECUPERACION_JOB_MS)
                .setPersisted(true)
                .build()
            try {
                scheduler.schedule(info)
            } catch (_: Exception) {
            }
        }

        if (incluirAlarma) {
            programarAlarmaRecuperacion(appCtx)
        }
    }

    fun cancelarTrabajosYAlarmas(context: Context) {
        val appCtx = context.applicationContext
        val scheduler = appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        try {
            scheduler?.cancel(JOB_ID_VIGILANCIA_PERIODICA)
            scheduler?.cancel(JOB_ID_RECUPERACION_RAPIDA)
        } catch (_: Exception) {
        }
        try {
            val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.cancel(crearPendingIntentRecuperacion(appCtx))
        } catch (_: Exception) {
        }
    }

    fun arrancarComponentesRedEnFondo(context: Context, alTerminar: (() -> Unit)? = null) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.servicioActivo || !prefs.tieneFamiliaConfigurada()) {
            alTerminar?.invoke()
            return
        }

        ejecutorFondo.execute {
            try {
                try {
                    if (prefs.compartirUbicacionConServidor && UbicacionLocal.tienePermisoUbicacion(appCtx)) {
                        ClienteNubeSuricata.publicarUbicacionActual(appCtx, forzarSinValidarCompartir = false)
                    }
                } catch (_: Exception) {
                }
                try {
                    ClienteNubeSuricata.obtenerUbicacionesFamilia(appCtx)
                } catch (_: Exception) {
                }
                try {
                    val nuevos = ClienteNubeSuricata.sincronizarMensajesChat(appCtx)
                    if (nuevos.isNotEmpty()) {
                        NotificadorChat.notificarNuevosMensajes(appCtx, nuevos)
                    }
                } catch (_: Exception) {
                }
            } finally {
                try {
                    alTerminar?.invoke()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun programarSondeoSilencioso(context: Context) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.iniciarConSistema || !prefs.servicioActivo || !prefs.tieneFamiliaConfigurada()) return
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val disparo = SystemClock.elapsedRealtime() + INTERVALO_SONDEO_SILENCIOSO_MS
        val pi = crearPendingIntentRecuperacion(appCtx)
        try {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, disparo, pi)
        } catch (_: Exception) {
        }
    }

    fun programarReanudacionUbicacion(context: Context, hastaMs: Long) {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val disparo = hastaMs.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val pi = crearPendingIntentReanudarUbicacion(appCtx)
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, disparo, pi)
        } catch (_: Exception) {
        }
    }

    fun cancelarReanudacionUbicacion(context: Context) {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        try {
            am.cancel(crearPendingIntentReanudarUbicacion(appCtx))
        } catch (_: Exception) {
        }
    }

    private fun crearPendingIntentReanudarUbicacion(context: Context): PendingIntent {
        val intent = Intent(context, ReceptorRecuperacionCliente::class.java).apply {
            action = ACCION_REANUDAR_UBICACION
        }
        return PendingIntent.getBroadcast(
            context,
            REQ_ALARMA_REANUDAR_UBICACION,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Comprueba si el dispositivo tiene una pantalla específica de «Inicio automático» del fabricante
     * (Xiaomi/HyperOS, Oppo/Realme/OnePlus, Vivo, Huawei/Honor, Samsung, Asus, etc.).
     */
    fun tieneAjustesInicioAutoFabricante(context: Context): Boolean {
        return resolverIntentInicioAutoFabricante(context) != null
    }

    /**
     * Abre la pantalla de «Inicio automático» del fabricante si está disponible, o la ficha de
     * detalles de la aplicación en Android como respaldo universal.
     */
    fun abrirAjustesInicioAuto(activity: Activity): Boolean {
        SesionBloqueo.iniciarFlujoExterno()
        val intentOem = resolverIntentInicioAutoFabricante(activity)
        if (intentOem != null) {
            try {
                activity.startActivity(intentOem)
                return true
            } catch (_: Exception) {
            }
        }
        return try {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${activity.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(fallback)
            false
        } catch (_: Exception) {
            false
        }
    }

    fun resumenEstadoCliente(context: Context): String {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.iniciarConSistema) {
            return "Desactivado · La ubicación solo se enviará mientras la app esté abierta."
        }
        if (!prefs.servicioActivo || !prefs.tieneFamiliaConfigurada()) {
            return "En pausa · Configura una familia y activa el servicio en Conexión."
        }
        val modo = when {
            prefs.servicioPrimerPlanoPersistente && ServicioInicioCliente.estaEnEjecucion() -> "Modo continuo 60 s activo"
            prefs.servicioPrimerPlanoPersistente -> "Modo continuo listo"
            else -> "Sincronización silenciosa (sin notificación fija)"
        }
        val watchdog = if (estaVigilanciaProgramada(appCtx)) "vigilancia armada" else "programando vigilancia"
        val bateriaOk = GestorPermisosAlmacenamiento.estaBateriaSinRestricciones(appCtx)
        return if (bateriaOk) {
            "$modo · $watchdog · Batería sin restricciones ✓"
        } else {
            "$modo · $watchdog · Recomendado: desactivar optimización de batería."
        }
    }

    private fun intentarIniciarServicio(context: Context, origen: String): Boolean {
        ServicioInicioCliente.marcarDetencionIntencional(false)
        val intent = Intent(context, ServicioInicioCliente::class.java).apply {
            putExtra(ServicioInicioCliente.EXTRA_ORIGEN, origen)
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun programarAlarmaRecuperacion(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val disparo = SystemClock.elapsedRealtime() + RETARDO_ALARMA_RECUPERACION_MS
        val pi = crearPendingIntentRecuperacion(context)
        try {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, disparo, pi)
        } catch (_: Exception) {
        }
    }

    private fun crearPendingIntentRecuperacion(context: Context): PendingIntent {
        val intent = Intent(context, ReceptorRecuperacionCliente::class.java).apply {
            action = ACCION_RECUPERAR_CLIENTE
        }
        return PendingIntent.getBroadcast(
            context,
            REQ_ALARMA_RECUPERACION,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun resolverIntentInicioAutoFabricante(context: Context): Intent? {
        val pm = context.packageManager
        for ((pkg, cls) in INTENT_OEM_INICIO_AUTO) {
            val intent = Intent().apply {
                component = ComponentName(pkg, cls)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val resuelto = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                }
            } catch (_: Exception) {
                null
            }
            if (resuelto != null && resuelto.activityInfo?.exported != false) {
                return intent
            }
        }
        return null
    }

    private val INTENT_OEM_INICIO_AUTO = listOf(
        // Xiaomi / Redmi / POCO (MIUI & HyperOS)
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        // Huawei / Honor (EMUI & MagicOS)
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        // Oppo / Realme / OnePlus (ColorOS & OxygenOS)
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.StartupAppListActivity",
        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
        "com.oneplus.security" to "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
        // Vivo / iQOO (FuntouchOS & OriginOS)
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        // Samsung (Device Care / Batería)
        "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity",
        "com.samsung.android.sm_cn" to "com.samsung.android.sm.ui.ram.AutoRunActivity",
        // Asus
        "com.asus.mobilemanager" to "com.asus.mobilemanager.autostart.AutoStartActivity"
    )
}
