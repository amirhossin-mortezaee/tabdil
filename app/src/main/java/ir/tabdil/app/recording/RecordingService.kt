package ir.tabdil.app.recording

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.k2fsa.sherpa.onnx.Vad
import ir.tabdil.app.FileKind
import ir.tabdil.app.LiveState
import ir.tabdil.app.Preferences
import ir.tabdil.app.R
import ir.tabdil.app.RecordActivity
import ir.tabdil.app.TabdilApp
import ir.tabdil.app.audio.WavFileWriter
import ir.tabdil.app.data.TranscriptStore
import ir.tabdil.app.ml.ModelManager
import ir.tabdil.app.speech.Transcriber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * Records the microphone in the foreground, keeps a WAV file on disk and transcribes
 * the audio in parallel (VAD segments are decoded while the recording continues).
 */
class RecordingService : Service() {

    companion object {
        const val ACTION_START = "ir.tabdil.app.action.START_RECORDING"
        const val ACTION_STOP = "ir.tabdil.app.action.STOP_RECORDING"
        private const val TAG = "RecordingService"
        private const val NOTIFICATION_ID = 42
        private const val SAMPLE_RATE = 16000
    }

    private val lock = Any()
    private val textLock = Any()
    private val text = StringBuilder()
    private val pendingDecodes = AtomicInteger(0)

    @Volatile private var running = false
    @Volatile private var finalized = false
    @Volatile private var stopping = false

