package com.neykoor.files

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.Toast

open class BaseActivity : Activity() {

    protected lateinit var root: FrameLayout
    private var appliedTheme = 0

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
        if (appliedTheme != themeMode()) recreate()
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
