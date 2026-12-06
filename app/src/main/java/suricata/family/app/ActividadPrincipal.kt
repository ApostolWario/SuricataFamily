package suricata.family.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import suricata.family.app.datos.AvatarMiembro
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.DialogoEditorAvatar
import suricata.family.app.datos.DispositivoConfianza
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.RolFamiliar
import suricata.family.app.datos.RolRemoto
import suricata.family.app.datos.SesionBloqueo
import suricata.family.app.red.ActividadChat
import suricata.family.app.red.ActividadDetalleCliente
import suricata.family.app.red.ActividadEscanerQr
import suricata.family.app.red.ClienteNubeSuricata
import suricata.family.app.red.ComprobadorActualizaciones
import suricata.family.app.red.ControladorMapaFamiliar
import suricata.family.app.red.DatosQrVinculacion
import suricata.family.app.red.DialogoWizardCloudflare
import suricata.family.app.red.InfoActualizacion
import suricata.family.app.red.ProveedorQrServidor
import suricata.family.app.red.QrVinculacion
import suricata.family.app.red.UbicacionLocal
import suricata.family.app.seguridad.ActividadBloqueoPin
import suricata.family.app.seguridad.GestorPermisosAlmacenamiento
import suricata.family.app.seguridad.GestorRespaldoServidor
import suricata.family.app.seguridad.GestorVisibilidad
import suricata.family.app.sincronizacion.GestorInicioAutomatico
import suricata.family.app.sincronizacion.NotificadorChat
import suricata.family.app.sincronizacion.ServicioInicioCliente
import suricata.family.app.widget.WidgetServidorHosts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Pantalla principal de Suricata Family (Cloudflare Workers + D1 con cifrado extremo a extremo AES-256-GCM):
 * - Pestaña 1 (Mapa): mapa interactivo en vivo con todos los miembros de la familia.
 * - Pestaña 2 (Conexión): servidor Cloudflare, crear familia (Admin), invitar QR/enlace, unirse (Cliente) y miembros.
 * - Pestaña 3 (Ajustes): rol automático, ubicación/batería/segundo plano, copia cifrada, widget, app y actividad 24 h.
 */
class ActividadPrincipal : Activity() {

    private lateinit var prefs: PreferenciasSeguras
    private lateinit var db: BaseDatosSync

    private val ejecutor = Executors.newCachedThreadPool()
    private val handler = Handler(Looper.getMainLooper())
    private var pestanaActual: Int = TAB_CLIENTES_SERVIDOR

    // Cabecera
    private lateinit var contenedorRaizApp: View
    private lateinit var raizPrincipal: View
    private lateinit var imgLogoCabecera: ImageView
    private lateinit var txtTituloCabecera: TextView
    private lateinit var txtSubtituloCabecera: TextView
    private lateinit var badgeRolCabecera: TextView

    // Paneles principales
    private lateinit var panelMapaPrincipal: View
    private lateinit var scrollPanelSecundario: View
    private lateinit var panelChat: View
    private lateinit var panelRed: View
    private lateinit var panelSeguridad: View

    // Navegación inferior
    private lateinit var barraInferiorNav: View
    private lateinit var tabClientesServidor: TextView
    private lateinit var tabChat: TextView
    private lateinit var tabRed: TextView
    private lateinit var tabSeguridad: TextView

    // Pestaña Mapa
    private lateinit var bannerPermisoUbicacionMapa: View
    private lateinit var btnConcederPermisoUbicacionMapa: Button
    private lateinit var bannerUbicacionPausadaMapa: View
    private lateinit var txtBannerUbicacionPausadaMapa: TextView
    private lateinit var btnReanudarUbicacionBannerMapa: Button
    private lateinit var btnPausarUbicacionMapaPrincipal: Button
    private lateinit var btnBurbujaMapaPrincipal: Button
    private var ultimaUbicacionActivaUi: Boolean = true
    private lateinit var mapaFamiliar: ControladorMapaFamiliar

    // Pestaña Chat
    private lateinit var avisoChatSinFamilia: View
    private lateinit var avisoChatWorker: View
    private lateinit var tarjetaChatGrupo: View
    private lateinit var txtUltimoMsgGrupo: TextView
    private lateinit var badgeNoLeidosGrupo: TextView
    private lateinit var tarjetaChatsPrivados: View
    private lateinit var txtSinChatsPrivados: TextView
    private lateinit var contenedorChatsPrivados: LinearLayout

    // Pestaña Conexión
    private lateinit var chipRedLocal: View
    private lateinit var imgRedLocal: ImageView
    private lateinit var btnPersonalizarAvatar: Button
    private lateinit var txtTituloDispositivoRed: TextView
    private lateinit var txtInfoDispositivoLocal: TextView
    private lateinit var edtNombreDispositivo: EditText
    private lateinit var btnGuardarNombreDispositivo: Button
    private lateinit var btnEditarBurbujaConexion: Button
    private lateinit var swServicioRedActivo: Switch
    private lateinit var seccionControlesServidor: View
    private lateinit var edtUrlServidorNube: EditText
    private lateinit var btnProbarServidorNube: Button
    private lateinit var btnAbrirWizardCloudflare: Button
    private lateinit var btnCrearFamiliaNube: Button
    private lateinit var cajaCodigoVinculacion: View
    private lateinit var txtCodigoVinculacion: TextView
    private lateinit var txtExpiraCodigo: TextView
    private lateinit var contenedorQrVinculacion: View
    private lateinit var imgQrVinculacion: ImageView
    private lateinit var txtAvisoQrVinculacion: TextView
    private lateinit var filaAccionesEnlaceDespliegue: View
    private lateinit var btnCopiarEnlaceDespliegue: Button
    private lateinit var btnCompartirEnlaceDespliegue: Button
    private lateinit var btnGenerarEnlaceRemoto: Button
    private lateinit var btnAbandonarFamilia: Button

    // Unirse (Cliente)
    private lateinit var tarjetaConectarServidorCliente: View
    private lateinit var btnEscanearQr: Button
    private lateinit var btnPegarEnlaceDespliegueCliente: Button

    // Miembros vinculados
    private lateinit var txtContadorConfianza: TextView
    private lateinit var txtSinConfianza: TextView
    private lateinit var contenedorConfianza: LinearLayout

    // Pestaña Ajustes
    private lateinit var txtRolActualDispositivo: TextView
    private lateinit var txtEstadoUbicacionCliente: TextView
    private lateinit var btnPermisoUbicacionFondo: Button
    private lateinit var btnAlternarUbicacionCliente: Button
    private lateinit var txtEstadoBateriaRed: TextView
    private lateinit var btnValidarBateriaRed: Button
    private lateinit var swNotificacionesChat: Switch
    private lateinit var swIniciarSistema: Switch
    private lateinit var swModoContinuoPrimerPlano: Switch
    private lateinit var txtEstadoInicioAuto: TextView
    private lateinit var btnAjustesInicioAutoFabricante: Button
    private lateinit var txtEstadoPinAcceso: TextView
    private lateinit var swProteccionPin: Switch
    private lateinit var btnCambiarPinAcceso: Button
    private lateinit var tarjetaRespaldoServidor: View
    private lateinit var btnExportarRespaldoServidor: Button
    private lateinit var btnRestaurarRespaldoServidor: Button
    private lateinit var txtEstadoWidgetServidor: TextView
    private lateinit var btnFijarWidgetServidor: Button
    private lateinit var txtVersionAppActual: TextView
    private lateinit var txtEstadoActualizacion: TextView
    private lateinit var btnComprobarActualizaciones: Button
    private lateinit var btnAbrirRepositorioGitHub: Button
    private lateinit var txtIdiomaActual: TextView
    private lateinit var btnCambiarIdioma: Button
    private lateinit var btnVerLicencia: TextView
    private lateinit var puntoEstadoServidor: View
    private lateinit var txtEstadoServidorTitulo: TextView
    private lateinit var txtEstadoServidorDetalle: TextView
    private lateinit var btnComprobarServidor: TextView

    private var ignorandoSwitches: Boolean = false
    private var ultimoCodigoQrGenerado: String = ""
    private var dialogoQrVinculacion: AlertDialog? = null
    private var txtExpiraQrPopup: TextView? = null
    private var idsMiembrosAntesInvitacion: Set<String> = emptySet()
    private var sondeandoVinculacionQr: Boolean = false
    private var contrasenaExportarRespaldoPendiente: String = ""
    private var controladorFotoAvatarPendiente: DialogoEditorAvatar.ControladorFoto? = null
    private var sondandoServidor: Boolean = false
    private var ultimaSondaServidorMs: Long = 0L
    private var ultimoEstadoServidor: Boolean? = null
    private var sincronizandoChat: Boolean = false
    private var ultimaSyncChatMs: Long = 0L

