package com.mycodex.mobile.coding

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class ComposerPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("composer_preferences", Context.MODE_PRIVATE)
    private val mutableEnterSends = MutableStateFlow(preferences.getBoolean("enter_sends", true))
    val enterSends = mutableEnterSends.asStateFlow()

    private val mutableSimplifyMarkdown = MutableStateFlow(preferences.getBoolean("simplify_markdown", true))
    val simplifyMarkdown = mutableSimplifyMarkdown.asStateFlow()

    fun setSimplifyMarkdown(enabled: Boolean): Boolean {
        if (!preferences.edit().putBoolean("simplify_markdown", enabled).commit()) return false
        mutableSimplifyMarkdown.value = enabled
        return true
    }

    fun setEnterSends(enabled: Boolean): Boolean {
        if (!preferences.edit().putBoolean("enter_sends", enabled).commit()) return false
        mutableEnterSends.value = enabled
        return true
    }
}
