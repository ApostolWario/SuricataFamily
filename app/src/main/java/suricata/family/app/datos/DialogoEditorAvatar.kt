package suricata.family.app.datos

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import suricata.family.app.R

/**
 * Diálogo interactivo para personalizar el avatar de un miembro:
 * - 3 modos: Iniciales personalizadas, Emoji libre (galería o teclado) o Foto de la galería.
 * - Colores totalmente personalizables para Fondo y Borde (paleta rápida + deslizadores RGB + código Hex).
 * - Vista previa circular en tiempo real.
 */
object DialogoEditorAvatar {

    class ControladorFoto(
        private val aplicarFotoBase64: (String) -> Unit
    ) {
        fun alRecibirFotoBase64(base64: String) {
            aplicarFotoBase64(base64)
        }
    }

    fun mostrar(
        activity: Activity,
        titulo: String,
        nombreMiembro: String,
        avatarInicial: AvatarMiembro,
        textoRestablecer: String? = null,
        onSolicitarFotoGaleria: (ControladorFoto) -> Unit,
        onRestablecer: (() -> Unit)? = null,
        onGuardar: (AvatarMiembro) -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        var estado = avatarInicial
        var editandoBorde = false
        var actualizandoControlesColor = false

        val colorFondoOscuro = activity.getColor(R.color.superficie_tarjeta)
        val colorInput = activity.getColor(R.color.superficie_input)
        val colorBordeSuave = activity.getColor(R.color.borde_tarjeta)
        val colorTinta = activity.getColor(R.color.tinta)
        val colorTintaSuave = activity.getColor(R.color.tinta_suave)
        val colorMenta = activity.getColor(R.color.menta_neon)
        val colorVioleta = activity.getColor(R.color.violeta)

        val scroll = ScrollView(activity).apply {
            setBackgroundColor(colorFondoOscuro)
        }
        val raiz = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(14))
        }
        scroll.addView(raiz)

        // 1. Vista previa circular en vivo
        val imgPreview = ImageView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(92), dp(92)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Vista previa del avatar"
        }
        val txtSubPreview = TextView(activity).apply {
            text = nombreMiembro
            setTextColor(colorTintaSuave)
            textSize = 12f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(12)
            }
        }
        raiz.addView(imgPreview)
        raiz.addView(txtSubPreview)

        fun pintarPreview() {
            imgPreview.setImageBitmap(estado.generarBitmapCircular(dp(92), nombreMiembro))
        }

        // 2. Selector de modo: Iniciales | Emoji | Foto
        val filaModos = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        fun crearTabBtn(texto: String): TextView = TextView(activity).apply {
            text = texto
            gravity = Gravity.CENTER
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), dp(9), dp(8), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tabIniciales = crearTabBtn(activity.getString(R.string.avatar_tab_iniciales))
        val tabEmoji = crearTabBtn(activity.getString(R.string.avatar_tab_emoji)).apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        }
        val tabFoto = crearTabBtn(activity.getString(R.string.avatar_tab_foto)).apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        }
        filaModos.addView(tabIniciales)
        filaModos.addView(tabEmoji)
        filaModos.addView(tabFoto)
        raiz.addView(filaModos)

        // 3. Paneles de contenido por modo
        val panelIniciales = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val edtIniciales = EditText(activity).apply {
            hint = activity.getString(R.string.avatar_hint_iniciales, AvatarMiembro.extraerIniciales(nombreMiembro))
            setHintTextColor(colorTintaSuave)
            setTextColor(colorTinta)
            textSize = 13.5f
            setText(if (estado.tipo == AvatarMiembro.TIPO_INICIALES) estado.texto else "")
            filters = arrayOf(InputFilter.LengthFilter(3))
            background = GradientDrawable().apply {
                setColor(colorInput)
                setStroke(dp(1), colorBordeSuave)
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        panelIniciales.addView(edtIniciales)
        raiz.addView(panelIniciales)

        val panelEmoji = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val edtEmoji = EditText(activity).apply {
            hint = activity.getString(R.string.avatar_hint_emoji)
            setHintTextColor(colorTintaSuave)
            setTextColor(colorTinta)
            textSize = 14f
            setText(if (estado.tipo == AvatarMiembro.TIPO_EMOJI) estado.texto else "")
            filters = arrayOf(InputFilter.LengthFilter(6))
            background = GradientDrawable().apply {
                setColor(colorInput)
                setStroke(dp(1), colorBordeSuave)
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        panelEmoji.addView(edtEmoji)

        // Rejilla de emojis sugeridos (4 filas de 6)
        val emojisPorFila = 6
        val contenedorEmojis = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        AvatarMiembro.EMOJIS_SUGERIDOS.chunked(emojisPorFila).forEach { fila ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            fila.forEach { emoji ->
                val tv = TextView(activity).apply {
                    text = emoji
                    textSize = 20f
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6), 0, dp(6))
                    background = GradientDrawable().apply {
                        setColor(colorInput)
                        cornerRadius = dp(10).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(4)
                    }
                    setOnClickListener {
                        edtEmoji.setText(emoji)
                        edtEmoji.setSelection(edtEmoji.text.length)
                        estado = estado.copy(tipo = AvatarMiembro.TIPO_EMOJI, texto = emoji)
                        pintarPreview()
                    }
                }
                row.addView(tv)
            }
            contenedorEmojis.addView(row)
        }
        panelEmoji.addView(contenedorEmojis)
        raiz.addView(panelEmoji)

        val panelFoto = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val filaBtnsFoto = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btnElegirFoto = Button(activity).apply {
            text = activity.getString(R.string.avatar_btn_elegir_foto)
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.fondo_boton_verde)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1.4f)
        }
        val btnQuitarFoto = Button(activity).apply {
            text = activity.getString(R.string.avatar_btn_quitar_foto)
            isAllCaps = false
            setTextColor(colorTinta)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setBackgroundResource(R.drawable.fondo_boton_secundario_verde)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginStart = dp(8)
            }
        }
        val txtNotaFoto = TextView(activity).apply {
            text = activity.getString(R.string.avatar_nota_foto)
            setTextColor(colorTintaSuave)
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        filaBtnsFoto.addView(btnElegirFoto)
        filaBtnsFoto.addView(btnQuitarFoto)
        panelFoto.addView(filaBtnsFoto)
        panelFoto.addView(txtNotaFoto)
        raiz.addView(panelFoto)

        // 4. Personalización total de colores: Fondo / Borde + paleta + RGB + Hex
        val filaObjetivoColor = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        val lblColor = TextView(activity).apply {
            text = activity.getString(R.string.avatar_lbl_color)
            setTextColor(colorTinta)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        }
        val tabColorFondo = crearTabBtn(activity.getString(R.string.avatar_tab_fondo))
        val tabColorBorde = crearTabBtn(activity.getString(R.string.avatar_tab_borde)).apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        }
        filaObjetivoColor.addView(lblColor)
        filaObjetivoColor.addView(tabColorFondo)
        filaObjetivoColor.addView(tabColorBorde)
        raiz.addView(filaObjetivoColor)

        val scrollPaleta = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val filaSwatches = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scrollPaleta.addView(filaSwatches)
        raiz.addView(scrollPaleta)

        // Sliders RGB + entrada Hex libre
        fun crearFilaSlider(etiqueta: String, colorBarra: Int): Pair<LinearLayout, SeekBar> {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            }
            val tv = TextView(activity).apply {
                text = etiqueta
                setTextColor(colorBarra)
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(dp(20), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val sb = SeekBar(activity).apply {
                max = 255
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(tv)
            row.addView(sb)
            return row to sb
        }

        val (rowR, sbR) = crearFilaSlider("R", Color.parseColor("#F87171"))
        val (rowG, sbG) = crearFilaSlider("G", Color.parseColor("#4ADE80"))
        val (rowB, sbB) = crearFilaSlider("B", Color.parseColor("#60A5FA"))
        raiz.addView(rowR)
        raiz.addView(rowG)
        raiz.addView(rowB)

        val filaHex = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val muestraColorActual = View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(8) }
        }
        val edtHex = EditText(activity).apply {
            hint = "#8344F2"
            setHintTextColor(colorTintaSuave)
            setTextColor(colorTinta)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            filters = arrayOf(InputFilter.LengthFilter(7))
            background = GradientDrawable().apply {
                setColor(colorInput)
                setStroke(dp(1), colorBordeSuave)
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        filaHex.addView(muestraColorActual)
        filaHex.addView(edtHex)
        raiz.addView(filaHex)

        // Helpers de sincronización de UI
        fun colorActivoHex(): String = if (editandoBorde) estado.colorBorde else estado.colorFondo

        fun establecerColorActivo(hex: String) {
            val norm = AvatarMiembro.normalizarHex(hex, colorActivoHex())
            estado = if (editandoBorde) estado.copy(colorBorde = norm) else estado.copy(colorFondo = norm)
            pintarPreview()
        }

        fun estilizarTab(tv: TextView, activo: Boolean) {
            tv.background = GradientDrawable().apply {
                setColor(if (activo) colorVioleta else colorInput)
                setStroke(dp(1), if (activo) colorMenta else colorBordeSuave)
                cornerRadius = dp(10).toFloat()
            }
            tv.setTextColor(if (activo) Color.WHITE else colorTintaSuave)
        }

        fun refrescarPaletaYControlesColor() {
            actualizandoControlesColor = true
            try {
                estilizarTab(tabColorFondo, !editandoBorde)
                estilizarTab(tabColorBorde, editandoBorde)

                val hexActual = colorActivoHex()
                val c = AvatarMiembro.parsearColor(hexActual, colorVioleta)
                sbR.progress = Color.red(c)
                sbG.progress = Color.green(c)
                sbB.progress = Color.blue(c)
                if (!edtHex.hasFocus() || edtHex.text.toString().uppercase() != hexActual) {
                    edtHex.setText(hexActual)
                }
                muestraColorActual.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(dp(1), Color.WHITE)
                }

                filaSwatches.removeAllViews()
                val lista = if (editandoBorde) AvatarMiembro.PALETA_BORDES else AvatarMiembro.PALETA_FONDOS
                for (hex in lista) {
                    val sel = hex.equals(hexActual, ignoreCase = true)
                    val swatch = View(activity).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(AvatarMiembro.parsearColor(hex, colorVioleta))
                            setStroke(dp(if (sel) 3 else 1), if (sel) colorMenta else Color.parseColor("#66FFFFFF"))
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                            marginEnd = dp(8)
                        }
                        setOnClickListener {
                            establecerColorActivo(hex)
                            refrescarPaletaYControlesColor()
                        }
                    }
                    filaSwatches.addView(swatch)
                }
            } finally {
                actualizandoControlesColor = false
            }
        }

        fun refrescarModos() {
            estilizarTab(tabIniciales, estado.tipo == AvatarMiembro.TIPO_INICIALES)
            estilizarTab(tabEmoji, estado.tipo == AvatarMiembro.TIPO_EMOJI)
            estilizarTab(tabFoto, estado.tipo == AvatarMiembro.TIPO_FOTO)
            panelIniciales.visibility = if (estado.tipo == AvatarMiembro.TIPO_INICIALES) View.VISIBLE else View.GONE
            panelEmoji.visibility = if (estado.tipo == AvatarMiembro.TIPO_EMOJI) View.VISIBLE else View.GONE
            panelFoto.visibility = if (estado.tipo == AvatarMiembro.TIPO_FOTO) View.VISIBLE else View.GONE
            btnQuitarFoto.visibility = if (estado.fotoBase64.isNotBlank()) View.VISIBLE else View.GONE
            pintarPreview()
        }

        tabIniciales.setOnClickListener {
            estado = estado.copy(
                tipo = AvatarMiembro.TIPO_INICIALES,
                texto = edtIniciales.text.toString().trim()
            )
            refrescarModos()
        }
        tabEmoji.setOnClickListener {
            val actualEmoji = edtEmoji.text.toString().trim().ifEmpty { AvatarMiembro.EMOJIS_SUGERIDOS.first() }
            if (edtEmoji.text.isNullOrBlank()) edtEmoji.setText(actualEmoji)
            estado = estado.copy(tipo = AvatarMiembro.TIPO_EMOJI, texto = actualEmoji)
            refrescarModos()
        }
        tabFoto.setOnClickListener {
            estado = estado.copy(tipo = AvatarMiembro.TIPO_FOTO)
            if (estado.fotoBase64.isBlank()) {
                editandoBorde = true
                refrescarPaletaYControlesColor()
            }
            refrescarModos()
        }

        tabColorFondo.setOnClickListener {
            editandoBorde = false
            refrescarPaletaYControlesColor()
        }
        tabColorBorde.setOnClickListener {
            editandoBorde = true
            refrescarPaletaYControlesColor()
        }

        edtIniciales.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (estado.tipo == AvatarMiembro.TIPO_INICIALES) {
                    estado = estado.copy(texto = s?.toString()?.trim().orEmpty())
                    pintarPreview()
                }
            }
        })

        edtEmoji.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (estado.tipo == AvatarMiembro.TIPO_EMOJI) {
                    estado = estado.copy(texto = s?.toString()?.trim().orEmpty())
                    pintarPreview()
                }
            }
        })

        val listenerRgb = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (actualizandoControlesColor || !fromUser) return
                val hex = String.format("#%02X%02X%02X", sbR.progress, sbG.progress, sbB.progress)
                establecerColorActivo(hex)
                actualizandoControlesColor = true
                edtHex.setText(hex)
                muestraColorActual.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.rgb(sbR.progress, sbG.progress, sbB.progress))
                    setStroke(dp(1), Color.WHITE)
                }
                actualizandoControlesColor = false
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                refrescarPaletaYControlesColor()
            }
        }
        sbR.setOnSeekBarChangeListener(listenerRgb)
        sbG.setOnSeekBarChangeListener(listenerRgb)
        sbB.setOnSeekBarChangeListener(listenerRgb)

        edtHex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (actualizandoControlesColor) return
                val txt = s?.toString()?.trim().orEmpty()
                if (AvatarMiembro.esHexValido(txt)) {
                    establecerColorActivo(txt)
                    val c = AvatarMiembro.parsearColor(txt, colorVioleta)
                    actualizandoControlesColor = true
                    sbR.progress = Color.red(c)
                    sbG.progress = Color.green(c)
                    sbB.progress = Color.blue(c)
                    muestraColorActual.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(c)
                        setStroke(dp(1), Color.WHITE)
                    }
                    actualizandoControlesColor = false
                }
            }
        })

        val controladorFoto = ControladorFoto { base64 ->
            estado = estado.copy(tipo = AvatarMiembro.TIPO_FOTO, fotoBase64 = base64)
            editandoBorde = true
            refrescarPaletaYControlesColor()
            refrescarModos()
        }

        btnElegirFoto.setOnClickListener {
            onSolicitarFotoGaleria(controladorFoto)
        }
        btnQuitarFoto.setOnClickListener {
            estado = estado.copy(
                tipo = AvatarMiembro.TIPO_INICIALES,
                texto = edtIniciales.text.toString().trim(),
                fotoBase64 = ""
            )
            refrescarModos()
        }

        refrescarPaletaYControlesColor()
        refrescarModos()

        val builder = AlertDialog.Builder(activity)
            .setTitle(titulo)
            .setView(scroll)
            .setPositiveButton(activity.getString(R.string.btn_guardar)) { _, _ ->
                val final = when {
                    estado.tipo == AvatarMiembro.TIPO_FOTO && estado.fotoBase64.isBlank() -> {
                        Toast.makeText(activity, activity.getString(R.string.avatar_sin_foto_aviso), Toast.LENGTH_SHORT).show()
                        estado.copy(tipo = AvatarMiembro.TIPO_INICIALES)
                    }
                    estado.tipo == AvatarMiembro.TIPO_EMOJI && estado.texto.isBlank() -> {
                        estado.copy(tipo = AvatarMiembro.TIPO_INICIALES)
                    }
                    else -> estado
                }
                onGuardar(final)
            }
            .setNegativeButton(activity.getString(R.string.btn_cancelar), null)

        if (!textoRestablecer.isNullOrBlank() && onRestablecer != null) {
            builder.setNeutralButton(textoRestablecer) { _, _ -> onRestablecer() }
        }
        builder.show()
    }
}
