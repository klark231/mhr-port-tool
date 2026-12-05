package io.github.klark231.mhrport

import android.content.Context
import java.io.File

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("mhrport", Context.MODE_PRIVATE)
    private val files = ctx.applicationContext.filesDir

    // only used below Android 13, newer versions keep it per app themselves
    var uiLang: String
        get() = sp.getString("ui_lang", "") ?: ""
        set(v) = sp.edit().putString("ui_lang", v).apply()

    /** 0 follow the phone, 1 light, 2 dark */
    var theme: Int
        get() = sp.getInt("theme", 0)
        set(v) = sp.edit().putInt("theme", v).apply()

    var dynamic: Boolean
        get() = sp.getBoolean("dynamic", false)
        set(v) = sp.edit().putBoolean("dynamic", v).apply()

    var limit2k: Boolean
        get() = sp.getBoolean("limit_2k", true)
        set(v) = sp.edit().putBoolean("limit_2k", v).apply()

    var dropPrefab: Boolean
        get() = sp.getBoolean("drop_prefab", true)
        set(v) = sp.edit().putBoolean("drop_prefab", v).apply()

    /** the patch number the next .pak gets (re_chunk_000.pak.patch_NNN.pak) */
    var patch: Int
        get() = sp.getInt("patch", 16)
        set(v) = sp.edit().putInt("patch", v).apply()

    val background: File get() = File(files, "bg.jpg")
}
