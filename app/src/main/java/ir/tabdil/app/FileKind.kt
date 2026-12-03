package ir.tabdil.app

object FileKind {
    const val SOURCE_FILE = "file"
    const val SOURCE_RECORD = "record"
    const val SOURCE_TEXT = "text"

    private val textExtensions = setOf(
        "txt", "md", "markdown", "srt", "vtt", "csv", "json", "xml", "log",
        "html", "htm", "yaml", "yml", "ini", "properties",
    )

    fun isText(mime: String?, name: String): Boolean {
        val type = mime.orEmpty().lowercase()
        if (type.startsWith("text/")) return true
        if (type == "application/json" || type == "application/xml") return true
        return textExtensions.contains(extension(name))
    }

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun sourceFor(name: String): String = if (isText(null, name)) SOURCE_TEXT else SOURCE_FILE

    fun sourceLabel(context: android.content.Context, source: String): String = when (source) {
        SOURCE_RECORD -> context.getString(R.string.source_record)
        SOURCE_TEXT -> context.getString(R.string.source_text)
        else -> context.getString(R.string.source_file)
    }
}
