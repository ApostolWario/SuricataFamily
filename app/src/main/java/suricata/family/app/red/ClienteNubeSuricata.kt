package suricata.family.app.red

import android.content.Context
import org.json.JSONObject
import suricata.family.app.AvisosUi
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.InvitacionActiva
import suricata.family.app.datos.MensajeChat
import suricata.family.app.datos.MiembroFamiliaUbicacion
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.RolFamiliar
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Cliente HTTPS de conocimiento cero (E2EE) contra Cloudflare Workers + D1.
 *
 * Toda la información sensible (nombres y coordenadas GPS) se cifra y descifra exclusivamente
 * en los teléfonos con `claveFamiliaBase64` (AES-256-GCM). El Worker nunca ve la clave ni datos en claro.
 */
object ClienteNubeSuricata {

    private const val TIMEOUT_CONEXION_MS = 12_000
    private const val TIMEOUT_LECTURA_MS = 15_000

    private val ultimaListaCache = ConcurrentHashMap<String, MiembroFamiliaUbicacion>()

    @Volatile
    private var invitacionActual: InvitacionActiva? = null

    @Volatile
    var chatNoSoportadoEnServidor: Boolean = false
        private set

    private data class PerfilDescifrado(
        val nombre: String = "",
        val avatarJson: String = "",
        val mensajeEstado: String = "",
        val clavePublicaEcdh: String = ""
    )

    class SesionRevocadaException(mensaje: String) : IllegalStateException(mensaje)
    class ChatNoDisponibleException(mensaje: String) : IllegalStateException(mensaje)

    fun obtenerInvitacionVigente(): Pair<InvitacionActiva, Long>? {
        val inv = invitacionActual ?: return null
        val restanteSeg = (inv.expiraEnMs - System.currentTimeMillis()) / 1000L
        if (restanteSeg <= 0L) {
            invitacionActual = null
            return null
        }
        return inv to restanteSeg
    }

    fun limpiarInvitacionLocal() {
        invitacionActual = null
    }

    fun estaDispositivoEnLinea(idDispositivo: String): Boolean {
        return ultimaListaCache[idDispositivo]?.enLinea == true
    }

    fun obtenerUltimaLecturaCache(idDispositivo: String): MiembroFamiliaUbicacion? {
        return ultimaListaCache[idDispositivo]
    }

    fun comprobarSaludServidor(urlBase: String): Boolean {
        val base = PreferenciasSeguras.normalizarUrlServidor(urlBase)
        require(base.isNotBlank()) { "Introduce la URL de tu Worker de Cloudflare." }
        val resp = ejecutarJson("GET", "$base/api/health", null, null)
        return resp.optBoolean("ok", false)
    }

    /** Resultado de una sonda de estado contra el Worker (`GET /api/health`). */
    data class EstadoServidor(
        val ok: Boolean,
        val latenciaMs: Long = -1L,
        val version: String = "",
        val desfaseRelojMs: Long = 0L,
        val mensaje: String = ""
    )

    /**
     * Sonda completa del servidor: tiempo de ida y vuelta a `/api/health`, versión del Worker y
     * diferencia entre su reloj y el del teléfono (un desfase grande rompe las invitaciones de 15 min
     * y la ventana de «en línea» de 3 min). Si el Worker no contesta, distingue «sin internet» de
     * «servidor caído» con el endpoint de trazas de Cloudflare.
     */
    fun sensarServidor(urlBase: String): EstadoServidor {
        val base = PreferenciasSeguras.normalizarUrlServidor(urlBase)
        if (base.isBlank()) {
            return EstadoServidor(ok = false, mensaje = "sin configurar")
        }
        val t0 = System.currentTimeMillis()
        return try {
            val resp = ejecutarJson("GET", "$base/api/health", null, null)
            val t1 = System.currentTimeMillis()
            val relojServidor = resp.optLong("serverTime", 0L)
            EstadoServidor(
                ok = resp.optBoolean("ok", false),
                latenciaMs = t1 - t0,
                version = resp.optString("version", ""),
                desfaseRelojMs = if (relojServidor > 0L) relojServidor - (t0 + t1) / 2L else 0L
            )
        } catch (e: Exception) {
            EstadoServidor(
                ok = false,
                latenciaMs = System.currentTimeMillis() - t0,
                mensaje = if (hayInternet()) "el Worker no responde" else "sin internet en el teléfono"
            )
        }
    }

