package suricata.family.app.red

import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Primitivas criptográficas para la vinculación por código temporal de 6 dígitos,
 * autenticación HMAC-SHA256 anti-replay y cifrado AES-256-GCM.
 */
object CriptoWan {

    private const val VENTANA_REPLAY_MS = 10L * 60_000L

    private val random = SecureRandom()

    fun generarCodigo6Digitos(): String {
        val numero = random.nextInt(1_000_000)
        return String.format("%06d", numero)
    }

    fun generarBytesAleatorios(tamano: Int): ByteArray {
        return ByteArray(tamano).also { random.nextBytes(it) }
    }

    fun generarClaveCompartidaBase64(): String {
        return Base64.encodeToString(generarBytesAleatorios(32), Base64.NO_WRAP)
    }

    fun generarTokenHex(bytes: Int = 16): String {
        return generarBytesAleatorios(bytes).joinToString("") { "%02x".format(it) }
    }

    fun decodificarBase64(texto: String): ByteArray = Base64.decode(texto, Base64.NO_WRAP)

    fun codificarBase64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    /**
     * Deriva una clave temporal AES-256 a partir del código de vinculación de 6 dígitos y una sal aleatoria.
     */
    fun derivarClaveVinculacion(codigo6: String, sal: ByteArray): ByteArray {
        val limpio = codigo6.filter { it.isDigit() }
        val spec = PBEKeySpec(limpio.toCharArray(), sal, 20_000, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /**
     * Calcula HMAC-SHA256 en Base64 para autenticar solicitudes entre dispositivos de confianza.
     */
    fun calcularHmac(claveBytes: ByteArray, mensaje: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(claveBytes, "HmacSHA256"))
        val firma = mac.doFinal(mensaje.toByteArray(Charsets.UTF_8))
        return codificarBase64(firma)
    }

    fun verificarHmac(claveBytes: ByteArray, mensaje: String, firmaBase64: String): Boolean {
        return try {
            val esperada = decodificarBase64(calcularHmac(claveBytes, mensaje))
            val recibida = decodificarBase64(firmaBase64)
            MessageDigest.isEqual(esperada, recibida)
        } catch (_: Exception) {
            false
        }
    }

    fun esTimestampValido(timestampMs: Long): Boolean {
        val diff = kotlin.math.abs(System.currentTimeMillis() - timestampMs)
        return diff <= VENTANA_REPLAY_MS
    }

    /**
     * Cifra un bloque pequeño (clave compartida o respaldo cifrado) con AES-256-GCM.
     * Formato: [12 bytes IV][ciphertext + tag].
     */
    fun cifrarBloqueGcm(claveBytes: ByteArray, datos: ByteArray): ByteArray {
        val iv = generarBytesAleatorios(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(claveBytes, "AES"), GCMParameterSpec(128, iv))
        val cifrado = cipher.doFinal(datos)
        val salida = ByteArray(iv.size + cifrado.size)
        System.arraycopy(iv, 0, salida, 0, iv.size)
        System.arraycopy(cifrado, 0, salida, iv.size, cifrado.size)
        return salida
    }

    fun descifrarBloqueGcm(claveBytes: ByteArray, paquete: ByteArray): ByteArray {
        require(paquete.size > 12) { "Paquete cifrado incompleto." }
        val iv = paquete.copyOfRange(0, 12)
        val cifrado = paquete.copyOfRange(12, paquete.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(claveBytes, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(cifrado)
    }

    /**
     * Genera un par de claves ECDH P-256 (secp256r1) para aislamiento criptográfico 1-a-1 en chats privados.
     * Devuelve Pair(clavePublicaX509Base64, clavePrivadaPkcs8Base64).
     */
    fun generarParEcdhP256(): Pair<String, String> {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"), random)
        val par = gen.generateKeyPair()
        val pubB64 = codificarBase64(par.public.encoded)
        val privB64 = codificarBase64(par.private.encoded)
        return pubB64 to privB64
    }

    /**
     * Deriva una clave simétrica AES-256 (32 bytes) exclusiva entre dos dispositivos usando ECDH P-256
     * + separación de dominio por `idFamilia`.
     */
    fun derivarClaveCompartidaEcdh(
        privadaLocalBase64: String,
        publicaRemotaBase64: String,
        idFamilia: String
    ): ByteArray {
        val kf = KeyFactory.getInstance("EC")
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(decodificarBase64(privadaLocalBase64.trim())))
        val pub = kf.generatePublic(X509EncodedKeySpec(decodificarBase64(publicaRemotaBase64.trim())))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pub, true)
        val secreto = ka.generateSecret()
        val md = MessageDigest.getInstance("SHA-256")
        md.update(secreto)
        md.update(":suricata-dm:".toByteArray(Charsets.UTF_8))
        md.update(idFamilia.trim().toByteArray(Charsets.UTF_8))
        return md.digest()
    }
}
