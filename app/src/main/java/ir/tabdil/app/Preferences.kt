package ir.tabdil.app

import android.content.Context

object Preferences {
    private const val FILE = "tabdil_prefs"
    private const val KEY_LANGUAGE = "language"
    private const val KEY_MODEL = "model"

    const val LANGUAGE_FA = "fa"
    const val LANGUAGE_EN = "en"
    const val LANGUAGE_AUTO = ""

    fun language(context: Context): String =
        context.applicationContext
            .getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, LANGUAGE_FA) ?: LANGUAGE_FA

    fun setLanguage(context: Context, language: String) {
        context.applicationContext
            .getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language)
            .apply()
    }

    fun model(context: Context): String =
        context.applicationContext
            .getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString(KEY_MODEL, "") ?: ""

    fun setModel(context: Context, id: String) {
        context.applicationContext
            .getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODEL, id)
            .apply()
    }
}
