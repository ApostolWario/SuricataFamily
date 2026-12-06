package suricata.family.app.red

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import suricata.family.app.R
import suricata.family.app.datos.SesionBloqueo
import java.util.concurrent.ExecutorService

/**
 * Asistente paso a paso para crear automáticamente en la cuenta de Cloudflare del usuario
 * la base de datos D1, las tablas SQL, el Worker con binding `DB` y la ruta HTTPS `workers.dev`
 * usando únicamente un API Token temporal.
 */
object DialogoWizardCloudflare {

    fun mostrar(
        activity: Activity,
        ejecutor: ExecutorService,
        onDespliegueCompletado: (urlWorker: String, crearFamiliaAhora: Boolean) -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        val colorFondo = activity.getColor(R.color.superficie_tarjeta)
        val colorInput = activity.getColor(R.color.superficie_input)
        val colorBorde = activity.getColor(R.color.borde_tarjeta)
        val colorTinta = activity.getColor(R.color.tinta)
        val colorSuave = activity.getColor(R.color.tinta_suave)
        val colorMenta = activity.getColor(R.color.menta_neon)
        val colorLavanda = activity.getColor(R.color.lavanda_etiqueta)
        val colorAviso = activity.getColor(R.color.melocoton_acento)
        val colorRojo = activity.getColor(R.color.rojo_alerta)

        val scroll = ScrollView(activity).apply {
            setBackgroundColor(colorFondo)
        }
        val raiz = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        scroll.addView(raiz)

        // 1. Guía rápida de permisos del API Token
        val cajaGuia = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(colorInput)
                setStroke(dp(1), colorBorde)
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val txtGuiaTitulo = TextView(activity).apply {
            text = activity.getString(R.string.wizard_permisos_titulo)
            setTextColor(colorLavanda)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
        }
        val txtGuiaDetalle = TextView(activity).apply {
            text = activity.getString(R.string.wizard_permisos_detalle)
            setTextColor(colorSuave)
            textSize = 11.5f
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val btnAbrirPanelTokens = Button(activity).apply {
            text = activity.getString(R.string.wizard_btn_abrir_tokens)
            isAllCaps = false
            setTextColor(colorTinta)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.fondo_boton_secundario_verde)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { topMargin = dp(8) }
            setOnClickListener {
                SesionBloqueo.iniciarFlujoExterno()
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DesplegadorCloudflare.URL_PANEL_TOKENS)))
                } catch (_: Exception) {
                    SesionBloqueo.finalizarFlujoExterno()
                    Toast.makeText(activity, "No se encontró un navegador para abrir Cloudflare.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        cajaGuia.addView(txtGuiaTitulo)
        cajaGuia.addView(txtGuiaDetalle)
        cajaGuia.addView(btnAbrirPanelTokens)
        raiz.addView(cajaGuia)

        // 2. Campo API Token + mostrar/ocultar
        val lblToken = TextView(activity).apply {
            text = activity.getString(R.string.wizard_lbl_token)
            setTextColor(colorTinta)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        raiz.addView(lblToken)

        val filaToken = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        var tokenVisible = false
        val edtToken = EditText(activity).apply {
            hint = activity.getString(R.string.wizard_hint_token)
            setHintTextColor(colorSuave)
            setTextColor(colorTinta)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = GradientDrawable().apply {
                setColor(colorInput)
                setStroke(dp(1), colorBorde)
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnVerToken = Button(activity).apply {
            text = activity.getString(R.string.wizard_btn_ver)
            isAllCaps = false
            setTextColor(colorTinta)
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.fondo_boton_secundario_verde)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(40)).apply { marginStart = dp(6) }
            setOnClickListener {
                tokenVisible = !tokenVisible
                edtToken.inputType = if (tokenVisible) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                edtToken.typeface = Typeface.MONOSPACE
                edtToken.setSelection(edtToken.text.length)
                text = activity.getString(if (tokenVisible) R.string.wizard_btn_ocultar else R.string.wizard_btn_ver)
            }
        }
        filaToken.addView(edtToken)
        filaToken.addView(btnVerToken)
        raiz.addView(filaToken)

        val txtNotaSeguridad = TextView(activity).apply {
            text = activity.getString(R.string.wizard_nota_seguridad)
            setTextColor(colorSuave)
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        raiz.addView(txtNotaSeguridad)

        // 3. Opciones avanzadas desplegables
        fun crearInputAvanzado(placeholder: String, valorInicial: String = ""): EditText = EditText(activity).apply {
            hint = placeholder
            setText(valorInicial)
            setHintTextColor(colorSuave)
            setTextColor(colorTinta)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = GradientDrawable().apply {
                setColor(colorInput)
                setStroke(dp(1), colorBorde)
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }

        val panelAvanzado = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val edtAccountId = crearInputAvanzado(activity.getString(R.string.wizard_hint_account))
        val edtNombreWorker = crearInputAvanzado(activity.getString(R.string.wizard_hint_worker), DesplegadorCloudflare.NOMBRE_WORKER_DEFECTO)
        val edtNombreDb = crearInputAvanzado(activity.getString(R.string.wizard_hint_db), DesplegadorCloudflare.NOMBRE_DB_DEFECTO)
        val edtSubdominio = crearInputAvanzado(activity.getString(R.string.wizard_hint_sub))
        panelAvanzado.addView(edtAccountId)
        panelAvanzado.addView(edtNombreWorker)
        panelAvanzado.addView(edtNombreDb)
        panelAvanzado.addView(edtSubdominio)

        val btnToggleAvanzado = TextView(activity).apply {
            text = activity.getString(R.string.wizard_avanzado_cerrado)
            setTextColor(colorMenta)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(4))
            setOnClickListener {
                val abrir = panelAvanzado.visibility != View.VISIBLE
                panelAvanzado.visibility = if (abrir) View.VISIBLE else View.GONE
                text = activity.getString(if (abrir) R.string.wizard_avanzado_abierto else R.string.wizard_avanzado_cerrado)
            }
        }
        raiz.addView(btnToggleAvanzado)
        raiz.addView(panelAvanzado)

        // 4. Lista de progreso en tiempo real (6 pasos)
        val progresoBarra = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        raiz.addView(progresoBarra)

        val cajaPasos = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(colorInput)
                setStroke(dp(1), colorBorde)
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val vistasPaso = LinkedHashMap<DesplegadorCloudflare.PasoWizard, TextView>()
        for (paso in DesplegadorCloudflare.PasoWizard.entries) {
            val tv = TextView(activity).apply {
                text = "○ ${paso.titulo}"
                setTextColor(colorSuave)
                textSize = 11.5f
                setPadding(0, dp(3), 0, dp(3))
            }
            vistasPaso[paso] = tv
            cajaPasos.addView(tv)
        }
        raiz.addView(cajaPasos)

        val txtResultadoFinal = TextView(activity).apply {
            visibility = View.GONE
            textSize = 12f
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        raiz.addView(txtResultadoFinal)

        // 5. Botones de acción dentro del diálogo (evita cierre accidental al pulsar)
        val btnDesplegar = Button(activity).apply {
            text = activity.getString(R.string.wizard_btn_desplegar)
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.fondo_boton_verde)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(12) }
        }
        raiz.addView(btnDesplegar)

        val filaPostExito = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val btnCrearFamiliaAhora = Button(activity).apply {
            text = activity.getString(R.string.conexion_btn_crear_familia)
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.fondo_boton_verde)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1.3f)
        }
        val btnSoloUsarUrl = Button(activity).apply {
            text = activity.getString(R.string.wizard_btn_usar_url)
            isAllCaps = false
            setTextColor(colorTinta)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.fondo_boton_secundario_verde)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(8) }
        }
        filaPostExito.addView(btnCrearFamiliaAhora)
        filaPostExito.addView(btnSoloUsarUrl)
        raiz.addView(filaPostExito)

        val dialog = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.wizard_titulo))
            .setView(scroll)
            .setNegativeButton(activity.getString(R.string.btn_cerrar), null)
            .create()

        var desplegando = false
        var urlLista = ""

        fun bloquearEntradas(bloquear: Boolean) {
            desplegando = bloquear
            dialog.setCancelable(!bloquear)
            edtToken.isEnabled = !bloquear
            btnVerToken.isEnabled = !bloquear
            edtAccountId.isEnabled = !bloquear
            edtNombreWorker.isEnabled = !bloquear
            edtNombreDb.isEnabled = !bloquear
            edtSubdominio.isEnabled = !bloquear
            btnDesplegar.isEnabled = !bloquear
            progresoBarra.visibility = if (bloquear) View.VISIBLE else View.GONE
        }

        btnCrearFamiliaAhora.setOnClickListener {
            if (urlLista.isNotBlank()) {
                dialog.dismiss()
                onDespliegueCompletado(urlLista, true)
            }
        }
        btnSoloUsarUrl.setOnClickListener {
            if (urlLista.isNotBlank()) {
                dialog.dismiss()
                onDespliegueCompletado(urlLista, false)
            }
        }

        btnDesplegar.setOnClickListener {
            if (desplegando) return@setOnClickListener
            val token = edtToken.text.toString().trim()
            if (token.length < 20) {
                Toast.makeText(activity, activity.getString(R.string.wizard_token_invalido), Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            // Reiniciar checklist visual
            for (paso in DesplegadorCloudflare.PasoWizard.entries) {
                vistasPaso[paso]?.apply {
                    text = "○ ${paso.titulo}"
                    setTextColor(colorSuave)
                }
            }
            txtResultadoFinal.visibility = View.GONE
            filaPostExito.visibility = View.GONE
            btnDesplegar.text = activity.getString(R.string.wizard_desplegando)
            bloquearEntradas(true)

            val cfg = DesplegadorCloudflare.ConfigDespliegue(
                apiToken = token,
                accountIdOpcional = edtAccountId.text.toString().trim(),
                nombreWorker = edtNombreWorker.text.toString().trim(),
                nombreDb = edtNombreDb.text.toString().trim(),
                subdominioOpcional = edtSubdominio.text.toString().trim()
            )

            ejecutor.execute {
                val resultado = try {
                    Result.success(
                        DesplegadorCloudflare.desplegarAutomaticamente(activity.applicationContext, cfg) { paso, estado, detalle ->
                            activity.runOnUiThread {
                                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                val tv = vistasPaso[paso] ?: return@runOnUiThread
                                when (estado) {
                                    DesplegadorCloudflare.EstadoPaso.PENDIENTE -> {
                                        tv.text = "○ $detalle"
                                        tv.setTextColor(colorSuave)
                                    }
                                    DesplegadorCloudflare.EstadoPaso.EN_PROGRESO -> {
                                        tv.text = "⏳ $detalle"
                                        tv.setTextColor(colorAviso)
                                    }
                                    DesplegadorCloudflare.EstadoPaso.COMPLETADO -> {
                                        tv.text = "✓ $detalle"
                                        tv.setTextColor(colorMenta)
                                    }
                                    DesplegadorCloudflare.EstadoPaso.ERROR -> {
                                        tv.text = "✗ $detalle"
                                        tv.setTextColor(colorRojo)
                                    }
                                }
                            }
                        }
                    )
                } catch (e: Exception) {
                    Result.failure(e)
                }

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    bloquearEntradas(false)

                    resultado.onSuccess { res ->
                        urlLista = res.urlWorker
                        // Borrar token de la caja de texto inmediatamente por seguridad
                        edtToken.setText("")
                        btnDesplegar.visibility = View.GONE
                        filaPostExito.visibility = View.VISIBLE
                        txtResultadoFinal.visibility = View.VISIBLE
                        txtResultadoFinal.background = GradientDrawable().apply {
                            setColor(activity.getColor(R.color.verde_suave))
                            setStroke(dp(1), colorMenta)
                            cornerRadius = dp(10).toFloat()
                        }
                        txtResultadoFinal.setTextColor(colorTinta)
                        txtResultadoFinal.text = buildString {
                            append(activity.getString(R.string.wizard_exito_cabecera))
                            append("\n")
                            append(res.urlWorker)
                            if (res.avisoSsl.isNotBlank()) {
                                append("\n\n")
                                append(res.avisoSsl)
                            }
                        }
                    }.onFailure { err ->
                        btnDesplegar.text = activity.getString(R.string.wizard_reintentar)
                        txtResultadoFinal.visibility = View.VISIBLE
                        txtResultadoFinal.background = GradientDrawable().apply {
                            setColor(activity.getColor(R.color.rojo_suave))
                            setStroke(dp(1), colorRojo)
                            cornerRadius = dp(10).toFloat()
                        }
                        txtResultadoFinal.setTextColor(colorTinta)
                        txtResultadoFinal.text = "${activity.getString(R.string.wizard_error_cabecera)}\n${err.message ?: ""}"
                    }
                }
            }
        }

        dialog.show()
    }
}
