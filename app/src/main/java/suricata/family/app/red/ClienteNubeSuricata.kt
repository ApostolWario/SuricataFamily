package suricata.family.app.red

import android.content.Context
import org.json.JSONObject
import suricata.family.app.AvisosUi
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.InvitacionActiva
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

    class SesionRevocadaException(mensaje: String) : IllegalStateException(mensaje)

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
        val encProfile = cifrarPerfil(claveBytes, prefs.nombreDispositivoLocal, prefs.avatarLocalJson)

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
        db.limpiarDispositivos()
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

        val encProfile = cifrarPerfil(claveBytes, prefs.nombreDispositivoLocal, prefs.avatarLocalJson)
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
        db.limpiarDispositivos()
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
        val encProfile = cifrarPerfil(claveBytes, prefs.nombreDispositivoLocal, prefs.avatarLocalJson)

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
            put("encProfile", cifrarPerfil(claveBytes, prefs.nombreDispositivoLocal, prefs.avatarLocalJson))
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

                val (nombreCrudo, avatarJson) = descifrarPerfil(claveBytes, encProfile)
                val nombre = nombreCrudo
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
                    avatarJson = avatarJson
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
            prefs.limpiarSesionFamilia()
            db.limpiarDispositivos()
            db.registrarEvento("FAMILIA", "Has salido de la familia en este dispositivo.")
        } else {
            ultimaListaCache.remove(idDispositivoObjetivo)
            db.revocarDispositivoPorIdRemoto(idDispositivoObjetivo)
            db.registrarEvento("FAMILIA", "Miembro revocado y expulsado de la familia.")
        }
        AvisosUi.notificarCambiosUi(appCtx)
    }

    private fun manejarRevocacionLocal(context: Context) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        val db = BaseDatosSync.obtener(appCtx)
        invitacionActual = null
        ultimaListaCache.clear()
        prefs.limpiarSesionFamilia()
        db.limpiarDispositivos()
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
            if (code !in 200..299) {
                val msg = json.optString("message").ifBlank { "Error del servidor (HTTP $code)." }
                throw IllegalStateException(msg)
            }
            return json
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

    private fun cifrarPerfil(claveBytes: ByteArray, nombre: String, avatarJson: String): String {
        val json = JSONObject().apply {
            put("name", nombre.trim().ifBlank { "Miembro" })
            if (avatarJson.isNotBlank()) {
                try {
                    put("avatar", JSONObject(avatarJson))
                } catch (_: Exception) {
                }
            }
        }.toString().toByteArray(Charsets.UTF_8)
        return CriptoWan.codificarBase64(CriptoWan.cifrarBloqueGcm(claveBytes, json))
    }

    private fun descifrarPerfil(claveBytes: ByteArray, encProfile: String): Pair<String, String> {
        if (encProfile.isBlank()) return "" to ""
        return try {
            val claro = CriptoWan.descifrarBloqueGcm(claveBytes, CriptoWan.decodificarBase64(encProfile))
            val obj = JSONObject(String(claro, Charsets.UTF_8))
            val nombre = obj.optString("name", "").trim()
            val avatarObj = obj.optJSONObject("avatar")
            val avatarStr = avatarObj?.toString().orEmpty()
            nombre to avatarStr
        } catch (_: Exception) {
            "" to ""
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
