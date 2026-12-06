package suricata.family.app.red

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.PreferenciasSeguras
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * Cliente ligero sobre la API REST v4 de Cloudflare (`api.cloudflare.com`) para aprovisionar
 * automáticamente el backend de Suricata Family sin terminal ni PC:
 *
 * 1. Verifica el API Token y obtiene el Account ID (o usa el proporcionado manualmente).
 * 2. Busca o crea la base de datos D1 (`suricata-family-db`).
 * 3. Aplica las sentencias de `assets/worker/schema.sql` sobre D1 (`IF NOT EXISTS`, idempotente).
 * 4. Comprueba o registra el subdominio `*.workers.dev` de la cuenta.
 * 5. Despliega el Worker ES Module (`assets/worker/index.js`) con el binding D1 `DB`.
 * 6. Habilita la ruta `workers.dev` y verifica `/api/health`.
 *
 * Seguridad: el API Token solo vive en memoria durante el despliegue; jamás se guarda en
 * preferencias ni en disco.
 */
object DesplegadorCloudflare {

    private const val API_BASE = "https://api.cloudflare.com/client/v4"
    private const val TIMEOUT_CONEXION_MS = 15_000
    private const val TIMEOUT_LECTURA_MS = 30_000

    const val NOMBRE_WORKER_DEFECTO = "suricata-family-worker"
    const val NOMBRE_DB_DEFECTO = "suricata-family-db"
    const val URL_PANEL_TOKENS = "https://dash.cloudflare.com/profile/api-tokens"
    const val URL_CREAR_TOKEN_PREFILL =
        "https://dash.cloudflare.com/profile/api-tokens?permissionGroupKeys=%5B%7B%22key%22%3A%22account_settings%22%2C%22type%22%3A%22read%22%7D%2C%7B%22key%22%3A%22workers_scripts%22%2C%22type%22%3A%22edit%22%7D%2C%7B%22key%22%3A%22d1%22%2C%22type%22%3A%22edit%22%7D%5D&accountId=%2A&name=Suricata+Family"

    enum class PasoWizard(val indice: Int, val titulo: String) {
        TOKEN_Y_CUENTA(0, "Verificar API Token y cuenta"),
        BASE_D1(1, "Crear o reutilizar base de datos D1"),
        ESQUEMA_SQL(2, "Aplicar esquema SQL (families, members, invites, messages)"),
        SUBDOMINIO(3, "Comprobar subdominio workers.dev"),
        DESPLEGAR_WORKER(4, "Desplegar Worker con binding DB"),
        VERIFICAR_SALUD(5, "Activar ruta HTTPS y comprobar /api/health")
    }

    enum class EstadoPaso {
        PENDIENTE,
        EN_PROGRESO,
        COMPLETADO,
        ERROR
    }

    data class ConfigDespliegue(
        val apiToken: String,
        val accountIdOpcional: String = "",
        val nombreWorker: String = NOMBRE_WORKER_DEFECTO,
        val nombreDb: String = NOMBRE_DB_DEFECTO,
        val subdominioOpcional: String = ""
    )

    data class ResultadoDespliegue(
        val urlWorker: String,
        val accountId: String,
        val databaseId: String,
        val subdominio: String,
        val saludOkAhora: Boolean,
        val avisoSsl: String = ""
    )