    /** Comprueba la red con el endpoint de trazas de Cloudflare (público, sin autenticación). */
    fun hayInternet(): Boolean {
        return try {
            val conn = (URL("https://www.cloudflare.com/cdn-cgi/trace").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 5_000
                useCaches = false
                setRequestProperty("User-Agent", "SuricataFamily-Android/1.0")
            }
            try {
                conn.responseCode in 200..299
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            false
        }
    }

    fun crearFamilia(context: Context, urlBase: String): String {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)
        val base = PreferenciasSeguras.normalizarUrlServidor(urlBase)
        require(base.isNotBlank()) { "Introduce la URL HTTPS de tu Worker de Cloudflare." }

        val claveFamiliaB64 = CriptoWan.generarClaveCompartidaBase64()
        val claveBytes = CriptoWan.decodificarBase64(claveFamiliaB64)
        val encProfile = cifrarPerfilLocal(claveBytes, prefs)

        val cuerpo = JSONObject().apply {
            put("deviceId", prefs.idDispositivoLocal)
            put("encProfile", encProfile)
        }
        val resp = ejecutarJson("POST", "$base/api/families", cuerpo, null)
        val familyId = resp.optString("familyId", "").trim()
        val deviceToken = resp.optString("deviceToken", "").trim()
        if (familyId.isEmpty() || deviceToken.isEmpty()) {
            throw IllegalStateException("El servidor no devolvió credenciales válidas al crear la familia.")
        }

        prefs.servidorNubeUrl = base
        prefs.idFamilia = familyId
        prefs.tokenDispositivoNube = deviceToken
        prefs.claveFamiliaBase64 = claveFamiliaB64
        prefs.rolFamiliar = RolFamiliar.ADMIN
        prefs.servicioActivo = true

        ultimaListaCache.clear()
        chatNoSoportadoEnServidor = false
        db.limpiarDispositivos()
        db.limpiarMensajesChat()
        db.registrarEvento("FAMILIA", "Familia creada en Cloudflare ($familyId) como Admin.")
        AvisosUi.notificarCambiosUi(appCtx)
        return familyId
    }

