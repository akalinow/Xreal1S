package com.virtualscreen.glasses

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.Locale
import java.util.concurrent.Executors

/** Loads the word list of the chosen language and remembers the choice. */
object WordLists {
    private val languages = listOf("en", "pl")
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val loaded = mutableMapOf<String, SwipeWords>()

    private fun prefs(context: Context) = context.getSharedPreferences("keyboard", Context.MODE_PRIVATE)

    fun language(context: Context): String =
        prefs(context).getString("language", null) ?: Locale.getDefault().language.takeIf { it in languages } ?: languages[0]

    fun switchLanguage(context: Context) {
        val next = languages[(languages.indexOf(language(context)) + 1) % languages.size]
        prefs(context).edit().putString("language", next).apply()
    }

    /** Calls back on the main thread, unless the language was changed in the meantime. */
    fun load(context: Context, onReady: (SwipeWords) -> Unit) {
        val language = language(context)
        loaded[language]?.let { onReady(it); return }
        val app = context.applicationContext
        worker.execute {
            val words = SwipeWords.read(app.assets.open("words/$language.txt").bufferedReader())
            main.post {
                loaded[language] = words
                if (language(app) == language) onReady(words)
            }
        }
    }
}
