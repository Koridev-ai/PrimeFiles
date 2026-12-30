package com.neykoor.files

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

const val MATCH = -1
const val WRAP = -2

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

fun Context.rounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
}

fun Context.pressable(color: Int, radius: Int): RippleDrawable = RippleDrawable(
    ColorStateList.valueOf(getColor(R.color.accent_soft)),
    rounded(color, radius),
    rounded(-1, radius)
)

fun Context.label(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = value
        textSize = size
        setTextColor(getColor(color))
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        ellipsize = TextUtils.TruncateAt.MIDDLE
        maxLines = 1
    }

fun Context.row(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = 16
}

fun Context.column(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
}

fun Context.badge(icon: Int, tint: Int, size: Int): ImageView = ImageView(this).apply {
    background = rounded((tint and 0x00FFFFFF) or 0x26000000, 14)
    setImageResource(icon)
    imageTintList = ColorStateList.valueOf(tint)
    val pad = dp(size / 4)
    setPadding(pad, pad, pad, pad)
    layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
}

fun Context.iconButton(icon: Int, description: String, action: (View) -> Unit): ImageView =
    ImageView(this).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(getColor(R.color.text))
        contentDescription = description
        background = pressable(0, 24)
        val pad = dp(11)
        setPadding(pad, pad, pad, pad)
        layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
        setOnClickListener { action(it) }
    }

fun params(width: Int, height: Int, weight: Float = 0f): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(width, height, weight)

fun Kind.icon(): Int = when (this) {
    Kind.FOLDER -> R.drawable.ic_folder
    Kind.IMAGE -> R.drawable.ic_image
    Kind.VIDEO -> R.drawable.ic_video
    Kind.AUDIO -> R.drawable.ic_audio
    Kind.DOCUMENT -> R.drawable.ic_doc
    Kind.APK -> R.drawable.ic_apk
    Kind.ARCHIVE -> R.drawable.ic_zip
    Kind.OTHER -> R.drawable.ic_file
}

fun Kind.tint(): Int = when (this) {
    Kind.FOLDER -> 0xFFF5A623.toInt()
    Kind.IMAGE -> 0xFFE5508A.toInt()
    Kind.VIDEO -> 0xFF8B5CF6.toInt()
    Kind.AUDIO -> 0xFF0EA5A4.toInt()
    Kind.DOCUMENT -> 0xFF3B82F6.toInt()
    Kind.APK -> 0xFF22A559.toInt()
    Kind.ARCHIVE -> 0xFFD97706.toInt()
    Kind.OTHER -> 0xFF8489A6.toInt()
}