    fun generarInvitacion(context: Context): InvitacionActiva {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.tieneFamiliaConfigurada()) {
            throw IllegalStateException("Crea primero una familia en Conexión.")
        }
        val base = prefs.servidorNubeUrl
        val familyId = prefs.idFamilia
        val resp = ejecutarAutenticado(
            context = appCtx,
            metodo = "POST",
            url = "$base/api/families/$familyId/invites",
            cuerpo = JSONObject()
        )
        val code = resp.optString("code", "").trim()
        val expiresAt = resp.optLong("expiresAt", System.currentTimeMillis() + 15L * 60_000L)
        if (code.length != 6) {
            throw IllegalStateException("El servidor no generó un código de invitación válido.")
        }
        val inv = InvitacionActiva(idFamilia = familyId, codigo = code, expiraEnMs = expiresAt)
        invitacionActual = inv
        BaseDatosSync.obtener(appCtx).registrarEvento("INVITACIÓN", "Código temporal generado (1 uso · 15 min).")
        return inv
    }

    fun unirseAFamilia(
        context: Context,
        urlBase: String,
        idFamilia: String,
        codigo6: String,
        claveFamiliaBase64: String
    ) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)
        val base = PreferenciasSeguras.normalizarUrlServidor(urlBase)
        val famLimpia = idFamilia.trim()
        val codLimpio = codigo6.filter { it.isDigit() }
        require(base.isNotBlank()) { "Falta la URL del servidor Cloudflare en la invitación." }
        require(famLimpia.length >= 8) { "Identificador de familia inválido." }
        require(codLimpio.length == 6) { "El código de invitación debe tener 6 dígitos." }

        val claveBytes = try {
            CriptoWan.decodificarBase64(claveFamiliaBase64.trim())
        } catch (_: Exception) {
            throw IllegalArgumentException("Clave de cifrado familiar inválida en la invitación.")
        }
        require(claveBytes.size == 32) { "La clave familiar debe ser AES-256 (32 bytes)." }

        val encProfile = cifrarPerfilLocal(claveBytes, prefs)
        val cuerpo = JSONObject().apply {
            put("inviteCode", codLimpio)
            put("deviceId", prefs.idDispositivoLocal)
            put("encProfile", encProfile)
        }
        val resp = ejecutarJson("POST", "$base/api/families/$famLimpia/join", cuerpo, null)
        val deviceToken = resp.optString("deviceToken", "").trim()
        if (deviceToken.isEmpty()) {
            throw IllegalStateException("El servidor no devolvió token de sesión.")
        }

        prefs.servidorNubeUrl = base
        prefs.idFamilia = famLimpia
        prefs.tokenDispositivoNube = deviceToken
        prefs.claveFamiliaBase64 = CriptoWan.codificarBase64(claveBytes)
        prefs.rolFamiliar = RolFamiliar.CLIENTE
        prefs.servicioActivo = true

        invitacionActual = null
        ultimaListaCache.clear()
        chatNoSoportadoEnServidor = false
        db.limpiarDispositivos()
        db.limpiarMensajesChat()
        db.registrarEvento("FAMILIA", "Unido a la familia $famLimpia como Cliente (cifrado E2EE).")

        // Publicar ubicación inicial y sincronizar lista de miembros sin bloquear si falta GPS
        try {
            if (prefs.compartirUbicacionConServidor && UbicacionLocal.tienePermisoUbicacion(appCtx)) {
                publicarUbicacionActual(appCtx, forzarSinValidarCompartir = false)
            }
        } catch (_: Exception) {
        }
        try {
            obtenerUbicacionesFamilia(appCtx)
        } catch (_: Exception) {
        }
        AvisosUi.notificarCambiosUi(appCtx)
    }

    fun publicarUbicacionActual(
        context: Context,
        forzarSinValidarCompartir: Boolean = false
    ): UbicacionRemotaCliente? {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.tieneFamiliaConfigurada()) return null
        if (!forzarSinValidarCompartir && !prefs.compartirUbicacionConServidor) return null

        val claveBytes = obtenerClaveFamiliaBytes(prefs)
        val loc = UbicacionLocal.obtenerUbicacion(
            context = appCtx,
            validarCompartirHabilitado = !forzarSinValidarCompartir
        )
        val encLocation = cifrarUbicacion(claveBytes, loc)
        val encProfile = cifrarPerfilLocal(claveBytes, prefs)

        val cuerpo = JSONObject().apply {
            put("encLocation", encLocation)
            put("encProfile", encProfile)
        }
        ejecutarAutenticado(
            context = appCtx,
            metodo = "PUT",
            url = "${prefs.servidorNubeUrl}/api/families/${prefs.idFamilia}/location",
            cuerpo = cuerpo
        )
        return loc
    }

    fun actualizarNombreEnNube(context: Context) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.tieneFamiliaConfigurada()) return
        val claveBytes = obtenerClaveFamiliaBytes(prefs)
        val locExistente = ultimaListaCache[prefs.idDispositivoLocal]?.ubicacion
        val encLoc = if (locExistente != null) cifrarUbicacion(claveBytes, locExistente) else cifrarTextoVacio(claveBytes)
        val cuerpo = JSONObject().apply {
            put("encLocation", encLoc)
            put("encProfile", cifrarPerfilLocal(claveBytes, prefs))
        }
        ejecutarAutenticado(
            context = appCtx,
            metodo = "PUT",
            url = "${prefs.servidorNubeUrl}/api/families/${prefs.idFamilia}/location",
            cuerpo = cuerpo
        )
    }

    fun obtenerUbicacionesFamilia(context: Context): List<MiembroFamiliaUbicacion> {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        if (!prefs.tieneFamiliaConfigurada()) return emptyList()

        val claveBytes = obtenerClaveFamiliaBytes(prefs)
        val resp = ejecutarAutenticado(
            context = appCtx,
            metodo = "GET",
            url = "${prefs.servidorNubeUrl}/api/families/${prefs.idFamilia}/locations",
            cuerpo = null
        )

        val rolServidor = resp.optString("role", "")
        if (rolServidor == "ADMIN" && prefs.rolFamiliar != RolFamiliar.ADMIN) {
            prefs.rolFamiliar = RolFamiliar.ADMIN
        } else if (rolServidor == "CLIENT" && prefs.rolFamiliar != RolFamiliar.CLIENTE) {
            prefs.rolFamiliar = RolFamiliar.CLIENTE
        }

        val arr = resp.optJSONArray("members")
        val resultado = mutableListOf<MiembroFamiliaUbicacion>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val deviceId = obj.optString("deviceId", "").trim()
                if (deviceId.isEmpty()) continue
                val esAdmin = obj.optString("role", "") == "ADMIN"
                val online = obj.optBoolean("online", false)
                val lastSeen = obj.optLong("lastSeen", 0L)
                val encProfile = obj.optString("encProfile", "")
                val encLocation = obj.optString("encLocation", "")

                val perfil = descifrarPerfil(claveBytes, encProfile)
                val nombre = perfil.nombre
                    .ifBlank { if (deviceId == prefs.idDispositivoLocal) prefs.nombreDispositivoLocal else "Miembro ${deviceId.take(4)}" }

                var ubicacion: UbicacionRemotaCliente? = null
                var errorLoc = ""
                if (encLocation.isNotBlank()) {
                    try {
                        ubicacion = descifrarUbicacion(claveBytes, encLocation)
                    } catch (_: Exception) {
                        errorLoc = "No se pudo descifrar ubicación"
                    }
                } else {
                    errorLoc = "Sin lectura GPS todavía"
                }

                val miembro = MiembroFamiliaUbicacion(
                    idDispositivo = deviceId,
                    nombre = nombre,
                    esAdmin = esAdmin,
                    enLinea = online,
                    ultimaVezMs = lastSeen,
                    ubicacion = ubicacion,
                    error = errorLoc,
                    avatarJson = perfil.avatarJson,
                    mensajeEstado = perfil.mensajeEstado,
                    clavePublicaEcdh = perfil.clavePublicaEcdh
                )
                resultado.add(miembro)
            }
        }

        val previosOnline = ultimaListaCache.values.count { it.enLinea }
        ultimaListaCache.clear()
        for (m in resultado) {
            ultimaListaCache[m.idDispositivo] = m
        }
        BaseDatosSync.obtener(appCtx).sincronizarMiembrosDesdeNube(resultado, prefs.idDispositivoLocal)

        val nuevosOnline = resultado.count { it.enLinea }
        if (nuevosOnline != previosOnline) {
            AvisosUi.notificarCambiosUi(appCtx)
        }
        return resultado
    }

    fun revocarMiembro(context: Context, idDispositivoObjetivo: String) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)
        if (!prefs.tieneFamiliaConfigurada()) return

        val esPropio = idDispositivoObjetivo == prefs.idDispositivoLocal
        try {
            ejecutarAutenticado(
                context = appCtx,
                metodo = "DELETE",
                url = "${prefs.servidorNubeUrl}/api/families/${prefs.idFamilia}/members/$idDispositivoObjetivo",
                cuerpo = null
            )
        } catch (e: SesionRevocadaException) {
            if (!esPropio) throw e
        }

        if (esPropio) {
            invitacionActual = null
            ultimaListaCache.clear()
            chatNoSoportadoEnServidor = false
            prefs.limpiarSesionFamilia()
            db.limpiarDispositivos()
            db.limpiarMensajesChat()
            db.registrarEvento("FAMILIA", "Has salido de la familia en este dispositivo.")
        } else {
            ultimaListaCache.remove(idDispositivoObjetivo)
            db.revocarDispositivoPorIdRemoto(idDispositivoObjetivo)
            db.registrarEvento("FAMILIA", "Miembro revocado y expulsado de la familia.")
        }
        AvisosUi.notificarCambiosUi(appCtx)
    }

    // --- Chat cifrado E2EE (grupal familiar + privado 1-a-1 con ECDH P-256) ---

    fun enviarMensajeChat(
        context: Context,
        destinatarioId: String,
        texto: String,
        latitud: Double? = null,
        longitud: Double? = null
    ): MensajeChat {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)
        if (!prefs.tieneFamiliaConfigurada()) {
            throw IllegalStateException("Sin sesión familiar activa.")
        }
        val destLimpio = destinatarioId.trim()
        val textoLimpio = texto.trim().take(1000)
        require(textoLimpio.isNotEmpty() || (latitud != null && longitud != null)) {
            "El mensaje está vacío."
        }

        val claveFamilia = obtenerClaveFamiliaBytes(prefs)
        var usarEcdh = false
        var claveCifrado = claveFamilia

        if (destLimpio.isNotEmpty()) {
            val pubDest = obtenerClavePublicaMiembro(db, destLimpio)
            if (pubDest.isNotBlank()) {
                try {
                    val (_, privLocal) = prefs.asegurarParEcdh()
                    claveCifrado = CriptoWan.derivarClaveCompartidaEcdh(privLocal, pubDest, prefs.idFamilia)
                    usarEcdh = true
                } catch (_: Exception) {
                    usarEcdh = false
                    claveCifrado = claveFamilia
                }
            }
        }

        val payloadJson = JSONObject().apply {
            put("text", textoLimpio)
            if (latitud != null && longitud != null) {
                put("lat", latitud)
                put("lon", longitud)
            }
        }.toString().toByteArray(Charsets.UTF_8)

        val encBody = CriptoWan.codificarBase64(CriptoWan.cifrarBloqueGcm(claveCifrado, payloadJson))
        val encMode = if (usarEcdh) "ECDH" else "FAMILY"

        val cuerpo = JSONObject().apply {
            put("recipientId", destLimpio)
            put("encBody", encBody)
            put("encMode", encMode)
        }

        val resp = try {
            ejecutarAutenticado(
                context = appCtx,
                metodo = "POST",
                url = "${prefs.servidorNubeUrl}/api/families/${prefs.idFamilia}/messages",
                cuerpo = cuerpo
            )
        } catch (e: ChatNoDisponibleException) {
            chatNoSoportadoEnServidor = true
            throw e
        }

        chatNoSoportadoEnServidor = false
        val msgId = resp.optString("id", "").ifBlank { CriptoWan.generarTokenHex(12) }
        val ts = resp.optLong("createdAt", System.currentTimeMillis())
        val mensaje = MensajeChat(
            id = msgId,
            conversacionId = destLimpio,
            remitenteId = prefs.idDispositivoLocal,
            destinatarioId = destLimpio,
            texto = textoLimpio,
            latitud = latitud,
            longitud = longitud,
            cifradoEcdh = usarEcdh,
            timestampMs = ts,
            leido = true
        )
        db.guardarMensajesChat(listOf(mensaje))
        return mensaje
    }

    /**
     * Descarga mensajes nuevos desde el Worker y los guarda descifrados en SQLite local.
     * Devuelve la lista de mensajes nuevos entrantes (no leídos) para disparar notificaciones locales.
     */
    fun sincronizarMensajesChat(
        context: Context,
        conversacionAbierta: String? = null
    ): List<MensajeChat> {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)
        if (!prefs.tieneFamiliaConfigurada()) return emptyList()

        val since = db.obtenerUltimoTimestampChat()
        val resp = try {
            ejecutarAutenticado(
                context = appCtx,
                metodo = "GET",
                url = "${prefs.servidorNubeUrl}/api/families/${prefs.idFamilia}/messages?since=$since&limit=150",
                cuerpo = null
            )
        } catch (_: ChatNoDisponibleException) {
            chatNoSoportadoEnServidor = true
            return emptyList()
        }

        chatNoSoportadoEnServidor = false
        val arr = resp.optJSONArray("messages") ?: return emptyList()
        if (arr.length() == 0) return emptyList()

        val claveFamilia = obtenerClaveFamiliaBytes(prefs)
        val (_, privLocal) = prefs.asegurarParEcdh()
        val idLocal = prefs.idDispositivoLocal
        val descifrados = mutableListOf<MensajeChat>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val senderId = obj.optString("senderId", "").trim()
            val recipientId = obj.optString("recipientId", "").trim()
            val encBody = obj.optString("encBody", "").trim()
            val encMode = obj.optString("encMode", "FAMILY").trim().uppercase()
            val createdAt = obj.optLong("createdAt", System.currentTimeMillis())
            if (id.isEmpty() || senderId.isEmpty() || encBody.isEmpty()) continue

            val conversacionId = when {
                recipientId.isEmpty() -> ""
                senderId == idLocal -> recipientId
                else -> senderId
            }

            val esEcdh = encMode == "ECDH" && conversacionId.isNotEmpty()
            val claveDescifrado = if (esEcdh) {
                val pubOtro = obtenerClavePublicaMiembro(db, conversacionId)
                if (pubOtro.isBlank()) {
                    null
                } else {
                    try {
                        CriptoWan.derivarClaveCompartidaEcdh(privLocal, pubOtro, prefs.idFamilia)
                    } catch (_: Exception) {
                        null
                    }
                }
            } else {
                claveFamilia
            }

            val cuerpoClaro = try {
                if (claveDescifrado == null) {
                    null
                } else {
                    val bytes = CriptoWan.descifrarBloqueGcm(claveDescifrado, CriptoWan.decodificarBase64(encBody))
                    JSONObject(String(bytes, Charsets.UTF_8))
                }
            } catch (_: Exception) {
                try {
                    val bytes = CriptoWan.descifrarBloqueGcm(claveFamilia, CriptoWan.decodificarBase64(encBody))
                    JSONObject(String(bytes, Charsets.UTF_8))
                } catch (_: Exception) {
                    null
                }
            } ?: continue

            val texto = cuerpoClaro.optString("text", "").trim()
            val lat = if (cuerpoClaro.has("lat") && !cuerpoClaro.isNull("lat")) cuerpoClaro.optDouble("lat") else null
            val lon = if (cuerpoClaro.has("lon") && !cuerpoClaro.isNull("lon")) cuerpoClaro.optDouble("lon") else null
            val yaLeido = senderId == idLocal || (conversacionAbierta != null && conversacionAbierta == conversacionId)

            descifrados.add(
                MensajeChat(
                    id = id,
                    conversacionId = conversacionId,
                    remitenteId = senderId,
                    destinatarioId = recipientId,
                    texto = texto,
                    latitud = lat,
                    longitud = lon,
                    cifradoEcdh = esEcdh,
                    timestampMs = createdAt,
                    leido = yaLeido
                )
            )
        }

        val nuevosGuardados = db.guardarMensajesChat(descifrados)
        if (nuevosGuardados.isNotEmpty()) {
            AvisosUi.notificarCambiosUi(appCtx)
        }
        return nuevosGuardados.filter { !it.leido && it.remitenteId != idLocal }
    }

    private fun obtenerClavePublicaMiembro(db: BaseDatosSync, idMiembro: String): String {
        val cache = ultimaListaCache[idMiembro]?.clavePublicaEcdh.orEmpty()
        if (cache.isNotBlank()) return cache
        return db.obtenerDispositivoPorIdRemoto(idMiembro)?.clavePublicaEcdh.orEmpty()
    }

    private fun manejarRevocacionLocal(context: Context) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)
        invitacionActual = null
        ultimaListaCache.clear()
        chatNoSoportadoEnServidor = false
        prefs.limpiarSesionFamilia()
        db.limpiarDispositivos()
        db.limpiarMensajesChat()
        db.registrarEvento("FAMILIA", "Acceso revocado por el Admin. Dispositivo desvinculado.")
        AvisosUi.notificarCambiosUi(appCtx)
    }

    private fun ejecutarAutenticado(
        context: Context,
        metodo: String,
        url: String,
        cuerpo: JSONObject?
    ): JSONObject {
        val prefs = PreferenciasSeguras(context)
        val token = prefs.tokenDispositivoNube
        if (token.isBlank()) {
            throw IllegalStateException("Sin sesión familiar activa.")
        }
        return try {
            ejecutarJson(metodo, url, cuerpo, token)
        } catch (e: SesionRevocadaException) {
            manejarRevocacionLocal(context)
            throw e
        }
    }

    private fun ejecutarJson(
        metodo: String,
        urlStr: String,
        cuerpo: JSONObject?,
        bearerToken: String?
    ): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = metodo
            connectTimeout = TIMEOUT_CONEXION_MS
            readTimeout = TIMEOUT_LECTURA_MS
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "SuricataFamily-Android/1.0")
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            if (cuerpo != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (cuerpo != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { w ->
                    w.write(cuerpo.toString())
                    w.flush()
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val texto = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }
            val json = try {
                if (texto.isNotBlank()) JSONObject(texto) else JSONObject()
            } catch (_: Exception) {
                JSONObject()
            }
            if (code == 401 || json.optString("error") == "REVOKED") {
                throw SesionRevocadaException(
                    json.optString("message").ifBlank { "Tu dispositivo fue revocado de la familia." }
                )
            }
            if (code == 404 && json.optString("error") == "NOT_FOUND" && urlStr.contains("/messages")) {
                throw ChatNoDisponibleException("Actualiza tu Cloudflare Worker a v1.1.0 para activar el chat.")
            }
            if (code !in 200..299) {
                val msg = json.optString("message").ifBlank { "Error del servidor (HTTP $code)." }
                throw IllegalStateException(msg)
            }
            return json
        } catch (e: java.net.UnknownHostException) {
            val msg = if (urlStr.contains(".workers.dev", ignoreCase = true)) {
                "El dominio del Worker aún no responde por DNS. Si tu cuenta de Cloudflare es nueva, verifica tu correo en Cloudflare, espera 1-2 min (o alterna Wi-Fi/datos) y pulsa «Probar»."
            } else {
                "No se pudo resolver el dominio del servidor. Revisa tu conexión a Internet y la URL."
            }
            throw IllegalStateException(msg, e)
        } finally {
            conn.disconnect()
        }
    }

    // --- Cifrado extremo a extremo (AES-256-GCM) ---

    private fun obtenerClaveFamiliaBytes(prefs: PreferenciasSeguras): ByteArray {
        val b64 = prefs.claveFamiliaBase64
        require(b64.isNotBlank()) { "Falta la clave de cifrado de la familia." }
        return CriptoWan.decodificarBase64(b64)
    }

    private fun cifrarPerfilLocal(claveBytes: ByteArray, prefs: PreferenciasSeguras): String {
        val (pubEcdh, _) = prefs.asegurarParEcdh()
        return cifrarPerfil(
            claveBytes = claveBytes,
            nombre = prefs.nombreDispositivoLocal,
            avatarJson = prefs.avatarLocalJson,
            mensajeEstado = prefs.mensajeBurbujaLocal,
            clavePublicaEcdh = pubEcdh
        )
    }

    private fun cifrarPerfil(
        claveBytes: ByteArray,
        nombre: String,
        avatarJson: String,
        mensajeEstado: String = "",
        clavePublicaEcdh: String = ""
    ): String {
        val json = JSONObject().apply {
            put("name", nombre.trim().ifBlank { "Miembro" })
            if (avatarJson.isNotBlank()) {
                try {
                    put("avatar", JSONObject(avatarJson))
                } catch (_: Exception) {
                }
            }
            val estadoLimpio = mensajeEstado.trim().take(PreferenciasSeguras.MAX_CARACTERES_BURBUJA)
            if (estadoLimpio.isNotEmpty()) {
                put("status", estadoLimpio)
            }
            if (clavePublicaEcdh.isNotBlank()) {
                put("pubKey", clavePublicaEcdh.trim())
            }
        }.toString().toByteArray(Charsets.UTF_8)
        return CriptoWan.codificarBase64(CriptoWan.cifrarBloqueGcm(claveBytes, json))
    }

    private fun descifrarPerfil(claveBytes: ByteArray, encProfile: String): PerfilDescifrado {
        if (encProfile.isBlank()) return PerfilDescifrado()
        return try {
            val claro = CriptoWan.descifrarBloqueGcm(claveBytes, CriptoWan.decodificarBase64(encProfile))
            val obj = JSONObject(String(claro, Charsets.UTF_8))
            val nombre = obj.optString("name", "").trim()
            val avatarObj = obj.optJSONObject("avatar")
            val avatarStr = avatarObj?.toString().orEmpty()
            val estado = obj.optString("status", "").trim().take(PreferenciasSeguras.MAX_CARACTERES_BURBUJA)
            val pubKey = obj.optString("pubKey", "").trim()
            PerfilDescifrado(
                nombre = nombre,
                avatarJson = avatarStr,
                mensajeEstado = estado,
                clavePublicaEcdh = pubKey
            )
        } catch (_: Exception) {
            PerfilDescifrado()
        }
    }

    private fun cifrarTextoVacio(claveBytes: ByteArray): String {
        val json = JSONObject().apply { put("empty", true) }.toString().toByteArray(Charsets.UTF_8)
        return CriptoWan.codificarBase64(CriptoWan.cifrarBloqueGcm(claveBytes, json))
    }

    private fun cifrarUbicacion(claveBytes: ByteArray, u: UbicacionRemotaCliente): String {
        val json = JSONObject().apply {
            put("lat", u.latitud)
            put("lon", u.longitud)
            put("acc", u.precisionMetros.toDouble())
            put("alt", u.altitud)
            put("prov", u.proveedor)
            put("ts", u.timestampUbicacion)
        }.toString().toByteArray(Charsets.UTF_8)
        return CriptoWan.codificarBase64(CriptoWan.cifrarBloqueGcm(claveBytes, json))
    }

    private fun descifrarUbicacion(claveBytes: ByteArray, encLocation: String): UbicacionRemotaCliente? {
        val claro = CriptoWan.descifrarBloqueGcm(claveBytes, CriptoWan.decodificarBase64(encLocation))
        val obj = JSONObject(String(claro, Charsets.UTF_8))
        if (obj.optBoolean("empty", false) || !obj.has("lat") || !obj.has("lon")) return null
        return UbicacionRemotaCliente(
            latitud = obj.getDouble("lat"),
            longitud = obj.getDouble("lon"),
            precisionMetros = obj.optDouble("acc", 0.0).toFloat(),
            altitud = obj.optDouble("alt", 0.0),
            proveedor = obj.optString("prov", "gps"),
            timestampUbicacion = obj.optLong("ts", System.currentTimeMillis())
        )
    }
}