    private val receptorActualizaciones = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AvisosUi.ACCION_ACTUALIZAR_UI) {
                refrescarTodaLaInterfaz()
            }
        }
    }

    private val refrescoPeriodico = object : Runnable {
        override fun run() {
            actualizarEstadoCodigoVinculacion()
            refrescarListaConfianza()
            actualizarBadgeTabChat()
            val activaAntes = ultimaUbicacionActivaUi
            actualizarEstadoUbicacionCliente()
            if (!activaAntes && ultimaUbicacionActivaUi && ::mapaFamiliar.isInitialized) {
                mapaFamiliar.refrescarAhora()
            }
            val intervaloChat = if (pestanaActual == TAB_CHAT) 4_500L else 15_000L
            if (prefs.tieneFamiliaConfigurada() && System.currentTimeMillis() - ultimaSyncChatMs >= intervaloChat) {
                sincronizarChatEnPrimerPlanoAsync()
            }
            handler.postDelayed(this, 1_500L)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(GestorIdioma.aplicarContexto(newBase))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(ESTADO_PESTANA_ACTUAL, pestanaActual)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = PreferenciasSeguras(this)
        db = BaseDatosSync.obtener(this)

        setTheme(R.style.Tema_Servidor)
        super.onCreate(savedInstanceState)

        capturarDeepLinkDespliegue(intent)

        setContentView(R.layout.actividad_principal)
        enlazarVistas()
        aplicarEstilosIniciales()
        aplicarWindowInsets()
        configurarEventos()
        cargarValoresIniciales()

        if (prefs.iniciarConSistema && prefs.servicioActivo && prefs.tieneFamiliaConfigurada()) {
            GestorInicioAutomatico.asegurarClienteActivo(
                this,
                "ActividadPrincipal",
                forzarServicioPrimerPlano = true
            )
        }

        val tabGuardada = savedInstanceState?.getInt(ESTADO_PESTANA_ACTUAL, -1) ?: -1
        val tabSolicitada = intent?.getIntExtra(EXTRA_TAB_INICIAL, -1) ?: -1
        val tabsValidas = listOf(TAB_CLIENTES_SERVIDOR, TAB_CHAT, TAB_RED, TAB_SEGURIDAD)
        val tabInicial = when {
            tabSolicitada in tabsValidas -> tabSolicitada
            tabGuardada in tabsValidas -> tabGuardada
            else -> TAB_CLIENTES_SERVIDOR
        }
        seleccionarPestana(tabInicial)
        refrescarTodaLaInterfaz()
        consumirUriDesplieguePendienteSiExiste()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        capturarDeepLinkDespliegue(intent)
        val tabSolicitada = intent?.getIntExtra(EXTRA_TAB_INICIAL, -1) ?: -1
        if (tabSolicitada in listOf(TAB_CLIENTES_SERVIDOR, TAB_CHAT, TAB_RED, TAB_SEGURIDAD)) {
            seleccionarPestana(tabSolicitada)
        }
        consumirUriDesplieguePendienteSiExiste()
    }

    override fun onStart() {
        super.onStart()
        val filtro = IntentFilter(AvisosUi.ACCION_ACTUALIZAR_UI)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receptorActualizaciones, filtro, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receptorActualizaciones, filtro)
        }
    }

    override fun onStop() {
        try {
            unregisterReceiver(receptorActualizaciones)
        } catch (_: Exception) {
        }
        handler.removeCallbacks(refrescoPeriodico)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (SesionBloqueo.estaEnFlujoExterno()) {
            SesionBloqueo.finalizarFlujoExterno()
        }
        capturarDeepLinkDespliegue(intent)

        if (!prefs.servicioPrimerPlanoPersistente && ServicioInicioCliente.estaEnEjecucion()) {
            GestorInicioAutomatico.detenerSoloServicioPrimerPlano(this)
        }
        if (prefs.iniciarConSistema && prefs.servicioActivo && prefs.tieneFamiliaConfigurada()) {
            val necesitaFgs = prefs.servicioPrimerPlanoPersistente && !ServicioInicioCliente.estaEnEjecucion()
            val necesitaSilencioso = !prefs.servicioPrimerPlanoPersistente && !GestorInicioAutomatico.estaVigilanciaProgramada(this)
            if (necesitaFgs || necesitaSilencioso) {
                GestorInicioAutomatico.asegurarClienteActivo(
                    this,
                    "ActividadPrincipal",
                    forzarServicioPrimerPlano = prefs.servicioPrimerPlanoPersistente
                )
            }
        }

        refrescarTodaLaInterfaz()
        consumirUriDesplieguePendienteSiExiste()
        if (pestanaActual == TAB_CLIENTES_SERVIDOR && ::mapaFamiliar.isInitialized) {
            mapaFamiliar.activar(forzarConsulta = true)
        }
        handler.removeCallbacks(refrescoPeriodico)
        handler.post(refrescoPeriodico)
        if (dialogoQrVinculacion?.isShowing == true) {
            handler.removeCallbacks(tareaSondeoVinculacionQr)
            handler.post(tareaSondeoVinculacionQr)
        }
    }

    override fun onPause() {
        handler.removeCallbacks(tareaSondeoVinculacionQr)
        if (::mapaFamiliar.isInitialized) {
            mapaFamiliar.pausar()
        }
        super.onPause()
    }

    override fun onDestroy() {
        dialogoQrVinculacion?.dismiss()
        dialogoQrVinculacion = null
        txtExpiraQrPopup = null
        handler.removeCallbacksAndMessages(null)
        ejecutor.shutdownNow()
        if (::mapaFamiliar.isInitialized) {
            mapaFamiliar.destruir()
        }
        super.onDestroy()
    }

    @Deprecated("Resultado de Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) {
            if (requestCode == REQ_EXPORTAR_RESPALDO_SERVIDOR) {
                contrasenaExportarRespaldoPendiente = ""
            }
            return
        }

        when (requestCode) {
            REQ_ESCANEAR_QR -> {
                val datos = DatosQrVinculacion(
                    urlServidor = data.getStringExtra(ActividadEscanerQr.EXTRA_URL_SERVIDOR).orEmpty(),
                    idFamilia = data.getStringExtra(ActividadEscanerQr.EXTRA_ID_FAMILIA).orEmpty(),
                    codigo = data.getStringExtra(ActividadEscanerQr.EXTRA_CODIGO).orEmpty(),
                    claveFamiliaBase64 = data.getStringExtra(ActividadEscanerQr.EXTRA_CLAVE_FAMILIA).orEmpty(),
                    nombre = data.getStringExtra(ActividadEscanerQr.EXTRA_NOMBRE).orEmpty().ifBlank { "Suricata Family" }
                )
                procesarDatosInvitacion(datos)
            }
            REQ_EXPORTAR_RESPALDO_SERVIDOR -> {
                val uri = data.data ?: run {
                    contrasenaExportarRespaldoPendiente = ""
                    return
                }
                val pass = contrasenaExportarRespaldoPendiente
                contrasenaExportarRespaldoPendiente = ""
                if (pass.length >= 6) {
                    exportarRespaldoServidorEnUri(uri, pass)
                }
            }
            REQ_IMPORTAR_RESPALDO_SERVIDOR -> data.data?.let { mostrarDialogoContrasenaRestaurarServidor(it) }
            REQ_FOTO_AVATAR_PROPIO -> data.data?.let { uri ->
                val controlador = controladorFotoAvatarPendiente ?: return
                ejecutor.execute {
                    val res = try {
                        Result.success(AvatarMiembro.comprimirFotoDesdeUri(applicationContext, uri))
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        res.onSuccess { b64 ->
                            controlador.alRecibirFotoBase64(b64)
                        }.onFailure { err ->
                            Toast.makeText(this, err.message ?: "No se pudo cargar la foto.", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISO_CAMARA) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                abrirEscanerQr()
            } else {
                Toast.makeText(this, "Se necesita permiso de cámara para escanear el QR.", Toast.LENGTH_LONG).show()
            }
        } else if (requestCode == REQ_PERMISO_UBICACION) {
            val concedido = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
            if (concedido) {
                prefs.compartirUbicacionConServidor = true
                Toast.makeText(
                    this,
                    "Permiso concedido. Para actualizar con la app cerrada elige «Permitir todo el tiempo» en Ajustes.",
                    Toast.LENGTH_LONG
                ).show()
            }
            actualizarEstadoUbicacionCliente()
            if (concedido && ::mapaFamiliar.isInitialized) {
                mapaFamiliar.refrescarAhora(encuadrar = true)
            }
        }
    }

    private fun enlazarVistas() {
        contenedorRaizApp = findViewById(R.id.contenedorRaizApp)
        raizPrincipal = findViewById(R.id.raizPrincipal)
        imgLogoCabecera = findViewById(R.id.imgLogoCabecera)
        txtTituloCabecera = findViewById(R.id.txtTituloCabecera)
        txtSubtituloCabecera = findViewById(R.id.txtSubtituloCabecera)
        badgeRolCabecera = findViewById(R.id.badgeRolCabecera)

        panelMapaPrincipal = findViewById(R.id.panelMapaPrincipal)
        scrollPanelSecundario = findViewById(R.id.scrollPanelSecundario)
        panelChat = findViewById(R.id.panelChat)
        panelRed = findViewById(R.id.panelRed)
        panelSeguridad = findViewById(R.id.panelSeguridad)

        barraInferiorNav = findViewById(R.id.barraInferiorNav)
        tabClientesServidor = findViewById(R.id.tabClientesServidor)
        tabChat = findViewById(R.id.tabChat)
        tabRed = findViewById(R.id.tabRed)
        tabSeguridad = findViewById(R.id.tabSeguridad)

        bannerPermisoUbicacionMapa = findViewById(R.id.bannerPermisoUbicacionMapa)
        btnConcederPermisoUbicacionMapa = findViewById(R.id.btnConcederPermisoUbicacionMapa)
        bannerUbicacionPausadaMapa = findViewById(R.id.bannerUbicacionPausadaMapa)
        txtBannerUbicacionPausadaMapa = findViewById(R.id.txtBannerUbicacionPausadaMapa)
        btnReanudarUbicacionBannerMapa = findViewById(R.id.btnReanudarUbicacionBannerMapa)
        btnPausarUbicacionMapaPrincipal = findViewById(R.id.btnPausarUbicacionMapaPrincipal)
        btnBurbujaMapaPrincipal = findViewById(R.id.btnBurbujaMapaPrincipal)

        avisoChatSinFamilia = findViewById(R.id.avisoChatSinFamilia)
        avisoChatWorker = findViewById(R.id.avisoChatWorker)
        tarjetaChatGrupo = findViewById(R.id.tarjetaChatGrupo)
        txtUltimoMsgGrupo = findViewById(R.id.txtUltimoMsgGrupo)
        badgeNoLeidosGrupo = findViewById(R.id.badgeNoLeidosGrupo)
        tarjetaChatsPrivados = findViewById(R.id.tarjetaChatsPrivados)
        txtSinChatsPrivados = findViewById(R.id.txtSinChatsPrivados)
        contenedorChatsPrivados = findViewById(R.id.contenedorChatsPrivados)

        mapaFamiliar = ControladorMapaFamiliar(
            activity = this,
            db = db,
            prefs = prefs,
            webMapa = findViewById<WebView>(R.id.webMapaPrincipal),
            progreso = findViewById<ProgressBar>(R.id.progresoMapaPrincipal),
            txtEstadoMapa = findViewById(R.id.txtEstadoMapaPrincipal),
            btnAlternarEnVivo = findViewById(R.id.btnEnVivoMapaPrincipal),
            txtResumenMapa = findViewById(R.id.txtResumenMapaPrincipal),
            contenedorChips = findViewById(R.id.contenedorChipsMapaPrincipal),
            txtMiembroSeleccionado = findViewById(R.id.txtMiembroSeleccionadoMapa),
            txtDetalleSeleccionado = findViewById(R.id.txtDetalleSeleccionadoMapa),
            btnZoomMas = findViewById(R.id.btnZoomMasMapaPrincipal),
            btnZoomMenos = findViewById(R.id.btnZoomMenosMapaPrincipal),
            btnCentrar = findViewById(R.id.btnCentrarMapaPrincipal),
            btnRefrescar = findViewById(R.id.btnRefrescarMapaPrincipal),
            btnAbrirMaps = findViewById(R.id.btnAbrirMapsPrincipal)
        ).also { it.inicializar() }

        chipRedLocal = findViewById(R.id.chipRedLocal)
        imgRedLocal = findViewById(R.id.imgRedLocal)
        btnPersonalizarAvatar = findViewById(R.id.btnPersonalizarAvatar)
        txtTituloDispositivoRed = findViewById(R.id.txtTituloDispositivoRed)
        txtInfoDispositivoLocal = findViewById(R.id.txtInfoDispositivoLocal)
        edtNombreDispositivo = findViewById(R.id.edtNombreDispositivo)
        btnGuardarNombreDispositivo = findViewById(R.id.btnGuardarNombreDispositivo)
        btnEditarBurbujaConexion = findViewById(R.id.btnEditarBurbujaConexion)
        swServicioRedActivo = findViewById(R.id.swServicioRedActivo)
        seccionControlesServidor = findViewById(R.id.seccionControlesServidor)
        edtUrlServidorNube = findViewById(R.id.edtUrlServidorNube)
        btnProbarServidorNube = findViewById(R.id.btnProbarServidorNube)
        btnAbrirWizardCloudflare = findViewById(R.id.btnAbrirWizardCloudflare)
        btnCrearFamiliaNube = findViewById(R.id.btnCrearFamiliaNube)
        cajaCodigoVinculacion = findViewById(R.id.cajaCodigoVinculacion)
        txtCodigoVinculacion = findViewById(R.id.txtCodigoVinculacion)
        txtExpiraCodigo = findViewById(R.id.txtExpiraCodigo)
        contenedorQrVinculacion = findViewById(R.id.contenedorQrVinculacion)
        imgQrVinculacion = findViewById(R.id.imgQrVinculacion)
        txtAvisoQrVinculacion = findViewById(R.id.txtAvisoQrVinculacion)
        filaAccionesEnlaceDespliegue = findViewById(R.id.filaAccionesEnlaceDespliegue)
        btnCopiarEnlaceDespliegue = findViewById(R.id.btnCopiarEnlaceDespliegue)
        btnCompartirEnlaceDespliegue = findViewById(R.id.btnCompartirEnlaceDespliegue)
        btnGenerarEnlaceRemoto = findViewById(R.id.btnGenerarEnlaceRemoto)
        btnAbandonarFamilia = findViewById(R.id.btnAbandonarFamilia)

        tarjetaConectarServidorCliente = findViewById(R.id.tarjetaConectarServidorCliente)
        btnEscanearQr = findViewById(R.id.btnEscanearQr)
        btnPegarEnlaceDespliegueCliente = findViewById(R.id.btnPegarEnlaceDespliegueCliente)

        txtContadorConfianza = findViewById(R.id.txtContadorConfianza)
        txtSinConfianza = findViewById(R.id.txtSinConfianza)
        contenedorConfianza = findViewById(R.id.contenedorConfianza)

        txtRolActualDispositivo = findViewById(R.id.txtRolActualDispositivo)
        txtEstadoUbicacionCliente = findViewById(R.id.txtEstadoUbicacionCliente)
        btnPermisoUbicacionFondo = findViewById(R.id.btnPermisoUbicacionFondo)
        btnAlternarUbicacionCliente = findViewById(R.id.btnAlternarUbicacionCliente)
        txtEstadoBateriaRed = findViewById(R.id.txtEstadoBateriaRed)
        btnValidarBateriaRed = findViewById(R.id.btnValidarBateriaRed)
        swNotificacionesChat = findViewById(R.id.swNotificacionesChat)
        swIniciarSistema = findViewById(R.id.swIniciarSistema)
        swModoContinuoPrimerPlano = findViewById(R.id.swModoContinuoPrimerPlano)
        txtEstadoInicioAuto = findViewById(R.id.txtEstadoInicioAuto)
        btnAjustesInicioAutoFabricante = findViewById(R.id.btnAjustesInicioAutoFabricante)
        txtEstadoPinAcceso = findViewById(R.id.txtEstadoPinAcceso)
        swProteccionPin = findViewById(R.id.swProteccionPin)
        btnCambiarPinAcceso = findViewById(R.id.btnCambiarPinAcceso)
        tarjetaRespaldoServidor = findViewById(R.id.tarjetaRespaldoServidor)
        btnExportarRespaldoServidor = findViewById(R.id.btnExportarRespaldoServidor)
        btnRestaurarRespaldoServidor = findViewById(R.id.btnRestaurarRespaldoServidor)
        txtEstadoWidgetServidor = findViewById(R.id.txtEstadoWidgetServidor)
        btnFijarWidgetServidor = findViewById(R.id.btnFijarWidgetServidor)
        txtVersionAppActual = findViewById(R.id.txtVersionAppActual)
        txtEstadoActualizacion = findViewById(R.id.txtEstadoActualizacion)
        btnComprobarActualizaciones = findViewById(R.id.btnComprobarActualizaciones)
        btnAbrirRepositorioGitHub = findViewById(R.id.btnAbrirRepositorioGitHub)
        txtIdiomaActual = findViewById(R.id.txtIdiomaActual)
        btnCambiarIdioma = findViewById(R.id.btnCambiarIdioma)
        btnVerLicencia = findViewById(R.id.btnVerLicencia)
        puntoEstadoServidor = findViewById(R.id.puntoEstadoServidor)
        txtEstadoServidorTitulo = findViewById(R.id.txtEstadoServidorTitulo)
        txtEstadoServidorDetalle = findViewById(R.id.txtEstadoServidorDetalle)
        btnComprobarServidor = findViewById(R.id.btnComprobarServidor)
    }

    private fun aplicarEstilosIniciales() {
        val menta = getColor(R.color.menta_neon)
        val tinta = getColor(R.color.tinta)
        raizPrincipal.setBackgroundResource(R.drawable.fondo_pantalla_clara_servidor)
        txtTituloCabecera.text = getString(R.string.nombre_app)
        txtSubtituloCabecera.text = getString(R.string.subtitulo_app)
        tabClientesServidor.text = getString(R.string.tab_clientes)
        tabChat.text = getString(R.string.tab_chat)
        tabRed.text = getString(R.string.tab_red)
        tabSeguridad.text = getString(R.string.tab_ajustes)
        btnPersonalizarAvatar.setTextColor(tinta)
        btnGuardarNombreDispositivo.setTextColor(tinta)
        btnValidarBateriaRed.setTextColor(tinta)
        txtContadorConfianza.setTextColor(menta)
        txtRolActualDispositivo.setTextColor(menta)
        btnComprobarServidor.setTextColor(menta)
    }

    private fun aplicarWindowInsets() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(0, mask)
        }
        val cabecera = findViewById<View>(R.id.cabeceraPrincipal)
        val padTopBase = cabecera.paddingTop
        val padBottomBarraBase = barraInferiorNav.paddingBottom
        contenedorRaizApp.setOnApplyWindowInsetsListener { _, insets ->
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
            cabecera.setPadding(cabecera.paddingLeft, padTopBase + top, cabecera.paddingRight, cabecera.paddingBottom)
            barraInferiorNav.setPadding(
                barraInferiorNav.paddingLeft,
                barraInferiorNav.paddingTop,
                barraInferiorNav.paddingRight,
                padBottomBarraBase + bottom
            )
            insets
        }
        contenedorRaizApp.requestApplyInsets()
    }

    private fun configurarEventos() {
        tabClientesServidor.setOnClickListener { seleccionarPestana(TAB_CLIENTES_SERVIDOR) }
        tabChat.setOnClickListener { seleccionarPestana(TAB_CHAT) }
        tabRed.setOnClickListener { seleccionarPestana(TAB_RED) }
        tabSeguridad.setOnClickListener { seleccionarPestana(TAB_SEGURIDAD) }

        btnConcederPermisoUbicacionMapa.setOnClickListener {
            solicitarPermisoUbicacionBasico()
        }

        val abrirEditorBurbuja = View.OnClickListener { mostrarDialogoBurbujaEstado() }
        btnBurbujaMapaPrincipal.setOnClickListener(abrirEditorBurbuja)
        btnEditarBurbujaConexion.setOnClickListener(abrirEditorBurbuja)
        btnPausarUbicacionMapaPrincipal.setOnClickListener { mostrarDialogoPausaUbicacion() }
        bannerUbicacionPausadaMapa.setOnClickListener { mostrarDialogoPausaUbicacion() }
        btnReanudarUbicacionBannerMapa.setOnClickListener { reanudarEmisionUbicacion() }

        tarjetaChatGrupo.setOnClickListener {
            abrirConversacionChat("")
        }

        val abrirEditorAvatarPropio = View.OnClickListener { mostrarEditorAvatarPropio() }
        chipRedLocal.setOnClickListener(abrirEditorAvatarPropio)
        btnPersonalizarAvatar.setOnClickListener(abrirEditorAvatarPropio)

        btnGuardarNombreDispositivo.setOnClickListener {
            val nombre = edtNombreDispositivo.text.toString().trim()
            if (nombre.isEmpty()) {
                Toast.makeText(this, "Introduce un nombre válido.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.nombreDispositivoLocal = nombre
            Toast.makeText(this, "Nombre guardado: $nombre", Toast.LENGTH_SHORT).show()
            if (prefs.tieneFamiliaConfigurada()) {
                ejecutor.execute {
                    try {
                        ClienteNubeSuricata.actualizarNombreEnNube(applicationContext)
                    } catch (_: Exception) {
                    }
                }
            }
            actualizarInfoDispositivoLocal()
        }

        swServicioRedActivo.setOnCheckedChangeListener { _, isChecked ->
            if (ignorandoSwitches) return@setOnCheckedChangeListener
            prefs.servicioActivo = isChecked
            if (isChecked && prefs.iniciarConSistema && prefs.tieneFamiliaConfigurada()) {
                GestorInicioAutomatico.asegurarClienteActivo(
                    this,
                    "Servicio activado",
                    forzarServicioPrimerPlano = true
                )
            } else if (!isChecked) {
                GestorInicioAutomatico.detenerPorUsuario(this, cancelarVigilancia = true)
            }
            actualizarEstadoInicioAutomatico()
        }

        btnProbarServidorNube.setOnClickListener {
            val url = PreferenciasSeguras.normalizarUrlServidor(edtUrlServidorNube.text.toString())
            if (!QrVinculacion.esUrlValida(url)) {
                Toast.makeText(this, "Escribe una URL HTTPS válida del servidor (https://…).", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            prefs.servidorNubeUrl = url
            edtUrlServidorNube.setText(url)
            btnProbarServidorNube.isEnabled = false
            btnProbarServidorNube.text = "…"
            ejecutor.execute {
                val res = try {
                    Result.success(ClienteNubeSuricata.comprobarSaludServidor(url))
                } catch (e: Exception) {
                    Result.failure(e)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    btnProbarServidorNube.isEnabled = true
                    btnProbarServidorNube.text = getString(R.string.btn_probar)
                    res.onSuccess { ok ->
                        val msg = if (ok) "Servidor Cloudflare en línea ✓" else "El servidor respondió sin estado OK."
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }.onFailure { err ->
                        Toast.makeText(this, err.message ?: "No se pudo conectar con el servidor.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        btnAbrirWizardCloudflare.setOnClickListener {
            DialogoWizardCloudflare.mostrar(this, ejecutor) { urlDesplegada, crearFamiliaAhora ->
                prefs.servidorNubeUrl = urlDesplegada
                edtUrlServidorNube.setText(urlDesplegada)
                ultimaSondaServidorMs = 0L
                refrescarTodaLaInterfaz()
                if (crearFamiliaAhora) {
                    btnCrearFamiliaNube.performClick()
                } else {
                    Toast.makeText(this, "URL guardada: $urlDesplegada", Toast.LENGTH_LONG).show()
                }
            }
        }

        btnCrearFamiliaNube.setOnClickListener {
            val url = PreferenciasSeguras.normalizarUrlServidor(edtUrlServidorNube.text.toString())
            if (!QrVinculacion.esUrlValida(url)) {
                Toast.makeText(
                    this,
                    "Escribe primero una URL HTTPS válida de tu servidor Cloudflare Workers.",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }
            edtUrlServidorNube.setText(url)
            btnCrearFamiliaNube.isEnabled = false
            btnCrearFamiliaNube.text = getString(R.string.conexion_creando_familia)
            ejecutor.execute {
                val res = try {
                    val famId = ClienteNubeSuricata.crearFamilia(applicationContext, url)
                    Result.success(famId)
                } catch (e: Exception) {
                    Result.failure(e)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    btnCrearFamiliaNube.isEnabled = true
                    btnCrearFamiliaNube.text = getString(R.string.conexion_btn_crear_familia)
                    res.onSuccess { famId ->
                        if (prefs.iniciarConSistema) {
                            GestorInicioAutomatico.asegurarClienteActivo(this, "Familia creada", forzarServicioPrimerPlano = true)
                        }
                        Toast.makeText(this, "Familia creada ($famId). Ya puedes invitar miembros con QR.", Toast.LENGTH_LONG).show()
                        refrescarTodaLaInterfaz()
                    }.onFailure { err ->
                        Toast.makeText(this, err.message ?: "No se pudo crear la familia.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        btnGenerarEnlaceRemoto.setOnClickListener {
            btnGenerarEnlaceRemoto.isEnabled = false
            btnGenerarEnlaceRemoto.text = "Generando invitación…"
            val idsPrevios = db.listarDispositivosConfianza().map { it.idDispositivo }.toSet()
            ejecutor.execute {
                val res = try {
                    Result.success(ClienteNubeSuricata.generarInvitacion(applicationContext))
                } catch (e: Exception) {
                    Result.failure(e)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    btnGenerarEnlaceRemoto.isEnabled = true
                    btnGenerarEnlaceRemoto.text = getString(R.string.conexion_btn_invitar)
                    res.onSuccess {
                        idsMiembrosAntesInvitacion = idsPrevios
                        ultimoCodigoQrGenerado = ""
                        mostrarPopupQrVinculacion()
                        actualizarEstadoCodigoVinculacion()
                    }.onFailure { err ->
                        Toast.makeText(this, err.message ?: "No se pudo generar la invitación.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        cajaCodigoVinculacion.setOnClickListener {
            if (ClienteNubeSuricata.obtenerInvitacionVigente() != null && prefs.esAdminFamiliar) {
                mostrarPopupQrVinculacion()
            }
        }

        btnCopiarEnlaceDespliegue.setOnClickListener {
            copiarEnlaceInvitacionActual()
        }

        btnCompartirEnlaceDespliegue.setOnClickListener {
            compartirEnlaceInvitacionActual()
        }

        btnAbandonarFamilia.setOnClickListener {
            mostrarDialogoSalirFamilia()
        }

        btnEscanearQr.setOnClickListener {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                abrirEscanerQr()
            } else {
                requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_PERMISO_CAMARA)
            }
        }

        btnPegarEnlaceDespliegueCliente.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = cm?.primaryClip
            val textoClip = if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(this)?.toString()?.trim().orEmpty()
            } else {
                ""
            }
            if (textoClip.isNotEmpty() && QrVinculacion.parsearQrVinculacion(textoClip) != null) {
                procesarUriInvitacion(textoClip)
            } else {
                mostrarDialogoPegarEnlaceDespliegue(textoClip)
            }
        }

        btnAlternarUbicacionCliente.setOnClickListener {
            if (prefs.compartirUbicacionConServidor) {
                mostrarDialogoPausaUbicacion()
            } else {
                reanudarEmisionUbicacion()
            }
        }

        btnPermisoUbicacionFondo.setOnClickListener {
            if (!UbicacionLocal.tienePermisoUbicacion(this)) {
                solicitarPermisoUbicacionBasico()
            } else {
                abrirAjustesPermisoUbicacion()
            }
        }

        btnValidarBateriaRed.setOnClickListener {
            GestorPermisosAlmacenamiento.solicitarBateriaSinRestricciones(this)
        }

        swNotificacionesChat.setOnCheckedChangeListener { _, isChecked ->
            if (ignorandoSwitches) return@setOnCheckedChangeListener
            prefs.notificacionesChatActivas = isChecked
            if (isChecked) {
                solicitarPermisoNotificacionesSiHaceFalta()
            }
        }

        swIniciarSistema.setOnCheckedChangeListener { _, isChecked ->
            if (ignorandoSwitches) return@setOnCheckedChangeListener
            prefs.iniciarConSistema = isChecked
            swModoContinuoPrimerPlano.isEnabled = isChecked
            if (isChecked && prefs.servicioActivo && prefs.tieneFamiliaConfigurada()) {
                GestorInicioAutomatico.asegurarClienteActivo(
                    this,
                    "Inicio automático activado",
                    forzarServicioPrimerPlano = prefs.servicioPrimerPlanoPersistente
                )
            } else if (!isChecked) {
                GestorInicioAutomatico.detenerPorUsuario(this, cancelarVigilancia = true)
            }
            actualizarEstadoInicioAutomatico()
        }

        swModoContinuoPrimerPlano.setOnCheckedChangeListener { _, isChecked ->
            if (ignorandoSwitches) return@setOnCheckedChangeListener
            prefs.servicioPrimerPlanoPersistente = isChecked
            if (isChecked) {
                if (prefs.iniciarConSistema && prefs.servicioActivo && prefs.tieneFamiliaConfigurada()) {
                    GestorInicioAutomatico.asegurarClienteActivo(
                        this,
                        "Modo continuo activado",
                        forzarServicioPrimerPlano = true
                    )
                }
            } else {
                GestorInicioAutomatico.detenerSoloServicioPrimerPlano(this)
                if (prefs.iniciarConSistema && prefs.servicioActivo && prefs.tieneFamiliaConfigurada()) {
                    GestorInicioAutomatico.programarVigilanciaPeriodica(this)
                    GestorInicioAutomatico.programarSondeoSilencioso(this)
                }
            }
            actualizarEstadoInicioAutomatico()
        }

        btnAjustesInicioAutoFabricante.setOnClickListener {
            val abrioOem = GestorInicioAutomatico.abrirAjustesInicioAuto(this)
            val aviso = if (abrioOem) {
                "Activa «Inicio automático» para Suricata Family."
            } else {
                "En «Batería» elige «Sin restricciones» y permite actividad en segundo plano."
            }
            Toast.makeText(this, aviso, Toast.LENGTH_LONG).show()
        }

        swProteccionPin.setOnCheckedChangeListener { _, isChecked ->
            if (ignorandoSwitches) return@setOnCheckedChangeListener
            // Revertir visualmente hasta que el flujo de PIN termine con éxito
            ignorandoSwitches = true
            swProteccionPin.isChecked = prefs.tienePinActivo
            ignorandoSwitches = false

            val modoPin = if (isChecked) {
                ActividadBloqueoPin.MODO_CONFIGURAR
            } else {
                ActividadBloqueoPin.MODO_DESACTIVAR
            }
            startActivity(ActividadBloqueoPin.crearIntent(this, modoPin))
        }

        btnCambiarPinAcceso.setOnClickListener {
            startActivity(ActividadBloqueoPin.crearIntent(this, ActividadBloqueoPin.MODO_CAMBIAR))
        }

        btnExportarRespaldoServidor.setOnClickListener { mostrarDialogoExportarRespaldoServidor() }
        btnRestaurarRespaldoServidor.setOnClickListener { iniciarRestauracionRespaldoServidor() }

        btnFijarWidgetServidor.setOnClickListener {
            val ok = GestorVisibilidad.solicitarFijarWidgetServidor(this)
            if (!ok) {
                Toast.makeText(this, "Añade el widget «Familia en línea» desde el selector de widgets.", Toast.LENGTH_LONG).show()
            }
        }

        btnComprobarActualizaciones.setOnClickListener { comprobarActualizacionesAsync() }
        btnAbrirRepositorioGitHub.setOnClickListener { abrirRepositorioGitHub() }
        btnCambiarIdioma.setOnClickListener { mostrarDialogoSelectorIdioma() }
        findViewById<Button>(R.id.btnDonarUsdt).setOnClickListener { mostrarDialogoDonarUsdt() }
        btnVerLicencia.setOnClickListener { mostrarDialogoLicencia() }
        btnComprobarServidor.setOnClickListener { sondearServidor(forzar = true) }
    }

    private fun cargarValoresIniciales() {
        ignorandoSwitches = true
        try {
            edtNombreDispositivo.setText(prefs.nombreDispositivoLocal)
            edtUrlServidorNube.setText(prefs.servidorNubeUrl)
            swServicioRedActivo.isChecked = prefs.servicioActivo
            swNotificacionesChat.isChecked = prefs.notificacionesChatActivas
            swIniciarSistema.isChecked = prefs.iniciarConSistema
            swModoContinuoPrimerPlano.isChecked = prefs.servicioPrimerPlanoPersistente
            swModoContinuoPrimerPlano.isEnabled = prefs.iniciarConSistema
            val vActual = ComprobadorActualizaciones.obtenerVersionInstalada(this)
            txtVersionAppActual.text = getString(R.string.ajustes_version_instalada, vActual)
            actualizarEtiquetaIdioma()
        } finally {
            ignorandoSwitches = false
        }
    }

    private fun actualizarEtiquetaIdioma() {
        val codigo = GestorIdioma.obtenerCodigoGuardado(this)
        txtIdiomaActual.text = GestorIdioma.etiquetaNativa(codigo, getString(R.string.ajustes_idioma_sistema))
    }

    private fun mostrarDialogoSelectorIdioma() {
        val codigos = GestorIdioma.CODIGOS_SOPORTADOS
        val etiquetaSistema = getString(R.string.ajustes_idioma_sistema)
        val actual = GestorIdioma.obtenerCodigoGuardado(this)

        val vista = layoutInflater.inflate(R.layout.dialogo_selector_idioma, null)
        val contenedor = vista.findViewById<LinearLayout>(R.id.contenedorOpcionesIdioma)
        val btnCancelar = vista.findViewById<Button>(R.id.btnCancelarIdiomaDialogo)

        val dialog = AlertDialog.Builder(this)
            .setView(vista)
            .create()

        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        for ((idx, codigo) in codigos.withIndex()) {
            val seleccionado = codigo == actual
            val etiqueta = GestorIdioma.etiquetaNativa(codigo, etiquetaSistema)

            val fila = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(
                    if (seleccionado) R.drawable.fondo_pill_estado_verde else R.drawable.fondo_input
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) topMargin = dp(8)
                }
            }

            val indicador = View(this).apply {
                setBackgroundResource(
                    if (seleccionado) R.drawable.punto_pin_lleno else R.drawable.punto_pin_vacio
                )
                layoutParams = LinearLayout.LayoutParams(dp(14), dp(14))
            }

            val tvTexto = TextView(this).apply {
                text = etiqueta
                setTextColor(getColor(if (seleccionado) R.color.blanco else R.color.tinta))
                textSize = 14f
                if (seleccionado) setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { marginStart = dp(12) }
            }

            fila.addView(indicador)
            fila.addView(tvTexto)

            if (seleccionado) {
                val tvCheck = TextView(this).apply {
                    text = "✓"
                    setTextColor(getColor(R.color.menta_neon))
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                }
                fila.addView(tvCheck)
            }

            fila.setOnClickListener {
                dialog.dismiss()
                if (codigo != actual) {
                    GestorIdioma.guardarIdioma(applicationContext, codigo)
                    WidgetServidorHosts.actualizarTodos(applicationContext)
                    intent?.putExtra(EXTRA_TAB_INICIAL, pestanaActual)
                    recreate()
                }
            }
            contenedor.addView(fila)
        }

        btnCancelar.setOnClickListener { dialog.dismiss() }
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun seleccionarPestana(tab: Int) {
        pestanaActual = tab
        val enMapa = tab == TAB_CLIENTES_SERVIDOR
        val enChat = tab == TAB_CHAT
        val enConexion = tab == TAB_RED
        val enAjustes = tab == TAB_SEGURIDAD

        panelMapaPrincipal.visibility = if (enMapa) View.VISIBLE else View.GONE
        scrollPanelSecundario.visibility = if (enChat || enConexion || enAjustes) View.VISIBLE else View.GONE
        panelChat.visibility = if (enChat) View.VISIBLE else View.GONE
        panelRed.visibility = if (enConexion) View.VISIBLE else View.GONE
        panelSeguridad.visibility = if (enAjustes) View.VISIBLE else View.GONE

        val colorActivo = getColor(R.color.blanco)
        val colorInactivo = getColor(R.color.tinta_suave)
        val bgActiva = R.drawable.fondo_tab_activa_servidor

        fun estilizar(tv: TextView, activa: Boolean) {
            tv.setBackgroundResource(if (activa) bgActiva else R.drawable.fondo_tab_inactiva)
            tv.setTextColor(if (activa) colorActivo else colorInactivo)
            tv.setTypeface(null, if (activa) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }

        aplicarVisibilidadPorRol()
        actualizarPermisosYBateria()

        if (::mapaFamiliar.isInitialized) {
            if (enMapa) mapaFamiliar.activar(forzarConsulta = true) else mapaFamiliar.pausar()
        }

        estilizar(tabClientesServidor, enMapa)
        estilizar(tabChat, enChat)
        estilizar(tabRed, enConexion)
        estilizar(tabSeguridad, enAjustes)

        if (enChat) {
            solicitarPermisoNotificacionesSiHaceFalta()
            refrescarListaChats()
            sincronizarChatEnPrimerPlanoAsync()
        }
        if (enAjustes) sondearServidor(forzar = false)
    }

    private fun aplicarVisibilidadPorRol() {
        val tieneFamilia = prefs.tieneFamiliaConfigurada()
        val esAdmin = prefs.esAdminFamiliar
        val esCliente = prefs.esClienteFamiliar

        if (!tieneFamilia) {
            seccionControlesServidor.visibility = View.VISIBLE
            btnAbrirWizardCloudflare.visibility = View.VISIBLE
            btnCrearFamiliaNube.visibility = View.VISIBLE
            btnGenerarEnlaceRemoto.visibility = View.GONE
            cajaCodigoVinculacion.visibility = View.GONE
            btnAbandonarFamilia.visibility = View.GONE
            tarjetaConectarServidorCliente.visibility = View.VISIBLE
            edtUrlServidorNube.isEnabled = true
        } else if (esAdmin) {
            seccionControlesServidor.visibility = View.VISIBLE
            btnAbrirWizardCloudflare.visibility = View.GONE
            btnCrearFamiliaNube.visibility = View.GONE
            btnGenerarEnlaceRemoto.visibility = View.VISIBLE
            btnAbandonarFamilia.visibility = View.VISIBLE
            tarjetaConectarServidorCliente.visibility = View.GONE
            edtUrlServidorNube.isEnabled = false
        } else {
            // Cliente bloqueado en su familia
            seccionControlesServidor.visibility = View.GONE
            cajaCodigoVinculacion.visibility = View.GONE
            btnAbandonarFamilia.visibility = View.VISIBLE
            tarjetaConectarServidorCliente.visibility = View.GONE
        }

        tarjetaRespaldoServidor.visibility = if (esCliente) View.GONE else View.VISIBLE
    }

    private fun refrescarTodaLaInterfaz() {
        aplicarVisibilidadPorRol()
        actualizarPermisosYBateria()
        actualizarInfoDispositivoLocal()
        refrescarListaConfianza()
        refrescarListaChats()
        actualizarBadgeTabChat()
        if (::mapaFamiliar.isInitialized) {
            mapaFamiliar.refrescarAvataresLocales()
        }
        actualizarEstadoCodigoVinculacion()
        txtEstadoWidgetServidor.text =
            getString(R.string.ajustes_widget_activos, GestorVisibilidad.cantidadWidgetsServidorColocados(this))
        actualizarEtiquetaIdioma()
        if (pestanaActual == TAB_SEGURIDAD) sondearServidor(forzar = false)
    }

    // --- Estado del servidor (sonda real contra /api/health) ---

    private fun sondearServidor(forzar: Boolean) {
        if (!::btnComprobarServidor.isInitialized || sondandoServidor) return
        if (!forzar && System.currentTimeMillis() - ultimaSondaServidorMs < INTERVALO_SONDA_SERVIDOR_MS) return

        val url = prefs.servidorNubeUrl.trim()
        if (url.isBlank()) {
            txtEstadoServidorTitulo.text = getString(R.string.servidor_sin_configurar)
            txtEstadoServidorDetalle.text = getString(R.string.servidor_sin_configurar_det)
            puntoEstadoServidor.backgroundTintList = ColorStateList.valueOf(getColor(R.color.tinta_suave))
            return
        }

        sondandoServidor = true
        ultimaSondaServidorMs = System.currentTimeMillis()
        puntoEstadoServidor.backgroundTintList = ColorStateList.valueOf(getColor(R.color.melocoton_acento))
        txtEstadoServidorTitulo.text = getString(R.string.servidor_comprobando)
        txtEstadoServidorDetalle.text = getString(R.string.servidor_consultando, url)
        btnComprobarServidor.text = "…"

        ejecutor.execute {
            val estado = try {
                ClienteNubeSuricata.sensarServidor(url)
            } catch (e: Exception) {
                ClienteNubeSuricata.EstadoServidor(false, mensaje = e.message ?: "error")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                sondandoServidor = false
                ultimaSondaServidorMs = System.currentTimeMillis()
                btnComprobarServidor.text = getString(R.string.btn_comprobar)
                aplicarEstadoServidor(estado)
            }
        }
    }

    private fun aplicarEstadoServidor(estado: ClienteNubeSuricata.EstadoServidor) {
        val anterior = ultimoEstadoServidor
        ultimoEstadoServidor = estado.ok
        val hora = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

        puntoEstadoServidor.backgroundTintList = ColorStateList.valueOf(
            getColor(if (estado.ok) R.color.verde_ok else R.color.rojo_alerta)
        )
        txtEstadoServidorTitulo.text = if (estado.ok) {
            getString(R.string.servidor_en_linea)
        } else {
            getString(R.string.servidor_no_disponible) + if (estado.mensaje.isNotBlank()) " · ${estado.mensaje}" else ""
        }
        txtEstadoServidorDetalle.text = if (estado.ok) {
            val partes = mutableListOf<String>()
            if (estado.latenciaMs >= 0L) partes += "${estado.latenciaMs} ms"
            if (estado.version.isNotBlank()) partes += "Worker v${estado.version}"
            val desfaseSeg = estado.desfaseRelojMs / 1000L
            partes += if (Math.abs(desfaseSeg) <= 5L) {
                getString(R.string.servidor_reloj_ok)
            } else {
                val signo = if (desfaseSeg > 0) "+" else ""
                getString(R.string.servidor_reloj_desfase, "$signo$desfaseSeg")
            }
            partes.joinToString(" · ") + " · " + getString(R.string.servidor_comprobado_hora, hora)
        } else {
            getString(R.string.servidor_error_detalle, hora)
        }

        if (anterior != null && anterior != estado.ok) {
            db.registrarEvento(
                "SERVIDOR",
                if (estado.ok) {
                    "El servidor Cloudflare vuelve a responder (${estado.latenciaMs} ms)."
                } else {
                    "El servidor Cloudflare no responde: ${estado.mensaje}."
                }
            )
        }
    }

    private fun actualizarInfoDispositivoLocal() {
        val etiquetaCorta = when {
            prefs.esAdminFamiliar -> getString(R.string.badge_admin)
            prefs.esClienteFamiliar -> getString(R.string.badge_cliente)
            else -> getString(R.string.badge_sin_familia)
        }
        badgeRolCabecera.text = etiquetaCorta
        txtRolActualDispositivo.text = when {
            prefs.esAdminFamiliar -> getString(R.string.ajustes_rol_admin, prefs.idFamilia.take(10))
            prefs.esClienteFamiliar -> getString(R.string.ajustes_rol_cliente, prefs.idFamilia.take(10))
            else -> getString(R.string.ajustes_rol_auto)
        }
        txtInfoDispositivoLocal.text = if (prefs.tieneFamiliaConfigurada()) {
            getString(R.string.conexion_familia_activa, prefs.idFamilia)
        } else {
            getString(R.string.conexion_sin_familia_detalle)
        }
        if (edtUrlServidorNube.text.isNullOrBlank() && prefs.servidorNubeUrl.isNotBlank()) {
            edtUrlServidorNube.setText(prefs.servidorNubeUrl)
        }
        val pxAvatar = (48 * resources.displayMetrics.density).toInt().coerceAtLeast(64)
        imgRedLocal.setImageBitmap(
            prefs.avatarLocalEfectivo().generarBitmapCircular(pxAvatar, prefs.nombreDispositivoLocal)
        )
        val burbujaActual = prefs.mensajeBurbujaLocal
        btnEditarBurbujaConexion.text = if (burbujaActual.isNotBlank()) {
            "💬 $burbujaActual"
        } else {
            getString(R.string.burbuja_btn_anadir)
        }
    }

    // --- Burbuja de estado sobre el pin (máx. 60 caracteres) ---

    private fun mostrarDialogoBurbujaEstado() {
        val maxLen = PreferenciasSeguras.MAX_CARACTERES_BURBUJA
        val actual = prefs.mensajeBurbujaLocal

        val vista = layoutInflater.inflate(R.layout.dialogo_burbuja_pin, null)
        val contenedorPreview = vista.findViewById<View>(R.id.contenedorPreviewBurbuja)
        val txtPreview = vista.findViewById<TextView>(R.id.txtPreviewBurbujaDialogo)
        val edt = vista.findViewById<EditText>(R.id.edtBurbujaDialogo)
        val contador = vista.findViewById<TextView>(R.id.txtContadorBurbujaDialogo)
        val btnBorrar = vista.findViewById<Button>(R.id.btnBorrarBurbujaDialogo)
        val btnCancelar = vista.findViewById<Button>(R.id.btnCancelarBurbujaDialogo)
        val btnGuardar = vista.findViewById<Button>(R.id.btnGuardarBurbujaDialogo)

        edt.filters = arrayOf(InputFilter.LengthFilter(maxLen))
        edt.setText(actual)
        edt.setSelection(actual.length)

        fun actualizarPreviewYContador(textoActual: String) {
            val len = textoActual.length
            contador.text = "$len/$maxLen"
            contador.setTextColor(
                getColor(if (len >= maxLen - 5) R.color.melocoton_acento else R.color.menta_neon)
            )
            val limpio = textoActual.trim()
            if (limpio.isNotEmpty()) {
                txtPreview.text = limpio
                contenedorPreview.visibility = View.VISIBLE
            } else {
                contenedorPreview.visibility = View.GONE
            }
        }
        actualizarPreviewYContador(actual)

        edt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                actualizarPreviewYContador(s?.toString().orEmpty())
            }
        })

        btnBorrar.visibility = if (actual.isNotBlank()) View.VISIBLE else View.GONE

        val dialog = AlertDialog.Builder(this)
            .setView(vista)
            .create()

        btnGuardar.setOnClickListener {
            guardarBurbujaEstado(edt.text.toString())
            dialog.dismiss()
        }
        btnCancelar.setOnClickListener { dialog.dismiss() }
        btnBorrar.setOnClickListener {
            guardarBurbujaEstado("")
            dialog.dismiss()
        }

        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        dialog.show()
        edt.requestFocus()
    }

    private fun guardarBurbujaEstado(texto: String) {
        prefs.mensajeBurbujaLocal = texto
        val limpio = prefs.mensajeBurbujaLocal
        actualizarInfoDispositivoLocal()
        if (::mapaFamiliar.isInitialized) {
            mapaFamiliar.refrescarAvataresLocales()
        }
        Toast.makeText(
            this,
            getString(if (limpio.isNotEmpty()) R.string.burbuja_guardada else R.string.burbuja_borrada),
            Toast.LENGTH_SHORT
        ).show()
        if (prefs.tieneFamiliaConfigurada()) {
            ejecutor.execute {
                try {
                    ClienteNubeSuricata.actualizarNombreEnNube(applicationContext)
                } catch (_: Exception) {
                }
            }
        }
    }

    // --- Pestaña Chat (grupal familiar + privados 1-a-1 ECDH P-256) ---

    private fun abrirConversacionChat(conversacionId: String) {
        if (!prefs.tieneFamiliaConfigurada()) return
        val i = Intent(this, ActividadChat::class.java).apply {
            putExtra(ActividadChat.EXTRA_CONVERSACION_ID, conversacionId)
        }
        startActivity(i)
    }

    private fun solicitarPermisoNotificacionesSiHaceFalta() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            prefs.notificacionesChatActivas &&
            !NotificadorChat.tienePermisoNotificaciones(this)
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERMISO_NOTIF)
        }
    }

    private fun actualizarBadgeTabChat() {
        val total = db.contarNoLeidosTotales()
        val base = getString(R.string.tab_chat)
        tabChat.text = if (total > 0) "$base ($total)" else base
    }

    private fun sincronizarChatEnPrimerPlanoAsync() {
        if (sincronizandoChat || !prefs.tieneFamiliaConfigurada()) return
        sincronizandoChat = true
        ultimaSyncChatMs = System.currentTimeMillis()
        ejecutor.execute {
            val nuevos = try {
                ClienteNubeSuricata.sincronizarMensajesChat(applicationContext)
            } catch (_: Exception) {
                emptyList()
            }
            if (nuevos.isNotEmpty() && pestanaActual != TAB_CHAT) {
                NotificadorChat.notificarNuevosMensajes(applicationContext, nuevos)
            }
            runOnUiThread {
                sincronizandoChat = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                actualizarBadgeTabChat()
                if (pestanaActual == TAB_CHAT) {
                    refrescarListaChats()
                }
            }
        }
    }

    private fun refrescarListaChats() {
        val tieneFamilia = prefs.tieneFamiliaConfigurada()
        avisoChatSinFamilia.visibility = if (tieneFamilia) View.GONE else View.VISIBLE
        tarjetaChatGrupo.visibility = if (tieneFamilia) View.VISIBLE else View.GONE
        tarjetaChatsPrivados.visibility = if (tieneFamilia) View.VISIBLE else View.GONE
        avisoChatWorker.visibility = if (tieneFamilia && ClienteNubeSuricata.chatNoSoportadoEnServidor) View.VISIBLE else View.GONE
        if (!tieneFamilia) return

        val miembros = db.listarDispositivosConfianza()
        val nombresPorId = miembros.associate { it.idDispositivo to it.nombre }
        val fmtHora = SimpleDateFormat("HH:mm", Locale.getDefault())

        // Resumen del chat grupal
        val ultGrupo = db.obtenerUltimoMensajeConversacion("")
        txtUltimoMsgGrupo.text = if (ultGrupo != null) {
            val quien = if (ultGrupo.remitenteId == prefs.idDispositivoLocal) {
                getString(R.string.chat_tu_prefijo)
            } else {
                nombresPorId[ultGrupo.remitenteId] ?: ultGrupo.remitenteId.take(6)
            }
            val cuerpo = when {
                ultGrupo.texto.isNotBlank() && ultGrupo.tieneUbicacion() -> "📍 ${ultGrupo.texto}"
                ultGrupo.tieneUbicacion() -> getString(R.string.chat_ubicacion_compartida)
                else -> ultGrupo.texto
            }
            "$quien: $cuerpo · ${fmtHora.format(Date(ultGrupo.timestampMs))}"
        } else {
            getString(R.string.chat_sub_grupal)
        }
        val noLeidosGrupo = db.contarNoLeidosConversacion("")
        badgeNoLeidosGrupo.visibility = if (noLeidosGrupo > 0) View.VISIBLE else View.GONE
        if (noLeidosGrupo > 0) badgeNoLeidosGrupo.text = noLeidosGrupo.toString()

        // Lista de chats privados 1-a-1
        contenedorChatsPrivados.removeAllViews()
        txtSinChatsPrivados.visibility = if (miembros.isEmpty()) View.VISIBLE else View.GONE

        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()
        val pxAvatar = dp(40).coerceAtLeast(64)

        for (peer in miembros) {
            val conectado = ClienteNubeSuricata.estaDispositivoEnLinea(peer.idDispositivo) || peer.enLinea
            val ult = db.obtenerUltimoMensajeConversacion(peer.idDispositivo)
            val noLeidos = db.contarNoLeidosConversacion(peer.idDispositivo)

            val fila = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.fondo_input)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                setOnClickListener { abrirConversacionChat(peer.idDispositivo) }
            }

            val imgAv = ImageView(this).apply {
                setImageBitmap(peer.avatarEfectivo().generarBitmapCircular(pxAvatar, peer.nombre))
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            }

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(10)
                    marginEnd = dp(8)
                }
            }

            val filaNom = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val punto = View(this).apply {
                setBackgroundResource(if (conectado) R.drawable.esfera_conectado else R.drawable.esfera_desconectado)
                layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(6) }
            }
            val tvNom = TextView(this).apply {
                text = peer.nombre
                setTextColor(getColor(R.color.tinta))
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvEcdh = TextView(this).apply {
                text = if (peer.clavePublicaEcdh.isNotBlank()) "🔐 ECDH" else "E2EE"
                setTextColor(getColor(R.color.menta_neon))
                textSize = 10f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            filaNom.addView(punto)
            filaNom.addView(tvNom)
            filaNom.addView(tvEcdh)

            val previewTxt = if (ult != null) {
                val pref = if (ult.remitenteId == prefs.idDispositivoLocal) "${getString(R.string.chat_tu_prefijo)}: " else ""
                val cuerpo = when {
                    ult.texto.isNotBlank() && ult.tieneUbicacion() -> "📍 ${ult.texto}"
                    ult.tieneUbicacion() -> getString(R.string.chat_ubicacion_compartida)
                    else -> ult.texto
                }
                "$pref$cuerpo · ${fmtHora.format(Date(ult.timestampMs))}"
            } else if (peer.mensajeEstado.isNotBlank()) {
                "💬 ${peer.mensajeEstado}"
            } else {
                getString(R.string.chat_toca_escribir)
            }
            val tvSub = TextView(this).apply {
                text = previewTxt
                setTextColor(getColor(R.color.tinta_suave))
                textSize = 11.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) }
            }

            col.addView(filaNom)
            col.addView(tvSub)

            fila.addView(imgAv)
            fila.addView(col)

            if (noLeidos > 0) {
                val badge = TextView(this).apply {
                    text = noLeidos.toString()
                    setTextColor(getColor(R.color.menta_neon))
                    textSize = 11f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setBackgroundResource(R.drawable.fondo_pill_estado_verde)
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                }
                fila.addView(badge)
            }

            contenedorChatsPrivados.addView(fila)
        }
    }

    private fun mostrarEditorAvatarPropio() {
        val actual = prefs.avatarLocalEfectivo()
        val tienePersonalizado = prefs.avatarLocalJson.isNotBlank()
        DialogoEditorAvatar.mostrar(
            activity = this,
            titulo = getString(R.string.avatar_titulo_propio),
            nombreMiembro = prefs.nombreDispositivoLocal,
            avatarInicial = actual,
            textoRestablecer = if (tienePersonalizado) getString(R.string.btn_restablecer) else null,
            onSolicitarFotoGaleria = { controlador ->
                controladorFotoAvatarPendiente = controlador
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                }
                SesionBloqueo.iniciarFlujoExterno()
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQ_FOTO_AVATAR_PROPIO)
                } catch (_: Exception) {
                    SesionBloqueo.finalizarFlujoExterno()
                    Toast.makeText(this, "No se pudo abrir la galería de imágenes.", Toast.LENGTH_SHORT).show()
                }
            },
            onRestablecer = {
                prefs.avatarLocalJson = ""
                sincronizarAvatarPropioTrasCambio(getString(R.string.avatar_restablecido))
            },
            onGuardar = { nuevo ->
                prefs.avatarLocalJson = nuevo.toJsonString()
                sincronizarAvatarPropioTrasCambio(getString(R.string.avatar_guardado))
            }
        )
    }

    private fun sincronizarAvatarPropioTrasCambio(mensaje: String) {
        actualizarInfoDispositivoLocal()
        if (::mapaFamiliar.isInitialized) {
            mapaFamiliar.refrescarAvataresLocales()
        }
        Toast.makeText(this, mensaje, Toast.LENGTH_SHORT).show()
        if (prefs.tieneFamiliaConfigurada()) {
            ejecutor.execute {
                try {
                    ClienteNubeSuricata.actualizarNombreEnNube(applicationContext)
                } catch (_: Exception) {
                }
            }
        }
    }

    private val tareaSondeoVinculacionQr = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || dialogoQrVinculacion?.isShowing != true) return
            if (ClienteNubeSuricata.obtenerInvitacionVigente() == null || !prefs.esAdminFamiliar) {
                dialogoQrVinculacion?.dismiss()
                return
            }
            if (!sondeandoVinculacionQr) {
                sondeandoVinculacionQr = true
                ejecutor.execute {
                    val miembros = try {
                        ClienteNubeSuricata.obtenerUbicacionesFamilia(applicationContext)
                    } catch (_: Exception) {
                        null
                    }
                    runOnUiThread {
                        sondeandoVinculacionQr = false
                        if (isFinishing || isDestroyed || dialogoQrVinculacion?.isShowing != true) return@runOnUiThread
                        val nuevoMiembro = miembros?.firstOrNull {
                            it.idDispositivo != prefs.idDispositivoLocal &&
                                it.idDispositivo !in idsMiembrosAntesInvitacion
                        }
                        if (nuevoMiembro != null) {
                            ClienteNubeSuricata.limpiarInvitacionLocal()
                            ProveedorQrServidor.limpiarQrTemporal(this@ActividadPrincipal)
                            dialogoQrVinculacion?.dismiss()
                            actualizarEstadoCodigoVinculacion()
                            refrescarListaConfianza()
                            if (::mapaFamiliar.isInitialized) {
                                mapaFamiliar.refrescarAhora()
                            }
                            Toast.makeText(
                                this@ActividadPrincipal,
                                getString(R.string.qr_popup_vinculado, nuevoMiembro.nombre),
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            handler.removeCallbacks(this)
                            handler.postDelayed(this, INTERVALO_SONDEO_QR_MS)
                        }
                    }
                }
            } else {
                handler.removeCallbacks(this)
                handler.postDelayed(this, INTERVALO_SONDEO_QR_MS)
            }
        }
    }

    private fun copiarEnlaceInvitacionActual() {
        val uri = ultimoCodigoQrGenerado.trim()
        if (uri.isBlank()) {
            Toast.makeText(this, "Genera primero una invitación.", Toast.LENGTH_SHORT).show()
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("Invitación Suricata Family (1 uso)", uri))
        Toast.makeText(this, "Enlace cifrado de 1 uso copiado (válido 15 min).", Toast.LENGTH_LONG).show()
    }

    private fun compartirEnlaceInvitacionActual() {
        val uri = ultimoCodigoQrGenerado.trim()
        if (uri.isBlank()) {
            Toast.makeText(this, "Genera primero una invitación.", Toast.LENGTH_SHORT).show()
            return
        }
        val tokenCompacto = QrVinculacion.codificarTokenCompacto(uri)
        val textoCompartir = "Invitación Suricata Family (1 solo uso · 15 min):\n$uri\n\nCódigo alternativo:\n$tokenCompacto"
        val bitmapQr = QrVinculacion.generarBitmapQr(uri, 720)
        val uriPng = if (bitmapQr != null) ProveedorQrServidor.guardarQrTemporalYCrearUri(this, bitmapQr) else null
        SesionBloqueo.iniciarFlujoExterno()
        val send = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_SUBJECT, "Invitación Suricata Family (1 uso)")
            putExtra(Intent.EXTRA_TEXT, textoCompartir)
            if (uriPng != null) {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uriPng)
                clipData = ClipData.newUri(contentResolver, "QR Suricata Family", uriPng)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                type = "text/plain"
            }
        }
        try {
            startActivity(Intent.createChooser(send, "Compartir invitación (1 uso)"))
        } catch (_: Exception) {
            Toast.makeText(this, "No se encontró ninguna app para compartir.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun mostrarPopupQrVinculacion() {
        val vigente = ClienteNubeSuricata.obtenerInvitacionVigente() ?: return
        if (!prefs.esAdminFamiliar || isFinishing || isDestroyed) return

        val (inv, segs) = vigente
        val uriQr = QrVinculacion.construirUriInvitacion(
            urlServidor = prefs.servidorNubeUrl,
            idFamilia = inv.idFamilia,
            codigo = inv.codigo,
            claveFamiliaBase64 = prefs.claveFamiliaBase64,
            nombre = prefs.nombreDispositivoLocal
        )
        ultimoCodigoQrGenerado = uriQr
        val bmp = QrVinculacion.generarBitmapQr(uriQr, 680) ?: return

        dialogoQrVinculacion?.dismiss()

        val vista = LayoutInflater.from(this).inflate(R.layout.dialogo_qr_vinculacion, null)
        val txtExpira = vista.findViewById<TextView>(R.id.txtExpiraQrPopup)
        val txtCodigo = vista.findViewById<TextView>(R.id.txtCodigoQrPopup)
        val imgQr = vista.findViewById<ImageView>(R.id.imgQrPopup)
        val btnCopiar = vista.findViewById<Button>(R.id.btnCopiarQrPopup)
        val btnCompartir = vista.findViewById<Button>(R.id.btnCompartirQrPopup)
        val btnCerrar = vista.findViewById<Button>(R.id.btnCerrarQrPopup)

        txtCodigo.text = "${inv.codigo.substring(0, 3)} ${inv.codigo.substring(3)}"
        txtExpira.text = if (segs >= 60L) {
            getString(R.string.conexion_expira_min_seg, segs / 60L, segs % 60L)
        } else {
            getString(R.string.conexion_expira_seg, segs)
        }
        imgQr.setImageBitmap(bmp)

        val dialog = AlertDialog.Builder(this)
            .setView(vista)
            .setCancelable(true)
            .create()

        btnCopiar.setOnClickListener { copiarEnlaceInvitacionActual() }
        btnCompartir.setOnClickListener { compartirEnlaceInvitacionActual() }
        btnCerrar.setOnClickListener { dialog.dismiss() }

        dialog.setOnDismissListener {
            handler.removeCallbacks(tareaSondeoVinculacionQr)
            if (dialogoQrVinculacion === dialog) {
                dialogoQrVinculacion = null
                txtExpiraQrPopup = null
                if (!isFinishing && !isDestroyed) {
                    actualizarEstadoCodigoVinculacion()
                }
            }
        }

        dialogoQrVinculacion = dialog
        txtExpiraQrPopup = txtExpira
        cajaCodigoVinculacion.visibility = View.GONE
        contenedorQrVinculacion.visibility = View.GONE
        filaAccionesEnlaceDespliegue.visibility = View.GONE
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()

        handler.removeCallbacks(tareaSondeoVinculacionQr)
        handler.postDelayed(tareaSondeoVinculacionQr, INTERVALO_SONDEO_QR_MS)
    }

    private fun actualizarEstadoCodigoVinculacion() {
        val vigente = ClienteNubeSuricata.obtenerInvitacionVigente()
        if (vigente == null || !prefs.esAdminFamiliar) {
            cajaCodigoVinculacion.visibility = View.GONE
            contenedorQrVinculacion.visibility = View.GONE
            filaAccionesEnlaceDespliegue.visibility = View.GONE
            ultimoCodigoQrGenerado = ""
            ProveedorQrServidor.limpiarQrTemporal(this)
            if (dialogoQrVinculacion?.isShowing == true) {
                dialogoQrVinculacion?.dismiss()
            }
            return
        }
        val (inv, segs) = vigente
        val textoExpira = if (segs >= 60L) {
            getString(R.string.conexion_expira_min_seg, segs / 60L, segs % 60L)
        } else {
            getString(R.string.conexion_expira_seg, segs)
        }
        txtExpiraQrPopup?.text = textoExpira

        val uriQr = QrVinculacion.construirUriInvitacion(
            urlServidor = prefs.servidorNubeUrl,
            idFamilia = inv.idFamilia,
            codigo = inv.codigo,
            claveFamiliaBase64 = prefs.claveFamiliaBase64,
            nombre = prefs.nombreDispositivoLocal
        )
        ultimoCodigoQrGenerado = uriQr

        // El código QR solo se muestra en el popup; mientras está abierto, la tarjeta trasera queda oculta.
        contenedorQrVinculacion.visibility = View.GONE
        if (dialogoQrVinculacion?.isShowing == true) {
            cajaCodigoVinculacion.visibility = View.GONE
            filaAccionesEnlaceDespliegue.visibility = View.GONE
            return
        }

        // Si el usuario cerró el popup manualmente mientras sigue vigente, muestra un resumen compacto para reabrirlo.
        cajaCodigoVinculacion.visibility = View.VISIBLE
        txtCodigoVinculacion.text = "${inv.codigo.substring(0, 3)} ${inv.codigo.substring(3)}"
        txtExpiraCodigo.text = textoExpira
        txtAvisoQrVinculacion.text = getString(R.string.qr_popup_tocar_reabrir)
        filaAccionesEnlaceDespliegue.visibility = View.VISIBLE
    }

    private fun refrescarListaConfianza() {
        val todos = db.listarDispositivosConfianza()
        txtContadorConfianza.text = todos.size.toString()
        txtSinConfianza.visibility = if (todos.isEmpty()) View.VISIBLE else View.GONE
        contenedorConfianza.removeAllViews()

        val inflater = LayoutInflater.from(this)
        val menta = getColor(R.color.menta_neon)
        val tinta = getColor(R.color.tinta)
        val colorOk = getColor(R.color.verde_ok)
        val colorRojo = getColor(R.color.rojo_alerta)
        val esAdmin = prefs.esAdminFamiliar

        for (peer in todos) {
            val item = inflater.inflate(R.layout.item_dispositivo_confianza, contenedorConfianza, false)
            val conectado = ClienteNubeSuricata.estaDispositivoEnLinea(peer.idDispositivo) || peer.enLinea

            val chip = item.findViewById<View>(R.id.chipDispositivoConfianza)
            val img = item.findViewById<ImageView>(R.id.imgDispositivoConfianza)
            val indicador = item.findViewById<View>(R.id.indicadorEstadoCliente)
            val txtEstado = item.findViewById<TextView>(R.id.txtEstadoConexionCliente)
            val txtNombre = item.findViewById<TextView>(R.id.txtNombreConfianza)
            val txtRol = item.findViewById<TextView>(R.id.txtRolConfianza)
            val txtDetalle = item.findViewById<TextView>(R.id.txtDetalleConfianza)
            val txtUltimaVez = item.findViewById<TextView>(R.id.txtUltimaVezConfianza)
            val swActivo = item.findViewById<Switch>(R.id.swDispositivoActivo)
            val btnProbar = item.findViewById<Button>(R.id.btnProbarDispositivo)
            val btnRevocar = item.findViewById<Button>(R.id.btnRevocarDispositivo)

            txtNombre.text = peer.nombre
            indicador.setBackgroundResource(if (conectado) R.drawable.esfera_conectado else R.drawable.esfera_desconectado)
            txtEstado.text = getString(if (conectado) R.string.estado_en_linea else R.string.estado_sin_actividad)
            txtEstado.setTextColor(if (conectado) colorOk else colorRojo)
            txtUltimaVez.text = getString(R.string.conexion_ultima_vez, formatearUltimaConexion(peer.ultimaConexion))

            val pxAvatarPeer = (44 * resources.displayMetrics.density).toInt().coerceAtLeast(64)
            chip.background = null
            img.imageTintList = null
            img.setImageBitmap(peer.avatarEfectivo().generarBitmapCircular(pxAvatarPeer, peer.nombre))
            txtRol.setBackgroundResource(R.drawable.fondo_pill_estado_verde)
            txtRol.setTextColor(menta)
            txtRol.text = getString(
                if (peer.rolRemoto == RolRemoto.SERVIDOR) R.string.conexion_rol_admin_e2ee else R.string.conexion_rol_cliente_e2ee
            )
            txtDetalle.text = getString(R.string.conexion_detalle_miembro, peer.idDispositivo.take(8))

            swActivo.visibility = View.GONE
            btnProbar.setBackgroundResource(R.drawable.fondo_boton_secundario_verde)
            btnProbar.setTextColor(tinta)
            btnProbar.text = getString(R.string.btn_actualizar)

            val abrirDetalle = View.OnClickListener {
                val i = Intent(this, ActividadDetalleCliente::class.java).apply {
                    putExtra(ActividadDetalleCliente.EXTRA_ID_CLIENTE, peer.idDispositivo)
                }
                startActivity(i)
            }
            item.setOnClickListener(abrirDetalle)

            btnProbar.setOnClickListener {
                btnProbar.isEnabled = false
                ejecutor.execute {
                    val res = try {
                        ClienteNubeSuricata.obtenerUbicacionesFamilia(applicationContext)
                        Result.success("Estado familiar actualizado ✓")
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        btnProbar.isEnabled = true
                        Toast.makeText(
                            this,
                            res.getOrElse { it.message ?: "Error consultando servidor." },
                            Toast.LENGTH_SHORT
                        ).show()
                        refrescarTodaLaInterfaz()
                    }
                }
            }

            if (esAdmin && peer.rolRemoto != RolRemoto.SERVIDOR) {
                btnRevocar.visibility = View.VISIBLE
                btnRevocar.text = getString(R.string.conexion_btn_expulsar)
                btnRevocar.setOnClickListener { mostrarDialogoExpulsarMiembro(peer) }
            } else {
                btnRevocar.visibility = View.GONE
            }

            contenedorConfianza.addView(item)
        }
    }

    private fun mostrarDialogoExpulsarMiembro(peer: DispositivoConfianza) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.detalle_dialogo_expulsar_titulo))
            .setMessage(getString(R.string.detalle_dialogo_expulsar_msg, peer.nombre))
            .setPositiveButton(getString(R.string.conexion_btn_expulsar)) { _, _ ->
                ejecutor.execute {
                    val res = try {
                        ClienteNubeSuricata.revocarMiembro(applicationContext, peer.idDispositivo)
                        Result.success(Unit)
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        res.onSuccess {
                            WidgetServidorHosts.actualizarTodos(this)
                            refrescarTodaLaInterfaz()
                            Toast.makeText(this, "«${peer.nombre}» expulsado de la familia.", Toast.LENGTH_LONG).show()
                        }.onFailure { err ->
                            Toast.makeText(this, err.message ?: "No se pudo expulsar al miembro.", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton(getString(R.string.btn_cancelar), null)
            .show()
    }

    private fun mostrarDialogoSalirFamilia() {
        val msg = if (prefs.esAdminFamiliar) {
            "Saldrás como Admin de esta familia en este teléfono. Si no quedan miembros, la familia se eliminará del servidor."
        } else {
            "Saldrás de esta familia y dejarás de compartir y ver ubicaciones."
        }
        AlertDialog.Builder(this)
            .setTitle("Salir de la familia")
            .setMessage(msg)
            .setPositiveButton("Salir") { _, _ ->
                ejecutor.execute {
                    try {
                        ClienteNubeSuricata.revocarMiembro(applicationContext, prefs.idDispositivoLocal)
                    } catch (_: Exception) {
                        prefs.limpiarSesionFamilia()
                        db.limpiarDispositivos()
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        GestorInicioAutomatico.detenerPorUsuario(this, cancelarVigilancia = true)
                        WidgetServidorHosts.actualizarTodos(this)
                        refrescarTodaLaInterfaz()
                        Toast.makeText(this, "Has salido de la familia.", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun actualizarPermisosYBateria() {
        val bateriaOk = GestorPermisosAlmacenamiento.estaBateriaSinRestricciones(this)
        txtEstadoBateriaRed.text = getString(
            if (bateriaOk) R.string.ajustes_bateria_ok else R.string.ajustes_bateria_restringida
        )
        btnValidarBateriaRed.visibility = if (bateriaOk) View.GONE else View.VISIBLE
        actualizarEstadoInicioAutomatico()
        actualizarEstadoUbicacionCliente()
        actualizarEstadoPinAcceso()
    }

    private fun actualizarEstadoPinAcceso() {
        val activo = prefs.tienePinActivo
        ignorandoSwitches = true
        try {
            swProteccionPin.isChecked = activo
        } finally {
            ignorandoSwitches = false
        }
        txtEstadoPinAcceso.text = getString(
            if (activo) R.string.ajustes_pin_estado_activo else R.string.ajustes_pin_estado_inactivo
        )
        btnCambiarPinAcceso.visibility = if (activo) View.VISIBLE else View.GONE
    }

    private fun actualizarEstadoInicioAutomatico() {
        txtEstadoInicioAuto.text = GestorInicioAutomatico.resumenEstadoCliente(this)
        val mostrarBoton = prefs.iniciarConSistema
        btnAjustesInicioAutoFabricante.visibility = if (mostrarBoton) View.VISIBLE else View.GONE
        if (mostrarBoton) {
            val fabricante = Build.MANUFACTURER?.trim().orEmpty()
            val baseTxt = getString(R.string.ajustes_btn_inicio_fabricante)
            btnAjustesInicioAutoFabricante.text =
                if (GestorInicioAutomatico.tieneAjustesInicioAutoFabricante(this) && fabricante.isNotEmpty()) {
                    "$baseTxt ($fabricante)"
                } else {
                    baseTxt
                }
        }
    }

    private fun actualizarEstadoUbicacionCliente() {
        val activo = prefs.compartirUbicacionConServidor
        ultimaUbicacionActivaUi = activo
        val tieneUbicacion = UbicacionLocal.tienePermisoUbicacion(this)
        val tieneFondo = UbicacionLocal.tienePermisoUbicacionFondo(this)

        bannerPermisoUbicacionMapa.visibility = if (activo && !tieneUbicacion) View.VISIBLE else View.GONE

        if (!activo) {
            val textoPausa = formatearResumenPausaUbicacion()
            txtEstadoUbicacionCliente.text = textoPausa
            btnPermisoUbicacionFondo.visibility = View.GONE
            btnAlternarUbicacionCliente.text = getString(R.string.ajustes_btn_activar_ubicacion)
            btnAlternarUbicacionCliente.setBackgroundResource(R.drawable.fondo_boton_verde)
            btnAlternarUbicacionCliente.setTextColor(getColor(R.color.blanco))

            bannerUbicacionPausadaMapa.visibility = View.VISIBLE
            txtBannerUbicacionPausadaMapa.text = "⏸ $textoPausa"
            btnPausarUbicacionMapaPrincipal.text = "▶"
            btnPausarUbicacionMapaPrincipal.setBackgroundResource(R.drawable.fondo_boton_peligro)
            btnPausarUbicacionMapaPrincipal.setTextColor(getColor(R.color.rojo_alerta))
            return
        }

        bannerUbicacionPausadaMapa.visibility = View.GONE
        btnPausarUbicacionMapaPrincipal.text = "⏸"
        btnPausarUbicacionMapaPrincipal.setBackgroundResource(R.drawable.fondo_tarjeta)
        btnPausarUbicacionMapaPrincipal.setTextColor(getColor(R.color.tinta))

        btnAlternarUbicacionCliente.text = getString(R.string.pausa_ubicacion_btn_pausar)
        btnAlternarUbicacionCliente.setBackgroundResource(R.drawable.fondo_boton_peligro)
        btnAlternarUbicacionCliente.setTextColor(getColor(R.color.rojo_alerta))

        if (!tieneUbicacion) {
            txtEstadoUbicacionCliente.text = getString(R.string.ajustes_ubicacion_sin_permiso)
            btnPermisoUbicacionFondo.text = getString(R.string.btn_permitir)
            btnPermisoUbicacionFondo.visibility = View.VISIBLE
            return
        }
        if (!tieneFondo) {
            txtEstadoUbicacionCliente.text = getString(R.string.ajustes_ubicacion_activa)
            btnPermisoUbicacionFondo.text = getString(R.string.ajustes_btn_permiso_fondo)
            btnPermisoUbicacionFondo.visibility = View.VISIBLE
        } else {
            txtEstadoUbicacionCliente.text = getString(R.string.ajustes_ubicacion_activa)
            btnPermisoUbicacionFondo.visibility = View.GONE
        }
    }

    private fun formatearResumenPausaUbicacion(): String {
        val hasta = prefs.pausaUbicacionHastaMs
        val ahora = System.currentTimeMillis()
        if (hasta > ahora) {
            val restanteMin = ((hasta - ahora + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
            val tiempoRestante = if (restanteMin >= 60) {
                val horas = restanteMin / 60
                val mins = restanteMin % 60
                if (mins > 0) "${horas}h ${mins}m" else "${horas}h"
            } else {
                "${restanteMin}m"
            }
            val horaReactivacion = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(hasta))
            return getString(R.string.pausa_ubicacion_estado_hasta, horaReactivacion, tiempoRestante)
        }
        return getString(R.string.ajustes_ubicacion_pausada)
    }

    private fun mostrarDialogoPausaUbicacion() {
        val vista = layoutInflater.inflate(R.layout.dialogo_pausa_ubicacion, null)
        val cajaActiva = vista.findViewById<View>(R.id.cajaPausaActivaDialogo)
        val txtEstadoActual = vista.findViewById<TextView>(R.id.txtEstadoActualPausaUbicacion)
        val btnReanudar = vista.findViewById<Button>(R.id.btnReanudarPausaUbicacion)
        val btn15m = vista.findViewById<Button>(R.id.btnPausa15m)
        val btn30m = vista.findViewById<Button>(R.id.btnPausa30m)
        val btn1h = vista.findViewById<Button>(R.id.btnPausa1h)
        val btn6h = vista.findViewById<Button>(R.id.btnPausa6h)
        val btn8h = vista.findViewById<Button>(R.id.btnPausa8h)
        val btn24h = vista.findViewById<Button>(R.id.btnPausa24h)
        val btnIndef = vista.findViewById<Button>(R.id.btnPausaIndefinida)
        val btnCancelar = vista.findViewById<Button>(R.id.btnCancelarPausaUbicacion)

        val estaPausada = !prefs.compartirUbicacionConServidor
        if (estaPausada) {
            cajaActiva.visibility = View.VISIBLE
            txtEstadoActual.text = formatearResumenPausaUbicacion()
        } else {
            cajaActiva.visibility = View.GONE
        }

        val dialog = AlertDialog.Builder(this)
            .setView(vista)
            .create()

        fun elegirDuracion(minutos: Long, etiqueta: String) {
            val hasta = prefs.pausarUbicacionTemporalmente(minutos * 60_000L)
            GestorInicioAutomatico.programarReanudacionUbicacion(applicationContext, hasta)
            actualizarEstadoUbicacionCliente()
            if (::mapaFamiliar.isInitialized) {
                mapaFamiliar.refrescarAhora()
            }
            Toast.makeText(this, getString(R.string.pausa_ubicacion_toast_temporal, etiqueta), Toast.LENGTH_LONG).show()
            dialog.dismiss()
        }

        btn15m.setOnClickListener { elegirDuracion(15L, getString(R.string.pausa_dur_15m)) }
        btn30m.setOnClickListener { elegirDuracion(30L, getString(R.string.pausa_dur_30m)) }
        btn1h.setOnClickListener { elegirDuracion(60L, getString(R.string.pausa_dur_1h)) }
        btn6h.setOnClickListener { elegirDuracion(6L * 60L, getString(R.string.pausa_dur_6h)) }
        btn8h.setOnClickListener { elegirDuracion(8L * 60L, getString(R.string.pausa_dur_8h)) }
        btn24h.setOnClickListener { elegirDuracion(24L * 60L, getString(R.string.pausa_dur_24h)) }

        btnIndef.setOnClickListener {
            GestorInicioAutomatico.cancelarReanudacionUbicacion(applicationContext)
            prefs.compartirUbicacionConServidor = false
            actualizarEstadoUbicacionCliente()
            if (::mapaFamiliar.isInitialized) {
                mapaFamiliar.refrescarAhora()
            }
            Toast.makeText(this, getString(R.string.pausa_ubicacion_toast_indefinida), Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        btnReanudar.setOnClickListener {
            dialog.dismiss()
            reanudarEmisionUbicacion()
        }

        btnCancelar.setOnClickListener { dialog.dismiss() }
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun reanudarEmisionUbicacion() {
        GestorInicioAutomatico.cancelarReanudacionUbicacion(applicationContext)
        prefs.reanudarUbicacionAhora()
        if (!UbicacionLocal.tienePermisoUbicacion(this)) {
            solicitarPermisoUbicacionBasico()
        } else {
            Toast.makeText(this, getString(R.string.pausa_ubicacion_toast_reanudada), Toast.LENGTH_SHORT).show()
        }
        actualizarEstadoUbicacionCliente()
        if (::mapaFamiliar.isInitialized) {
            mapaFamiliar.refrescarAhora()
        }
        if (prefs.servicioActivo && prefs.tieneFamiliaConfigurada()) {
            GestorInicioAutomatico.arrancarComponentesRedEnFondo(applicationContext)
        }
    }

    private fun solicitarPermisoUbicacionBasico() {
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            REQ_PERMISO_UBICACION
        )
    }

    private fun abrirAjustesPermisoUbicacion() {
        SesionBloqueo.iniciarFlujoExterno()
        try {
            startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", packageName, null)
                }
            )
            Toast.makeText(this, "En «Permisos → Ubicación» selecciona «Permitir todo el tiempo».", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Abre Ajustes → Aplicaciones → Suricata Family → Permisos → Ubicación.", Toast.LENGTH_LONG).show()
        }
    }

    private fun abrirRepositorioGitHub() {
        SesionBloqueo.iniciarFlujoExterno()
        val enlaces = listOf(
            "https://github.com/ApostolWario/SuricataFamily",
            "https://apostolwario.github.io/SuricataFamily/"
        )
        for (enlace in enlaces) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(enlace)))
                return
            } catch (_: Exception) {
            }
        }
        Toast.makeText(this, "No hay navegador para abrir github.com/ApostolWario/SuricataFamily.", Toast.LENGTH_LONG).show()
    }

    private fun abrirEscanerQr() {
        SesionBloqueo.iniciarFlujoExterno()
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, ActividadEscanerQr::class.java), REQ_ESCANEAR_QR)
    }

    private fun capturarDeepLinkDespliegue(intentRecibido: Intent?) {
        val dataStr = intentRecibido?.dataString?.trim().orEmpty()
        if (dataStr.startsWith("suricata://join", ignoreCase = true)) {
            uriDesplieguePendiente = dataStr
            intentRecibido?.data = null
        }
    }

    private fun consumirUriDesplieguePendienteSiExiste() {
        val pendiente = uriDesplieguePendiente ?: return
        uriDesplieguePendiente = null
        seleccionarPestana(TAB_RED)
        procesarUriInvitacion(pendiente)
    }

    private fun mostrarDialogoPegarEnlaceDespliegue(valorInicial: String = "") {
        val campo = EditText(this).apply {
            hint = "suricata://join?… o SURICATA1-…"
            if (valorInicial.isNotBlank()) setText(valorInicial)
            maxLines = 4
        }
        val pad = (18 * resources.displayMetrics.density).toInt()
        val cont = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(campo)
        }
        AlertDialog.Builder(this)
            .setTitle("Pegar invitación (1 uso)")
            .setMessage("Pega el enlace suricata://join?… o el código SURICATA1-… enviado por el Admin.")
            .setView(cont)
            .setPositiveButton("Unirme") { _, _ ->
                if (!procesarUriInvitacion(campo.text.toString().trim())) {
                    Toast.makeText(this, "Invitación no válida o incompleta.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun procesarUriInvitacion(textoBruto: String): Boolean {
        val datos = QrVinculacion.parsearQrVinculacion(textoBruto) ?: return false
        procesarDatosInvitacion(datos)
        return true
    }

    private fun procesarDatosInvitacion(datos: DatosQrVinculacion) {
        if (prefs.tieneFamiliaConfigurada()) {
            Toast.makeText(this, "Sal primero de tu familia actual en Conexión para unirte a otra.", Toast.LENGTH_LONG).show()
            return
        }
        btnEscanearQr.isEnabled = false
        btnPegarEnlaceDespliegueCliente.isEnabled = false
        Toast.makeText(this, "Uniéndote a la familia de ${datos.nombre}…", Toast.LENGTH_SHORT).show()
        ejecutor.execute {
            val res = try {
                ClienteNubeSuricata.unirseAFamilia(
                    context = applicationContext,
                    urlBase = datos.urlServidor,
                    idFamilia = datos.idFamilia,
                    codigo6 = datos.codigo,
                    claveFamiliaBase64 = datos.claveFamiliaBase64
                )
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnEscanearQr.isEnabled = true
                btnPegarEnlaceDespliegueCliente.isEnabled = true
                res.onSuccess {
                    if (prefs.iniciarConSistema) {
                        GestorInicioAutomatico.asegurarClienteActivo(this, "Unido a familia", forzarServicioPrimerPlano = true)
                    }
                    Toast.makeText(this, "Te has unido a la familia con cifrado E2EE ✓", Toast.LENGTH_LONG).show()
                    refrescarTodaLaInterfaz()
                    seleccionarPestana(TAB_CLIENTES_SERVIDOR)
                }.onFailure { err ->
                    Toast.makeText(this, err.message ?: "No se pudo completar la unión.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun formatearUltimaConexion(ts: Long): String {
        if (ts <= 0L) return getString(R.string.estado_nunca)
        return SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(ts))
    }

    // --- Respaldo cifrado (.suricatabak) ---

    private fun mostrarDialogoExportarRespaldoServidor() {
        val vista = layoutInflater.inflate(R.layout.dialogo_respaldo_contrasena, null)
        val txtTitulo = vista.findViewById<TextView>(R.id.txtTituloRespaldoDialogo)
        val txtDesc = vista.findViewById<TextView>(R.id.txtDescRespaldoDialogo)
        val edt1 = vista.findViewById<EditText>(R.id.edtPass1RespaldoDialogo)
        val edt2 = vista.findViewById<EditText>(R.id.edtPass2RespaldoDialogo)
        val txtError = vista.findViewById<TextView>(R.id.txtErrorRespaldoDialogo)
        val btnCancelar = vista.findViewById<Button>(R.id.btnCancelarRespaldoDialogo)
        val btnConfirmar = vista.findViewById<Button>(R.id.btnConfirmarRespaldoDialogo)

        txtTitulo.text = "Exportar copia cifrada"
        txtDesc.text = "Elige una contraseña (mínimo 6 caracteres) para cifrar tu identidad Admin, URL del Worker y clave E2EE."
        edt1.hint = "Contraseña del respaldo"
        edt2.hint = "Confirmar contraseña"
        edt2.visibility = View.VISIBLE
        btnConfirmar.text = "Elegir ubicación"

        val dialog = AlertDialog.Builder(this)
            .setView(vista)
            .create()

        btnCancelar.setOnClickListener { dialog.dismiss() }
        btnConfirmar.setOnClickListener {
            val p1 = edt1.text.toString()
            val p2 = edt2.text.toString()
            if (p1.length < 6) {
                txtError.text = "La contraseña debe tener al menos 6 caracteres."
                txtError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (p1 != p2) {
                txtError.text = "Las contraseñas no coinciden."
                txtError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            dialog.dismiss()
            val sello = SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault()).format(Date())
            val nombre = "suricata-familia-$sello.suricatabak"
            contrasenaExportarRespaldoPendiente = p1
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_TITLE, nombre)
            }
            SesionBloqueo.iniciarFlujoExterno()
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQ_EXPORTAR_RESPALDO_SERVIDOR)
            } catch (_: Exception) {
                SesionBloqueo.finalizarFlujoExterno()
                val pass = contrasenaExportarRespaldoPendiente
                contrasenaExportarRespaldoPendiente = ""
                exportarRespaldoServidorEnCarpetaLocal(nombre, pass)
            }
        }

        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        dialog.show()
        edt1.requestFocus()
    }

    private fun exportarRespaldoServidorEnUri(uri: Uri, contrasena: String) {
        btnExportarRespaldoServidor.isEnabled = false
        ejecutor.execute {
            val res = try {
                val (bytes, resumen) = GestorRespaldoServidor.exportarBytesCifrados(applicationContext, contrasena)
                contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: throw IllegalStateException("No se pudo escribir el archivo.")
                Result.success(resumen)
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnExportarRespaldoServidor.isEnabled = true
                res.onSuccess { r ->
                    Toast.makeText(this, "Copia cifrada guardada · Familia ${r.idFamilia}.", Toast.LENGTH_LONG).show()
                }.onFailure { err ->
                    Toast.makeText(this, err.message ?: "No se pudo exportar la copia.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun exportarRespaldoServidorEnCarpetaLocal(nombreArchivo: String, contrasena: String) {
        btnExportarRespaldoServidor.isEnabled = false
        ejecutor.execute {
            val res = try {
                val (bytes, _) = GestorRespaldoServidor.exportarBytesCifrados(applicationContext, contrasena)
                val dir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: filesDir
                dir.mkdirs()
                val destino = java.io.File(dir, nombreArchivo)
                destino.writeBytes(bytes)
                Result.success("Copia cifrada guardada en ${destino.absolutePath}")
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnExportarRespaldoServidor.isEnabled = true
                res.onSuccess { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
                    .onFailure { Toast.makeText(this, it.message ?: "Error guardando copia.", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun iniciarRestauracionRespaldoServidor() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        SesionBloqueo.iniciarFlujoExterno()
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_IMPORTAR_RESPALDO_SERVIDOR)
        } catch (_: Exception) {
            SesionBloqueo.finalizarFlujoExterno()
            Toast.makeText(this, "No se encontró selector de archivos.", Toast.LENGTH_LONG).show()
        }
    }

    private fun mostrarDialogoContrasenaRestaurarServidor(uri: Uri) {
        val vista = layoutInflater.inflate(R.layout.dialogo_respaldo_contrasena, null)
        val txtTitulo = vista.findViewById<TextView>(R.id.txtTituloRespaldoDialogo)
        val txtDesc = vista.findViewById<TextView>(R.id.txtDescRespaldoDialogo)
        val edt = vista.findViewById<EditText>(R.id.edtPass1RespaldoDialogo)
        val edt2 = vista.findViewById<EditText>(R.id.edtPass2RespaldoDialogo)
        val txtError = vista.findViewById<TextView>(R.id.txtErrorRespaldoDialogo)
        val btnCancelar = vista.findViewById<Button>(R.id.btnCancelarRespaldoDialogo)
        val btnConfirmar = vista.findViewById<Button>(R.id.btnConfirmarRespaldoDialogo)

        txtTitulo.text = "Restaurar copia cifrada"
        txtDesc.text = "Introduce la contraseña con la que cifraste el archivo de respaldo."
        edt.hint = "Contraseña del respaldo"
        edt2.visibility = View.GONE
        btnConfirmar.text = "Restaurar"

        val dialog = AlertDialog.Builder(this)
            .setView(vista)
            .create()

        btnCancelar.setOnClickListener { dialog.dismiss() }
        btnConfirmar.setOnClickListener {
            val pass = edt.text.toString()
            if (pass.isEmpty()) {
                txtError.text = "Introduce la contraseña del respaldo."
                txtError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            dialog.dismiss()
            btnRestaurarRespaldoServidor.isEnabled = false
            ejecutor.execute {
                val res = try {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("No se pudo leer el archivo.")
                    Result.success(GestorRespaldoServidor.restaurarDesdeBytes(applicationContext, bytes, pass))
                } catch (e: Exception) {
                    Result.failure(e)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    btnRestaurarRespaldoServidor.isEnabled = true
                    res.onSuccess { r ->
                        cargarValoresIniciales()
                        refrescarTodaLaInterfaz()
                        Toast.makeText(this, "Familia ${r.idFamilia} restaurada correctamente.", Toast.LENGTH_LONG).show()
                    }.onFailure { err ->
                        Toast.makeText(this, err.message ?: "No se pudo restaurar.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        dialog.show()
        edt.requestFocus()
    }

    private fun mostrarDialogoDonarUsdt() {
        val vista = layoutInflater.inflate(R.layout.dialogo_donar_usdt, null)
        val imgQr = vista.findViewById<ImageView>(R.id.imgQrDonarUsdt)
        val txtDir = vista.findViewById<TextView>(R.id.txtDireccionDonarUsdt)
        val btnCerrar = vista.findViewById<Button>(R.id.btnCerrarDonarUsdt)
        val btnCopiar = vista.findViewById<Button>(R.id.btnCopiarDonarUsdt)

        txtDir.text = DIRECCION_DONACION_USDT
        QrVinculacion.generarBitmapQr(DIRECCION_DONACION_USDT, 480)?.let { bmp ->
            imgQr.setImageBitmap(bmp)
        }

        val dialog = AlertDialog.Builder(this)
            .setView(vista)
            .create()

        val copiarDireccion = {
            val clip = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clip?.setPrimaryClip(ClipData.newPlainText("USDT OKX", DIRECCION_DONACION_USDT))
            Toast.makeText(this, getString(R.string.donar_usdt_copiado), Toast.LENGTH_SHORT).show()
        }

        txtDir.setOnClickListener { copiarDireccion() }
        btnCopiar.setOnClickListener { copiarDireccion() }
        btnCerrar.setOnClickListener { dialog.dismiss() }

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun mostrarDialogoLicencia() {
        val texto = try {
            assets.open("LICENSE").bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
        } catch (_: Exception) {
            "GNU General Public License v3.0 (GPL-3.0)\n\n" +
                "Copyright (C) 2026 Eduardo Armas (@ApostolWario)\n\n" +
                "Este programa es software libre: puedes redistribuirlo y/o modificarlo bajo los términos de la Licencia Pública General de GNU versión 3."
        }
        val vista = layoutInflater.inflate(R.layout.dialogo_licencia, null)
        vista.findViewById<TextView>(R.id.txtTextoLicenciaDialogo).text = texto
        val btnGithub = vista.findViewById<Button>(R.id.btnGithubLicenciaDialogo)
        val btnCerrar = vista.findViewById<Button>(R.id.btnCerrarLicenciaDialogo)

        val dialog = AlertDialog.Builder(this)
            .setView(vista)
            .create()

        btnCerrar.setOnClickListener { dialog.dismiss() }
        btnGithub.setOnClickListener {
            dialog.dismiss()
            SesionBloqueo.iniciarFlujoExterno()
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/ApostolWario/SuricataFamily/blob/Suricata-Family/LICENSE")
                    )
                )
            } catch (_: Exception) {
                SesionBloqueo.finalizarFlujoExterno()
                Toast.makeText(this, "No se encontró un navegador.", Toast.LENGTH_SHORT).show()
            }
        }

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    // --- Actualizaciones ---

    private fun comprobarActualizacionesAsync() {
        btnComprobarActualizaciones.isEnabled = false
        txtEstadoActualizacion.text = getString(R.string.ajustes_actualizacion_consultando)
        ejecutor.execute {
            val resultado = try {
                Result.success(ComprobadorActualizaciones.comprobarActualizacion(applicationContext))
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnComprobarActualizaciones.isEnabled = true
                resultado.onSuccess { mostrarResultadoActualizacion(it) }
                    .onFailure { txtEstadoActualizacion.text = it.message ?: "Error al comprobar actualizaciones." }
            }
        }
    }

    private fun mostrarResultadoActualizacion(info: InfoActualizacion) {
        if (!info.hayActualizacion) {
            txtEstadoActualizacion.text = getString(R.string.ajustes_actualizacion_al_dia, info.versionInstalada)
            return
        }
        txtEstadoActualizacion.text = getString(R.string.ajustes_actualizacion_nueva, info.versionDisponible)
        val urlDestino = info.urlApk.ifBlank { info.urlRelease }

        val vista = layoutInflater.inflate(R.layout.dialogo_actualizacion_app, null)
        vista.findViewById<TextView>(R.id.txtTituloActualizacionDialogo).text = "Actualización disponible"
        vista.findViewById<TextView>(R.id.txtVersionActualizacionDialogo).text =
            "${info.versionInstalada} → ${info.versionDisponible}"
        vista.findViewById<TextView>(R.id.txtNotasActualizacionDialogo).text =
            info.notas.ifBlank { "Hay una nueva publicación de Suricata Family en GitHub." }
        val btnMasTarde = vista.findViewById<Button>(R.id.btnMasTardeActualizacionDialogo)
        val btnDescargar = vista.findViewById<Button>(R.id.btnDescargarActualizacionDialogo)
        btnMasTarde.text = "Más tarde"
        btnDescargar.text = "Descargar"

        val dialog = AlertDialog.Builder(this)
            .setView(vista)
            .create()

        btnMasTarde.setOnClickListener { dialog.dismiss() }
        btnDescargar.setOnClickListener {
            dialog.dismiss()
            SesionBloqueo.iniciarFlujoExterno()
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(urlDestino)))
            } catch (_: Exception) {
                SesionBloqueo.finalizarFlujoExterno()
                Toast.makeText(this, "No se pudo abrir el enlace de descarga.", Toast.LENGTH_SHORT).show()
            }
        }

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    companion object {
        @Volatile
        private var uriDesplieguePendiente: String? = null

        const val EXTRA_TAB_INICIAL = "extra_tab_inicial"
        const val TAB_CLIENTES_SERVIDOR = 1
        const val TAB_RED = 2
        const val TAB_SEGURIDAD = 3
        const val TAB_CHAT = 4

        private const val REQ_ESCANEAR_QR = 2003
        private const val REQ_PERMISO_CAMARA = 2004
        private const val REQ_EXPORTAR_RESPALDO_SERVIDOR = 2006
        private const val REQ_IMPORTAR_RESPALDO_SERVIDOR = 2007
        private const val REQ_PERMISO_UBICACION = 2008
        private const val REQ_FOTO_AVATAR_PROPIO = 2009
        private const val REQ_PERMISO_NOTIF = 2010

        /** Cada cuánto se repite la sonda del servidor mientras la pestaña Ajustes está abierta. */
        private const val ESTADO_PESTANA_ACTUAL = "estado_pestana_actual"
        private const val INTERVALO_SONDA_SERVIDOR_MS = 30_000L
        private const val INTERVALO_SONDEO_QR_MS = 3_000L
        private const val DIRECCION_DONACION_USDT = "0xc93028317777ee6060622ccda0e901ebcb9f368e"
    }
}
