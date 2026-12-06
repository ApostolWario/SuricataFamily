package suricata.family.app.datos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.min

/**
 * Avatar personalizable para cada miembro de Suricata Family.
 *
 * Admite tres modos:
 * - [TIPO_INICIALES]: iniciales personalizadas (1-3 caracteres) o automáticas del nombre.
 * - [TIPO_EMOJI]: cualquier emoji o símbolo elegido por el usuario.
 * - [TIPO_FOTO]: foto de la galería recortada a cuadrado y comprimida a <= 2,4 KB para viajar
 *   cifrada con AES-256-GCM dentro de `encProfile` sin superar el límite de 8 KB del Worker.
 */
data class AvatarMiembro(
    val tipo: String = TIPO_INICIALES,
    val texto: String = "",
    val colorFondo: String = "#8344F2",
    val colorBorde: String = "#5CE6A0",
    val fotoBase64: String = ""
) {

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("t", tipo)
        if (texto.isNotBlank()) put("tx", texto.take(8))
        put("bg", normalizarHex(colorFondo, "#8344F2"))
        put("bd", normalizarHex(colorBorde, "#5CE6A0"))
        if (tipo == TIPO_FOTO && fotoBase64.isNotBlank()) {
            put("img", fotoBase64)
        }
    }

    fun toJsonString(): String = toJsonObject().toString()

    fun textoVisible(nombreFallback: String): String {
        val limpio = texto.trim()
        if (tipo == TIPO_EMOJI && limpio.isNotEmpty()) return limpio
        if (tipo == TIPO_INICIALES && limpio.isNotEmpty()) return limpio.uppercase().take(3)
        return extraerIniciales(nombreFallback)
    }

    fun tieneFotoValida(): Boolean = tipo == TIPO_FOTO && fotoBase64.isNotBlank()

    fun aDataUriFoto(): String {
        if (!tieneFotoValida()) return ""
        val limpio = fotoBase64.trim()
        if (!limpio.matches(REGEX_BASE64)) return ""
        return "data:image/jpeg;base64,$limpio"
    }

    fun colorTextoContraste(): String {
        val bg = parsearColor(colorFondo, Color.parseColor("#8344F2"))
        val lum = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255.0
        return if (lum > 0.62) "#111022" else "#FFFFFF"
    }

    /**
     * Dibuja un Bitmap circular nítido del avatar listo para ImageView (tarjetas, chips, cabeceras).
     */
    fun generarBitmapCircular(tamanoPx: Int, nombreFallback: String): Bitmap {
        val size = tamanoPx.coerceAtLeast(32)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f
        val grosorBorde = (size * 0.065f).coerceAtLeast(2f)
        val radioInterior = (size / 2f) - grosorBorde

        val bgColor = parsearColor(colorFondo, Color.parseColor("#8344F2"))
        val bdColor = parsearColor(colorBorde, Color.parseColor("#5CE6A0"))

        val paintFondo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bgColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radioInterior, paintFondo)

        var fotoDibujada = false
        if (tieneFotoValida()) {
            val fotoBmp = decodificarFotoBitmap()
            if (fotoBmp != null) {
                try {
                    val shader = BitmapShader(fotoBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    val escala = (radioInterior * 2f) / min(fotoBmp.width, fotoBmp.height).coerceAtLeast(1)
                    val matrix = Matrix().apply {
                        setScale(escala, escala)
                        postTranslate(
                            cx - (fotoBmp.width * escala) / 2f,
                            cy - (fotoBmp.height * escala) / 2f
                        )
                    }
                    shader.setLocalMatrix(matrix)
                    val paintFoto = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        this.shader = shader
                    }
                    canvas.drawCircle(cx, cy, radioInterior, paintFoto)
                    fotoDibujada = true
                } finally {
                    fotoBmp.recycle()
                }
            }
        }

        if (!fotoDibujada) {
            val contenido = textoVisible(nombreFallback)
            val esEmoji = tipo == TIPO_EMOJI
            val factorTexto = when {
                esEmoji -> 0.46f
                contenido.length >= 3 -> 0.31f
                contenido.length == 2 -> 0.38f
                else -> 0.44f
            }
            val paintTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(colorTextoContraste())
                textSize = size * factorTexto
                textAlign = Paint.Align.CENTER
                typeface = if (esEmoji) Typeface.DEFAULT else Typeface.DEFAULT_BOLD
            }
            val fm = paintTxt.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(contenido, cx, baseline, paintTxt)
        }

        val paintBorde = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bdColor
            style = Paint.Style.STROKE
            strokeWidth = grosorBorde
        }
        canvas.drawCircle(cx, cy, (size / 2f) - (grosorBorde / 2f), paintBorde)
        return bmp
    }

    private fun decodificarFotoBitmap(): Bitmap? {
        return try {
            val bytes = Base64.decode(fotoBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val TIPO_INICIALES = "iniciales"
        const val TIPO_EMOJI = "emoji"
        const val TIPO_FOTO = "foto"

        private const val MAX_BYTES_FOTO = 2400
        private const val MAX_BASE64_FOTO = 3400
        private val REGEX_HEX = Regex("^#[0-9A-Fa-f]{6}$")
        private val REGEX_BASE64 = Regex("^[A-Za-z0-9+/=_-]+$")

        val PALETA_FONDOS = listOf(
            "#8344F2", // Violeta Suricata
            "#5CE6A0", // Menta neón
            "#3B82F6", // Azul vivo
            "#EC4899", // Rosa
            "#F97316", // Naranja
            "#14B8A6", // Turquesa
            "#EAB308", // Amarillo dorado
            "#EF4444", // Rojo coral
            "#6366F1", // Índigo
            "#10B981", // Esmeralda
            "#A855F7", // Púrpura
            "#1E293B"  // Pizarra oscura
        )

        val PALETA_BORDES = listOf(
            "#5CE6A0", // Menta
            "#FFFFFF", // Blanco
            "#8344F2", // Violeta
            "#60A5FA", // Azul claro
            "#F472B6", // Rosa suave
            "#FB923C", // Melocotón
            "#FACC15", // Dorado
            "#2DD4BF", // Agua
            "#EF4444", // Rojo
            "#111022"  // Oscuro
        )

        val EMOJIS_SUGERIDOS = listOf(
            "🦊", "🐱", "🐶", "🐻", "🐼", "🦁",
            "🐰", "🦉", "🦄", "🐸", "🐙", "🦋",
            "👩", "👨", "👧", "👦", "👵", "👴",
            "🏠", "⭐", "❤️", "🚀", "🎮", "⚽"
        )

        fun porDefecto(idDispositivo: String, nombre: String): AvatarMiembro {
            val idx = abs(idDispositivo.hashCode()) % PALETA_FONDOS.size
            val bg = PALETA_FONDOS[idx]
            val bd = if (bg.equals("#5CE6A0", ignoreCase = true)) "#FFFFFF" else "#5CE6A0"
            return AvatarMiembro(
                tipo = TIPO_INICIALES,
                texto = "",
                colorFondo = bg,
                colorBorde = bd,
                fotoBase64 = ""
            )
        }

        fun desdeJson(raw: String?, idFallback: String, nombreFallback: String): AvatarMiembro {
            if (raw.isNullOrBlank()) return porDefecto(idFallback, nombreFallback)
            return try {
                desdeJsonObject(JSONObject(raw), idFallback, nombreFallback)
            } catch (_: Exception) {
                porDefecto(idFallback, nombreFallback)
            }
        }

        fun desdeJsonObject(obj: JSONObject?, idFallback: String, nombreFallback: String): AvatarMiembro {
            val base = porDefecto(idFallback, nombreFallback)
            if (obj == null) return base
            val tipoCrudo = obj.optString("t", TIPO_INICIALES).trim().lowercase()
            val tipo = when (tipoCrudo) {
                TIPO_EMOJI, TIPO_FOTO, TIPO_INICIALES -> tipoCrudo
                else -> TIPO_INICIALES
            }
            val texto = obj.optString("tx", "").trim().take(8)
            val bg = normalizarHex(obj.optString("bg", ""), base.colorFondo)
            val bd = normalizarHex(obj.optString("bd", ""), base.colorBorde)
            val img = obj.optString("img", "").trim().let {
                if (it.length <= MAX_BASE64_FOTO && it.matches(REGEX_BASE64)) it else ""
            }
            return AvatarMiembro(
                tipo = if (tipo == TIPO_FOTO && img.isEmpty()) TIPO_INICIALES else tipo,
                texto = texto,
                colorFondo = bg,
                colorBorde = bd,
                fotoBase64 = if (tipo == TIPO_FOTO) img else ""
            )
        }

        fun extraerIniciales(nombre: String): String {
            val limpio = nombre
                .replace(Regex("\\s*\\(Admin\\)\\s*$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^Tú\\s*\\((.*)\\)$"), "$1")
                .trim()
            if (limpio.isEmpty()) return "SF"
            val partes = limpio.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (partes.size >= 2) {
                val a = partes[0].firstOrNull { it.isLetterOrDigit() }
                val b = partes[1].firstOrNull { it.isLetterOrDigit() }
                if (a != null && b != null) return "$a$b".uppercase()
            }
            val chars = limpio.filter { it.isLetterOrDigit() }
            return when {
                chars.length >= 2 -> chars.take(2).uppercase()
                chars.length == 1 -> chars.uppercase()
                else -> limpio.take(2).uppercase()
            }
        }

        fun esHexValido(raw: String): Boolean {
            val s = raw.trim().let { if (it.startsWith("#")) it else "#$it" }
            return REGEX_HEX.matches(s)
        }

        fun normalizarHex(raw: String, fallback: String): String {
            val limpio = raw.trim().let { if (it.startsWith("#")) it else "#$it" }
            return if (REGEX_HEX.matches(limpio)) limpio.uppercase() else fallback
        }

        fun parsearColor(hex: String, fallback: Int): Int {
            return try {
                Color.parseColor(normalizarHex(hex, ""))
            } catch (_: Exception) {
                fallback
            }
        }

        /**
         * Carga una imagen elegida desde la galería del teléfono, la recorta a cuadrado centrado
         * y la comprime en JPEG a <= 2,4 KB para cifrarla con AES-256-GCM y enviarla por el Worker.
         */
        fun comprimirFotoDesdeUri(context: Context, uri: Uri): String {
            val origen = decodificarBitmapSeguro(context, uri)
                ?: throw IllegalArgumentException("No se pudo leer la imagen seleccionada.")
            val cuadrado = recortarCuadrado(origen)
            if (cuadrado !== origen) origen.recycle()

            try {
                val tamanos = listOf(96, 80, 68, 56)
                val calidades = listOf(78, 66, 54, 42, 32)
                for (lado in tamanos) {
                    val escalado = Bitmap.createScaledBitmap(cuadrado, lado, lado, true)
                    try {
                        for (q in calidades) {
                            val out = ByteArrayOutputStream()
                            escalado.compress(Bitmap.CompressFormat.JPEG, q, out)
                            val bytes = out.toByteArray()
                            if (bytes.size <= MAX_BYTES_FOTO) {
                                return Base64.encodeToString(bytes, Base64.NO_WRAP)
                            }
                        }
                    } finally {
                        if (escalado !== cuadrado) escalado.recycle()
                    }
                }
                // Último recurso: miniatura 48x48 al 28%
                val mini = Bitmap.createScaledBitmap(cuadrado, 48, 48, true)
                try {
                    val out = ByteArrayOutputStream()
                    mini.compress(Bitmap.CompressFormat.JPEG, 28, out)
                    return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                } finally {
                    if (mini !== cuadrado) mini.recycle()
                }
            } finally {
                cuadrado.recycle()
            }
        }

        private fun decodificarBitmapSeguro(context: Context, uri: Uri): Bitmap? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    val src = ImageDecoder.createSource(context.contentResolver, uri)
                    return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val maxDim = maxOf(info.size.width, info.size.height).coerceAtLeast(1)
                        if (maxDim > 512) {
                            val factor = 512f / maxDim
                            decoder.setTargetSize(
                                (info.size.width * factor).toInt().coerceAtLeast(64),
                                (info.size.height * factor).toInt().coerceAtLeast(64)
                            )
                        }
                    }
                } catch (_: Exception) {
                    // Fallback a BitmapFactory
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sample > 512) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            return context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }

        private fun recortarCuadrado(src: Bitmap): Bitmap {
            val w = src.width
            val h = src.height
            if (w == h) return src
            val lado = min(w, h)
            val x = (w - lado) / 2
            val y = (h - lado) / 2
            val dst = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888)
            val c = Canvas(dst)
            c.drawBitmap(src, android.graphics.Rect(x, y, x + lado, y + lado), RectF(0f, 0f, lado.toFloat(), lado.toFloat()), null)
            return dst
        }
    }
}
