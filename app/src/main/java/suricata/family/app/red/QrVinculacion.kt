package suricata.family.app.red

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import suricata.family.app.datos.PreferenciasSeguras

/**
 * Datos validados extraídos de un código QR o enlace de invitación por Internet (Cloudflare Workers + E2EE).
 */
data class DatosQrVinculacion(
    val urlServidor: String,
    val idFamilia: String,
    val codigo: String,
    val claveFamiliaBase64: String,
    val nombre: String = "Suricata Family"
)

/**
 * Serialización, validación y renderizado de códigos QR y enlaces de invitación de un solo uso.
 *
 * Formato: suricata://join?u=<url_worker>&f=<id_familia>&i=<codigo6>&k=<clave_e2ee_b64url>[&n=<nombre>]
 * La clave `k` viaja únicamente en el QR/enlace entre los dispositivos de la familia; el servidor nunca la ve.
 */
object QrVinculacion {

    private const val ESQUEMA = "suricata"
    private const val HOST_INVITACION = "join"
    private const val PREFIJO_TOKEN_COMPACTO = "SURICATA1-"
    private const val TAMANO_DEFECTO_PX = 560

    fun codificarTokenCompacto(uriVinculacion: String): String {
        val limpia = uriVinculacion.trim()
        if (limpia.isEmpty()) return ""
        val b64 = Base64.encodeToString(
            limpia.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        )
        return PREFIJO_TOKEN_COMPACTO + b64
    }

    fun extraerUriDesdeTexto(texto: String?): String? {
        val bruto = texto?.trim().orEmpty()
        if (bruto.isEmpty()) return null

        val matchUri = Regex("suricata://join\\?[^\\s<>\"'\\])]+", RegexOption.IGNORE_CASE).find(bruto)
        if (matchUri != null) {
            return matchUri.value
        }

        val matchToken = Regex("SURICATA1-[A-Za-z0-9_-]{16,}", RegexOption.IGNORE_CASE).find(bruto)
        if (matchToken != null) {
            val cuerpo = matchToken.value.substring(PREFIJO_TOKEN_COMPACTO.length)
            return try {
                val decodificado = String(
                    Base64.decode(cuerpo, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP),
                    Charsets.UTF_8
                ).trim()
                if (decodificado.startsWith("suricata://join?", ignoreCase = true)) decodificado else null
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    fun construirUriInvitacion(
        urlServidor: String,
        idFamilia: String,
        codigo: String,
        claveFamiliaBase64: String,
        nombre: String
    ): String {
        val claveBytes = CriptoWan.decodificarBase64(claveFamiliaBase64.trim())
        val claveUrlSafe = Base64.encodeToString(
            claveBytes,
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        )
        val builder = Uri.Builder()
            .scheme(ESQUEMA)
            .authority(HOST_INVITACION)
            .appendQueryParameter("u", PreferenciasSeguras.normalizarUrlServidor(urlServidor))
            .appendQueryParameter("f", idFamilia.trim())
            .appendQueryParameter("i", codigo.trim())
            .appendQueryParameter("k", claveUrlSafe)
        val nombreLimpio = nombre.trim().take(48)
        if (nombreLimpio.isNotEmpty()) {
            builder.appendQueryParameter("n", nombreLimpio)
        }
        return builder.build().toString()
    }

    fun parsearQrVinculacion(texto: String?): DatosQrVinculacion? {
        val limpio = extraerUriDesdeTexto(texto) ?: texto?.trim().orEmpty()
        if (limpio.isEmpty()) return null

        val uri = try {
            Uri.parse(limpio)
        } catch (_: Exception) {
            return null
        }

        if (!ESQUEMA.equals(uri.scheme, ignoreCase = true)) return null
        if (!HOST_INVITACION.equals(uri.host, ignoreCase = true)) return null

        val url = PreferenciasSeguras.normalizarUrlServidor(uri.getQueryParameter("u").orEmpty())
        val fam = uri.getQueryParameter("f")?.trim().orEmpty()
        val codigo = uri.getQueryParameter("i")?.trim().orEmpty()
        val claveUrl = uri.getQueryParameter("k")?.trim().orEmpty()
        val nombre = uri.getQueryParameter("n")?.trim().orEmpty().ifBlank { "Suricata Family" }.take(48)

        if (!esUrlValida(url) || fam.length < 8) return null
        if (codigo.length != 6 || !codigo.all { it in '0'..'9' }) return null

        val claveBytes = try {
            Base64.decode(claveUrl, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        } catch (_: Exception) {
            return null
        }
        if (claveBytes.size != 32) return null

        return DatosQrVinculacion(
            urlServidor = url,
            idFamilia = fam,
            codigo = codigo,
            claveFamiliaBase64 = CriptoWan.codificarBase64(claveBytes),
            nombre = nombre
        )
    }

    fun esUrlValida(url: String): Boolean {
        val limpia = url.trim()
        return (limpia.startsWith("https://", ignoreCase = true) ||
            limpia.startsWith("http://", ignoreCase = true)) && limpia.length >= 12
    }

    fun generarBitmapQr(contenido: String, tamanoPx: Int = TAMANO_DEFECTO_PX): Bitmap? {
        return try {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 1
            )
            val matrix = QRCodeWriter().encode(contenido, BarcodeFormat.QR_CODE, tamanoPx, tamanoPx, hints)
            val pixeles = IntArray(tamanoPx * tamanoPx)
            val oscuro = Color.parseColor("#111022")
            val blanco = Color.WHITE
            for (y in 0 until tamanoPx) {
                val offset = y * tamanoPx
                for (x in 0 until tamanoPx) {
                    pixeles[offset + x] = if (matrix.get(x, y)) oscuro else blanco
                }
            }
            Bitmap.createBitmap(tamanoPx, tamanoPx, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixeles, 0, tamanoPx, 0, 0, tamanoPx, tamanoPx)
            }
        } catch (_: Exception) {
            null
        }
    }
}
