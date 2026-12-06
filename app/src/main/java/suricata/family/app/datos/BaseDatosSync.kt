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
                avatar_local_json TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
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
            avatarLocalJson = if (idxAvLocal >= 0) c.getString(idxAvLocal).orEmpty() else ""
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
        private const val VERSION_BD = 9

        @Volatile
        private var instancia: BaseDatosSync? = null

        fun obtener(context: Context): BaseDatosSync {
            return instancia ?: synchronized(this) {
                instancia ?: BaseDatosSync(context.applicationContext).also { instancia = it }
            }
        }
    }
}
