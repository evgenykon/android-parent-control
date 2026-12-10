package io.github.evgenykon.parentcontrol.child.core

import android.content.Context

class Prefs private constructor(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("child", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = sp.getString(KEY_SERVER, "") ?: ""
        set(value) = sp.edit().putString(KEY_SERVER, value).apply()

    var deviceId: String
        get() = sp.getString(KEY_DEVICE, "") ?: ""
        set(value) = sp.edit().putString(KEY_DEVICE, value).apply()

    var token: String
        get() = sp.getString(KEY_TOKEN, "") ?: ""
        set(value) = sp.edit().putString(KEY_TOKEN, value).apply()

    var lastPolicyJson: String?
        get() = sp.getString(KEY_POLICY, null)
        set(value) = sp.edit().putString(KEY_POLICY, value).apply()

    var suspendedPackages: Set<String>
        get() = sp.getStringSet(KEY_SUSPENDED, emptySet()) ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY_SUSPENDED, value).apply()

    var lastRequestAtMs: Long
        get() = sp.getLong(KEY_LAST_REQUEST, 0L)
        set(value) = sp.edit().putLong(KEY_LAST_REQUEST, value).apply()

    val isPaired: Boolean get() = token.isNotEmpty() && serverUrl.isNotEmpty()

    fun clearPairing() {
        sp.edit().remove(KEY_SERVER).remove(KEY_DEVICE).remove(KEY_TOKEN).remove(KEY_POLICY).apply()
    }

    companion object {
        private const val KEY_SERVER = "serverUrl"
        private const val KEY_DEVICE = "deviceId"
        private const val KEY_TOKEN = "token"
        private const val KEY_POLICY = "lastPolicyJson"
        private const val KEY_SUSPENDED = "suspended"
        private const val KEY_LAST_REQUEST = "lastRequestAtMs"

        @Volatile
        private var instance: Prefs? = null

        fun of(context: Context): Prefs =
            instance ?: synchronized(this) {
                instance ?: Prefs(context).also { instance = it }
            }
    }
}
