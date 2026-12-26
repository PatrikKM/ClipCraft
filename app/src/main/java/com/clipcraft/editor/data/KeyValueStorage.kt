package com.clipcraft.editor.data

import android.content.Context
import android.content.SharedPreferences

interface KeyValueStorage {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
}

class SharedPrefsKeyValueStorage(
    private val prefs: SharedPreferences
) : KeyValueStorage {
    constructor(context: Context, name: String) : this(
        context.getSharedPreferences(name, Context.MODE_PRIVATE)
    )

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }
}
