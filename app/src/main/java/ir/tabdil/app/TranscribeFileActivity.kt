package ir.tabdil.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import ir.tabdil.app.data.TranscriptStore
import ir.tabdil.app.databinding.ActivityTranscribeBinding
import ir.tabdil.app.speech.FileTranscription
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TranscribeFileActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URI = "extra_uri"
        const val EXTRA_NAME = "extra_name"
    }

    private lateinit var binding: ActivityTranscribeBinding
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTranscribeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val uri = intent.getStringExtra(EXTRA_URI)?.let { Uri.parse(it) }
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "فایل" }
        binding.textFileName.text = name
        binding.btnCancel.setOnClickListener { finish() }

        if (uri == null) {
            showError(getString(R.string.error_pick))
            return
        }

        job = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    FileTranscription.transcribe(
                        context = this@TranscribeFileActivity,
                        uri = uri,
                        onStage = { stage ->
                            runOnUiThread { binding.textStage.text = stage }
                        },
                        onProgress = { fraction ->
                            runOnUiThread { setProgress(fraction) }
                        },
                    )
                }
                if (result.text.isBlank()) {
                    runOnUiThread { showError(getString(R.string.transcript_empty) + " شاید صدا موسیقی است یا زبان انتخابی درست نیست.") }
                    return@launch
                }
                val item = withContext(Dispatchers.IO) {
                    TranscriptStore.add(
                        context = this@TranscribeFileActivity,
                        title = name,
                        text = result.text,
                        source = FileKind.SOURCE_FILE,
                        durationMs = result.durationMs,
                    )
                }
                setProgress(1f)
                startActivity(
                    Intent(this@TranscribeFileActivity, TranscriptActivity::class.java)
                        .putExtra(TranscriptActivity.EXTRA_ID, item.id)
                )
                finish()
            } catch (t: Throwable) {
                if (t is CancellationException) return@launch
                runOnUiThread { showError(t.message ?: getString(R.string.error_generic)) }
            }
        }
    }

    private fun setProgress(fraction: Float) {
        val value = (fraction.coerceIn(0f, 1f) * 1000).toInt()
        binding.progress.setProgressCompat(value, true)
        binding.textPercent.text = "${value / 10}٪"
    }

    private fun showError(message: String) {
        binding.textError.visibility = View.VISIBLE
        binding.textError.text = message
        binding.btnCancel.text = getString(R.string.action_back)
        binding.progress.visibility = View.INVISIBLE
        binding.textStage.text = getString(R.string.error_generic)
    }

    override fun onDestroy() {
        job?.cancel()
        job = null
        super.onDestroy()
    }
}
