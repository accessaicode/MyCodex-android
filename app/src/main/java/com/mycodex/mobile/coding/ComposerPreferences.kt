package com.mycodex.mobile.coding

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class ComposerPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("composer_preferences", Context.MODE_PRIVATE)
    private val mutableEnterSends = MutableStateFlow(preferences.getBoolean("enter_sends", true))
    val enterSends = mutableEnterSends.asStateFlow()

    fun setEnterSends(enabled: Boolean): Boolean {
        if (!preferences.edit().putBoolean("enter_sends", enabled).commit()) return false
        mutableEnterSends.value = enabled
        return true
    }
}
