package suricata.family.app.datos

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.atomic.AtomicInteger

/**
 * Base de datos SQLite local de Suricata Family: caché de miembros familiares sincronizados
 * desde Cloudflare Workers y registro reciente de eventos (24 h).
 */
class BaseDatosSync(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    NOMBRE_BD,
    null,
    VERSION_BD
) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        crearTablaMiembros(db)
        crearTablaMensajesChat(db)
        db.execSQL(
            """
            CREATE TABLE historial_eventos (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp INTEGER NOT NULL,
                tipo TEXT NOT NULL,
                mensaje TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_eventos_fecha ON historial_eventos(timestamp DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 1) {
            onCreate(db)
            return
        }
        if (oldVersion < 8) {
            val tablasObsoletas = listOf(
                "archivos_sincronizados",
                "carpetas",
                "registro_notificaciones",
                "notif_apps_config",
                "dispositivos_confianza"
            )
            for (tabla in tablasObsoletas) {
                try {
                    db.execSQL("DROP TABLE IF EXISTS $tabla")
                } catch (_: Exception) {
                }
            }
            crearTablaMiembros(db)
        }
        if (oldVersion < 9) {
            try {
                db.execSQL("ALTER TABLE miembros_familia ADD COLUMN avatar_json TEXT NOT NULL DEFAULT ''")
            } catch (_: Exception) {
            }
            try {
                db.execSQL("ALTER TABLE miembros_familia ADD COLUMN avatar_local_json TEXT NOT NULL DEFAULT ''")
            } catch (_: Exception) {
            }
        }
        if (oldVersion < 10) {
            try {
                db.execSQL("ALTER TABLE miembros_familia ADD COLUMN mensaje_estado TEXT NOT NULL DEFAULT ''")
            } catch (_: Exception) {
            }
            try {
                db.execSQL("ALTER TABLE miembros_familia ADD COLUMN clave_publica_ecdh TEXT NOT NULL DEFAULT ''")
            } catch (_: Exception) {
            }
            crearTablaMensajesChat(db)
        }
    }

    private fun crearTablaMiembros(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS miembros_familia (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                id_dispositivo TEXT NOT NULL UNIQUE,
                nombre TEXT NOT NULL,
                rol_remoto TEXT NOT NULL DEFAULT 'CLIENTE',
                activo INTEGER NOT NULL DEFAULT 1,
                fecha_vinculacion INTEGER NOT NULL DEFAULT 0,
                ultima_conexion INTEGER NOT NULL DEFAULT 0,
                en_linea INTEGER NOT NULL DEFAULT 0,
                avatar_json TEXT NOT NULL DEFAULT '',
                avatar_local_json TEXT NOT NULL DEFAULT '',
                mensaje_estado TEXT NOT NULL DEFAULT '',
                clave_publica_ecdh TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
    }

    private fun crearTablaMensajesChat(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS mensajes_chat (
                id TEXT PRIMARY KEY,
                conversacion_id TEXT NOT NULL,
                remitente_id TEXT NOT NULL,
                destinatario_id TEXT NOT NULL DEFAULT '',
                texto TEXT NOT NULL,
                latitud REAL,
                longitud REAL,
                cifrado_ecdh INTEGER NOT NULL DEFAULT 0,
                timestamp_ms INTEGER NOT NULL,
                leido INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_conv_ts ON mensajes_chat(conversacion_id, timestamp_ms ASC)")
    }

    // --- Caché de miembros familiares ---

    fun sincronizarMiembrosDesdeNube(miembros: List<MiembroFamiliaUbicacion>, idLocal: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val idsVigentes = mutableSetOf<String>()
            val ahora = System.currentTimeMillis()
            for (m in miembros) {
                if (m.idDispositivo == idLocal) continue
                idsVigentes.add(m.idDispositivo)
                val existente = obtenerDispositivoPorIdRemoto(m.idDispositivo)
                val cv = ContentValues().apply {
                    put("id_dispositivo", m.idDispositivo)
                    put("nombre", m.nombre.ifBlank { "Miembro" })
                    put("rol_remoto", if (m.esAdmin) RolRemoto.SERVIDOR.codigo else RolRemoto.CLIENTE.codigo)
                    put("activo", 1)
                    put("fecha_vinculacion", existente?.fechaVinculacion ?: ahora)
                    put("ultima_conexion", m.ultimaVezMs)
                    put("en_linea", if (m.enLinea) 1 else 0)
                    put("avatar_json", m.avatarJson)
                    put("mensaje_estado", m.mensajeEstado.take(PreferenciasSeguras.MAX_CARACTERES_BURBUJA))
                    if (m.clavePublicaEcdh.isNotBlank()) {
                        put("clave_publica_ecdh", m.clavePublicaEcdh)
                    } else if (existente != null && existente.clavePublicaEcdh.isNotBlank()) {
                        put("clave_publica_ecdh", existente.clavePublicaEcdh)
                    } else {
                        put("clave_publica_ecdh", "")
                    }
                }
                if (existente != null) {
                    db.update("miembros_familia", cv, "id = ?", arrayOf(existente.id.toString()))
                } else {
                    db.insert("miembros_familia", null, cv)
                }
            }

            // Eliminar los miembros que ya no pertenecen a la familia en el servidor
            val actuales = listarDispositivosConfianza()
            for (prev in actuales) {
                if (!idsVigentes.contains(prev.idDispositivo)) {
                    db.delete("miembros_familia", "id = ?", arrayOf(prev.id.toString()))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun obtenerDispositivoPorIdRemoto(idDispositivo: String): DispositivoConfianza? {
        readableDatabase.query(
            "miembros_familia",
            null,
            "id_dispositivo = ?",
            arrayOf(idDispositivo),
            null,
            null,
            null
        ).use { c ->
            if (c.moveToFirst()) return leerMiembro(c)
        }
        return null
    }

    fun listarDispositivosConfianza(): List<DispositivoConfianza> {
        val lista = mutableListOf<DispositivoConfianza>()
        readableDatabase.query(
            "miembros_familia",
            null,
            null,
            null,
            null,
            null,
            "CASE WHEN rol_remoto = 'SERVIDOR' THEN 0 ELSE 1 END, id ASC"
        ).use { c ->
            while (c.moveToNext()) {
                lista.add(leerMiembro(c))
            }
        }
        return lista
    }

    fun listarDispositivosActivos(): List<DispositivoConfianza> =
        listarDispositivosConfianza().filter { it.activo }

    fun actualizarAvatarLocalMiembro(idDispositivo: String, avatarLocalJson: String) {
        val cv = ContentValues().apply {
            put("avatar_local_json", avatarLocalJson.trim())
        }
        writableDatabase.update("miembros_familia", cv, "id_dispositivo = ?", arrayOf(idDispositivo))
    }

    fun revocarDispositivoPorIdRemoto(idDispositivo: String) {
        writableDatabase.delete("miembros_familia", "id_dispositivo = ?", arrayOf(idDispositivo))
    }

    fun limpiarDispositivos() {
        writableDatabase.delete("miembros_familia", null, null)
    }

    private fun leerMiembro(c: Cursor): DispositivoConfianza {
        val idxAv = c.getColumnIndex("avatar_json")
        val idxAvLocal = c.getColumnIndex("avatar_local_json")
        val idxEst = c.getColumnIndex("mensaje_estado")
        val idxPub = c.getColumnIndex("clave_publica_ecdh")
        return DispositivoConfianza(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            idDispositivo = c.getString(c.getColumnIndexOrThrow("id_dispositivo")),
            nombre = c.getString(c.getColumnIndexOrThrow("nombre")),
            rolRemoto = RolRemoto.desdeCodigo(c.getString(c.getColumnIndexOrThrow("rol_remoto"))),
            activo = c.getInt(c.getColumnIndexOrThrow("activo")) != 0,
            fechaVinculacion = c.getLong(c.getColumnIndexOrThrow("fecha_vinculacion")),
            ultimaConexion = c.getLong(c.getColumnIndexOrThrow("ultima_conexion")),
            enLinea = c.getInt(c.getColumnIndexOrThrow("en_linea")) != 0,
            avatarJson = if (idxAv >= 0) c.getString(idxAv).orEmpty() else "",
            avatarLocalJson = if (idxAvLocal >= 0) c.getString(idxAvLocal).orEmpty() else "",
            mensajeEstado = if (idxEst >= 0) c.getString(idxEst).orEmpty() else "",
            clavePublicaEcdh = if (idxPub >= 0) c.getString(idxPub).orEmpty() else ""
        )
    }

    // --- Mensajes de chat local (caché descifrada) ---

    fun guardarMensajesChat(mensajes: List<MensajeChat>): List<MensajeChat> {
        if (mensajes.isEmpty()) return emptyList()
        val insertados = mutableListOf<MensajeChat>()
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (m in mensajes) {
                val cv = ContentValues().apply {
                    put("id", m.id)
                    put("conversacion_id", m.conversacionId)
                    put("remitente_id", m.remitenteId)
                    put("destinatario_id", m.destinatarioId)
                    put("texto", m.texto)
                    if (m.latitud != null) put("latitud", m.latitud) else putNull("latitud")
                    if (m.longitud != null) put("longitud", m.longitud) else putNull("longitud")
                    put("cifrado_ecdh", if (m.cifradoEcdh) 1 else 0)
                    put("timestamp_ms", m.timestampMs)
                    put("leido", if (m.leido) 1 else 0)
                }
                val rowId = db.insertWithOnConflict("mensajes_chat", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                if (rowId != -1L) {
                    insertados.add(m)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return insertados
    }

    fun listarMensajesConversacion(conversacionId: String, limite: Int = 200): List<MensajeChat> {
        val lista = mutableListOf<MensajeChat>()
        readableDatabase.rawQuery(
            """
            SELECT * FROM (
                SELECT * FROM mensajes_chat
                WHERE conversacion_id = ?
                ORDER BY timestamp_ms DESC
                LIMIT ?
            ) ORDER BY timestamp_ms ASC
            """.trimIndent(),
            arrayOf(conversacionId, limite.toString())
        ).use { c ->
            while (c.moveToNext()) {
                lista.add(leerMensajeChat(c))
            }
        }
        return lista
    }

    fun obtenerUltimoMensajeConversacion(conversacionId: String): MensajeChat? {
        readableDatabase.query(
            "mensajes_chat",
            null,
            "conversacion_id = ?",
            arrayOf(conversacionId),
            null,
            null,
            "timestamp_ms DESC",
            "1"
        ).use { c ->
            if (c.moveToFirst()) return leerMensajeChat(c)
        }
        return null
    }

    fun contarNoLeidosConversacion(conversacionId: String): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM mensajes_chat WHERE conversacion_id = ? AND leido = 0",
            arrayOf(conversacionId)
        ).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    fun contarNoLeidosTotales(): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM mensajes_chat WHERE leido = 0",
            null
        ).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    fun marcarConversacionLeida(conversacionId: String) {
        val cv = ContentValues().apply { put("leido", 1) }
        writableDatabase.update("mensajes_chat", cv, "conversacion_id = ? AND leido = 0", arrayOf(conversacionId))
    }

    fun obtenerUltimoTimestampChat(): Long {
        readableDatabase.rawQuery("SELECT MAX(timestamp_ms) FROM mensajes_chat", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0)
        }
        return 0L
    }

    fun limpiarMensajesChat() {
        writableDatabase.delete("mensajes_chat", null, null)
    }

    private fun leerMensajeChat(c: Cursor): MensajeChat {
        val idxLat = c.getColumnIndex("latitud")
        val idxLon = c.getColumnIndex("longitud")
        val lat = if (idxLat >= 0 && !c.isNull(idxLat)) c.getDouble(idxLat) else null
        val lon = if (idxLon >= 0 && !c.isNull(idxLon)) c.getDouble(idxLon) else null
        return MensajeChat(
            id = c.getString(c.getColumnIndexOrThrow("id")),
            conversacionId = c.getString(c.getColumnIndexOrThrow("conversacion_id")),
            remitenteId = c.getString(c.getColumnIndexOrThrow("remitente_id")),
            destinatarioId = c.getString(c.getColumnIndexOrThrow("destinatario_id")),
            texto = c.getString(c.getColumnIndexOrThrow("texto")),
            latitud = lat,
            longitud = lon,
            cifradoEcdh = c.getInt(c.getColumnIndexOrThrow("cifrado_ecdh")) != 0,
            timestampMs = c.getLong(c.getColumnIndexOrThrow("timestamp_ms")),
            leido = c.getInt(c.getColumnIndexOrThrow("leido")) != 0
        )
    }

    // --- Historial de eventos ---

    private val contadorInsercionesEvento = AtomicInteger(0)

    fun registrarEvento(tipo: String, mensaje: String) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("timestamp", System.currentTimeMillis())
            put("tipo", tipo)
            put("mensaje", mensaje)
        }
        db.insert("historial_eventos", null, cv)
        if (contadorInsercionesEvento.incrementAndGet() % 25 == 0) {
            val hace7Dias = System.currentTimeMillis() - (7L * 24L * 60L * 60L * 1000L)
            db.execSQL(
                """
                DELETE FROM historial_eventos
                WHERE timestamp < ?
                   OR id NOT IN (
                       SELECT id FROM historial_eventos ORDER BY timestamp DESC LIMIT 2000
                   )
                """.trimIndent(),
                arrayOf(hace7Dias.toString())
            )
        }
    }

    fun listarEventosUltimas24Horas(limite: Int = 2000): List<RegistroEvento> {
        val desdeMs = System.currentTimeMillis() - (24L * 60L * 60L * 1000L)
        val lista = mutableListOf<RegistroEvento>()
        readableDatabase.query(
            "historial_eventos",
            null,
            "timestamp >= ?",
            arrayOf(desdeMs.toString()),
            null,
            null,
            "timestamp DESC",
            limite.toString()
        ).use { c ->
            while (c.moveToNext()) {
                lista.add(
                    RegistroEvento(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        timestamp = c.getLong(c.getColumnIndexOrThrow("timestamp")),
                        tipo = c.getString(c.getColumnIndexOrThrow("tipo")),
                        mensaje = c.getString(c.getColumnIndexOrThrow("mensaje"))
                    )
                )
            }
        }
        return lista
    }

    fun limpiarEventos() {
        writableDatabase.delete("historial_eventos", null, null)
    }

    companion object {
        private const val NOMBRE_BD = "suricata.db"
        private const val VERSION_BD = 10

        @Volatile
        private var instancia: BaseDatosSync? = null

        fun obtener(context: Context): BaseDatosSync {
            return instancia ?: synchronized(this) {
                instancia ?: BaseDatosSync(context.applicationContext).also { instancia = it }
            }
        }
    }
}
