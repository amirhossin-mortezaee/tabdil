package ir.tabdil.app.queue

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import ir.tabdil.app.ml.ModelManager
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Collections
import java.util.UUID

/**
 * Queue of file-to-text jobs. The work runs in [TranscriptionService] so it keeps
 * going while the app is in the background, several jobs at a time on capable phones.
 */
object TranscriptionQueue {

    enum class Kind { MEDIA, TEXT }

    enum class State { QUEUED, EXTRACTING, TRANSCRIBING, SAVING, DONE, FAILED, CANCELLED }

    data class Job(
        val id: String,
        val uri: String,
        val name: String,
        val kind: Kind,
        val state: State,
        val progress: Float,
        val stage: String,
        val etaMs: Long,
        val transcriptId: String?,
        val error: String?,
    ) {
        val isActive: Boolean
            get() = state == State.QUEUED || state == State.EXTRACTING ||
                state == State.TRANSCRIBING || state == State.SAVING
    }

    val jobs = MutableStateFlow<List<Job>>(emptyList())

    private val cancelled = Collections.synchronizedSet(HashSet<String>())

    /**
     * How many files may be converted at once. Each worker holds its own copy of
     * the selected Whisper model, so the cap depends on both the phone and the
     * model: 3 on a strong phone with tiny, 2 with base, 1 with small.
     */
    fun parallelism(context: Context): Int {
        val manager = context.applicationContext.getSystemService(ActivityManager::class.java)
        if (manager != null && manager.isLowRamDevice) return 1
        val info = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(info)
        val totalGb = info.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)
        val cores = Runtime.getRuntime().availableProcessors()
        val hardware = when {
            cores >= 8 && totalGb >= 5.0 -> 3
            cores >= 4 && totalGb >= 3.0 -> 2
            else -> 1
        }
        val forModel = when (ModelManager.selected(context.applicationContext).id) {
            "small" -> 1
            "base" -> 2
            else -> 3
        }
        return minOf(hardware, forModel)
    }

    fun enqueue(context: Context, uri: Uri, name: String, kind: Kind): Job {
        val app = context.applicationContext
        val job = Job(
            id = UUID.randomUUID().toString(),
            uri = uri.toString(),
            name = name,
            kind = kind,
            state = State.QUEUED,
            progress = 0f,
            stage = "در صف",
            etaMs = -1L,
            transcriptId = null,
            error = null,
        )
        jobs.value = jobs.value + job

        val intent = Intent(app, TranscriptionService::class.java)
            .setAction(TranscriptionService.ACTION_RUN)
            .putExtra(TranscriptionService.EXTRA_JOB_ID, job.id)
        runCatching { ContextCompat.startForegroundService(app, intent) }
        return job
    }

    fun find(id: String): Job? = jobs.value.firstOrNull { it.id == id }

    fun update(id: String, block: (Job) -> Job) {
        jobs.value = jobs.value.map { job -> if (job.id == id) block(job) else job }
    }

    fun isCancelled(id: String): Boolean = cancelled.contains(id)

    fun cancel(context: Context, id: String) {
        cancelled.add(id)
        update(id) { job ->
            if (job.isActive) {
                job.copy(state = State.CANCELLED, stage = "لغو شد", etaMs = -1L)
            } else {
                job
            }
        }
    }

    fun clearFinished() {
        jobs.value = jobs.value.filter { it.isActive }
    }

    fun hasActive(): Boolean = jobs.value.any { it.isActive }

    fun overallProgress(): Int {
        val active = jobs.value.filter { it.isActive }
        if (active.isEmpty()) return 100
        val sum = active.sumOf { it.progress.toDouble() }
        return (sum / active.size * 100).toInt().coerceIn(0, 100)
    }
}