    private var worker: Thread? = null
    private var decoder: ExecutorService? = null
    private var currentFile: File? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> requestStop()
            else -> startPipeline()
        }
        return START_NOT_STICKY
    }

    private fun startPipeline() {
        synchronized(lock) {
            if (running) return
            running = true
            stopping = false
            finalized = false
        }
        synchronized(textLock) { text.setLength(0) }
        LiveState.reset()
        LiveState.running.value = true
        LiveState.status.value = getString(R.string.record_status_preparing)
        startForeground(NOTIFICATION_ID, buildNotification(getString(R.string.record_status_preparing), true))
        if (!ModelManager.isInstalled(applicationContext, ModelManager.selected(applicationContext))) {
            running = false
            LiveState.running.value = false
            LiveState.status.value = getString(R.string.model_not_downloaded)
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return
        }
        decoder = Executors.newSingleThreadExecutor()
        worker = Thread({ capture() }, "tabdil-capture").apply { start() }
    }

    private fun requestStop() {
        if (!running) {
            if (LiveState.finished.value) stopSelf()
            return
        }
        synchronized(lock) {
            if (stopping) return
            stopping = true
            running = false
        }
        val thread = worker
        if (thread == null) finishUp()
    }

    private fun capture() {
        val app = applicationContext
        val language = Preferences.language(app)
        var vad: Vad? = null
        var writer: WavFileWriter? = null
        var record: AudioRecord? = null
        try {
            val dir = File(filesDir, "recordings").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = File(dir, "rec_$stamp.wav")
            currentFile = file

            val createdVad = Transcriber.createVad(app)
            vad = createdVad

            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val bufferSize = maxOf(minBuffer * 2, SAMPLE_RATE / 4)
            val created = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize,
            )
            record = created
            if (created.state != AudioRecord.STATE_INITIALIZED) {
                throw IllegalStateException(getString(R.string.record_error))
            }
            val createdWriter = WavFileWriter(file, SAMPLE_RATE, 1)
            writer = createdWriter

            created.startRecording()
            LiveState.status.value = getString(R.string.record_status_running)
            updateNotification(getString(R.string.record_status_running))

            val startNanos = SystemClock.elapsedRealtime()
            val buffer = ShortArray(1600)
            val window = FloatArray(512)
            var windowCount = 0
            var sumSquares = 0.0
            var levelSamples = 0

            while (running) {
                val n = created.read(buffer, 0, buffer.size)
                if (n < 0) break
                if (n == 0) continue
                createdWriter.write(buffer, n)
                LiveState.elapsedMs.value = SystemClock.elapsedRealtime() - startNanos

                for (i in 0 until n) {
                    val sample = buffer[i] / 32768f
                    sumSquares += sample * sample
                }
                levelSamples += n
                if (levelSamples >= 800) {
                    val rms = sqrt(sumSquares / levelSamples)
                    LiveState.level.value = (rms * 6.0).toFloat().coerceIn(0f, 1f)
                    sumSquares = 0.0
                    levelSamples = 0
                }

                var offset = 0
                while (offset < n) {
                    val take = minOf(window.size - windowCount, n - offset)
                    for (k in 0 until take) {
                        window[windowCount + k] = buffer[offset + k] / 32768f
                    }
                    windowCount += take
                    offset += take
                    if (windowCount == window.size) {
                        createdVad.acceptWaveform(window.copyOf())
                        windowCount = 0
                        drain(createdVad, language)
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "recording failed", t)
            LiveState.status.value = t.message ?: getString(R.string.record_error)
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            val createdVad = vad
            if (createdVad != null) {
                runCatching { createdVad.flush() }
                drain(createdVad, language)
                runCatching { createdVad.release() }
            }
            runCatching { writer?.close() }
            finishUp()
        }
    }

    private fun drain(vad: Vad, language: String) {
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            val samples = segment.samples ?: continue
            if (samples.size < SAMPLE_RATE / 4) continue
            val executor = decoder ?: return
            pendingDecodes.incrementAndGet()
            LiveState.busy.value = true
            val submitted = runCatching {
                executor.execute {
                    try {
                        val result = Transcriber.decodeSamples(applicationContext, language, samples)
                        if (result.isNotBlank()) {
                            val combined = synchronized(textLock) {
                                if (text.isNotEmpty()) text.append(' ')
                                text.append(result)
                                text.toString()
                            }
                            LiveState.text.value = combined
                        }
                    } finally {
                        if (pendingDecodes.decrementAndGet() == 0) LiveState.busy.value = false
                    }
                }
            }
            if (submitted.isFailure) {
                if (pendingDecodes.decrementAndGet() == 0) LiveState.busy.value = false
            }
        }
    }

    private fun finishUp() {
        synchronized(lock) {
            if (finalized) return
            finalized = true
        }
        LiveState.running.value = false
        val executor = decoder
        decoder = null
        if (executor != null) {
            executor.shutdown()
            runCatching { executor.awaitTermination(180, TimeUnit.SECONDS) }
        }
        val result = synchronized(textLock) { text.toString().trim() }
        val duration = LiveState.elapsedMs.value
        if (result.isNotBlank()) {
            runCatching {
                TranscriptStore.add(
                    applicationContext,
                    title = currentFile?.nameWithoutExtension ?: TranscriptStore.defaultTitle(),
                    text = result,
                    source = FileKind.SOURCE_RECORD,
                    durationMs = duration,
                )
            }
            LiveState.status.value = getString(R.string.save_done)
        } else {
            LiveState.status.value = getString(R.string.transcript_empty)
        }
        LiveState.text.value = result
        LiveState.finished.value = true
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        val thread = worker
        runCatching { thread?.join(2000) }
        super.onDestroy()
    }

    private fun buildNotification(text: String, withStopAction: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, RecordActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, TabdilApp.CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(getString(R.string.card_record_title))
            .setContentText(text)
            .setOngoing(withStopAction)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (withStopAction) {
            val stop = PendingIntent.getService(
                this,
                1,
                Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, getString(R.string.action_stop), stop)
        }
        return builder.build()
    }

    private fun updateNotification(text: String) {
        runCatching {
            val manager = getSystemService(android.app.NotificationManager::class.java)
            manager?.notify(NOTIFICATION_ID, buildNotification(text, true))
        }
    }
}
