package ir.tabdil.app

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import ir.tabdil.app.databinding.ActivityModelsBinding
import ir.tabdil.app.databinding.ItemModelBinding
import ir.tabdil.app.ml.ModelCatalog
import ir.tabdil.app.ml.ModelManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ModelsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityModelsBinding
    private val rows = HashMap<String, ItemModelBinding>()
    private var job: Job? = null
    private var downloading: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityModelsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.textDevice.text = ModelCatalog.recommendation(this).reason
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val selected = ModelManager.selected(this)
        val recommended = ModelCatalog.recommendation(this).model
        for (model in ModelCatalog.models) {
            val row = rows[model.id] ?: createRow(model)
            bind(row, model, selected, recommended)
        }
    }

    private fun createRow(model: ModelCatalog.Model): ItemModelBinding {
        val row = ItemModelBinding.inflate(layoutInflater, binding.modelList, false)
        row.btnAction.setOnClickListener { onAction(model) }
        row.btnDelete.setOnClickListener {
            ModelManager.delete(this, model)
            toast(getString(R.string.models_deleted))
            render()
        }
        binding.modelList.addView(row.root)
        rows[model.id] = row
        return row
    }

    private fun bind(
        row: ItemModelBinding,
        model: ModelCatalog.Model,
        selected: ModelCatalog.Model,
        recommended: ModelCatalog.Model,
    ) {
        row.textTitle.text = model.title
        row.textSize.text = getString(
            R.string.models_size,
            (model.downloadBytes / (1024 * 1024)).toInt(),
        )
        row.textDescription.text = model.description

        val installed = ModelManager.isInstalled(this, model)
        val active = installed && model.id == selected.id
        val downloadingThis = downloading == model.id

        val showBadge = active || (installed.not() && downloadingThis.not() && model.id == recommended.id)
        row.textBadge.visibility = if (showBadge) View.VISIBLE else View.GONE
        row.textBadge.text = getString(
            if (active) R.string.models_badge_selected else R.string.models_badge_recommended
        )

        row.btnAction.text = when {
            downloadingThis -> getString(R.string.models_cancel_download)
            active -> getString(R.string.models_in_use)
            installed -> getString(R.string.models_use)
            else -> getString(R.string.models_download)
        }
        row.btnAction.isEnabled = downloading == null || downloadingThis
        row.btnDelete.visibility = if (installed) View.VISIBLE else View.GONE
        row.progress.visibility = if (downloadingThis) View.VISIBLE else View.GONE
    }

    private fun onAction(model: ModelCatalog.Model) {
        if (downloading == model.id) {
            ModelManager.cancel()
            job?.cancel()
            return
        }
        if (ModelManager.isInstalled(this, model)) {
            ModelManager.select(this, model)
            render()
            return
        }
        startDownload(model)
    }

    private fun startDownload(model: ModelCatalog.Model) {
        if (downloading != null) return
        downloading = model.id
        render()
        val row = rows[model.id] ?: return

        job = lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ModelManager.download(this@ModelsActivity, model) { fraction ->
                        runOnUiThread {
                            row.progress.setProgressCompat((fraction * 1000).toInt(), true)
                            row.btnAction.text = getString(
                                R.string.models_downloading,
                                (fraction * 100).toInt(),
                            )
                        }
                    }
                }
                ModelManager.select(this@ModelsActivity, model)
                downloading = null
                toast(getString(R.string.models_done))
            } catch (t: Throwable) {
                if (t is CancellationException) return@launch
                downloading = null
                toast(t.message ?: getString(R.string.download_failed))
            }
            render()
        }
    }

    override fun onDestroy() {
        if (downloading != null) {
            ModelManager.cancel()
            job?.cancel()
        }
        job = null
        downloading = null
        super.onDestroy()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
