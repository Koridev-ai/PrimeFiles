package com.neykoor.files

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.PopupMenu
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

class EditorActivity : BaseActivity() {

    private class Change(val start: Int, val before: String, val after: String)

    private val worker = Executors.newSingleThreadExecutor()
    private val history = ArrayDeque<Change>()
    private lateinit var file: File
    private lateinit var editor: EditText
    private lateinit var title: TextView
    private var document: TextDocument? = null
    private var saved = ""
    private var readOnly = false
    private var undoing = false
    private var lastSearch = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        file = File(intent.getStringExtra("path") ?: return finish())
        readOnly = intent.getBooleanExtra("readOnly", false)

        val page = column()
        val toolbar = row()
        toolbar.setPadding(dp(6), dp(8), dp(6), dp(4))
        toolbar.addView(iconButton(R.drawable.ic_back, "Atrás") { close() })
        title = label(file.name, 17f, R.color.text, true)
        title.setPadding(dp(8), 0, dp(8), 0)
        toolbar.addView(title, params(0, WRAP, 1f))
        if (!readOnly) toolbar.addView(textAction("Guardar") { save() })
        toolbar.addView(iconButton(R.drawable.ic_more, "Más") { menu(it) })
        page.addView(toolbar)

        editor = CodeEditor(this, file.name)
        editor.typeface = Typeface.MONOSPACE
        editor.textSize = 13f
        editor.setTextColor(getColor(R.color.text))
        editor.background = rounded(getColor(R.color.card), 0)
        editor.gravity = 48 or 3
        editor.setPadding(dp(4), dp(8), dp(4), dp(8))
        editor.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        editor.isSaveEnabled = false
        editor.isEnabled = false
        page.addView(editor, params(MATCH, 0, 1f))
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        load()
    }

    private fun load() {
        worker.execute {
            val result = runCatching { TextDocument.read(file) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val loaded = result.getOrNull()
                if (loaded == null) {
                    toast(result.exceptionOrNull()?.message ?: "No se pudo abrir")
                    finish()
                    return@runOnUiThread
                }
                document = loaded
                saved = loaded.text
                editor.setText(loaded.text)
                editor.isEnabled = true
                if (readOnly) {
                    editor.keyListener = null
                    editor.setTextIsSelectable(true)
                }
                watch()
            }
        }
    }

    private fun watch() {
        editor.addTextChangedListener(object : TextWatcher {
            private var before = ""

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                before = s?.substring(start, start + count).orEmpty()
            }

            override fun onTextChanged(s: CharSequence?, start: Int, previous: Int, count: Int) {
                if (undoing) return
                history.addLast(Change(start, before, s?.substring(start, start + count).orEmpty()))
                if (history.size > 200) history.removeFirst()
            }

            override fun afterTextChanged(s: Editable?) {
                title.text = if (modified()) "• ${file.name}" else file.name
            }
        })
    }

    private fun modified(): Boolean = document != null && editor.text.toString() != saved

    private fun save(then: () -> Unit = {}) {
        val current = document ?: return
        val content = editor.text.toString()
        worker.execute {
            val error = runCatching { current.save(file, content) }.exceptionOrNull()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (error != null) {
                    toast(error.message ?: "No se pudo guardar")
                    return@runOnUiThread
                }
                saved = content
                title.text = if (modified()) "• ${file.name}" else file.name
                toast("Guardado")
                then()
            }
        }
    }

    private fun undo() {
        val change = history.removeLastOrNull() ?: return toast("Nada que deshacer")
        undoing = true
        editor.text.replace(change.start, change.start + change.after.length, change.before)
        editor.setSelection(change.start + change.before.length)
        undoing = false
    }

    private fun search() {
        val input = EditText(this)
        input.isSingleLine = true
        input.setText(lastSearch)
        AlertDialog.Builder(this)
            .setTitle("Buscar en el texto")
            .setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Siguiente") { _, _ -> find(input.text.toString()) }
            .show()
    }

    private fun find(text: String) {
        if (text.isEmpty()) return
        lastSearch = text
        val content = editor.text.toString()
        var index = content.indexOf(text, editor.selectionEnd, true)
        if (index < 0) index = content.indexOf(text, 0, true)
        if (index < 0) return toast("No se encontró")
        editor.requestFocus()
        editor.setSelection(index, index + text.length)
    }

    private fun menu(anchor: android.view.View) {
        val options = ArrayList<Pair<String, () -> Unit>>()
        if (!readOnly) options.add("Deshacer" to { undo() })
        options.add("Buscar" to { search() })
        options.add("Abrir con otra app" to { openOutside() })
        val menu = PopupMenu(this, anchor)
        options.forEachIndexed { index, option -> menu.menu.add(0, index, index, option.first) }
        menu.setOnMenuItemClickListener {
            options[it.itemId].second()
            true
        }
        menu.show()
    }

    private fun openOutside() {
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(FileShareProvider.uriFor(this, file), FileShareProvider.mimeOf(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(view, "Abrir con")) }
            .onFailure { toast("No hay ninguna app para abrirlo") }
    }

    private fun close() {
        if (!modified()) return finish()
        AlertDialog.Builder(this)
            .setTitle("Cambios sin guardar")
            .setNegativeButton("Descartar") { _, _ -> finish() }
            .setNeutralButton("Seguir editando", null)
            .setPositiveButton("Guardar") { _, _ -> save { finish() } }
            .show()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        close()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}
