package suricata.family.app.datos

import suricata.family.app.red.UbicacionRemotaCliente

/**
 * Rol automático dentro del grupo familiar de Suricata Family:
 * - [ADMIN]: crea la familia, genera invitaciones de 1 uso y gestiona miembros.
 * - [CLIENTE]: se une mediante QR o enlace de invitación, comparte su ubicación cifrada y ve a toda la familia.
 */
enum class RolFamiliar(val codigo: String, val etiqueta: String) {
    SIN_CONFIGURAR("SIN_CONFIGURAR", "Sin configurar"),
    ADMIN("ADMIN", "Admin"),
    CLIENTE("CLIENTE", "Cliente");

    companion object {
        fun desdeCodigo(codigo: String?): RolFamiliar {
            return entries.firstOrNull { it.codigo == codigo } ?: SIN_CONFIGURAR
        }
    }
}

/**
 * Rol del dispositivo remoto dentro de la familia.
 */
enum class RolRemoto(val codigo: String, val etiqueta: String) {
    CLIENTE("CLIENTE", "Cliente"),
    SERVIDOR("SERVIDOR", "Admin");

    companion object {
        fun desdeCodigo(codigo: String?): RolRemoto {
            return entries.firstOrNull { it.codigo == codigo } ?: CLIENTE
        }
    }
}

/**
 * Caché local de un miembro familiar sincronizado desde el Worker (nombres y coordenadas descifradas localmente).
 */
data class DispositivoConfianza(
    val id: Long = 0L,
    val idDispositivo: String,
    val nombre: String,
    val rolRemoto: RolRemoto = RolRemoto.CLIENTE,
    val activo: Boolean = true,
    val fechaVinculacion: Long = System.currentTimeMillis(),
    val ultimaConexion: Long = 0L,
    val enLinea: Boolean = false,
    val avatarJson: String = "",
    val avatarLocalJson: String = "",
    val mensajeEstado: String = "",
    val clavePublicaEcdh: String = ""
) {
    fun avatarEfectivo(): AvatarMiembro {
        val raw = avatarLocalJson.ifBlank { avatarJson }
        return AvatarMiembro.desdeJson(raw, idDispositivo, nombre)
    }

    fun tieneAvatarLocalPersonalizado(): Boolean = avatarLocalJson.isNotBlank()
}

/**
 * Estado descifrado de un miembro familiar devuelto por el Worker HTTPS.
 */
data class MiembroFamiliaUbicacion(
    val idDispositivo: String,
    val nombre: String,
    val esAdmin: Boolean,
    val enLinea: Boolean,
    val ultimaVezMs: Long = 0L,
    val ubicacion: UbicacionRemotaCliente? = null,
    val error: String = "",
    val avatarJson: String = "",
    val mensajeEstado: String = "",
    val clavePublicaEcdh: String = ""
)

/**
 * Mensaje de chat cifrado E2EE almacenado en caché local SQLite.
 * - `conversacionId == ""` indica el chat grupal familiar.
 * - `conversacionId == idDispositivo` indica chat privado 1-a-1 con ese miembro.
 */
data class MensajeChat(
    val id: String,
    val conversacionId: String,
    val remitenteId: String,
    val destinatarioId: String,
    val texto: String,
    val latitud: Double? = null,
    val longitud: Double? = null,
    val cifradoEcdh: Boolean = false,
    val timestampMs: Long,
    val leido: Boolean = true
) {
    fun tieneUbicacion(): Boolean = latitud != null && longitud != null
}

/**
 * Invitación temporal de un solo uso emitida por el Worker.
 */
data class InvitacionActiva(
    val idFamilia: String,
    val codigo: String,
    val expiraEnMs: Long
)

/**
 * Evento registrado en el historial visible dentro de la app.
 */
data class RegistroEvento(
    val id: Long = 0L,
    val timestamp: Long,
    val tipo: String,
    val mensaje: String
)
