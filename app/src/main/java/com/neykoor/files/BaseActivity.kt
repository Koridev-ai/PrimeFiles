package com.neykoor.files

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.File

open class BaseActivity : Activity() {

    protected lateinit var root: FrameLayout
    private var appliedTheme = 0
    private val taskHandler = Handler(Looper.getMainLooper())
    private var taskDialog: AlertDialog? = null
    private var taskName: TextView? = null
    private var taskDetail: TextView? = null
    private var taskBar: ProgressBar? = null

    private val taskTicker = object : Runnable {
        override fun run() {
            val finished = Tasks.consume()
            if (finished != null) {
                closeTaskDialog()
                onTaskFinished(finished)
                return
            }
            val job = Tasks.job ?: return closeTaskDialog()
            showTask(job)
            taskHandler.postDelayed(this, 200)
        }
    }

    protected fun themeMode(context: Context = this): Int =
        context.getSharedPreferences("files", Context.MODE_PRIVATE).getInt("theme", 0)

    override fun attachBaseContext(base: Context) {
        appliedTheme = themeMode(base)
        if (appliedTheme == 2) {
            super.attachBaseContext(base)
            return
        }
        val night = if (appliedTheme == 1) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        val config = Configuration(base.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        root.setBackgroundColor(getColor(R.color.bg))
        applyInsets(root)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (appliedTheme != themeMode()) recreate() else watchTasks()
    }

    override fun onPause() {
        taskHandler.removeCallbacks(taskTicker)
        closeTaskDialog()
        super.onPause()
    }

    protected fun startTask(
        title: String,
        tag: String,
        work: (Progress, () -> Boolean) -> File?
    ) {
        if (!Tasks.start(applicationContext, title, tag, work)) {
            toast("Espera a que termine la operación en curso")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        }
        watchTasks()
    }

    protected fun unlock(
        archive: File,
        retry: Boolean = false,
        onCancel: () -> Unit = {},
        proceed: () -> Unit
    ) {
        Thread {
            val locked = runCatching { RarArchive.verify(archive) }.exceptionOrNull() is PasswordException
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (locked) askPassword(archive, retry, onCancel, proceed) else proceed()
            }
        }.start()
    }

    private fun askPassword(archive: File, retry: Boolean, onCancel: () -> Unit, proceed: () -> Unit) {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        input.hint = "Contraseña"
        val content = column()
        content.setPadding(dp(20), dp(8), dp(20), 0)
        content.addView(input, params(MATCH, WRAP))
        AlertDialog.Builder(this)
            .setTitle(if (retry) "Contraseña incorrecta" else "Archivo con contraseña")
            .setView(content)
            .setPositiveButton("Abrir") { _, _ ->
                RarArchive.setPassword(archive, input.text.toString())
                unlock(archive, true, onCancel, proceed)
            }
            .setNegativeButton("Cancelar") { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .show()
    }

    protected open fun onTaskFinished(job: Tasks.Job) {
        toast(job.error ?: "Listo")
    }

    private fun watchTasks() {
        taskHandler.removeCallbacks(taskTicker)
        taskHandler.post(taskTicker)
    }

    private fun showTask(job: Tasks.Job) {
        if (taskDialog == null) {
            val content = column()
            content.setPadding(dp(24), dp(12), dp(24), dp(4))
            val name = label("", 14f, R.color.text)
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
            bar.max = 100
            bar.progressTintList = ColorStateList.valueOf(getColor(R.color.accent))
            val detail = label("", 12f, R.color.muted)
            content.addView(name)
            content.addView(bar, params(MATCH, WRAP))
            content.addView(detail)
            taskName = name
            taskBar = bar
            taskDetail = detail
            val dialog = AlertDialog.Builder(this)
                .setTitle(job.title)
                .setView(content)
                .setCancelable(false)
                .setNegativeButton("Cancelar", null)
                .show()
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                Tasks.job?.cancelled?.set(true)
                it.isEnabled = false
            }
            taskDialog = dialog
        }
        val progress = job.progress
        taskName?.text = progress.current
        taskBar?.isIndeterminate = progress.total == 0L
        taskBar?.progress = progress.percent()
        taskDetail?.text = if (job.cancelled.get()) "Cancelando…" else progress.summary()
    }

    private fun closeTaskDialog() {
        taskDialog?.dismiss()
        taskDialog = null
    }

    protected fun chooseTheme() {
        AlertDialog.Builder(this)
            .setTitle("Tema")
            .setSingleChoiceItems(arrayOf("Claro", "Oscuro", "Según el sistema"), themeMode()) { dialog, which ->
                getSharedPreferences("files", Context.MODE_PRIVATE).edit().putInt("theme", which).apply()
                dialog.dismiss()
                recreate()
            }
            .show()
    }

    protected fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    private fun applyInsets(view: View) {
        if (Build.VERSION.SDK_INT >= 30) {
            view.setOnApplyWindowInsetsListener { target, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                target.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        } else {
            view.fitsSystemWindows = true
        }
    }
}
