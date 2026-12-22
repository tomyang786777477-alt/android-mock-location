package com.tomyang.mocklocation

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                MockLocationScreen()
            }
        }
    }
}

/** JS bridge: receives the map centre and tile errors from the Leaflet page. */
private class MapBridge(
    private val onCenterChanged: (Double, Double, String) -> Unit,
    private val onTileError: (String) -> Unit,
    private val onMapStatus: (String) -> Unit
) {
    @JavascriptInterface
    fun onMapCenterChanged(latitude: Double, longitude: Double, datum: String) {
        // Called on a WebView background thread; validate before use.
        if (latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            (datum == "WGS84" || datum == "GCJ02")
        ) {
            onCenterChanged(latitude, longitude, datum)
        }
    }

    @JavascriptInterface
    fun onTileError(layer: String) {
        if (layer.length <= 32) onTileError(layer)
    }

    @JavascriptInterface
    fun onMapStatus(status: String) {
        if (status.length <= 200) onMapStatus(status)
    }
}

private fun fmt(value: Double): String = String.format(Locale.US, "%.6f", value)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MockLocationScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isRunning by MockLocationState.isRunning.collectAsState()
    val status by MockLocationState.status.collectAsState()

    // Canonical selected point is WGS-84 (what gets injected). The map
    // may display GCJ-02 (Gaode base) or WGS-84 (satellite base);
    // conversions happen at the map boundary.
    var wgsLatitude by remember { mutableStateOf(39.907359) }
    var wgsLongitude by remember { mutableStateOf(116.391263) }
    val gcj = CoordinateTransform.wgs84ToGcj02(wgsLatitude, wgsLongitude)

    var latitudeText by remember { mutableStateOf(fmt(wgsLatitude)) }
    var longitudeText by remember { mutableStateOf(fmt(wgsLongitude)) }

    // Local-only service keys. Defaults come from the git-ignored
    // a git-ignored LocalKeys.kt; user edits persist in
    // SharedPreferences. Keys are never committed to the repository.
    val prefs = remember {
        context.getSharedPreferences("map_keys", android.content.Context.MODE_PRIVATE)
    }
    var jl1MkText by remember {
        mutableStateOf(prefs.getString("jl1_mk", null) ?: LocalKeys.JL1_MK)
    }
    var jl1TkText by remember {
        mutableStateOf(prefs.getString("jl1_tk", null) ?: LocalKeys.JL1_TK)
    }
    var tiandituTkText by remember {
        mutableStateOf(prefs.getString("tianditu_tk", "") ?: "")
    }
    var baseLayer by remember {
        mutableStateOf(
            if (jl1MkText.isNotBlank() && jl1TkText.isNotBlank()) "jl1" else "gaode"
        )
    }
    var labelLayer by remember { mutableStateOf("carto") }
    var showSettings by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var pendingStart by remember { mutableStateOf(false) }

    var searchText by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<Geocoder.Place>>(emptyList()) }
    var searchMessage by remember { mutableStateOf<String?>(null) }

    var webView by remember { mutableStateOf<WebView?>(null) }
    var mapTileError by remember { mutableStateOf<String?>(null) }
    var mapStatus by remember { mutableStateOf<String?>(null) }

    fun displayCoords(): Pair<Double, Double> =
        if (baseLayer == "gaode" || baseLayer == "gaode_sat") {
            val c = CoordinateTransform.wgs84ToGcj02(wgsLatitude, wgsLongitude)
            c.latitude to c.longitude
        } else {
            wgsLatitude to wgsLongitude
        }

    fun jsString(value: String): String = org.json.JSONObject.quote(value)

    fun applyMapConfig(moveToSelection: Boolean = true) {
        mapTileError = null
        val (lat, lng) = displayCoords()
        webView?.evaluateJavascript(
            "window.setKeys && setKeys(${jsString(jl1MkText)}, ${jsString(jl1TkText)}, " +
                "${jsString(tiandituTkText)});" +
                "window.setBaseLayer && setBaseLayer(${jsString(baseLayer)});" +
                "window.setLabelLayer && setLabelLayer(${jsString(labelLayer)});" +
                if (moveToSelection) {
                    "window.setMapCenter && setMapCenter($lat, $lng, 15);"
                } else {
                    ""
                },
            null
        )
    }

    fun moveMapToSelection() {
        val (lat, lng) = displayCoords()
        webView?.evaluateJavascript(
            "window.setMapCenter && setMapCenter($lat, $lng, 16);",
            null
        )
    }

    fun selectFromMap(latitude: Double, longitude: Double, datum: String) {
        val converted = if (datum == "GCJ02") {
            CoordinateTransform.gcj02ToWgs84(latitude, longitude)
        } else {
            CoordinateTransform.LatLng(latitude, longitude)
        }
        wgsLatitude = converted.latitude
        wgsLongitude = converted.longitude
        latitudeText = fmt(converted.latitude)
        longitudeText = fmt(converted.longitude)
    }

    fun selectWgs(latitude: Double, longitude: Double, moveMap: Boolean) {
        wgsLatitude = latitude
        wgsLongitude = longitude
        latitudeText = fmt(latitude)
        longitudeText = fmt(longitude)
        if (moveMap) moveMapToSelection()
    }

    fun startService(latitude: Double, longitude: Double) {
        ContextCompat.startForegroundService(
            context,
            MockLocationService.startIntent(context, latitude, longitude)
        )
    }

    fun tryStart() {
        val latitude = latitudeText.toDoubleOrNull()
        val longitude = longitudeText.toDoubleOrNull()
        when {
            latitude == null || latitude !in -90.0..90.0 ->
                errorText = "纬度无效，请输入 -90 到 90 之间的数字"
            longitude == null || longitude !in -180.0..180.0 ->
                errorText = "经度无效，请输入 -180 到 180 之间的数字"
            else -> {
                errorText = null
                startService(latitude, longitude)
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val locationGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (pendingStart && locationGranted) {
            tryStart()
        } else if (pendingStart) {
            errorText = "需要定位权限才能模拟位置，请在系统设置中授予"
        }
        pendingStart = false
    }

    fun onStartClicked() {
        val hasLocationPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasLocationPermission) {
            tryStart()
        } else {
            pendingStart = true
            val permissions = mutableListOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permissions.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permissionLauncher.launch(permissions.toTypedArray())
        }
    }

    fun onSearchClicked() {
        if (searching || searchText.isBlank()) return
        searching = true
        searchMessage = null
        searchResults = emptyList()
        scope.launch {
            Geocoder.search(searchText)
                .onSuccess { places ->
                    searchResults = places
                    if (places.isEmpty()) {
                        searchMessage = "没有搜到这个地址，换个关键词试试，或直接滑动地图选点"
                    }
                }
                .onFailure {
                    searchMessage = "地址搜索失败（免 key 搜索服务可能暂时不可用），" +
                        "请滑动地图选点或手动输入经纬度"
                }
            searching = false
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("模拟定位") }) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(text = "状态：$status", style = MaterialTheme.typography.bodyLarge)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    label = { Text("搜索地址 / 地名") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearchClicked() }),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { onSearchClicked() },
                    enabled = !searching,
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Text("搜索")
                }
            }
            if (searching) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator()
                    Text("正在搜索…", modifier = Modifier.padding(top = 12.dp))
                }
            }
            searchMessage?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            searchResults.forEach { place ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            // Search results are WGS-84; the map shows GCJ-02.
                            selectWgs(place.latitude, place.longitude, moveMap = true)
                            searchResults = emptyList()
                            searchMessage = null
                        }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(place.name, style = MaterialTheme.typography.bodyLarge)
                        if (place.detail.isNotBlank()) {
                            Text(place.detail, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "jl1" to "吉林一号卫星(WGS)",
                    "gaode" to "高德矢量(GCJ)",
                    "gaode_sat" to "高德卫星(GCJ)"
                ).forEach { (id, label) ->
                    val enabled = when (id) {
                        "jl1" -> jl1MkText.isNotBlank() && jl1TkText.isNotBlank()
                        else -> true
                    }
                    if (baseLayer == id) {
                        Button(
                            onClick = {},
                            enabled = enabled,
                            modifier = Modifier.weight(1f)
                        ) { Text(label) }
                    } else {
                        OutlinedButton(
                            onClick = {
                                baseLayer = id
                                applyMapConfig()
                            },
                            enabled = enabled,
                            modifier = Modifier.weight(1f)
                        ) { Text(label) }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "tianditu" to "天地图影像(WGS,需tk)",
                    "tianditu_vec" to "天地图矢量(WGS,需tk)"
                ).forEach { (id, label) ->
                    val enabled = tiandituTkText.isNotBlank()
                    if (baseLayer == id) {
                        Button(
                            onClick = {},
                            enabled = enabled,
                            modifier = Modifier.weight(1f)
                        ) { Text(label) }
                    } else {
                        OutlinedButton(
                            onClick = {
                                baseLayer = id
                                applyMapConfig()
                            },
                            enabled = enabled,
                            modifier = Modifier.weight(1f)
                        ) { Text(label) }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "carto" to "标注:CARTO",
                    "gaode" to "标注:高德(偏移)",
                    "tianditu" to "标注:天地图",
                    "none" to "无标注"
                ).forEach { (id, label) ->
                    val enabled = id != "tianditu" || tiandituTkText.isNotBlank()
                    if (labelLayer == id) {
                        Button(
                            onClick = {},
                            enabled = enabled,
                            modifier = Modifier.weight(1f)
                        ) { Text(label) }
                    } else {
                        OutlinedButton(
                            onClick = {
                                labelLayer = id
                                applyMapConfig(moveToSelection = false)
                            },
                            enabled = enabled,
                            modifier = Modifier.weight(1f)
                        ) { Text(label) }
                    }
                }
            }
            OutlinedButton(
                onClick = { showSettings = !showSettings },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (showSettings) "收起地图密钥设置" else "地图密钥设置（吉林一号 / 天地图）")
            }
            if (showSettings) {
                OutlinedTextField(
                    value = jl1MkText,
                    onValueChange = { jl1MkText = it },
                    label = { Text("吉林一号 mk") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = jl1TkText,
                    onValueChange = { jl1TkText = it },
                    label = { Text("吉林一号 tk") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tiandituTkText,
                    onValueChange = { tiandituTkText = it },
                    label = { Text("天地图 tk（可选，填了可用天地图影像+注记）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        prefs.edit()
                            .putString("jl1_mk", jl1MkText.trim())
                            .putString("jl1_tk", jl1TkText.trim())
                            .putString("tianditu_tk", tiandituTkText.trim())
                            .apply()
                        jl1MkText = jl1MkText.trim()
                        jl1TkText = jl1TkText.trim()
                        tiandituTkText = tiandituTkText.trim()
                        applyMapConfig()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("保存密钥并刷新地图")
                }
                Text(
                    text = "密钥保存在本机，请求瓦片时会发送给对应地图服务商。卫星影像为 WGS-84 坐标；" +
                        "高德标注为 GCJ-02，叠加在卫星图上会偏移几百米，" +
                        "CARTO 标注与影像对齐但中文注记较少，天地图注记需填 tk。",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Text(
                text = "滑动地图或点击地图选点，红色准星处即为目标位置",
                style = MaterialTheme.typography.bodyMedium
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(380.dp)
            ) {
            AndroidView(
                factory = { ctx ->
                    @SuppressLint("SetJavaScriptEnabled")
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.loadsImagesAutomatically = true
                        settings.blockNetworkImage = false
                        settings.blockNetworkLoads = false
                        settings.cacheMode =
                            android.webkit.WebSettings.LOAD_DEFAULT
                        settings.setSupportZoom(true)
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = false
                        webViewClient = object : WebViewClient() {
                            // Serve bundled assets over a fake https origin
                            // (like WebViewAssetLoader). Loading the page
                            // via file:// left tiles blank on the user's
                            // device; an https origin avoids file-origin
                            // restrictions on remote tile images.
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: android.webkit.WebResourceRequest?
                            ): android.webkit.WebResourceResponse? {
                                val url = request?.url ?: return null
                                if (url.host != "appassets.androidplatform.net") {
                                    return null
                                }
                                val path = url.path?.removePrefix("/assets/")
                                    ?: return null
                                if (path.contains("..")) return null
                                val mime = when {
                                    path.endsWith(".html") -> "text/html"
                                    path.endsWith(".js") ->
                                        "application/javascript"
                                    path.endsWith(".css") -> "text/css"
                                    path.endsWith(".png") -> "image/png"
                                    else -> "application/octet-stream"
                                }
                                return try {
                                    android.webkit.WebResourceResponse(
                                        mime, "utf-8",
                                        ctx.assets.open(path)
                                    )
                                } catch (e: Exception) {
                                    null
                                }
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: android.webkit.WebResourceRequest?
                            ): Boolean {
                                // Only the bundled map page may load in this
                                // WebView (it holds the JS bridge); block
                                // any navigation to remote content.
                                val url = request?.url?.toString() ?: return true
                                return !url.startsWith(
                                    "https://appassets.androidplatform.net/"
                                )
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (url != null && url.startsWith(
                                        "https://appassets.androidplatform.net/"
                                    )
                                ) {
                                    applyMapConfig()
                                }
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: android.webkit.WebResourceRequest?,
                                error: android.webkit.WebResourceError?
                            ) {
                                // Surface resource failures (tiles etc.)
                                // instead of a silent blank map.
                                val host = request?.url?.host ?: return
                                if (host != "appassets.androidplatform.net") {
                                    post {
                                        mapStatus =
                                            "资源加载失败：$host " +
                                            (error?.description ?: "")
                                    }
                                }
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: android.webkit.WebResourceRequest?,
                                response: android.webkit.WebResourceResponse?
                            ) {
                                val host = request?.url?.host ?: return
                                if (host != "appassets.androidplatform.net") {
                                    post {
                                        mapStatus =
                                            "资源 HTTP " +
                                            (response?.statusCode ?: 0) +
                                            "：$host"
                                    }
                                }
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(
                                message: android.webkit.ConsoleMessage?
                            ): Boolean {
                                val text = message?.message() ?: return true
                                if (message.messageLevel() ==
                                    android.webkit.ConsoleMessage.MessageLevel.ERROR
                                ) {
                                    post { mapStatus = "地图脚本错误：$text" }
                                }
                                return true
                            }
                        }
                        addJavascriptInterface(
                            MapBridge(
                                onCenterChanged = { lat, lng, datum ->
                                    // Bridge callbacks arrive off main thread.
                                    post { selectFromMap(lat, lng, datum) }
                                },
                                onTileError = { layer ->
                                    post {
                                        mapTileError =
                                            "地图瓦片加载失败（$layer），请检查网络" +
                                            "或切换底图重试"
                                    }
                                },
                                onMapStatus = { status ->
                                    post { mapStatus = status }
                                }
                            ),
                            "AndroidBridge"
                        )
                        // Keep map gestures (drag / pinch zoom) from being
                        // stolen by the surrounding scrolling column.
                        setOnTouchListener { view, event ->
                            val disallow =
                                event.actionMasked !=
                                    android.view.MotionEvent.ACTION_UP &&
                                    event.actionMasked !=
                                    android.view.MotionEvent.ACTION_CANCEL
                            view.parent?.requestDisallowInterceptTouchEvent(disallow)
                            false
                        }
                        loadUrl(
                            "https://appassets.androidplatform.net/assets/map.html"
                        )
                        webView = this
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            // Crosshair drawn in Compose, centred on the map box, so it
            // always marks the map centre regardless of WebView layout.
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(width = 36.dp, height = 2.dp)
                    .background(Color(0xFFD32F2F))
            )
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(width = 2.dp, height = 36.dp)
                    .background(Color(0xFFD32F2F))
            )
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(8.dp)
                    .background(Color(0xFFD32F2F), CircleShape)
            )
            }
            mapStatus?.let { status ->
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            mapTileError?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
                if (baseLayer != "gaode") {
                    OutlinedButton(
                        onClick = {
                            baseLayer = "gaode"
                            applyMapConfig()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("切换到高德矢量兜底图")
                    }
                }
            }
            Text(
                text = "注入坐标（WGS-84，卫星定位）：${fmt(wgsLatitude)}, ${fmt(wgsLongitude)}\n" +
                    "对应 GCJ-02（高德/国内 App 显示）：${fmt(gcj.latitude)}, ${fmt(gcj.longitude)}\n" +
                    "当前底图坐标系：" +
                    if (baseLayer == "gaode" || baseLayer == "gaode_sat") "GCJ-02" else "WGS-84",
                style = MaterialTheme.typography.bodyMedium
            )

            OutlinedTextField(
                value = latitudeText,
                onValueChange = { latitudeText = it },
                label = { Text("纬度 Latitude（WGS-84）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = longitudeText,
                onValueChange = { longitudeText = it },
                label = { Text("经度 Longitude（WGS-84）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                onClick = {
                    val latitude = latitudeText.toDoubleOrNull()
                    val longitude = longitudeText.toDoubleOrNull()
                    if (latitude != null && longitude != null &&
                        latitude in -90.0..90.0 && longitude in -180.0..180.0
                    ) {
                        errorText = null
                        selectWgs(latitude, longitude, moveMap = true)
                    } else {
                        errorText = "经纬度无效，无法在地图上定位"
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("在地图上显示手动输入的经纬度")
            }
            errorText?.let { error ->
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { onStartClicked() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isRunning) "更新位置" else "开始模拟")
                }
                OutlinedButton(
                    onClick = {
                        context.startService(MockLocationService.stopIntent(context))
                    },
                    enabled = isRunning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("停止")
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            OutlinedButton(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("打开开发者选项")
            }
            Text(
                text = "使用前请先在「开发者选项」中把本应用选为「模拟位置应用」。" +
                    "高德兜底底图为免 key 瓦片（GCJ-02），可能随时失效；" +
                    "地址搜索使用免 key 公共服务，可能不稳定。部分 App 会检测模拟定位，" +
                    "无法保证全部生效。本应用仅供开发测试使用。",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
