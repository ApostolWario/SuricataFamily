package suricata.family.app.datos

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/**
 * Almacena de forma segura la identidad local, la configuración del backend Cloudflare Workers + D1
 * y los secretos de la familia (token de dispositivo y clave E2EE AES-256-GCM) cifrados con Android Keystore.
 */
class PreferenciasSeguras(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(NOMBRE_PREFS, Context.MODE_PRIVATE)

    // --- Identidad local ---

    val idDispositivoLocal: String
        get() {
            val existente = prefs.getString(CLAVE_ID_DISPOSITIVO, null)
            if (!existente.isNullOrBlank()) return existente
            val nuevo = UUID.randomUUID().toString().replace("-", "").take(16)
            prefs.edit().putString(CLAVE_ID_DISPOSITIVO, nuevo).apply()
            return nuevo
        }

    fun restaurarIdDispositivoLocal(id: String) {
        val limpio = id.trim()
        if (limpio.isNotEmpty()) {
            prefs.edit().putString(CLAVE_ID_DISPOSITIVO, limpio).apply()
        }
    }

    var nombreDispositivoLocal: String
        get() {
            val guardado = prefs.getString(CLAVE_NOMBRE_DISPOSITIVO, null)
            if (!guardado.isNullOrBlank()) return guardado
            val modelo = Build.MODEL?.trim().orEmpty().ifEmpty { "Dispositivo Android" }
            return modelo
        }
        set(value) = prefs.edit()
            .putString(CLAVE_NOMBRE_DISPOSITIVO, value.trim().ifEmpty { Build.MODEL ?: "Suricata Family" })
            .apply()

    var avatarLocalJson: String
        get() = prefs.getString(CLAVE_AVATAR_LOCAL, null).orEmpty()
        set(value) {
            val limpio = value.trim()
            if (limpio.isEmpty()) {
                prefs.edit().remove(CLAVE_AVATAR_LOCAL).apply()
            } else {
                prefs.edit().putString(CLAVE_AVATAR_LOCAL, limpio).apply()
            }
        }

    fun avatarLocalEfectivo(): AvatarMiembro =
        AvatarMiembro.desdeJson(avatarLocalJson, idDispositivoLocal, nombreDispositivoLocal)

    /**
     * Mensaje corto tipo burbuja que aparece sobre tu pin en el mapa (máx. 60 caracteres).
     */
    var mensajeBurbujaLocal: String
        get() = prefs.getString(CLAVE_MENSAJE_BURBUJA, null).orEmpty().take(MAX_CARACTERES_BURBUJA)
        set(value) {
            val limpio = value.replace("\r", " ").replace("\n", " ").trim().take(MAX_CARACTERES_BURBUJA)
            if (limpio.isEmpty()) {
                prefs.edit().remove(CLAVE_MENSAJE_BURBUJA).apply()
            } else {
                prefs.edit().putString(CLAVE_MENSAJE_BURBUJA, limpio).apply()
            }
        }

    var notificacionesChatActivas: Boolean
        get() = prefs.getBoolean(CLAVE_NOTIF_CHAT, true)
        set(value) = prefs.edit().putBoolean(CLAVE_NOTIF_CHAT, value).apply()

    /**
     * Par ECDH P-256 local para cifrado 1-a-1 en chats privados (privada protegida con Android Keystore).
     */
    var clavePublicaEcdhBase64: String
        get() = prefs.getString(CLAVE_ECDH_PUBLICA, null)?.trim().orEmpty()
        private set(value) = prefs.edit().putString(CLAVE_ECDH_PUBLICA, value.trim()).apply()

    var clavePrivadaEcdhBase64: String
        get() = descifrarSecreto(prefs.getString(CLAVE_ECDH_PRIVADA, null))?.trim().orEmpty()
        private set(value) = prefs.edit().putString(CLAVE_ECDH_PRIVADA, cifrarSecreto(value.trim())).apply()

    fun asegurarParEcdh(): Pair<String, String> {
        val pub = clavePublicaEcdhBase64
        val priv = clavePrivadaEcdhBase64
        if (pub.isNotBlank() && priv.isNotBlank()) return pub to priv
        val (nuevaPub, nuevaPriv) = suricata.family.app.red.CriptoWan.generarParEcdhP256()
        clavePublicaEcdhBase64 = nuevaPub
        clavePrivadaEcdhBase64 = nuevaPriv
        return nuevaPub to nuevaPriv
    }

    // --- Backend Cloudflare Workers + D1 (E2EE) ---

    var servidorNubeUrl: String
        get() = normalizarUrlServidor(prefs.getString(CLAVE_URL_NUBE, null).orEmpty())
        set(value) {
            val limpia = normalizarUrlServidor(value)
            if (limpia.isEmpty()) {
                prefs.edit().remove(CLAVE_URL_NUBE).apply()
            } else {
                prefs.edit().putString(CLAVE_URL_NUBE, limpia).apply()
            }
        }

    var idFamilia: String
        get() = prefs.getString(CLAVE_ID_FAMILIA, null)?.trim().orEmpty()
        set(value) {
            val limpio = value.trim()
            if (limpio.isEmpty()) {
                prefs.edit().remove(CLAVE_ID_FAMILIA).apply()
            } else {
                prefs.edit().putString(CLAVE_ID_FAMILIA, limpio).apply()
            }
        }

    var tokenDispositivoNube: String
        get() = descifrarSecreto(prefs.getString(CLAVE_TOKEN_NUBE, null))?.trim().orEmpty()
        set(value) {
            val limpio = value.trim()
            if (limpio.isEmpty()) {
                prefs.edit().remove(CLAVE_TOKEN_NUBE).apply()
            } else {
                prefs.edit().putString(CLAVE_TOKEN_NUBE, cifrarSecreto(limpio)).apply()
            }
        }

    /**
     * Clave AES-256-GCM compartida de la familia (Base64). Nunca se envía al servidor Cloudflare.
     */
    var claveFamiliaBase64: String
        get() = descifrarSecreto(prefs.getString(CLAVE_E2EE_FAMILIA, null))?.trim().orEmpty()
        set(value) {
            val limpio = value.trim()
            if (limpio.isEmpty()) {
                prefs.edit().remove(CLAVE_E2EE_FAMILIA).apply()
            } else {
                prefs.edit().putString(CLAVE_E2EE_FAMILIA, cifrarSecreto(limpio)).apply()
            }
        }

    fun tieneFamiliaConfigurada(): Boolean =
        servidorNubeUrl.isNotBlank() &&
            idFamilia.isNotBlank() &&
            tokenDispositivoNube.isNotBlank() &&
            claveFamiliaBase64.isNotBlank()

    fun limpiarSesionFamilia() {
        prefs.edit()
            .remove(CLAVE_ID_FAMILIA)
            .remove(CLAVE_TOKEN_NUBE)
            .remove(CLAVE_E2EE_FAMILIA)
            .putString(CLAVE_ROL_FAMILIAR, RolFamiliar.SIN_CONFIGURAR.codigo)
            .apply()
    }

    // --- Rol automático ---

    var rolFamiliar: RolFamiliar
        get() {
            val guardado = prefs.getString(CLAVE_ROL_FAMILIAR, null)
            return if (!guardado.isNullOrBlank()) RolFamiliar.desdeCodigo(guardado) else RolFamiliar.SIN_CONFIGURAR
        }
        set(value) = prefs.edit().putString(CLAVE_ROL_FAMILIAR, value.codigo).apply()

    val esAdminFamiliar: Boolean
        get() = rolFamiliar == RolFamiliar.ADMIN && tieneFamiliaConfigurada()

    val esClienteFamiliar: Boolean
        get() = rolFamiliar == RolFamiliar.CLIENTE && tieneFamiliaConfigurada()

    // --- Servicio y ubicación ---

    var servicioActivo: Boolean
        get() = prefs.getBoolean(CLAVE_SERVICIO_ACTIVO, true)
        set(value) = prefs.edit().putBoolean(CLAVE_SERVICIO_ACTIVO, value).apply()

    var iniciarConSistema: Boolean
        get() = prefs.getBoolean(CLAVE_INICIAR_SISTEMA, true)
        set(value) = prefs.edit().putBoolean(CLAVE_INICIAR_SISTEMA, value).apply()

    /**
     * Modo continuo en primer plano (60 s con notificación fija exigida por Android).
     * Desactivado por defecto: la app sincroniza silenciosamente en segundo plano
     * mediante JobScheduler + AlarmManager sin mostrar notificación fija.
     */
    var servicioPrimerPlanoPersistente: Boolean
        get() = prefs.getBoolean(CLAVE_SERVICIO_PRIMER_PLANO, false)
        set(value) = prefs.edit().putBoolean(CLAVE_SERVICIO_PRIMER_PLANO, value).apply()

    var compartirUbicacionConServidor: Boolean
        get() {
            val hasta = pausaUbicacionHastaMs
            if (hasta > 0L) {
                return if (System.currentTimeMillis() >= hasta) {
                    prefs.edit()
                        .putLong(CLAVE_PAUSA_UBICACION_HASTA, 0L)
                        .putBoolean(CLAVE_COMPARTIR_UBICACION, true)
                        .apply()
                    true
                } else {
                    false
                }
            }
            return prefs.getBoolean(CLAVE_COMPARTIR_UBICACION, true)
        }
        set(value) {
            prefs.edit()
                .putBoolean(CLAVE_COMPARTIR_UBICACION, value)
                .putLong(CLAVE_PAUSA_UBICACION_HASTA, 0L)
                .apply()
        }

    val pausaUbicacionHastaMs: Long
        get() = prefs.getLong(CLAVE_PAUSA_UBICACION_HASTA, 0L)

    val tienePausaTemporalUbicacionActiva: Boolean
        get() {
            val hasta = pausaUbicacionHastaMs
            if (hasta <= 0L) return false
            if (System.currentTimeMillis() >= hasta) {
                prefs.edit()
                    .putLong(CLAVE_PAUSA_UBICACION_HASTA, 0L)
                    .putBoolean(CLAVE_COMPARTIR_UBICACION, true)
                    .apply()
                return false
            }
            return true
        }

    fun pausarUbicacionTemporalmente(duracionMs: Long): Long {
        val hasta = System.currentTimeMillis() + duracionMs.coerceAtLeast(60_000L)
        prefs.edit()
            .putBoolean(CLAVE_COMPARTIR_UBICACION, false)
            .putLong(CLAVE_PAUSA_UBICACION_HASTA, hasta)
            .apply()
        return hasta
    }

    fun reanudarUbicacionAhora() {
        prefs.edit()
            .putBoolean(CLAVE_COMPARTIR_UBICACION, true)
            .putLong(CLAVE_PAUSA_UBICACION_HASTA, 0L)
            .apply()
    }

    // --- Protección de acceso por PIN (PBKDF2-HMAC-SHA256 con sal aleatoria) ---

    val tienePinActivo: Boolean
        get() = !prefs.getString(CLAVE_PIN_HASH, null).isNullOrBlank() &&
            !prefs.getString(CLAVE_PIN_SALT, null).isNullOrBlank()

    fun establecerPin(pin: String) {
        val limpio = pin.trim()
        require(limpio.length == LONGITUD_PIN && limpio.all { it.isDigit() }) {
            "El PIN debe tener exactamente $LONGITUD_PIN dígitos."
        }
        val sal = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derivarHashPin(limpio, sal)
        prefs.edit()
            .putString(CLAVE_PIN_SALT, Base64.encodeToString(sal, Base64.NO_WRAP))
            .putString(CLAVE_PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .apply()
    }

    fun verificarPin(pin: String): Boolean {
        val salB64 = prefs.getString(CLAVE_PIN_SALT, null) ?: return false
        val hashB64 = prefs.getString(CLAVE_PIN_HASH, null) ?: return false
        val limpio = pin.trim()
        if (limpio.length != LONGITUD_PIN || !limpio.all { it.isDigit() }) return false
        return try {
            val sal = Base64.decode(salB64, Base64.NO_WRAP)
            val esperado = Base64.decode(hashB64, Base64.NO_WRAP)
            val calculado = derivarHashPin(limpio, sal)
            MessageDigest.isEqual(esperado, calculado)
        } catch (_: Exception) {
            false
        }
    }

    fun desactivarPin() {
        prefs.edit()
            .remove(CLAVE_PIN_SALT)
            .remove(CLAVE_PIN_HASH)
            .apply()
    }

    private fun derivarHashPin(pin: String, sal: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), sal, ITERACIONES_PIN, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    // --- Cifrado con Android Keystore ---

    fun cifrarSecreto(plano: String): String {
        val clave = obtenerClaveSecreta()
            ?: return "b64:" + Base64.encodeToString(plano.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, clave)
            val iv = cipher.iv
            val cifrado = cipher.doFinal(plano.toByteArray(Charsets.UTF_8))
            val combinado = ByteArray(iv.size + cifrado.size)
            System.arraycopy(iv, 0, combinado, 0, iv.size)
            System.arraycopy(cifrado, 0, combinado, iv.size, cifrado.size)
            "gcm:" + Base64.encodeToString(combinado, Base64.NO_WRAP)
        } catch (_: Exception) {
            "b64:" + Base64.encodeToString(plano.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
    }

    fun descifrarSecreto(almacenado: String?): String? {
        if (almacenado.isNullOrEmpty()) return null
        return try {
            when {
                almacenado.startsWith("gcm:") -> {
                    val clave = obtenerClaveSecreta() ?: return null
                    val datos = Base64.decode(almacenado.removePrefix("gcm:"), Base64.NO_WRAP)
                    if (datos.size <= 12) return null
                    val iv = datos.copyOfRange(0, 12)
                    val cifrado = datos.copyOfRange(12, datos.size)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, clave, GCMParameterSpec(128, iv))
                    String(cipher.doFinal(cifrado), Charsets.UTF_8)
                }
                almacenado.startsWith("b64:") -> {
                    String(Base64.decode(almacenado.removePrefix("b64:"), Base64.NO_WRAP), Charsets.UTF_8)
                }
                else -> almacenado
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun obtenerClaveSecreta(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance(KEYSTORE_ANDROID).apply { load(null) }
            val existente = ks.getKey(ALIAS_CLAVE, null) as? SecretKey
            if (existente != null) return existente

            val generador = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_ANDROID)
            val spec = KeyGenParameterSpec.Builder(
                ALIAS_CLAVE,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generador.init(spec)
            generador.generateKey()
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val NOMBRE_PREFS = "suricata_prefs_seguras"
        private const val KEYSTORE_ANDROID = "AndroidKeyStore"
        private const val ALIAS_CLAVE = "suricata_aes_gcm_key"

        private const val CLAVE_ID_DISPOSITIVO = "wan_id_dispositivo"
        private const val CLAVE_NOMBRE_DISPOSITIVO = "wan_nombre_dispositivo"
        private const val CLAVE_AVATAR_LOCAL = "nube_avatar_local"
        private const val CLAVE_MENSAJE_BURBUJA = "nube_mensaje_burbuja_local"
        private const val CLAVE_NOTIF_CHAT = "nube_notif_chat_activas"
        private const val CLAVE_ECDH_PUBLICA = "nube_ecdh_pub_p256"
        private const val CLAVE_ECDH_PRIVADA = "nube_ecdh_priv_p256"
        private const val CLAVE_URL_NUBE = "nube_worker_url"
        private const val CLAVE_ID_FAMILIA = "nube_id_familia"
        private const val CLAVE_TOKEN_NUBE = "nube_token_dispositivo"
        private const val CLAVE_E2EE_FAMILIA = "nube_clave_familia_e2ee"
        private const val CLAVE_ROL_FAMILIAR = "rol_familiar_suricata"
        private const val CLAVE_SERVICIO_ACTIVO = "nube_servicio_activo"
        private const val CLAVE_INICIAR_SISTEMA = "iniciar_con_sistema"
        private const val CLAVE_SERVICIO_PRIMER_PLANO = "servicio_primer_plano_persistente"
        private const val CLAVE_COMPARTIR_UBICACION = "compartir_ubicacion_servidor"
        private const val CLAVE_PAUSA_UBICACION_HASTA = "pausa_ubicacion_hasta_ms"
        private const val CLAVE_PIN_HASH = "pin_acceso_hash_v1"
        private const val CLAVE_PIN_SALT = "pin_acceso_salt_v1"

        const val MAX_CARACTERES_BURBUJA = 60
        const val LONGITUD_PIN = 4
        private const val ITERACIONES_PIN = 65_536

        fun normalizarUrlServidor(raw: String): String {
            var limpia = raw.trim().trimEnd('/')
            if (limpia.isEmpty()) return ""
            if (!limpia.startsWith("https://", ignoreCase = true) &&
                !limpia.startsWith("http://", ignoreCase = true)
            ) {
                limpia = "https://$limpia"
            }
            return limpia
        }
    }
}

/**
 * Controla el bloqueo por PIN en memoria y exime flujos externos breves (navegador, cámara, mapas, compartir)
 * para no pedir el PIN de nuevo al volver inmediatamente de una app externa lanzada por el usuario.
 */
object SesionBloqueo {
    @Volatile
    private var flujoExternoActivo: Boolean = false

    @Volatile
    private var desbloqueadaEnSesion: Boolean = false

    @Volatile
    private var enSegundoPlanoDesdeMs: Long = 0L

    private const val GRACIA_SEGUNDO_PLANO_MS = 1_500L

    fun registrarActividad() {
        enSegundoPlanoDesdeMs = 0L
    }

    fun iniciarFlujoExterno() {
        flujoExternoActivo = true
    }

    fun finalizarFlujoExterno() {
        flujoExternoActivo = false
        enSegundoPlanoDesdeMs = 0L
    }

    fun estaEnFlujoExterno(): Boolean = flujoExternoActivo

    fun marcarDesbloqueada() {
        desbloqueadaEnSesion = true
        enSegundoPlanoDesdeMs = 0L
    }

    fun bloquearAhora() {
        desbloqueadaEnSesion = false
    }

    fun registrarPasoASegundoPlano() {
        if (!flujoExternoActivo) {
            enSegundoPlanoDesdeMs = android.os.SystemClock.elapsedRealtime()
        }
    }

    fun requiereDesbloqueo(prefs: PreferenciasSeguras): Boolean {
        if (!prefs.tienePinActivo) return false
        if (flujoExternoActivo) return false
        if (!desbloqueadaEnSesion) return true
        val fondoDesde = enSegundoPlanoDesdeMs
        if (fondoDesde > 0L) {
            val transcurrido = android.os.SystemClock.elapsedRealtime() - fondoDesde
            if (transcurrido >= GRACIA_SEGUNDO_PLANO_MS) {
                desbloqueadaEnSesion = false
                return true
            }
        }
        return false
    }
}
