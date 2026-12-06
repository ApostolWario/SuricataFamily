package suricata.family.app.datos

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Gestor nativo de multi-idioma (API 24–36 sin dependencias externas).
 *
 * Soporta detección automática del idioma del sistema (`""`) y selección manual persistente
 * entre Español (`es`), English (`en`), Português (`pt`) y Français (`fr`).
 */
object GestorIdioma {

    private const val NOMBRE_PREFS = "suricata_idioma"
    private const val CLAVE_CODIGO = "codigo_idioma"

    const val CODIGO_SISTEMA = ""
    const val CODIGO_ES = "es"
    const val CODIGO_EN = "en"
    const val CODIGO_PT = "pt"
    const val CODIGO_FR = "fr"

    val CODIGOS_SOPORTADOS = listOf(CODIGO_SISTEMA, CODIGO_ES, CODIGO_EN, CODIGO_PT, CODIGO_FR)

    fun obtenerCodigoGuardado(context: Context): String {
        val sp = context.getSharedPreferences(NOMBRE_PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString(CLAVE_CODIGO, CODIGO_SISTEMA)?.trim().orEmpty()
        return if (raw in CODIGOS_SOPORTADOS) raw else CODIGO_SISTEMA
    }

    fun guardarIdioma(context: Context, codigo: String) {
        val limpio = if (codigo in CODIGOS_SOPORTADOS) codigo else CODIGO_SISTEMA
        context.getSharedPreferences(NOMBRE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(CLAVE_CODIGO, limpio)
            .apply()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val lm = context.getSystemService(LocaleManager::class.java)
                lm?.applicationLocales = if (limpio.isEmpty()) {
                    LocaleList.getEmptyLocaleList()
                } else {
                    LocaleList.forLanguageTags(limpio)
                }
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Envuelve el [Context] base en `attachBaseContext` o en widgets/servicios para aplicar
     * inmediatamente el idioma seleccionado por el usuario.
     */
    fun aplicarContexto(base: Context): Context {
        val codigo = try {
            obtenerCodigoGuardado(base)
        } catch (_: Exception) {
            CODIGO_SISTEMA
        }
        if (codigo.isEmpty()) return base

        val locale = Locale(codigo)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    fun etiquetaNativa(codigo: String, etiquetaSistema: String): String = when (codigo) {
        CODIGO_ES -> "Español"
        CODIGO_EN -> "English"
        CODIGO_PT -> "Português"
        CODIGO_FR -> "Français"
        else -> etiquetaSistema
    }
}
