package suricata.family.app.red

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import suricata.family.app.AvisosUi
import suricata.family.app.R
import suricata.family.app.datos.AvatarMiembro
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.DialogoEditorAvatar
import suricata.family.app.datos.DispositivoConfianza
import suricata.family.app.datos.GestorIdioma
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.RolRemoto
import suricata.family.app.datos.SesionBloqueo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Pantalla de detalle de un miembro familiar sincronizado desde Cloudflare Workers + D1.
 */
class ActividadDetalleCliente : Activity() {

    private lateinit var db: BaseDatosSync
    private lateinit var prefs: PreferenciasSeguras
    private lateinit var cliente: DispositivoConfianza

    private lateinit var imgAvatar: ImageView
    private lateinit var txtNombre: TextView
    private lateinit var txtSubtitulo: TextView
    private lateinit var progreso: ProgressBar
    private lateinit var indicadorEstado: View
    private lateinit var txtEstado: TextView
    private lateinit var txtUltimaConexion: TextView
    private lateinit var txtIp: TextView
    private lateinit var btnProbar: Button
    private lateinit var btnPersonalizarAvatar: Button
    private lateinit var btnUbicarMapa: Button
    private lateinit var btnChatPrivado: Button
    private lateinit var txtInfoHost: TextView
    private lateinit var btnEliminarHost: Button
    private lateinit var tarjetaAdminHostDetalle: View

    private var controladorFotoPendiente: DialogoEditorAvatar.ControladorFoto? = null

