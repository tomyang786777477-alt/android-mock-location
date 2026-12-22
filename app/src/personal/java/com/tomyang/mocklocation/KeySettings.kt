package com.tomyang.mocklocation

import android.content.SharedPreferences
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Personal-edition key settings (optional overrides; empty = built-in
 * keys from the git-ignored LocalKeys.kt). The public edition's
 * version of this composable is empty: no key fields ship in it.
 */
@Composable
fun EditionKeySettings(
    prefs: SharedPreferences,
    keyOverride1: String,
    onKeyOverride1Change: (String) -> Unit,
    keyOverride2: String,
    onKeyOverride2Change: (String) -> Unit,
    // Slots 3/4 are the public edition's JL1 mk/tk fields; the
    // personal edition has JL1 keys built in and ignores them.
    keyOverride3: String,
    onKeyOverride3Change: (String) -> Unit,
    keyOverride4: String,
    onKeyOverride4Change: (String) -> Unit,
    onSaved: () -> Unit
) {
    OutlinedTextField(
        value = keyOverride1,
        onValueChange = onKeyOverride1Change,
        label = { Text("天地图 tk（可选覆盖，留空用内置）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = keyOverride2,
        onValueChange = onKeyOverride2Change,
        label = { Text("高德 Web 服务 key（可选，搜索更强）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Button(
        onClick = {
            Edition.saveKeyOverrides(prefs, listOf(keyOverride1, keyOverride2))
            onKeyOverride1Change(keyOverride1.trim())
            onKeyOverride2Change(keyOverride2.trim())
            onSaved()
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text("保存密钥并刷新地图") }
}
