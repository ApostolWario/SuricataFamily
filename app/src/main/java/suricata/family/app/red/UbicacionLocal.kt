package suricata.family.app.red

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import org.json.JSONObject
import suricata.family.app.datos.BaseDatosSync
import suricata.family.app.datos.PreferenciasSeguras
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class UbicacionRemotaCliente(
    val latitud: Double,
    val longitud: Double,
    val precisionMetros: Float,
    val altitud: Double,
    val proveedor: String,
    val timestampUbicacion: Long
)

/**
 * Lectura de ubicación local del dispositivo para mostrarla en el mapa propio
 * y subirla cifrada (AES-256-GCM) a la familia.
 */
object UbicacionLocal {

    fun tienePermisoUbicacion(context: Context): Boolean {
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun tienePermisoUbicacionFondo(context: Context): Boolean {
        if (!tienePermisoUbicacion(context)) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @Suppress("MissingPermission")
    fun obtenerUbicacion(
        context: Context,
        validarCompartirHabilitado: Boolean
    ): UbicacionRemotaCliente {
        val prefs = PreferenciasSeguras(context)
        if (validarCompartirHabilitado && !prefs.compartirUbicacionConServidor) {
            throw IllegalStateException(
                "Ubicación compartida desactivada en este dispositivo. Activa «Compartir mi ubicación» en Ajustes."
            )
        }
        val tieneFine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val tieneCoarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!tieneFine && !tieneCoarse) {
            throw IllegalStateException("Suricata Family no tiene concedido el permiso de ubicación en Android.")
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: throw IllegalStateException("Servicio de ubicación no disponible en este dispositivo.")

        val proveedoresPreferidos = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            proveedoresPreferidos.add(LocationManager.FUSED_PROVIDER)
        }
        if (tieneFine) {
            proveedoresPreferidos.add(LocationManager.GPS_PROVIDER)
        }
        proveedoresPreferidos.add(LocationManager.NETWORK_PROVIDER)

        var ubicacion: Location? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            for (prov in proveedoresPreferidos) {
                val habilitado = try {
                    lm.isProviderEnabled(prov)
                } catch (_: Exception) {
                    false
                }
                if (!habilitado) continue
                val ref = AtomicReference<Location?>(null)
                val latch = CountDownLatch(1)
                val cancel = CancellationSignal()
                try {
                    lm.getCurrentLocation(prov, cancel, context.mainExecutor) { loc ->
                        ref.set(loc)
                        latch.countDown()
                    }
                    latch.await(6, TimeUnit.SECONDS)
                } catch (_: Exception) {
                } finally {
                    try {
                        cancel.cancel()
                    } catch (_: Exception) {
                    }
                }
                val obtenida = ref.get()
                if (obtenida != null) {
                    ubicacion = obtenida
                    break
                }
            }
        }

        if (ubicacion == null) {
            val candidatos = mutableListOf<Location>()
            val todosProveedores = try {
                lm.getProviders(true)
            } catch (_: Exception) {
                emptyList()
            }
            for (prov in (proveedoresPreferidos + todosProveedores).distinct()) {
                try {
                    lm.getLastKnownLocation(prov)?.let { candidatos.add(it) }
                } catch (_: Exception) {
                }
            }
            ubicacion = candidatos.maxByOrNull { it.time }
        }

        val loc = ubicacion
            ?: throw IllegalStateException(
                "No se obtuvo lectura GPS/red todavía. Comprueba que la Ubicación del teléfono esté encendida y con señal."
            )

        val proveedorLegible = when (loc.provider?.lowercase()) {
            "gps" -> "GPS"
            "network" -> "Red / Wi-Fi"
            "fused" -> "Combinado (GPS + Red)"
            "passive" -> "Última lectura del sistema"
            else -> loc.provider ?: "Desconocido"
        }

        return UbicacionRemotaCliente(
            latitud = loc.latitude,
            longitud = loc.longitude,
            precisionMetros = loc.accuracy,
            altitud = if (loc.hasAltitude()) loc.altitude else 0.0,
            proveedor = proveedorLegible,
            timestampUbicacion = if (loc.time > 0L) loc.time else System.currentTimeMillis()
        )
    }

    fun construirRespuestaUbicacionJson(
        context: Context,
        solicitante: String = "un dispositivo vinculado"
    ): JSONObject {
        return try {
            val u = obtenerUbicacion(context, validarCompartirHabilitado = true)
            BaseDatosSync.obtener(context).registrarEvento(
                "UBICACION",
                "Ubicación compartida con $solicitante (${u.proveedor}, ±${u.precisionMetros.toInt()} m)."
            )
            JSONObject().apply {
                put("estado", "LOCATION_OK")
                put("latitud", u.latitud)
                put("longitud", u.longitud)
                put("precisionMetros", u.precisionMetros.toDouble())
                put("altitud", u.altitud)
                put("proveedor", u.proveedor)
                put("timestampUbicacion", u.timestampUbicacion)
            }
        } catch (e: Exception) {
            JSONObject().apply {
                put("estado", "ERROR")
                put("mensaje", e.message ?: "No se pudo obtener la ubicación del dispositivo.")
            }
        }
    }
}
