package ir.tabdil.app

import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import ir.tabdil.app.data.Transcript
import ir.tabdil.app.data.TranscriptStore
import ir.tabdil.app.databinding.ActivityTranscriptBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TranscriptActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ID = "extra_id"
    }

    private lateinit var binding: ActivityTranscriptBinding
    private var title: String = ""
    private var content: String = ""

    private val saveDocument =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri == null) return@registerForActivityResult
            runCatching {
                contentResolver.openOutputStream(uri)?.use { output ->
                    output.write(content.toByteArray())
                }
                toast(getString(R.string.save_done))
            }.onFailure { toast(getString(R.string.save_failed)) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTranscriptBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnCopy.setOnClickListener {
            if (TextActions.copy(this, content)) {
                toast(getString(R.string.copied))
            } else {
                toast(getString(R.string.nothing_to_copy))
            }
        }
        binding.btnShare.setOnClickListener {
            TextActions.share(this, content, title.ifBlank { getString(R.string.transcript_title) })
        }
        binding.btnSave.setOnClickListener {
            if (content.isBlank()) {
                toast(getString(R.string.nothing_to_copy))
            } else {
                runCatching { saveDocument.launch(TextActions.saveName(title)) }
                    .onFailure { toast(getString(R.string.save_failed)) }
            }
        }

        val id = intent.getStringExtra(EXTRA_ID)
        if (id == null) {
            renderEmpty()
            return
        }
        lifecycleScope.launch {
            val item: Transcript? = withContext(Dispatchers.IO) {
                TranscriptStore.get(this@TranscriptActivity, id)
            }
            if (item == null) {
                renderEmpty()
            } else {
                render(item)
            }
        }
    }

    private fun render(item: Transcript) {
        title = item.title
        content = item.text

        val source = FileKind.sourceLabel(this, item.source)
        val duration = if (item.durationMs > 0) {
            " • " + TranscriptStore.formatDuration(item.durationMs)
        } else {
            ""
        }
        val meta = "$source$duration • ${TranscriptStore.formatDate(item.createdAt)}"

        binding.textTitle.text = if (item.title.isBlank()) getString(R.string.transcript_title) else item.title
        binding.textMeta.text = meta
        binding.textContent.text = item.text.ifBlank { getString(R.string.transcript_empty) }
    }

    private fun renderEmpty() {
        title = getString(R.string.transcript_title)
        content = ""
        binding.textTitle.text = title
        binding.textMeta.text = ""
        binding.textContent.text = getString(R.string.transcript_empty)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
