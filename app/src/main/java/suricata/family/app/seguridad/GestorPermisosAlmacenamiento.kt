package suricata.family.app.seguridad

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import suricata.family.app.datos.SesionBloqueo

/**
 * Gestiona la exención de optimización de batería para mantener activo el túnel
 * y el servidor en segundo plano.
 */
object GestorPermisosAlmacenamiento {

    fun estaBateriaSinRestricciones(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    @SuppressLint("BatteryLife")
    fun solicitarBateriaSinRestricciones(activity: Activity) {
        SesionBloqueo.iniciarFlujoExterno()
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${activity.packageName}")
            }
            activity.startActivity(intent)
        } catch (_: Exception) {
            try {
                activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }
}
