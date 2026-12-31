package com.neykoor.files

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

enum class Glyph(val shape: String) {
    PLAY("M7 4 L19 12 L7 20 Z"),
    PAUSE("M8 5 L8 19 M16 5 L16 19"),
    FULLSCREEN("M4 9 L4 4 L9 4 M15 4 L20 4 L20 9 M20 15 L20 20 L15 20 M9 20 L4 20 L4 15"),
    EXIT_FULLSCREEN("M9 4 L9 9 L4 9 M20 9 L15 9 L15 4 M15 20 L15 15 L20 15 M4 15 L9 15 L9 20"),
    CLOSE("M6 6 L18 18 M18 6 L6 18"),
    SELECT_ALL("M3 7 L3 3 L7 3 M17 3 L21 3 L21 7 M21 17 L21 21 L17 21 M7 21 L3 21 L3 17 M8 8 L16 8 L16 16 L8 16 Z"),
    COPY("M4 3 L16 3 L16 21 L4 21 Z M16 7 L20 7 L20 19 L16 19 M7 8 L13 8 M7 12 L13 12 M7 16 L13 16"),
    CUT("M4 12 L4 3 L20 3 L20 8 M9 7 L17 18 M15 7 L7 18 M5 19 C2 19 2 15 5 15 C9 15 9 21 5 19 M19 19 C22 19 22 15 19 15 C15 15 15 21 19 19"),
    DELETE("M4 7 L20 7 M9 7 L9 3 L15 3 L15 7 M6 7 L6 21 L18 21 L18 7 M10 11 L10 17 M14 11 L14 17"),
    RENAME("M7 4 L3 4 L3 20 L7 20 M17 4 L21 4 L21 20 L17 20 M9 7 L15 7 M12 7 L12 17 M9 17 L15 17"),
    MORE("M12 4 L12 5 M12 11.5 L12 12.5 M12 19 L12 20"),
    SHARE("M20 13 C19 18 16 21 12 21 C7 21 3 17 3 12 C3 7 7 3 12 3 M10 14 L20 4 M14 4 L20 4 L20 10"),
    STAR("M12 3 L14.7 9 L21 9.6 L16.2 13.9 L17.6 20.3 L12 17 L6.4 20.3 L7.8 13.9 L3 9.6 L9.3 9 Z"),
    MOVE("M3 19 L3 4 L9 4 L11 7 L21 7 L21 19 Z M8 13 L16 13 M13 10 L16 13 L13 16"),
    COMPRESS("M4 12 L20 12 M12 2 L12 9 M9 6 L12 9 L15 6 M12 22 L12 15 M9 18 L12 15 L15 18"),
    EXTRACT("M4 12 L20 12 M12 9 L12 2 M9 5 L12 2 L15 5 M12 15 L12 22 M9 19 L12 22 L15 19"),
    OPEN("M3 19 L3 4 L9 4 L11 7 L19 7 L19 10 M3 19 L6 10 L22 10 L19 19 Z"),
    TEXT("M5 3 L15 3 L19 7 L19 21 L5 21 Z M8 10 L16 10 M8 14 L16 14 M8 18 L13 18"),
    INFO("M12 3 C24 3 24 21 12 21 C0 21 0 3 12 3 M12 11 L12 17 M12 7 L12 8")
}

class GlyphDrawable(glyph: Glyph, color: Int) : Drawable() {

    private val source = parse(glyph.shape)
    private val scaled = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }

    private fun parse(shape: String): Path {
        val path = Path()
        val tokens = shape.split(" ")
        var i = 0
        fun next() = tokens[i++].toFloat()
        while (i < tokens.size) {
            val token = tokens[i++]
            when (token.first()) {
                'M' -> path.moveTo(token.drop(1).toFloat(), next())
                'L' -> path.lineTo(token.drop(1).toFloat(), next())
                'C' -> path.cubicTo(token.drop(1).toFloat(), next(), next(), next(), next(), next())
                'Z' -> path.close()
            }
        }
        return path
    }

    override fun draw(canvas: Canvas) {
        val scale = minOf(bounds.width(), bounds.height()) / 24f
        scaled.set(source)
        val matrix = Matrix()
        matrix.setScale(scale, scale)
        matrix.postTranslate(bounds.left.toFloat(), bounds.top.toFloat())
        scaled.transform(matrix)
        paint.strokeWidth = 1.7f * scale
        canvas.drawPath(scaled, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = -1

    override fun getIntrinsicHeight(): Int = -1
}