    fun desplegarAutomaticamente(
        context: Context,
        config: ConfigDespliegue,
        onProgreso: (PasoWizard, EstadoPaso, String) -> Unit
    ): ResultadoDespliegue {
        val appCtx = context.applicationContext
        val token = config.apiToken.trim()
        require(token.length >= 20) { "Introduce un API Token de Cloudflare válido." }

        val nombreWorker = normalizarNombreCloudflare(config.nombreWorker, NOMBRE_WORKER_DEFECTO)
        val nombreDb = normalizarNombreCloudflare(config.nombreDb, NOMBRE_DB_DEFECTO)
        val scriptJs = leerAssetTexto(appCtx, "worker/index.js")
        val schemaSql = leerAssetTexto(appCtx, "worker/schema.sql")
        require(scriptJs.isNotBlank() && schemaSql.isNotBlank()) {
            "No se encontraron los archivos internos del Worker en el APK."
        }

        // Paso 1: Verificar token y obtener Account ID
        val accountId = ejecutarPaso(PasoWizard.TOKEN_Y_CUENTA, onProgreso) {
            val verify = apiJson("GET", "$API_BASE/user/tokens/verify", token, null)
            val statusToken = verify.optJSONObject("result")?.optString("status").orEmpty()
            if (statusToken.isNotBlank() && !statusToken.equals("active", ignoreCase = true)) {
                throw IllegalStateException("El API Token no está activo (estado: $statusToken).")
            }
            val manual = config.accountIdOpcional.trim()
            if (manual.isNotEmpty()) {
                require(manual.matches(Regex("^[a-fA-F0-9]{32}$"))) {
                    "El Account ID manual debe tener 32 caracteres hexadecimales."
                }
                manual to "Token activo · usando Account ID manual"
            } else {
                val accResp = try {
                    apiJson("GET", "$API_BASE/accounts?per_page=20", token, null)
                } catch (e: Exception) {
                    throw IllegalStateException(
                        "No se pudo leer tu Account ID (${e.message}). Añade el permiso «Account Settings: Read» al token o pega tu Account ID en Opciones avanzadas."
                    )
                }
                val arr = accResp.optJSONArray("result")
                if (arr == null || arr.length() == 0) {
                    throw IllegalStateException(
                        "El token no tiene acceso a ninguna cuenta. Revisa sus permisos o introduce el Account ID en Opciones avanzadas."
                    )
                }
                val primera = arr.getJSONObject(0)
                val id = primera.getString("id")
                val nombreCuenta = primera.optString("name").ifBlank { id.take(8) }
                id to "Token válido · cuenta «$nombreCuenta»"
            }
        }

        // Paso 2: Buscar o crear D1
        val databaseId = ejecutarPaso(PasoWizard.BASE_D1, onProgreso) {
            val existente = buscarBaseD1(accountId, nombreDb, token)
            if (existente != null) {
                existente to "Base «$nombreDb» ya existía (reutilizada)"
            } else {
                try {
                    val creada = apiJson(
                        "POST",
                        "$API_BASE/accounts/$accountId/d1/database",
                        token,
                        JSONObject().put("name", nombreDb)
                    )
                    val uuid = creada.optJSONObject("result")?.optString("uuid").orEmpty()
                    if (uuid.isBlank()) {
                        throw IllegalStateException("Cloudflare no devolvió el UUID de la base D1.")
                    }
                    uuid to "Base «$nombreDb» creada"
                } catch (e: Exception) {
                    // Si ya existía pero no se pudo listar antes, intentar buscarla otra vez
                    val reintento = buscarBaseD1(accountId, nombreDb, token)
                    if (reintento != null) {
                        reintento to "Base «$nombreDb» reutilizada"
                    } else {
                        throw IllegalStateException(
                            "Error creando D1 «$nombreDb»: ${e.message}. Verifica el permiso «D1: Edit» en tu token."
                        )
                    }
                }
            }
        }

        // Paso 3: Aplicar schema.sql sentencia por sentencia (IF NOT EXISTS)
        ejecutarPaso(PasoWizard.ESQUEMA_SQL, onProgreso) {
            val sentencias = dividirSentenciasSql(schemaSql)
            require(sentencias.isNotEmpty()) { "El esquema SQL está vacío." }
            for (sql in sentencias) {
                apiJson(
                    "POST",
                    "$API_BASE/accounts/$accountId/d1/database/$databaseId/query",
                    token,
                    JSONObject().put("sql", sql)
                )
            }
            Unit to "${sentencias.size} sentencias SQL aplicadas"
        }

        // Paso 4: Comprobar o registrar subdominio workers.dev
        var subdominioNuevo = false
        val subdominio = ejecutarPaso(PasoWizard.SUBDOMINIO, onProgreso) {
            val actual = obtenerSubdominioWorkers(accountId, token)
            if (!actual.isNullOrBlank()) {
                actual to "Subdominio: $actual.workers.dev"
            } else {
                val candidato = normalizarNombreCloudflare(
                    config.subdominioOpcional,
                    generarSubdominioUnico()
                )
                val registrado = registrarSubdominioWorkers(accountId, candidato, token)
                subdominioNuevo = true
                registrado to "Subdominio nuevo registrado: $registrado.workers.dev"
            }
        }

        // Paso 5: Subir Worker ES Module con binding DB -> D1
        ejecutarPaso(PasoWizard.DESPLEGAR_WORKER, onProgreso) {
            subirWorkerConBindingD1(
                accountId = accountId,
                nombreWorker = nombreWorker,
                databaseId = databaseId,
                scriptJs = scriptJs,
                token = token
            )
            Unit to "Worker «$nombreWorker» publicado con binding DB"
        }

        // Paso 6: Habilitar ruta workers.dev y verificar /api/health
        val urlFinal = PreferenciasSeguras.normalizarUrlServidor(
            "https://$nombreWorker.$subdominio.workers.dev"
        )
        var saludOk = false
        var avisoSsl = ""
        ejecutarPaso(PasoWizard.VERIFICAR_SALUD, onProgreso) {
            apiJson(
                "POST",
                "$API_BASE/accounts/$accountId/workers/scripts/$nombreWorker/subdomain",
                token,
                JSONObject().put("enabled", true)
            )
            // En subdominios workers.dev recién creados, esperar unos segundos antes de la primera
            // consulta evita que Android cachee un NXDOMAIN negativo antes de que Cloudflare propague DNS.
            if (subdominioNuevo) {
                try {
                    Thread.sleep(6_000L)
                } catch (_: InterruptedException) {
                }
            }
            val maxIntentos = if (subdominioNuevo) 6 else 4
            val pausaEntreIntentosMs = if (subdominioNuevo) 4_000L else 2_500L
            for (intento in 1..maxIntentos) {
                try {
                    if (ClienteNubeSuricata.comprobarSaludServidor(urlFinal)) {
                        saludOk = true
                        break
                    }
                } catch (_: Exception) {
                }
                if (intento < maxIntentos) {
                    try {
                        Thread.sleep(pausaEntreIntentosMs)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
            if (saludOk) {
                Unit to "En línea · $urlFinal"
            } else {
                avisoSsl = if (subdominioNuevo) {
                    "El Worker quedó desplegado, pero el subdominio nuevo «$subdominio.workers.dev» todavía se está propagando en DNS. Si tu cuenta de Cloudflare es nueva, confirma también tu email de verificación, espera 1-2 minutos (o alterna Wi-Fi/datos) y pulsa «Probar» antes de crear la familia."
                } else {
                    "El Worker quedó desplegado. Si Cloudflare aún está propagando el certificado HTTPS, espera 1-2 minutos y pulsa «Probar»."
                }
                Unit to "Desplegado (esperando propagación DNS/HTTPS)"
            }
        }

        BaseDatosSync.obtener(appCtx).registrarEvento(
            "SERVIDOR",
            "Worker «$nombreWorker» y D1 «$nombreDb» desplegados automáticamente en Cloudflare."
        )

        return ResultadoDespliegue(
            urlWorker = urlFinal,
            accountId = accountId,
            databaseId = databaseId,
            subdominio = subdominio,
            saludOkAhora = saludOk,
            avisoSsl = avisoSsl
        )
    }

    private fun <T> ejecutarPaso(
        paso: PasoWizard,
        onProgreso: (PasoWizard, EstadoPaso, String) -> Unit,
        bloque: () -> Pair<T, String>
    ): T {
        onProgreso(paso, EstadoPaso.EN_PROGRESO, paso.titulo + "…")
        return try {
            val (valor, detalle) = bloque()
            onProgreso(paso, EstadoPaso.COMPLETADO, detalle)
            valor
        } catch (e: Exception) {
            onProgreso(paso, EstadoPaso.ERROR, e.message ?: "Error en este paso")
            throw e
        }
    }

    private fun buscarBaseD1(accountId: String, nombreDb: String, token: String): String? {
        return try {
            val q = URLEncoder.encode(nombreDb, "UTF-8")
            val resp = apiJson("GET", "$API_BASE/accounts/$accountId/d1/database?name=$q&per_page=50", token, null)
            val arr = resp.optJSONArray("result") ?: return null
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("name").equals(nombreDb, ignoreCase = true)) {
                    val uuid = obj.optString("uuid").trim()
                    if (uuid.isNotEmpty()) return uuid
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun obtenerSubdominioWorkers(accountId: String, token: String): String? {
        return try {
            val resp = apiJson("GET", "$API_BASE/accounts/$accountId/workers/subdomain", token, null)
            resp.optJSONObject("result")?.optString("subdomain")?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun registrarSubdominioWorkers(accountId: String, candidatoInicial: String, token: String): String {
        val intentos = listOf(
            candidatoInicial,
            generarSubdominioUnico(),
            generarSubdominioUnico()
        ).distinct()
        var ultimoError: Exception? = null
        for (sub in intentos) {
            try {
                val resp = apiJson(
                    "PUT",
                    "$API_BASE/accounts/$accountId/workers/subdomain",
                    token,
                    JSONObject().put("subdomain", sub)
                )
                val res = resp.optJSONObject("result")?.optString("subdomain")?.trim().orEmpty()
                return res.ifBlank { sub }
            } catch (e: Exception) {
                ultimoError = e
            }
        }
        throw IllegalStateException(
            "No se pudo registrar el subdominio workers.dev: ${ultimoError?.message ?: "error desconocido"}"
        )
    }

    private fun subirWorkerConBindingD1(
        accountId: String,
        nombreWorker: String,
        databaseId: String,
        scriptJs: String,
        token: String
    ) {
        val boundary = "----SuricataCfBoundary${generarSufijoHex(8)}"
        val metadata = JSONObject().apply {
            put("main_module", "index.js")
            put("compatibility_date", "2026-01-01")
            put(
                "bindings",
                JSONArray().put(
                    JSONObject().apply {
                        put("type", "d1")
                        put("name", "DB")
                        put("id", databaseId)
                    }
                )
            )
        }.toString()

        val bodyOut = ByteArrayOutputStream()
        fun escribir(texto: String) {
            bodyOut.write(texto.toByteArray(Charsets.UTF_8))
        }
        escribir("--$boundary\r\n")
        escribir("Content-Disposition: form-data; name=\"metadata\"\r\n")
        escribir("Content-Type: application/json\r\n\r\n")
        escribir(metadata)
        escribir("\r\n--$boundary\r\n")
        escribir("Content-Disposition: form-data; name=\"index.js\"; filename=\"index.js\"\r\n")
        escribir("Content-Type: application/javascript+module\r\n\r\n")
        escribir(scriptJs)
        escribir("\r\n--$boundary--\r\n")

        val payload = bodyOut.toByteArray()
        val urlStr = "$API_BASE/accounts/$accountId/workers/scripts/$nombreWorker"
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = TIMEOUT_CONEXION_MS
            readTimeout = TIMEOUT_LECTURA_MS
            useCaches = false
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("User-Agent", "SuricataFamily-Android/1.0")
        }
        try {
            conn.outputStream.use { os ->
                os.write(payload)
                os.flush()
            }
            leerYValidarRespuestaCloudflare(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun apiJson(
        metodo: String,
        urlStr: String,
        token: String,
        cuerpo: JSONObject?
    ): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = metodo
            connectTimeout = TIMEOUT_CONEXION_MS
            readTimeout = TIMEOUT_LECTURA_MS
            useCaches = false
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "SuricataFamily-Android/1.0")
            if (cuerpo != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (cuerpo != null) {
                conn.outputStream.use { os ->
                    os.write(cuerpo.toString().toByteArray(Charsets.UTF_8))
                    os.flush()
                }
            }
            return leerYValidarRespuestaCloudflare(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun leerYValidarRespuestaCloudflare(conn: HttpURLConnection): JSONObject {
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
        val okFlag = json.optBoolean("success", code in 200..299)
        if (code !in 200..299 || !okFlag) {
            val errores = json.optJSONArray("errors")
            val primerErr = if (errores != null && errores.length() > 0) {
                val obj = errores.optJSONObject(0)
                val c = obj?.optInt("code", 0) ?: 0
                val m = obj?.optString("message").orEmpty()
                if (c > 0 && m.isNotBlank()) "$m (código $c)" else m
            } else {
                ""
            }
            val msg = primerErr.ifBlank { "Error de Cloudflare (HTTP $code)." }
            throw IllegalStateException(msg)
        }
        return json
    }

    private fun leerAssetTexto(context: Context, ruta: String): String {
        return context.assets.open(ruta).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    internal fun dividirSentenciasSql(schemaSql: String): List<String> {
        val sinComentarios = schemaSql
            .lineSequence()
            .filter { !it.trim().startsWith("--") }
            .joinToString("\n")
        return sinComentarios
            .split(";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun normalizarNombreCloudflare(raw: String, defecto: String): String {
        val limpio = raw.trim().lowercase()
            .replace(Regex("[^a-z0-9-]"), "-")
            .replace(Regex("-{2,}"), "-")
            .trim('-')
        return if (limpio.length in 3..48) limpio else defecto
    }

    private fun generarSubdominioUnico(): String {
        val tiempoUtcBase36 = System.currentTimeMillis().toString(36).lowercase()
        val aleatorio = generarSufijoHex(3)
        return "$tiempoUtcBase36-$aleatorio"
    }

    private fun generarSufijoHex(bytes: Int): String {
        val buf = ByteArray(bytes)
        SecureRandom().nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }
}
