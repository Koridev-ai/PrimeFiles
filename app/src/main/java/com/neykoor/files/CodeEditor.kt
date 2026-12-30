package com.neykoor.files

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.widget.EditText
import java.util.Locale

class CodeEditor(context: Context, fileName: String) : EditText(context) {

    private enum class Type { KEYWORD, STRING, NUMBER, COMMENT, NAME, PUNCTUATION }

    private class Token(val start: Int, val end: Int, val type: Type)

    private class ColorSpan(color: Int) : ForegroundColorSpan(color)

    private class ItalicSpan : StyleSpan(Typeface.ITALIC)

    private val pattern: Regex? = patternFor(fileName.substringAfterLast('.', "").lowercase(Locale.ROOT))
    private var tokens: List<Token> = emptyList()

    private val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES

    private val linePaint = Paint().apply { color = if (night) 0x14FFFFFF else 0x12000000 }

    private val analyze = Runnable {
        tokenize()
        paintVisible()
    }

    private val repaint = Runnable { paintVisible() }

    init {
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                removeCallbacks(analyze)
                postDelayed(analyze, 250)
            }
        })
    }

    private fun patternFor(extension: String): Regex? {
        val slash = "//[^\\n]*|/\\*[\\s\\S]*?(?:\\*/|$)"
        val comment = when (extension) {
            "kt", "kts", "java", "js", "ts", "c", "cpp", "h", "gradle", "css", "json" -> slash
            "php" -> "$slash|#[^\\n]*"
            "py", "sh", "yml", "yaml", "properties", "toml", "conf", "cfg", "env", "gitignore", "ini" ->
                "(?<![^\\s])#[^\\n]*"
            "xml", "html" -> "<!--[\\s\\S]*?(?:-->|$)"
            "sql" -> "--[^\\n]*|/\\*[\\s\\S]*?(?:\\*/|$)"
            "bat" -> "(?m:^\\s*(?:::|[Rr][Ee][Mm]\\b)[^\\n]*)"
            else -> return null
        }
        val string = "\"\"\"[\\s\\S]*?(?:\"\"\"|$)" +
            "|\"[^\"\\\\\\n]*(?:\\\\.[^\"\\\\\\n]*)*\"?" +
            "|'[^'\\\\\\n]*(?:\\\\.[^'\\\\\\n]*)*'" +
            "|`[^`]*`"
        val keyword = if (extension == "xml" || extension == "html") {
            "(?<=</|<)[\\w:.-]+"
        } else {
            "\\b(?:abstract|and|as|async|await|break|by|case|catch|class|companion|const|continue|data|def|" +
                "default|del|do|done|echo|elif|else|enum|esac|except|export|extends|false|fi|final|finally|" +
                "for|from|fun|function|if|implements|import|in|init|inline|interface|internal|is|lambda|" +
                "lateinit|let|new|nil|None|not|null|object|open|or|override|package|pass|private|protected|" +
                "public|raise|return|sealed|static|struct|super|switch|then|this|throw|throws|true|True|" +
                "False|try|type|typeof|val|var|void|when|while|with|yield|int|float|double|char|boolean|" +
                "SELECT|FROM|WHERE|INSERT|UPDATE|DELETE|CREATE|TABLE|INTO|VALUES)\\b"
        }
        val name = "\\b[A-Za-z_][\\w-]*(?=\\s*[:=](?![:=]))"
        val number = "\\b(?:0[xX][0-9a-fA-F]+|\\d+(?:\\.\\d+)?)[fFLu]?\\b"
        val punctuation = "[{}()\\[\\].,;:=<>+\\-*/!&|?]"
        return Regex("($comment)|($string)|($keyword)|($name)|($number)|($punctuation)")
    }

    private fun tokenize() {
        val expression = pattern ?: return
        val types = arrayOf(Type.COMMENT, Type.STRING, Type.KEYWORD, Type.NAME, Type.NUMBER, Type.PUNCTUATION)
        tokens = expression.findAll(text.toString()).map { match ->
            var group = 1
            while (group < types.size && match.groups[group] == null) group++
            Token(match.range.first, match.range.last + 1, types[group - 1])
        }.toList()
    }

    private fun colorOf(type: Type): Int = when (type) {
        Type.KEYWORD -> if (night) 0xFFD58CF0.toInt() else 0xFF8B1A8B.toInt()
        Type.STRING -> if (night) 0xFF9CCC65.toInt() else 0xFF1A1AA6.toInt()
        Type.NUMBER -> if (night) 0xFF64B5F6.toInt() else 0xFF1565C0.toInt()
        Type.COMMENT -> if (night) 0xFF7F8C8D.toInt() else 0xFF5F7F5F.toInt()
        Type.NAME -> if (night) 0xFFFFB74D.toInt() else 0xFFE68A00.toInt()
        Type.PUNCTUATION -> if (night) 0xFF9BA0C0.toInt() else 0xFF6E7391.toInt()
    }

    private fun paintVisible() {
        val current = layout ?: return
        val content = text ?: return
        content.getSpans(0, content.length, ColorSpan::class.java).forEach { content.removeSpan(it) }
        content.getSpans(0, content.length, ItalicSpan::class.java).forEach { content.removeSpan(it) }
        if (tokens.isEmpty()) return
        val first = (current.getLineForVertical(scrollY) - 40).coerceAtLeast(0)
        val last = (current.getLineForVertical(scrollY + height) + 40).coerceAtMost(current.lineCount - 1)
        val from = current.getLineStart(first)
        val to = current.getLineEnd(last)
        var low = 0
        var high = tokens.size
        while (low < high) {
            val middle = (low + high) / 2
            if (tokens[middle].end <= from) low = middle + 1 else high = middle
        }
        var index = low
        while (index < tokens.size && tokens[index].start < to) {
            val token = tokens[index++]
            if (token.end > content.length) break
            content.setSpan(ColorSpan(colorOf(token.type)), token.start, token.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (token.type == Type.NAME) {
                content.setSpan(ItalicSpan(), token.start, token.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    override fun onScrollChanged(horizontal: Int, vertical: Int, oldHorizontal: Int, oldVertical: Int) {
        super.onScrollChanged(horizontal, vertical, oldHorizontal, oldVertical)
        if (!isLaidOut) return
        removeCallbacks(repaint)
        postDelayed(repaint, 60)
    }

    override fun onDraw(canvas: Canvas) {
        val current = layout
        val position = selectionStart
        if (current != null && position >= 0) {
            val line = current.getLineForOffset(position)
            val top = (current.getLineTop(line) + totalPaddingTop).toFloat()
            val bottom = (current.getLineBottom(line) + totalPaddingTop).toFloat()
            canvas.drawRect(scrollX.toFloat(), top, (scrollX + width).toFloat(), bottom, linePaint)
        }
        super.onDraw(canvas)
    }
}
