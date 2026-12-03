package ir.tabdil.app

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import ir.tabdil.app.data.TranscriptStore
import ir.tabdil.app.databinding.ActivityMainBinding
import ir.tabdil.app.databinding.ItemJobBinding
import ir.tabdil.app.ml.ModelManager
import ir.tabdil.app.queue.TranscriptionQueue
import ir.tabdil.app.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val jobRows = HashMap<String, ItemJobBinding>()
    private var update: UpdateChecker.Update? = null
    private var updateChecked = false

    private val pickFiles =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNullOrEmpty()) return@registerForActivityResult
            uris.forEach { enqueue(it) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnPickFile.setOnClickListener {
            if (needModels()) return@setOnClickListener
            runCatching {
                pickFiles.launch(arrayOf("audio/*", "video/*", "text/*", "application/*"))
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
        binding.textModels.setOnClickListener {
            startActivity(Intent(this, ModelsActivity::class.java))
        }
        binding.btnClearJobs.setOnClickListener {
            TranscriptionQueue.clearFinished()
            renderJobs(TranscriptionQueue.jobs.value)
        }
        binding.btnUpdate.setOnClickListener { startUpdate() }

        updateLanguageChips()
        updateModelsStatus()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TranscriptionQueue.jobs.collect { jobs -> renderJobs(jobs) }
            }
        }

        if (savedInstanceState == null) {
            handleIntent(intent)
            if (!ModelManager.isAnyInstalled(this)) {
                startActivity(Intent(this, ModelsActivity::class.java))
            }
        }
        checkUpdates()
    }

    override fun onResume() {
        super.onResume()
        updateModelsStatus()
        renderJobs(TranscriptionQueue.jobs.value)
        checkUpdates()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { enqueue(it) }
            Intent.ACTION_SEND -> {
                val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                when {
                    uri != null -> enqueue(uri)
                    !text.isNullOrBlank() -> saveSharedText(text)
                }
            }
        }
    }

    private fun enqueue(uri: Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val name = displayName(uri)
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull()
        val kind = if (FileKind.isText(mime, name)) {
            TranscriptionQueue.Kind.TEXT
        } else {
            TranscriptionQueue.Kind.MEDIA
        }
        TranscriptionQueue.enqueue(this, uri, name, kind)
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
            startActivity(
                Intent(this@MainActivity, TranscriptActivity::class.java)
                    .putExtra(TranscriptActivity.EXTRA_ID, item.id)
            )
        }
    }

    private fun renderJobs(jobs: List<TranscriptionQueue.Job>) {
        binding.panel.visibility = if (jobs.isEmpty()) View.GONE else View.VISIBLE

        if (jobs.isEmpty()) {
            binding.jobList.removeAllViews()
            jobRows.clear()
            return
        }

        val ordered = jobs.sortedBy { if (it.isActive) 0 else 1 }.take(3)
        val shownIds = ordered.map { it.id }.toSet()

        val iterator = jobRows.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!shownIds.contains(entry.key)) {
                binding.jobList.removeView(entry.value.root)
                iterator.remove()
            }
        }

        for (job in ordered) {
            val row = jobRows[job.id] ?: createRow(job.id)
            bindRow(row, job)
        }

        binding.textPanelTitle.text = panelTitle(jobs)
    }

    private fun createRow(id: String): ItemJobBinding {
        val row = ItemJobBinding.inflate(layoutInflater, binding.jobList, false)
        row.root.setOnClickListener {
            val job = TranscriptionQueue.jobs.value.firstOrNull { it.id == id }
            val transcriptId = job?.transcriptId
            if (transcriptId != null) {
                startActivity(
                    Intent(this, TranscriptActivity::class.java)
                        .putExtra(TranscriptActivity.EXTRA_ID, transcriptId)
                )
            }
        }
        row.btnCancelJob.setOnClickListener { TranscriptionQueue.cancel(this, id) }
        binding.jobList.addView(row.root)
        return row
    }

    private fun bindRow(row: ItemJobBinding, job: TranscriptionQueue.Job) {
        row.textName.text = job.name
        row.textStage.text = if (job.etaMs > 0) {
            job.stage + " — " + formatEta(job.etaMs) + " مانده"
        } else {
            job.stage
        }
        row.progress.setProgressCompat((job.progress * 1000).toInt().coerceIn(0, 1000), true)
        row.textPercent.text = "${(job.progress * 100).toInt()}٪"
        row.btnCancelJob.visibility = if (job.isActive) View.VISIBLE else View.GONE
        row.textPercent.visibility = if (job.isActive) View.VISIBLE else View.GONE
    }

    private fun panelTitle(jobs: List<TranscriptionQueue.Job>): String {
        val active = jobs.count { it.isActive }
        return when {
            active > 0 -> "$active فایل در حال تبدیل"
            jobs.any { it.transcriptId != null } -> "تبدیل تمام شد"
            else -> getString(R.string.panel_title)
        }
    }

    private fun formatEta(millis: Long): String {
        val total = (millis + 999) / 1000
        val minutes = total / 60
        val seconds = total % 60
        return String.format(Locale.US, "%d:%02d", minutes, seconds)
    }

    private fun updateModelsStatus() {
        val model = ModelManager.selected(this)
        val installed = ModelManager.isInstalled(this, model)
        binding.textModels.text = if (installed) {
            getString(R.string.models_ready, model.title)
        } else {
            getString(R.string.models_missing, model.title)
        }
        binding.textModels.setTextColor(
            ContextCompat.getColor(this, if (installed) R.color.brand else R.color.accent)
        )
    }

    private fun checkUpdates() {
        if (updateChecked) return
        updateChecked = true
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching { UpdateChecker.check() }.getOrNull()
            }
            if (found == null) return@launch
            update = found
            binding.cardUpdate.visibility = View.VISIBLE
            binding.textUpdate.text = getString(R.string.update_available, found.versionName)
        }
    }

    private fun startUpdate() {
        val found = update ?: return
        binding.btnUpdate.isEnabled = false
        binding.progressUpdate.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    UpdateChecker.download(this@MainActivity, found) { progress ->
                        runOnUiThread {
                            binding.progressUpdate.setProgressCompat(
                                (progress * 1000).toInt().coerceIn(0, 1000),
                                true,
                            )
                        }
                    }
                }
                UpdateChecker.install(this@MainActivity, apk)
                binding.textUpdate.text = getString(R.string.update_installed)
            } catch (t: Throwable) {
                binding.btnUpdate.isEnabled = true
                binding.progressUpdate.visibility = View.GONE
                toast(t.message ?: getString(R.string.update_failed))
            }
        }
    }

    private fun needModels(): Boolean {
        if (ModelManager.isAnyInstalled(this)) return false
        startActivity(Intent(this, ModelsActivity::class.java))
        return true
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
