package ir.tabdil.app

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import ir.tabdil.app.databinding.ActivityDownloadBinding
import ir.tabdil.app.ml.ModelManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadModelsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDownloadBinding
    private var job: Job? = null
    private var downloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnCancel.setOnClickListener { cancelAndFinish() }
        binding.btnRetry.setOnClickListener { startDownload() }

        if (ModelManager.isReady(this)) {
            toast(getString(R.string.download_ready))
            setResult(RESULT_OK)
            finish()
            return
        }
        startDownload()
    }

    private fun startDownload() {
        if (downloading) return
        downloading = true
        ModelManager.resetCancel()
        binding.textError.visibility = View.GONE
        binding.btnRetry.visibility = View.GONE
        binding.progress.visibility = View.VISIBLE
        binding.textPercent.text = ""
        binding.btnCancel.text = getString(R.string.action_cancel)

        job = lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ModelManager.download(this@DownloadModelsActivity) { fraction ->
                        runOnUiThread { setProgress(fraction) }
                    }
                }
                downloading = false
                setProgress(1f)
                toast(getString(R.string.download_done))
                setResult(RESULT_OK)
                finish()
            } catch (t: Throwable) {
                if (t is CancellationException) return@launch
                downloading = false
                runOnUiThread { showError(t.message ?: getString(R.string.download_failed)) }
            }
        }
    }

    private fun setProgress(fraction: Float) {
        val safe = fraction.coerceIn(0f, 1f)
        val value = (safe * 1000).toInt()
        binding.progress.setProgressCompat(value, true)
        val totalMb = (ModelManager.totalBytes() / (1024 * 1024)).toInt()
        val doneMb = (safe * totalMb).toInt()
        binding.textPercent.text = "${value / 10}٪ — $doneMb از $totalMb مگابایت"
    }

    private fun showError(message: String) {
        binding.progress.visibility = View.GONE
        binding.textError.visibility = View.VISIBLE
        binding.textError.text = message
        binding.btnRetry.visibility = View.VISIBLE
    }

    private fun cancelAndFinish() {
        if (downloading) {
            ModelManager.cancel()
            job?.cancel()
            downloading = false
        }
        finish()
    }

    override fun onDestroy() {
        if (downloading) {
            ModelManager.cancel()
            job?.cancel()
        }
        job = null
        super.onDestroy()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
