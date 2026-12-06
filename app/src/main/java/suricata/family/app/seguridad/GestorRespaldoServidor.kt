package suricata.family.app.seguridad

import android.content.Context
import org.json.JSONObject
import suricata.family.app.AvisosUi
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.PreferenciasSeguras
import suricata.family.app.datos.RolFamiliar
import suricata.family.app.red.ClienteNubeSuricata
import suricata.family.app.red.CriptoWan
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class ResumenRespaldoServidor(
    val idFamilia: String,
    val nombreDispositivo: String,
    val urlServidor: String
)

/**
 * Exporta y restaura la identidad Admin, la URL del Worker Cloudflare, el token de sesión
 * y la clave de cifrado familiar E2EE en un paquete `.suricatabak` cifrado con
 * PBKDF2-SHA256 (120.000 iteraciones) + AES-256-GCM.
 */
object GestorRespaldoServidor {

    private const val FORMATO = "SURICATA_CLOUD_BACKUP"
    private const val VERSION_FORMATO = 2
    private const val ITERACIONES_KDF = 120_000

    fun exportarBytesCifrados(context: Context, contrasena: String): Pair<ByteArray, ResumenRespaldoServidor> {
        require(contrasena.length >= 6) { "La contraseña debe tener al menos 6 caracteres." }

        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)
        require(prefs.tieneFamiliaConfigurada()) { "No hay ninguna familia activa para exportar." }

        val carga = JSONObject().apply {
            put("creadoEn", System.currentTimeMillis())
            put("idDispositivoLocal", prefs.idDispositivoLocal)
            put("nombreDispositivoLocal", prefs.nombreDispositivoLocal)
            if (prefs.avatarLocalJson.isNotBlank()) {
                put("avatarLocalJson", prefs.avatarLocalJson)
            }
            put("servidorNubeUrl", prefs.servidorNubeUrl)
            put("idFamilia", prefs.idFamilia)
            put("tokenDispositivoNube", prefs.tokenDispositivoNube)
            put("claveFamiliaBase64", prefs.claveFamiliaBase64)
            put("rolFamiliar", prefs.rolFamiliar.codigo)
        }.toString().toByteArray(Charsets.UTF_8)

        val sal = CriptoWan.generarBytesAleatorios(16)
        val clave = derivarClaveRespaldo(contrasena, sal)
        val paqueteCifrado = CriptoWan.cifrarBloqueGcm(clave, carga)

        val sobre = JSONObject().apply {
            put("formato", FORMATO)
            put("version", VERSION_FORMATO)
            put("kdf", "PBKDF2WithHmacSHA256")
            put("iteraciones", ITERACIONES_KDF)
            put("sal", CriptoWan.codificarBase64(sal))
            put("datos", CriptoWan.codificarBase64(paqueteCifrado))
        }

        val resumen = ResumenRespaldoServidor(
            idFamilia = prefs.idFamilia,
            nombreDispositivo = prefs.nombreDispositivoLocal,
            urlServidor = prefs.servidorNubeUrl
        )
        BaseDatosSync.obtener(appCtx).registrarEvento(
            "RESPALDO",
            "Copia cifrada exportada para la familia ${prefs.idFamilia}."
        )
        return sobre.toString(2).toByteArray(Charsets.UTF_8) to resumen
    }

    fun restaurarDesdeBytes(
        context: Context,
        contenidoArchivo: ByteArray,
        contrasena: String
    ): ResumenRespaldoServidor {
        require(contrasena.isNotEmpty()) { "Introduce la contraseña del respaldo." }

        val sobre = try {
            JSONObject(String(contenidoArchivo, Charsets.UTF_8))
        } catch (_: Exception) {
            throw IllegalArgumentException("El archivo no es una copia válida de Suricata Family.")
        }
        if (sobre.optString("formato") != FORMATO) {
            throw IllegalArgumentException("Este archivo pertenece a una versión anterior o no es válido.")
        }
        val iteraciones = sobre.optInt("iteraciones", ITERACIONES_KDF).coerceIn(10_000, 600_000)
        val sal = CriptoWan.decodificarBase64(sobre.optString("sal"))
        val datos = CriptoWan.decodificarBase64(sobre.optString("datos"))
        val clave = derivarClaveRespaldo(contrasena, sal, iteraciones)

        val claro = try {
            CriptoWan.descifrarBloqueGcm(clave, datos)
        } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("Contraseña incorrecta o archivo dañado.")
        }

        val json = JSONObject(String(claro, Charsets.UTF_8))
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)

        val idLocal = json.optString("idDispositivoLocal").trim()
        val nombre = json.optString("nombreDispositivoLocal").trim()
        val url = json.optString("servidorNubeUrl").trim()
        val idFam = json.optString("idFamilia").trim()
        val token = json.optString("tokenDispositivoNube").trim()
        val claveFam = json.optString("claveFamiliaBase64").trim()
        val rol = RolFamiliar.desdeCodigo(json.optString("rolFamiliar"))

        require(url.isNotBlank() && idFam.isNotBlank() && token.isNotBlank() && claveFam.isNotBlank()) {
            "El archivo de respaldo está incompleto."
        }

        if (idLocal.isNotBlank()) prefs.restaurarIdDispositivoLocal(idLocal)
        if (nombre.isNotBlank()) prefs.nombreDispositivoLocal = nombre
        val avatarRespaldo = json.optString("avatarLocalJson").trim()
        if (avatarRespaldo.isNotBlank()) prefs.avatarLocalJson = avatarRespaldo
        prefs.servidorNubeUrl = url
        prefs.idFamilia = idFam
        prefs.tokenDispositivoNube = token
        prefs.claveFamiliaBase64 = claveFam
        prefs.rolFamiliar = if (rol == RolFamiliar.SIN_CONFIGURAR) RolFamiliar.ADMIN else rol
        prefs.servicioActivo = true

        try {
            ClienteNubeSuricata.obtenerUbicacionesFamilia(appCtx)
        } catch (_: Exception) {
        }
        BaseDatosSync.obtener(appCtx).registrarEvento("RESPALDO", "Familia $idFam restaurada desde copia cifrada.")
        AvisosUi.notificarCambiosUi(appCtx)

        return ResumenRespaldoServidor(
            idFamilia = idFam,
            nombreDispositivo = prefs.nombreDispositivoLocal,
            urlServidor = url
        )
    }

    private fun derivarClaveRespaldo(
        contrasena: String,
        sal: ByteArray,
        iteraciones: Int = ITERACIONES_KDF
    ): ByteArray {
        val spec = PBEKeySpec(contrasena.toCharArray(), sal, iteraciones, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
