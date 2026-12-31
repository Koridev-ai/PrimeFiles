package com.neykoor.files

import android.content.Context
import android.content.Intent
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class Progress {
    @Volatile var total = 0L
    @Volatile var done = 0L
    @Volatile var current = ""

    fun percent(): Int = if (total > 0) (done * 100 / total).coerceIn(0L, 100L).toInt() else 0

    fun summary(): String =
        if (total > 0) "${percent()}% · ${FileOps.readableSize(done)} de ${FileOps.readableSize(total)}" else ""
}

object Tasks {

    class Job(val title: String, val tag: String) {
        val progress = Progress()
        val cancelled = AtomicBoolean(false)
        @Volatile var finished = false
        var error: String? = null
        var output: File? = null
    }

    private val worker = Executors.newSingleThreadExecutor()

    @Volatile var job: Job? = null
        private set

    fun start(context: Context, title: String, tag: String, work: (Progress, () -> Boolean) -> File?): Boolean {
        if (job?.finished == false) return false
        val next = Job(title, tag)
        job = next
        worker.execute {
            val result = runCatching { work(next.progress) { next.cancelled.get() } }
            next.output = result.getOrNull()
            next.error = result.exceptionOrNull()?.let { it.message ?: "No se pudo completar" }
            next.finished = true
        }
        runCatching { context.startForegroundService(Intent(context, TaskService::class.java)) }
        return true
    }

    fun consume(): Job? {
        val finished = job?.takeIf { it.finished } ?: return null
        job = null
        return finished
    }
}
