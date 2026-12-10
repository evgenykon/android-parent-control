package io.github.evgenykon.parentcontrol.parent.core

import android.content.Context

class Prefs private constructor(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("parent", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = sp.getString(KEY_SERVER, "") ?: ""
        set(value) = sp.edit().putString(KEY_SERVER, value).apply()

    var parentToken: String
        get() = sp.getString(KEY_TOKEN, "") ?: ""
        set(value) = sp.edit().putString(KEY_TOKEN, value).apply()

    var pairCode: String
        get() = sp.getString(KEY_CODE, "") ?: ""
        set(value) = sp.edit().putString(KEY_CODE, value).apply()

    var notifiedIds: Set<String>
        get() = sp.getStringSet(KEY_NOTIFIED, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY_NOTIFIED, value).apply()

    val isConfigured: Boolean get() = serverUrl.isNotEmpty() && parentToken.isNotEmpty()

    companion object {
        private const val KEY_SERVER = "serverUrl"
        private const val KEY_TOKEN = "parentToken"
        private const val KEY_CODE = "pairCode"
        private const val KEY_NOTIFIED = "notifiedIds"

        @Volatile
        private var instance: Prefs? = null

        fun of(context: Context): Prefs =
            instance ?: synchronized(this) {
                instance ?: Prefs(context).also { instance = it }
            }
    }
}
