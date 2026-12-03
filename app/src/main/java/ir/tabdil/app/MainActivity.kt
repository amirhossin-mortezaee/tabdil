package ir.tabdil.app

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import ir.tabdil.app.audio.TextFileReader
import ir.tabdil.app.data.TranscriptStore
import ir.tabdil.app.databinding.ActivityMainBinding
import ir.tabdil.app.ml.ModelManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val pickFile =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) handleFile(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnPickFile.setOnClickListener {
            if (needModels()) return@setOnClickListener
            runCatching {
                pickFile.launch(arrayOf("audio/*", "video/*", "text/*", "application/*"))
            }.onFailure { toast(getString(R.string.error_pick)) }
        }
        binding.btnRecord.setOnClickListener {
            if (needModels()) return@setOnClickListener
            startActivity(Intent(this, RecordActivity::class.java))
        }
        binding.btnHistory.setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        binding.btnLanguageFa.setOnClickListener { setLanguage(Preferences.LANGUAGE_FA) }
        binding.btnLanguageEn.setOnClickListener { setLanguage(Preferences.LANGUAGE_EN) }
        binding.btnLanguageAuto.setOnClickListener { setLanguage(Preferences.LANGUAGE_AUTO) }

        updateLanguageChips()
        binding.textModels.setOnClickListener {
            startActivity(Intent(this, DownloadModelsActivity::class.java))
        }
        updateModelsStatus()

        if (savedInstanceState == null) {
            handleIntent(intent)
            if (!ModelManager.isReady(this)) {
                startActivity(Intent(this, DownloadModelsActivity::class.java))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateModelsStatus()
    }

    private fun updateModelsStatus() {
        val ready = ModelManager.isReady(this)
        binding.textModels.text = getString(
            if (ready) R.string.models_ready else R.string.models_missing_hint
        )
        binding.textModels.setTextColor(
            ContextCompat.getColor(this, if (ready) R.color.brand else R.color.accent)
        )
    }

    private fun needModels(): Boolean {
        if (ModelManager.isReady(this)) return false
        startActivity(Intent(this, DownloadModelsActivity::class.java))
        return true
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { handleFile(it) }
            Intent.ACTION_SEND -> {
                val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                when {
                    uri != null -> handleFile(uri)
                    !text.isNullOrBlank() -> saveSharedText(text)
                }
            }
        }
    }

    private fun handleFile(uri: Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val name = displayName(uri)
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull()
        if (FileKind.isText(mime, name)) {
            openTextFile(uri, name)
            return
        }
        startActivity(
            Intent(this, TranscribeFileActivity::class.java)
                .putExtra(TranscribeFileActivity.EXTRA_URI, uri.toString())
                .putExtra(TranscribeFileActivity.EXTRA_NAME, name)
        )
    }

    private fun openTextFile(uri: Uri, name: String) {
        lifecycleScope.launch {
            try {
                val text = withContext(Dispatchers.IO) { TextFileReader.read(this@MainActivity, uri) }
                if (text.isBlank()) {
                    toast("این فایل متنی خالی است")
                    return@launch
                }
                val item = withContext(Dispatchers.IO) {
                    TranscriptStore.add(
                        context = this@MainActivity,
                        title = name,
                        text = text,
                        source = FileKind.SOURCE_TEXT,
                        durationMs = 0,
                    )
                }
                openTranscript(item.id)
            } catch (t: Throwable) {
                toast(t.message ?: getString(R.string.error_read_text))
            }
        }
    }

    private fun saveSharedText(text: String) {
        lifecycleScope.launch {
            val item = withContext(Dispatchers.IO) {
                TranscriptStore.add(
                    context = this@MainActivity,
                    title = "متن به‌اشتراک‌گذاشته‌شده",
                    text = text,
                    source = FileKind.SOURCE_TEXT,
                    durationMs = 0,
                )
            }
            openTranscript(item.id)
        }
    }

    private fun openTranscript(id: String) {
        startActivity(
            Intent(this, TranscriptActivity::class.java)
                .putExtra(TranscriptActivity.EXTRA_ID, id)
        )
    }

    private fun displayName(uri: Uri): String {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) {
                            val value = cursor.getString(index)
                            if (!value.isNullOrBlank()) return value
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "فایل"
    }

    private fun setLanguage(language: String) {
        Preferences.setLanguage(this, language)
        updateLanguageChips()
    }

    private fun updateLanguageChips() {
        val current = Preferences.language(this)
        styleChip(binding.btnLanguageFa, current == Preferences.LANGUAGE_FA)
        styleChip(binding.btnLanguageEn, current == Preferences.LANGUAGE_EN)
        styleChip(binding.btnLanguageAuto, current == Preferences.LANGUAGE_AUTO)
    }

    private fun styleChip(button: MaterialButton, selected: Boolean) {
        val background = if (selected) ContextCompat.getColor(this, R.color.brand) else Color.TRANSPARENT
        val foreground = if (selected) {
            ContextCompat.getColor(this, R.color.chip_selected_text)
        } else {
            ContextCompat.getColor(this, R.color.ink)
        }
        button.backgroundTintList = ColorStateList.valueOf(background)
        button.setTextColor(foreground)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
