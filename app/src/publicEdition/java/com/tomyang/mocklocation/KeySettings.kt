package com.tomyang.mocklocation

import android.content.SharedPreferences
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Public-edition key settings: the user's OWN keys, stored only in
 * local SharedPreferences (never built into the APK, never uploaded).
 * Slots: [Tianditu browser-end tk, Tianditu server-end tk, JL1 mk,
 * JL1 tk]. Filling them in makes the Tianditu / JL1 layers and the
 * Tianditu POI search appear; leaving them empty keeps the key-less
 * OSM/CARTO defaults.
 */
@Composable
fun EditionKeySettings(
    prefs: SharedPreferences,
    keyOverride1: String,
    onKeyOverride1Change: (String) -> Unit,
    keyOverride2: String,
    onKeyOverride2Change: (String) -> Unit,
    keyOverride3: String,
    onKeyOverride3Change: (String) -> Unit,
    keyOverride4: String,
    onKeyOverride4Change: (String) -> Unit,
    onSaved: () -> Unit
) {
    Text(
        "自填地图密钥（可选，国内使用建议填）：公开版不含任何内置密钥。" +
            "天地图 tk 在 tianditu.gov.cn 服务中心免费申请，创建应用时" +
            "分别建「浏览器端」和「服务器端」两个：浏览器端管地图瓦片" +
            "与标注，服务器端管地址搜索；只填一个也能用，另一用途会" +
            "自动借用。吉林一号 mk/tk 在吉林一号平台申请，填了之后" +
            "图层面板会出现吉林一号卫星影像。密钥只保存在本机。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    OutlinedTextField(
        value = keyOverride1,
        onValueChange = onKeyOverride1Change,
        label = { Text("天地图浏览器端 tk（瓦片/标注）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = keyOverride2,
        onValueChange = onKeyOverride2Change,
        label = { Text("天地图服务器端 tk（地址搜索）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = keyOverride3,
        onValueChange = onKeyOverride3Change,
        label = { Text("吉林一号 mk（卫星影像）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = keyOverride4,
        onValueChange = onKeyOverride4Change,
        label = { Text("吉林一号 tk（卫星影像）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Button(
        onClick = {
            Edition.saveKeyOverrides(
                prefs,
                listOf(keyOverride1, keyOverride2, keyOverride3, keyOverride4)
            )
            onKeyOverride1Change(keyOverride1.trim())
            onKeyOverride2Change(keyOverride2.trim())
            onKeyOverride3Change(keyOverride3.trim())
            onKeyOverride4Change(keyOverride4.trim())
            onSaved()
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text("保存密钥并刷新地图") }
}
