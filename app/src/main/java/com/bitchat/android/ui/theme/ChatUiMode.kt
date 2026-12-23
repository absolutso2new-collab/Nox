package com.bitchat.android.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Visual theme style for the Android phone client, paired with [ThemePreference] brightness.
 *
 * Both styles share the same modern bubble/card layout and Sans + Mono typography:
 * - [Paper]: warm neutral off-white / charcoal surfaces with monochrome ink actions and bubbles.
 * - [Matrix]: pure white / true OLED black surfaces with phosphor/emerald green actions and bubbles.
 */
enum class ChatUiMode(internal val persistedName: String, val displayLabel: String) {
    /** Pure OLED black (#000000) AMOLED theme (default in Nox). */
    Amoled("Amoled", "AMOLED"),
    /** Deep Telegram Night blue-slate theme. */
    Midnight("Midnight", "Midnight"),
    /** Luxury obsidian dark with warm gold accents. */
    Obsidian("Obsidian", "Obsidian"),
    /** Calm Nordic blue-grey palette. */
    Nord("Nord", "Nord"),
    /** Deep graphite with crimson accents. */
    Crimson("Crimson", "Crimson"),
    /** Warm neutral Soft Paper theme (migrated from the legacy `"Bubbles"` persisted value). */
    Paper("Bubbles", "Paper"),
    /** Phosphor/emerald green Matrix theme. */
    Matrix("Matrix", "Matrix");

    val isPaper: Boolean get() = this == Paper
    val isMatrix: Boolean get() = this == Matrix

    companion object {
        /** Parses persisted preference strings, accepting both current and legacy names. */
        fun fromPersisted(value: String?): ChatUiMode = when {
            value.equals("Amoled", ignoreCase = true) -> Amoled
            value.equals("Midnight", ignoreCase = true) -> Midnight
            value.equals("Obsidian", ignoreCase = true) -> Obsidian
            value.equals("Nord", ignoreCase = true) -> Nord
            value.equals("Crimson", ignoreCase = true) -> Crimson
            value.equals("Matrix", ignoreCase = true) -> Matrix
            value.equals("Paper", ignoreCase = true) -> Paper
            value.equals("Bubbles", ignoreCase = true) -> Paper
            else -> Amoled
        }
    }
}

object ChatUiModeManager {
    internal const val PREFS_NAME = "bitchat_settings"
    internal const val KEY_CHAT_UI_MODE = "chat_ui_mode"

    private val _modeFlow = MutableStateFlow(ChatUiMode.Amoled)
    val modeFlow: StateFlow<ChatUiMode> = _modeFlow

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_CHAT_UI_MODE, null)
        _modeFlow.value = ChatUiMode.fromPersisted(saved)
    }

    fun set(context: Context, mode: ChatUiMode) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_CHAT_UI_MODE, mode.persistedName).apply()
        _modeFlow.value = mode
    }
}
