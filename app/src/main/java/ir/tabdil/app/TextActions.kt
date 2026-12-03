package ir.tabdil.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent

object TextActions {

    fun copy(context: Context, text: String): Boolean {
        if (text.isBlank()) return false
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return false
        manager.setPrimaryClip(ClipData.newPlainText("متن", text))
        return true
    }

    fun share(context: Context, text: String, subject: String) {
        if (text.isBlank()) return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, subject)
        }
        context.startActivity(Intent.createChooser(intent, "اشتراک متن"))
    }

    fun saveName(title: String): String {
        val base = title.ifBlank { "متن" }
            .replace(Regex("[\\\\/:*?\"<>|]"), "-")
            .take(60)
        return if (base.lowercase().endsWith(".txt")) base else "$base.txt"
    }
}