    private val ejecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(GestorIdioma.aplicarContexto(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Tema_Servidor)
        super.onCreate(savedInstanceState)

        db = BaseDatosSync.obtener(this)
        prefs = PreferenciasSeguras(this)
        val idCliente = intent?.getStringExtra(EXTRA_ID_CLIENTE).orEmpty()
        val encontrado = db.obtenerDispositivoPorIdRemoto(idCliente)
        if (encontrado == null) {
            Toast.makeText(this, "Miembro no encontrado.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        cliente = encontrado

        setContentView(R.layout.actividad_detalle_cliente)
        enlazarVistas()
        configurarEventos()
        recargarClienteYEstado()
    }

    override fun onResume() {
        super.onResume()
        recargarClienteYEstado()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        ejecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        SesionBloqueo.registrarActividad()
    }

    private fun enlazarVistas() {
        imgAvatar = findViewById(R.id.imgAvatarDetalleCliente)
        txtNombre = findViewById(R.id.txtNombreDetalleCliente)
        txtSubtitulo = findViewById(R.id.txtSubtituloDetalleCliente)
        progreso = findViewById(R.id.progresoDetalleCliente)
        indicadorEstado = findViewById(R.id.indicadorDetalleEstado)
        txtEstado = findViewById(R.id.txtEstadoDetalleCliente)
        txtUltimaConexion = findViewById(R.id.txtUltimaConexionDetalle)
        txtIp = findViewById(R.id.txtIpDetalleCliente)
        btnProbar = findViewById(R.id.btnProbarDetalleCliente)
        btnPersonalizarAvatar = findViewById(R.id.btnPersonalizarAvatarDetalle)
        btnUbicarMapa = findViewById(R.id.btnUbicarDetalleCliente)
        btnChatPrivado = findViewById(R.id.btnChatDetalleCliente)
        txtInfoHost = findViewById(R.id.txtInfoHostDetalle)
        btnEliminarHost = findViewById(R.id.btnEliminarHostDetalle)
        tarjetaAdminHostDetalle = findViewById(R.id.tarjetaAdminHostDetalle)

        val raiz = findViewById<View>(R.id.raizDetalleCliente)
        val cabecera = findViewById<View>(R.id.cabeceraDetalleCliente)
        val scroll = findViewById<View>(R.id.scrollDetalleCliente)
        val padTopBase = cabecera.paddingTop
        val padBottomBase = scroll.paddingBottom
        raiz.setOnApplyWindowInsetsListener { _, insets ->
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
            scroll.setPadding(scroll.paddingLeft, scroll.paddingTop, scroll.paddingRight, padBottomBase + bottom)
            insets
        }
        raiz.requestApplyInsets()
    }

    private fun configurarEventos() {
        findViewById<Button>(R.id.btnVolverDetalleCliente).setOnClickListener { finish() }

        val abrirEditorAvatar = View.OnClickListener { mostrarEditorAvatarMiembro() }
        imgAvatar.setOnClickListener(abrirEditorAvatar)
        btnPersonalizarAvatar.setOnClickListener(abrirEditorAvatar)

        btnProbar.text = getString(R.string.detalle_btn_actualizar_estado)
        btnProbar.setOnClickListener {
            btnProbar.isEnabled = false
            progreso.visibility = View.VISIBLE
            ejecutor.execute {
                val msg = try {
                    val lista = ClienteNubeSuricata.obtenerUbicacionesFamilia(applicationContext)
                    val m = lista.firstOrNull { it.idDispositivo == cliente.idDispositivo }
                    when {
                        m == null -> "El miembro ya no está en la familia."
                        m.enLinea -> "${m.nombre} está en línea."
                        else -> "${m.nombre} sin actividad reciente."
                    }
                } catch (e: Exception) {
                    e.message ?: "No se pudo consultar el servidor."
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    btnProbar.isEnabled = true
                    progreso.visibility = View.GONE
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    recargarClienteYEstado()
                }
            }
        }

        btnUbicarMapa.setOnClickListener {
            val i = Intent(this, ActividadMapaCliente::class.java).apply {
                putExtra(ActividadMapaCliente.EXTRA_ID_CLIENTE, cliente.idDispositivo)
            }
            startActivity(i)
        }

        btnChatPrivado.setOnClickListener {
            val i = Intent(this, ActividadChat::class.java).apply {
                putExtra(ActividadChat.EXTRA_CONVERSACION_ID, cliente.idDispositivo)
            }
            startActivity(i)
        }

        btnEliminarHost.setOnClickListener {
            confirmarRevocarMiembro()
        }
    }

    private fun recargarClienteYEstado() {
        db.obtenerDispositivoPorIdRemoto(cliente.idDispositivo)?.let {
            cliente = it
        }
        val cache = ClienteNubeSuricata.obtenerUltimaLecturaCache(cliente.idDispositivo)
        val conectado = cache?.enLinea ?: cliente.enLinea
        val ultimaVez = cache?.ultimaVezMs?.takeIf { it > 0L } ?: cliente.ultimaConexion
        val rolTxt = if (cliente.rolRemoto == RolRemoto.SERVIDOR) "Admin" else "Cliente"

        txtNombre.text = cliente.nombre
        txtSubtitulo.text = getString(R.string.detalle_subtitulo_rol, rolTxt)
        val pxAvatar = (42 * resources.displayMetrics.density).toInt().coerceAtLeast(64)
        imgAvatar.setImageBitmap(cliente.avatarEfectivo().generarBitmapCircular(pxAvatar, cliente.nombre))
        btnPersonalizarAvatar.text = getString(
            if (cliente.tieneAvatarLocalPersonalizado()) R.string.detalle_btn_avatar_pers else R.string.detalle_btn_avatar
        )

        indicadorEstado.setBackgroundResource(
            if (conectado) R.drawable.esfera_conectado else R.drawable.esfera_desconectado
        )
        txtEstado.text = getString(if (conectado) R.string.estado_en_linea else R.string.estado_sin_actividad_reciente)
        txtEstado.setTextColor(getColor(if (conectado) R.color.verde_ok else R.color.rojo_alerta))

        txtUltimaConexion.text = getString(R.string.conexion_ultima_vez, formatearFecha(ultimaVez))
        txtIp.text = getString(R.string.detalle_familia_e2ee, prefs.idFamilia.take(10))

        val puedeRevocar = prefs.esAdminFamiliar && cliente.rolRemoto != RolRemoto.SERVIDOR
        tarjetaAdminHostDetalle.visibility = if (puedeRevocar) View.VISIBLE else View.GONE
        txtInfoHost.text = getString(R.string.detalle_admin_aviso, cliente.nombre)
    }

    private fun confirmarRevocarMiembro() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.detalle_dialogo_expulsar_titulo))
            .setMessage(getString(R.string.detalle_dialogo_expulsar_msg, cliente.nombre))
            .setPositiveButton(getString(R.string.conexion_btn_expulsar)) { _, _ ->
                progreso.visibility = View.VISIBLE
                btnEliminarHost.isEnabled = false
                ejecutor.execute {
                    val res = try {
                        ClienteNubeSuricata.revocarMiembro(applicationContext, cliente.idDispositivo)
                        Result.success(Unit)
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        progreso.visibility = View.GONE
                        btnEliminarHost.isEnabled = true
                        res.onSuccess {
                            Toast.makeText(this, "«${cliente.nombre}» eliminado de la familia.", Toast.LENGTH_LONG).show()
                            finish()
                        }.onFailure { err ->
                            Toast.makeText(this, err.message ?: "No se pudo eliminar al miembro.", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton(getString(R.string.btn_cancelar), null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FOTO_AVATAR_MIEMBRO && resultCode == RESULT_OK) {
            SesionBloqueo.finalizarFlujoExterno()
            val uri = data?.data ?: return
            val controlador = controladorFotoPendiente ?: return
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

    private fun mostrarEditorAvatarMiembro() {
        val actual = cliente.avatarEfectivo()
        val tieneLocal = cliente.tieneAvatarLocalPersonalizado()
        DialogoEditorAvatar.mostrar(
            activity = this,
            titulo = getString(R.string.avatar_titulo_miembro, cliente.nombre),
            nombreMiembro = cliente.nombre,
            avatarInicial = actual,
            textoRestablecer = if (tieneLocal) getString(R.string.avatar_usar_suyo) else null,
            onSolicitarFotoGaleria = { controlador ->
                controladorFotoPendiente = controlador
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                }
                SesionBloqueo.iniciarFlujoExterno()
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQ_FOTO_AVATAR_MIEMBRO)
                } catch (_: Exception) {
                    SesionBloqueo.finalizarFlujoExterno()
                    Toast.makeText(this, "No se pudo abrir la galería de imágenes.", Toast.LENGTH_SHORT).show()
                }
            },
            onRestablecer = {
                db.actualizarAvatarLocalMiembro(cliente.idDispositivo, "")
                AvisosUi.notificarCambiosUi(applicationContext)
                recargarClienteYEstado()
                Toast.makeText(this, getString(R.string.avatar_restablecido), Toast.LENGTH_SHORT).show()
            },
            onGuardar = { nuevo ->
                db.actualizarAvatarLocalMiembro(cliente.idDispositivo, nuevo.toJsonString())
                AvisosUi.notificarCambiosUi(applicationContext)
                recargarClienteYEstado()
                Toast.makeText(this, getString(R.string.avatar_guardado), Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun formatearFecha(ts: Long): String {
        if (ts <= 0L) return getString(R.string.estado_nunca)
        return SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date(ts))
    }

    companion object {
        const val EXTRA_ID_CLIENTE = "id_cliente"
        private const val REQ_FOTO_AVATAR_MIEMBRO = 3001
    }
}
