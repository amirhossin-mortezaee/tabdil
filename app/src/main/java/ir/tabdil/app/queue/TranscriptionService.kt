package ir.tabdil.app.queue

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import ir.tabdil.app.FileKind
import ir.tabdil.app.MainActivity
import ir.tabdil.app.R
import ir.tabdil.app.TabdilApp
import ir.tabdil.app.audio.TextFileReader
import ir.tabdil.app.data.TranscriptStore
import ir.tabdil.app.speech.FileTranscription
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs queued conversions in the foreground so they survive the app going to the
 * background. Each worker owns its own Whisper instance, so jobs really run in parallel.
 */
class TranscriptionService : Service() {

    companion object {
        const val ACTION_RUN = "ir.tabdil.app.action.RUN_JOB"
        const val EXTRA_JOB_ID = "job_id"
        private const val NOTIFICATION_ID = 43
    }

    private var executor: ExecutorService? = null
    private val active = AtomicInteger(0)
    private var lastNotification = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_RUN) return START_NOT_STICKY

        startForeground(NOTIFICATION_ID, buildNotification())
        ensureExecutor()

        val id = intent.getStringExtra(EXTRA_JOB_ID) ?: return START_NOT_STICKY
        val job = TranscriptionQueue.find(id) ?: return START_NOT_STICKY

        val worker = executor ?: return START_NOT_STICKY
        active.incrementAndGet()
        runCatching {
            worker.execute {
                try {
                    runJob(job)
                } finally {
                    if (active.decrementAndGet() == 0 && !TranscriptionQueue.hasActive()) {
                        finishService()
                    }
                }
            }
        }.onFailure {
            active.decrementAndGet()
            TranscriptionQueue.update(job.id) {
                it.copy(
                    state = TranscriptionQueue.State.FAILED,
                    stage = "سرویس تبدیل بسته شد؛ دوباره امتحان کن",
                    error = "سرویس تبدیل بسته شد؛ دوباره امتحان کن",
                    etaMs = -1L,
                )
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureExecutor() {
        val current = executor
        if (current == null || current.isShutdown) {
            executor = Executors.newFixedThreadPool(TranscriptionQueue.parallelism(this))
        }
    }

    private fun runJob(job: TranscriptionQueue.Job) {
        if (TranscriptionQueue.isCancelled(job.id)) {
            TranscriptionQueue.update(job.id) {
                it.copy(state = TranscriptionQueue.State.CANCELLED, stage = "لغو شد", etaMs = -1L)
            }
            notifyProgress(force = true)
            return
        }

        try {
            if (job.kind == TranscriptionQueue.Kind.TEXT) {
                runTextJob(job)
            } else {
                runMediaJob(job)
            }
        } catch (t: Throwable) {
            val cancelled = TranscriptionQueue.isCancelled(job.id) || t is CancellationException
            val message = t.message ?: "تبدیل ناموفق بود"
            TranscriptionQueue.update(job.id) {
                it.copy(
                    state = if (cancelled) {
                        TranscriptionQueue.State.CANCELLED
                    } else {
                        TranscriptionQueue.State.FAILED
                    },
                    stage = if (cancelled) "لغو شد" else message,
                    error = if (cancelled) null else message,
                    etaMs = -1L,
                )
            }
        } finally {
            notifyProgress(force = true)
        }
    }

    private fun runTextJob(job: TranscriptionQueue.Job) {
        TranscriptionQueue.update(job.id) {
            it.copy(state = TranscriptionQueue.State.SAVING, stage = "خواندن متن", progress = 0.5f)
        }
        val text = TextFileReader.read(this, Uri.parse(job.uri))
        if (TranscriptionQueue.isCancelled(job.id)) throw CancellationException()
        if (text.isBlank()) throw IllegalStateException("این فایل متنی خالی است")

        val item = TranscriptStore.add(
            context = this,
            title = job.name,
            text = text,
            source = FileKind.SOURCE_TEXT,
            durationMs = 0,
        )
        TranscriptionQueue.update(job.id) {
            it.copy(
                state = TranscriptionQueue.State.DONE,
                stage = "آماده",
                progress = 1f,
                etaMs = 0L,
                transcriptId = item.id,
            )
        }
    }

    private fun runMediaJob(job: TranscriptionQueue.Job) {
        TranscriptionQueue.update(job.id) {
            it.copy(state = TranscriptionQueue.State.EXTRACTING, stage = "استخراج صدا", progress = 0f)
        }

        var lastStage = ""
        var phaseStart = SystemClock.elapsedRealtime()
        var lastUpdate = 0L

        val result = FileTranscription.transcribe(
            context = this,
            uri = Uri.parse(job.uri),
            onUpdate = { stage, fraction ->
                val now = SystemClock.elapsedRealtime()
                if (stage != lastStage) {
                    lastStage = stage
                    phaseStart = now
                }
                if (now - lastUpdate >= 300) {
                    lastUpdate = now
                    val elapsed = (now - phaseStart).coerceAtLeast(1L)
                    val eta = if (fraction >= 0.03f) {
                        (elapsed * (1f - fraction) / fraction).toLong().coerceAtLeast(1000L)
                    } else {
                        -1L
                    }
                    val overall = when (stage) {
                        FileTranscription.STAGE_EXTRACT -> fraction * 0.3f
                        FileTranscription.STAGE_RECOGNIZE -> 0.3f + fraction * 0.68f
                        else -> 0.99f
                    }
                    val state = if (stage == FileTranscription.STAGE_RECOGNIZE) {
                        TranscriptionQueue.State.TRANSCRIBING
                    } else {
                        TranscriptionQueue.State.EXTRACTING
                    }
                    TranscriptionQueue.update(job.id) {
                        it.copy(
                            state = state,
                            stage = stage,
                            progress = overall.coerceIn(0f, 0.99f),
                            etaMs = eta,
                        )
                    }
                    notifyProgress(force = false)
                }
            },
            isCancelled = { TranscriptionQueue.isCancelled(job.id) },
        )

        if (TranscriptionQueue.isCancelled(job.id)) throw CancellationException()
        if (result.text.isBlank()) throw IllegalStateException("متنی تشخیص داده نشد")

        TranscriptionQueue.update(job.id) {
            it.copy(state = TranscriptionQueue.State.SAVING, stage = "ذخیرهٔ متن", progress = 0.99f)
        }
        val item = TranscriptStore.add(
            context = this,
            title = job.name,
            text = result.text,
            source = FileKind.SOURCE_FILE,
            durationMs = result.durationMs,
        )
        TranscriptionQueue.update(job.id) {
            it.copy(
                state = TranscriptionQueue.State.DONE,
                stage = "آماده",
                progress = 1f,
                etaMs = 0L,
                transcriptId = item.id,
            )
        }
    }

    private fun finishService() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        executor?.shutdownNow()
        executor = null
        super.onDestroy()
    }

    private fun notifyProgress(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotification < 1500) return
        lastNotification = now
        runCatching {
            val manager = getSystemService(android.app.NotificationManager::class.java)
            manager?.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun buildNotification(): Notification {
        val activeJobs = TranscriptionQueue.jobs.value.filter { it.isActive }
        val progress = TranscriptionQueue.overallProgress()
        val text = if (activeJobs.isEmpty()) {
            "پایان"
        } else {
            "${activeJobs.size} فایل — $progress٪"
        }
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, TabdilApp.CHANNEL_JOBS)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle("در حال تبدیل به متن")
            .setContentText(text)
            .setProgress(100, progress, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}
