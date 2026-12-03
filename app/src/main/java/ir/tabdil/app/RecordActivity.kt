package ir.tabdil.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ir.tabdil.app.databinding.ActivityRecordBinding
import ir.tabdil.app.recording.RecordingService
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class RecordActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRecordBinding

    private val recordPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                requestNotificationsThenStart()
            } else {
                toast(getString(R.string.record_permission_denied))
            }
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { startRecording() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRecordBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnToggle.setOnClickListener {
            if (LiveState.running.value) stopRecording() else ensurePermission()
        }
        binding.btnCopy.setOnClickListener {
            if (TextActions.copy(this, LiveState.text.value)) {
                toast(getString(R.string.copied))
            } else {
                toast(getString(R.string.nothing_to_copy))
            }
        }
        binding.btnShare.setOnClickListener {
            TextActions.share(this, LiveState.text.value, getString(R.string.transcript_title))
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    LiveState.text.collect { text ->
                        binding.textLive.text = text.ifBlank { getString(R.string.record_live_empty) }
                    }
                }
                launch {
                    LiveState.running.collect { running -> updateUi(running) }
                }
                launch {
                    LiveState.status.collect { status ->
                        if (status.isNotBlank()) binding.textStatus.text = status
                    }
                }
                launch {
                    LiveState.level.collect { level ->
                        binding.level.progress = (level * 100).toInt().coerceIn(0, 100)
                    }
                }
            }
        }

        lifecycleScope.launch {
            while (isActive) {
                binding.textTimer.text = formatElapsed(LiveState.elapsedMs.value)
                val showActions = !LiveState.running.value && LiveState.text.value.isNotBlank()
                binding.actions.visibility = if (showActions) View.VISIBLE else View.GONE
                delay(200)
            }
        }

        updateUi(LiveState.running.value)
    }

    private fun ensurePermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            recordPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        requestNotificationsThenStart()
    }

    private fun requestNotificationsThenStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        startRecording()
    }

    private fun startRecording() {
        LiveState.reset()
        val intent = Intent(this, RecordingService::class.java)
            .setAction(RecordingService.ACTION_START)
        runCatching { ContextCompat.startForegroundService(this, intent) }
            .onFailure {
                toast(getString(R.string.record_error))
                LiveState.status.value = getString(R.string.record_error)
            }
    }

    private fun stopRecording() {
        val intent = Intent(this, RecordingService::class.java)
            .setAction(RecordingService.ACTION_STOP)
        runCatching { startService(intent) }
            .onFailure { toast(getString(R.string.record_error)) }
    }

    private fun updateUi(running: Boolean) {
        binding.btnToggle.text = getString(
            if (running) R.string.action_stop else R.string.action_start
        )
        if (LiveState.status.value.isNotBlank()) {
            binding.textStatus.text = LiveState.status.value
        } else if (!running) {
            binding.textStatus.text = getString(R.string.record_status_idle)
        }
    }

    private fun formatElapsed(millis: Long): String {
        val totalSeconds = millis / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
