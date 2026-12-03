package ir.tabdil.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class Transcript(
    val id: String,
    val title: String,
    val text: String,
    val createdAt: Long,
    val source: String,
    val durationMs: Long,
)

object TranscriptStore {
    private const val FILE_NAME = "transcripts.json"
    private val lock = Any()

    fun all(context: Context): List<Transcript> = synchronized(lock) { read(context) }

    fun get(context: Context, id: String): Transcript? = all(context).firstOrNull { it.id == id }

    fun add(context: Context, title: String, text: String, source: String, durationMs: Long): Transcript {
        val item = Transcript(
            id = UUID.randomUUID().toString(),
            title = title.ifBlank { defaultTitle() },
            text = text,
            createdAt = System.currentTimeMillis(),
            source = source,
            durationMs = durationMs,
        )
        synchronized(lock) {
            val items = ArrayList(read(context))
            items.add(0, item)
            write(context, items)
        }
        return item
    }

    fun delete(context: Context, id: String) {
        synchronized(lock) {
            write(context, read(context).filterNot { it.id == id })
        }
    }

    fun defaultTitle(): String =
        "متن " + SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date())

    fun formatDate(millis: Long): String =
        SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(millis))

    fun formatDuration(millis: Long): String {
        val totalSeconds = millis / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%d:%02d", minutes, seconds)
    }

    private fun read(context: Context): List<Transcript> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText())
            val items = ArrayList<Transcript>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                items.add(
                    Transcript(
                        id = obj.getString("id"),
                        title = obj.optString("title"),
                        text = obj.optString("text"),
                        createdAt = obj.optLong("createdAt"),
                        source = obj.optString("source"),
                        durationMs = obj.optLong("durationMs"),
                    )
                )
            }
            items
        }.getOrDefault(emptyList())
    }

    private fun write(context: Context, items: List<Transcript>) {
        val array = JSONArray()
        for (item in items) {
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("text", item.text)
                    .put("createdAt", item.createdAt)
                    .put("source", item.source)
                    .put("durationMs", item.durationMs)
            )
        }
        runCatching { File(context.filesDir, FILE_NAME).writeText(array.toString()) }
    }
}
