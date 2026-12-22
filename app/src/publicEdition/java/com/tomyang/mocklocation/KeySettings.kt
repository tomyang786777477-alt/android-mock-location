package com.tomyang.mocklocation

import android.content.SharedPreferences
import androidx.compose.runtime.Composable

/**
 * Public edition: no key settings at all (no built-in keys, nothing
 * to override). Kept as an empty composable so shared UI code is
 * identical across editions.
 */
@Composable
fun EditionKeySettings(
    prefs: SharedPreferences,
    keyOverride1: String,
    onKeyOverride1Change: (String) -> Unit,
    keyOverride2: String,
    onKeyOverride2Change: (String) -> Unit,
    onSaved: () -> Unit
) {
    // Intentionally empty.
}
