package com.tomyang.mocklocation

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    // Callback names must differ from the @JavascriptInterface method
    // names below: with identical names, onMapStatus(status) inside
    // the method resolved to the method itself (infinite recursion ->
    // StackOverflowError thrown into JS, aborting layer switching and
    // leaving the initial fallback base layer on screen).
    private val centerChangedCallback: (Double, Double, String) -> Unit,
    private val tileErrorCallback: (String) -> Unit,
    private val mapStatusCallback: (String) -> Unit
) {
    @JavascriptInterface
    fun onMapCenterChanged(latitude: Double, longitude: Double, datum: String) {
        // Called on a WebView background thread; validate before use.
        if (latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            (datum == "WGS84" || datum == "GCJ02")
        ) {
            centerChangedCallback(latitude, longitude, datum)
        }
    }

    @JavascriptInterface
    fun onTileError(layer: String) {
        if (layer.length <= 32) tileErrorCallback(layer)
    }

    @JavascriptInterface
    fun onMapStatus(status: String) {
        if (status.length <= 200) mapStatusCallback(status)
    }
}

private fun fmt(value: Double): String = String.format(Locale.US, "%.6f", value)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MockLocationScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isRunning by MockLocationState.isRunning.collectAsState()
    val status by MockLocationState.status.collectAsState()
    val injected by MockLocationState.injected.collectAsState()
    val diagnostics by MockLocationState.diagnostics.collectAsState()

    // Local-only service keys. Defaults come from the git-ignored
    // LocalKeys.kt; user edits persist in SharedPreferences. Keys are
    // never committed to the repository.
    val prefs = remember {
        context.getSharedPreferences(
            MockLocationService.PREFS_NAME, android.content.Context.MODE_PRIVATE
        )
    }

    // Canonical selected point is WGS-84 (what gets injected). The map
    // may display GCJ-02 (Gaode base) or WGS-84 (satellite base);
    // conversions happen at the map boundary. The selection is
    // persisted and saveable so rotation / activity recreation does
    // not reset it to the Beijing default.
    var wgsLatitude by rememberSaveable {
        mutableStateOf(
            prefs.getString(MockLocationService.KEY_SELECTED_LATITUDE, null)
                ?.toDoubleOrNull() ?: 39.907359
        )
    }
    var wgsLongitude by rememberSaveable {
        mutableStateOf(
            prefs.getString(MockLocationService.KEY_SELECTED_LONGITUDE, null)
                ?.toDoubleOrNull() ?: 116.391263
        )
    }
    val gcj = CoordinateTransform.wgs84ToGcj02(wgsLatitude, wgsLongitude)

    var latitudeText by rememberSaveable { mutableStateOf(fmt(wgsLatitude)) }
    var longitudeText by rememberSaveable { mutableStateOf(fmt(wgsLongitude)) }
    // Edition keys/layers: personal edition has the owner's built-in
    // keys (git-ignored LocalKeys.kt, personal source set); the public
    // edition has no built-in keys, defaults to OSM/CARTO layers, and
    // lets users fill in their own Tianditu tk / JL1 mk+tk in settings
    // (local SharedPreferences only). See Edition.kt in each flavor
    // source set. Key override slots: personal = [Tianditu override,
    // Gaode key, -, -]; public = [Tianditu browser tk, Tianditu
    // server tk, JL1 mk, JL1 tk]. Field state vs saved state are kept
    // apart so typing in settings does not change layers/search until
    // the user taps save.
    val initialKeyOverrides = remember { Edition.readKeyOverrides(prefs) }
    var keyOverride1 by remember { mutableStateOf(initialKeyOverrides.getOrElse(0) { "" }) }
    var keyOverride2 by remember { mutableStateOf(initialKeyOverrides.getOrElse(1) { "" }) }
    var keyOverride3 by remember { mutableStateOf(initialKeyOverrides.getOrElse(2) { "" }) }
    var keyOverride4 by remember { mutableStateOf(initialKeyOverrides.getOrElse(3) { "" }) }
    var savedKeyOverride1 by remember { mutableStateOf(initialKeyOverrides.getOrElse(0) { "" }) }
    var savedKeyOverride2 by remember { mutableStateOf(initialKeyOverrides.getOrElse(1) { "" }) }
    var savedKeyOverride3 by remember { mutableStateOf(initialKeyOverrides.getOrElse(2) { "" }) }
    var savedKeyOverride4 by remember { mutableStateOf(initialKeyOverrides.getOrElse(3) { "" }) }
    // Effective map keys [JL1 mk, JL1 tk, Tianditu tile tk, backup tk]
    // from the saved settings slots: JL1 is built-in (personal) or
    // user-filled (public); the Tianditu tile tk is the personal
    // override/built-in, or in public the browser-end tk borrowing
    // the server-end tk if only that is set; the backup tk is the
    // personal built-in backup, or in public the server-end tk for
    // tile retry. A function (not vals) so applyMapConfig right after
    // saving settings sees the new keys, not this composition's.
    fun deriveMapKeys(): List<String> {
        val jl1Mk = Edition.mapKey1.ifBlank { savedKeyOverride3 }
        val jl1Tk = Edition.mapKey2.ifBlank { savedKeyOverride4 }
        val tiandituTk = if (Edition.PUBLIC) {
            savedKeyOverride1.ifBlank { savedKeyOverride2 }
        } else {
            savedKeyOverride1.ifBlank { Edition.mapKey3 }
        }
        val backupTk = Edition.mapKey4.ifBlank {
            if (Edition.PUBLIC) savedKeyOverride2 else ""
        }
        return listOf(jl1Mk, jl1Tk, tiandituTk, backupTk)
    }
    val mapKeys = deriveMapKeys()
    val mapKey3 = mapKeys[2]
    val hasTiandituKey = mapKey3.isNotBlank()
    val hasJl1Key = mapKeys[0].isNotBlank() && mapKeys[1].isNotBlank()
    var baseLayer by remember {
        mutableStateOf(Edition.initialBaseLayer(prefs))
    }
    var labelEnabled by remember {
        mutableStateOf(Edition.initialLabelEnabled(prefs))
    }
    var labelSource by remember {
        mutableStateOf(Edition.initialLabelSource(prefs))
    }
    fun effectiveLabelLayer(): String = if (labelEnabled) labelSource else "none"
    fun saveLayerPrefs() {
        Edition.saveLayerPrefs(prefs, baseLayer, labelEnabled, labelSource)
    }
    var showSettings by remember { mutableStateOf(false) }
    var showLayers by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var pendingStart by remember { mutableStateOf(false) }

    var searchText by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<Geocoder.Place>>(emptyList()) }
    var searchMessage by remember { mutableStateOf<String?>(null) }

    var webView by remember { mutableStateOf<WebView?>(null) }
    // Centre callbacks are ignored until the first applyMapConfig has
    // set keys/layers/initial centre (see markReady in map.html).
    var mapReady by remember { mutableStateOf(false) }
    var firstMapConfig by remember { mutableStateOf(true) }
    var autoUpdateJob by remember { mutableStateOf<Job?>(null) }
    var mapTileError by remember { mutableStateOf<String?>(null) }
    var mapStatus by remember { mutableStateOf<String?>(null) }

    fun displayCoords(): Pair<Double, Double> =
        if (baseLayer in Edition.gcjBaseLayers) {
            val c = CoordinateTransform.wgs84ToGcj02(wgsLatitude, wgsLongitude)
            c.latitude to c.longitude
        } else {
            wgsLatitude to wgsLongitude
        }

    fun jsString(value: String): String = org.json.JSONObject.quote(value)

    fun applyMapConfig(moveToSelection: Boolean = true) {
        mapTileError = null
        val (lat, lng) = displayCoords()
        // First config zooms to the selection; later layer switches
        // pass zoom 0 = keep the user's current zoom.
        val zoom = if (firstMapConfig) 15 else 0
        firstMapConfig = false
        val keys = deriveMapKeys()
        webView?.evaluateJavascript(
            "window.setKeys && setKeys(${jsString(keys[0])}, ${jsString(keys[1])}, " +
                "${jsString(keys[2])}, ${jsString(keys[3])});" +
                "window.setBaseLayer && setBaseLayer(${jsString(baseLayer)});" +
                "window.setLabelLayer && setLabelLayer(${jsString(effectiveLabelLayer())});" +
                (if (moveToSelection) {
                    "window.setMapCenter && setMapCenter($lat, $lng, $zoom);"
                } else {
                    ""
                }) +
                "window.markReady && markReady();",
            null
        )
        mapReady = true
    }

    fun moveMapToSelection() {
        val (lat, lng) = displayCoords()
        webView?.evaluateJavascript(
            "window.setMapCenter && setMapCenter($lat, $lng, 16);",
            null
        )
    }

    fun persistSelection() {
        prefs.edit()
            .putString(MockLocationService.KEY_SELECTED_LATITUDE, wgsLatitude.toString())
            .putString(MockLocationService.KEY_SELECTED_LONGITUDE, wgsLongitude.toString())
            .apply()
    }

    fun startService(latitude: Double, longitude: Double) {
        try {
            ContextCompat.startForegroundService(
                context,
                MockLocationService.startIntent(context, latitude, longitude)
            )
        } catch (e: Exception) {
            // e.g. ForegroundServiceStartNotAllowedException or a
            // permission revoked after the UI check.
            errorText = "启动失败：${e.message ?: e.javaClass.simpleName}"
        }
    }

    /**
     * While running, a changed selection is pushed automatically
     * (debounced) so the injected point never silently lags the
     * crosshair. No-op when the selection matches what is injected
     * (e.g. the centre callback after a layer switch).
     */
    fun scheduleAutoUpdate() {
        // Cancel any pending update FIRST: an early return below must
        // not leave a stale job that later injects an old selection
        // over a newer one.
        autoUpdateJob?.cancel()
        autoUpdateJob = null
        if (!MockLocationState.isRunning.value) return
        val current = MockLocationState.injected.value
        if (current != null &&
            kotlin.math.abs(current.first - wgsLatitude) < 1e-7 &&
            kotlin.math.abs(current.second - wgsLongitude) < 1e-7
        ) {
            return
        }
        autoUpdateJob = scope.launch {
            delay(600)
            // Re-read the latest selection at execution time and skip
            // if it already matches what is injected.
            if (!MockLocationState.isRunning.value) return@launch
            val injectedNow = MockLocationState.injected.value
            if (injectedNow != null &&
                kotlin.math.abs(injectedNow.first - wgsLatitude) < 1e-7 &&
                kotlin.math.abs(injectedNow.second - wgsLongitude) < 1e-7
            ) {
                return@launch
            }
            startService(wgsLatitude, wgsLongitude)
        }
    }

    fun selectFromMap(latitude: Double, longitude: Double, datum: String) {
        if (!mapReady) return
        val converted = if (datum == "GCJ02") {
            CoordinateTransform.gcj02ToWgs84(latitude, longitude)
        } else {
            CoordinateTransform.LatLng(latitude, longitude)
        }
        wgsLatitude = converted.latitude
        wgsLongitude = converted.longitude
        latitudeText = fmt(converted.latitude)
        longitudeText = fmt(converted.longitude)
        persistSelection()
        scheduleAutoUpdate()
    }

    fun selectWgs(latitude: Double, longitude: Double, moveMap: Boolean) {
        wgsLatitude = latitude
        wgsLongitude = longitude
        latitudeText = fmt(latitude)
        longitudeText = fmt(longitude)
        persistSelection()
        if (moveMap) moveMapToSelection()
        scheduleAutoUpdate()
    }

    fun tryStart() {
        // The map selection is authoritative. Manual text that has not
        // been applied to the map must not be injected silently.
        val textLat = latitudeText.toDoubleOrNull()
        val textLng = longitudeText.toDoubleOrNull()
        val textDiffers = textLat == null || textLng == null ||
            kotlin.math.abs(textLat - wgsLatitude) > 2e-6 ||
            kotlin.math.abs(textLng - wgsLongitude) > 2e-6
        if (textDiffers) {
            errorText = "手动经纬度尚未应用到地图，请先在设置中点「在地图上显示」，" +
                "或滑动地图选点后再开始"
            return
        }
        errorText = null
        startService(wgsLatitude, wgsLongitude)
    }

    // Notification permission is requested independently and never
    // blocks starting: without it the service still runs, only the
    // notification (with its stop button) is hidden.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* result only affects notification visibility */ }

    fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val locationGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (pendingStart && locationGranted) {
            requestNotificationPermissionIfNeeded()
            tryStart()
        } else if (pendingStart) {
            errorText = "需要定位权限才能模拟位置，请在系统设置中授予"
        }
        pendingStart = false
    }

    fun onStartClicked() {
        val locationManager =
            context.getSystemService(android.content.Context.LOCATION_SERVICE)
                as? LocationManager
        if (locationManager != null &&
            !LocationManagerCompat.isLocationEnabled(locationManager)
        ) {
            errorText = "系统定位总开关已关闭，请先打开定位再开始模拟"
            return
        }
        // Coarse location already satisfies the location foreground
        // service; do not re-request fine on every start.
        val hasLocationPermission = listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ).any {
            ContextCompat.checkSelfPermission(context, it) ==
                PackageManager.PERMISSION_GRANTED
        }
        if (hasLocationPermission) {
            requestNotificationPermissionIfNeeded()
            tryStart()
        } else {
            pendingStart = true
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    fun onSearchClicked() {
        if (searching || searchText.isBlank()) return
        searching = true
        searchMessage = null
        searchResults = emptyList()
        scope.launch {
            Geocoder.search(
                                searchText, wgsLatitude, wgsLongitude,
                                // Key-based extra sources with the
                                // saved settings keys (personal:
                                // Tianditu/Gaode; public: user-filled
                                // Tianditu tk, empty = key-less only).
                                savedKeyOverride1.trim(),
                                savedKeyOverride2.trim(),
                                mapKey3.trim()
                            )
                .onSuccess { places ->
                    searchResults = places
                    if (places.isEmpty()) {
                        searchMessage = "没有搜到这个地址，试试加上城市名（如「成都 春熙路」），或直接滑动地图选点"
                    }
                }
                .onFailure {
                    searchMessage = "地址搜索失败（免 key 搜索服务可能暂时不可用），" +
                        "请滑动地图选点或手动输入经纬度"
                }
            searching = false
        }
    }

    BackHandler(enabled = showLayers || showSettings) {
        showLayers = false
        showSettings = false
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-screen map base layer.
        AndroidView(
            factory = { ctx ->
                @SuppressLint("SetJavaScriptEnabled")
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.userAgentString =
                        "MockLocationApp/1.7 (development testing; " +
                        "github.com/tomyang786777477-alt/android-mock-location)"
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
                            centerChangedCallback = { lat, lng, datum ->
                                // Bridge callbacks arrive off main thread.
                                post { selectFromMap(lat, lng, datum) }
                            },
                            tileErrorCallback = { layer ->
                                post {
                                    val friendly =
                                        Edition.layerNames[layer] ?: layer
                                    mapTileError =
                                        "地图瓦片加载失败（$friendly），请检查网络，" +
                                        "或在图层面板切换底图/标注重试"
                                }
                            },
                            mapStatusCallback = { status ->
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
        // Crosshair centred on the whole screen = map centre.
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(width = 40.dp, height = 2.dp)
                .background(Color(0xFFD32F2F))
        )
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(width = 2.dp, height = 40.dp)
                .background(Color(0xFFD32F2F))
        )
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(10.dp)
                .background(Color.White, CircleShape)
        )
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(6.dp)
                .background(Color(0xFFD32F2F), CircleShape)
        )

        // Floating search bar + results.
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                shadowElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        placeholder = { Text("搜索地址 / 地名") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearchClicked() }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    if (searching) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp))
                    }
                    Button(
                        onClick = { onSearchClicked() },
                        enabled = !searching,
                        shape = RoundedCornerShape(20.dp)
                    ) { Text("搜索") }
                }
            }
            searchMessage?.let { message ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    shadowElevation = 4.dp,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            if (searchResults.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    shadowElevation = 6.dp,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 300.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        searchResults.forEach { place ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectWgs(place.latitude, place.longitude, moveMap = true)
                                        searchResults = emptyList()
                                        searchMessage = null
                                    }
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                Text(place.name, style = MaterialTheme.typography.bodyLarge)
                                if (place.detail.isNotBlank()) {
                                    Text(
                                        place.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Layer / settings entry buttons on the right edge.
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SmallFloatingActionButton(
                onClick = { showLayers = !showLayers; showSettings = false },
                shape = RoundedCornerShape(14.dp)
            ) { Text("图层") }
            SmallFloatingActionButton(
                onClick = { showSettings = !showSettings; showLayers = false },
                shape = RoundedCornerShape(14.dp)
            ) { Text("设置") }
        }

        // Tap-outside scrim closes whichever panel is open.
        if (showLayers || showSettings) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        showLayers = false
                        showSettings = false
                    }
            )
        }

        // Layer panel.
        if (showLayers) {
            Card(
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 190.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* consume: taps on panel don't close it */ }
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "图层",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showLayers = false }) {
                            Text("关闭 ✕")
                        }
                    }
                    Text("底图", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Edition.baseLayers(hasTiandituKey, hasJl1Key).forEach { (id, label) ->
                            FilterChip(
                                selected = baseLayer == id,
                                enabled = Edition.baseLayerEnabled(id, hasTiandituKey, hasJl1Key),
                                onClick = {
                                    baseLayer = id
                                    saveLayerPrefs()
                                    applyMapConfig()
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "标注",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(if (labelEnabled) "开" else "关")
                        Switch(
                            checked = labelEnabled,
                            onCheckedChange = { enabled ->
                                labelEnabled = enabled
                                saveLayerPrefs()
                                applyMapConfig(moveToSelection = false)
                            }
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Edition.labelLayers(hasTiandituKey).forEach { (id, label) ->
                            FilterChip(
                                selected = labelEnabled && labelSource == id,
                                enabled = Edition.labelLayerEnabled(id, hasTiandituKey),
                                onClick = {
                                    labelSource = id
                                    labelEnabled = true
                                    saveLayerPrefs()
                                    applyMapConfig(moveToSelection = false)
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    Text(
                        Edition.layerNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Settings panel: manual coords, optional keys, developer options.
        if (showSettings) {
            Card(
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* consume: taps on panel don't close it */ }
            ) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 560.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "设置",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showSettings = false }) {
                            Text("关闭 ✕")
                        }
                    }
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
                                showSettings = false
                            } else {
                                errorText = "经纬度无效，无法在地图上定位"
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("在地图上显示手动输入的经纬度") }
                    EditionKeySettings(
                        prefs = prefs,
                        keyOverride1 = keyOverride1,
                        onKeyOverride1Change = { keyOverride1 = it },
                        keyOverride2 = keyOverride2,
                        onKeyOverride2Change = { keyOverride2 = it },
                        keyOverride3 = keyOverride3,
                        onKeyOverride3Change = { keyOverride3 = it },
                        keyOverride4 = keyOverride4,
                        onKeyOverride4Change = { keyOverride4 = it },
                        onSaved = {
                            savedKeyOverride1 = keyOverride1.trim()
                            savedKeyOverride2 = keyOverride2.trim()
                            savedKeyOverride3 = keyOverride3.trim()
                            savedKeyOverride4 = keyOverride4.trim()
                            // If a key was cleared, its layer may no
                            // longer exist: fall back instead of
                            // leaving a key-less Tianditu/JL1 layer
                            // selected.
                            val nowTianditu = savedKeyOverride1.isNotBlank() ||
                                savedKeyOverride2.isNotBlank() ||
                                Edition.mapKey3.isNotBlank()
                            val nowJl1 = (Edition.mapKey1.isNotBlank() ||
                                savedKeyOverride3.isNotBlank()) &&
                                (Edition.mapKey2.isNotBlank() ||
                                    savedKeyOverride4.isNotBlank())
                            if (Edition.baseLayers(nowTianditu, nowJl1)
                                    .none { it.first == baseLayer }
                            ) {
                                baseLayer = Edition.fallbackBaseLayer
                            }
                            if (Edition.labelLayers(nowTianditu)
                                    .none { it.first == labelSource }
                            ) {
                                labelSource =
                                    Edition.labelLayers(nowTianditu).first().first
                            }
                            saveLayerPrefs()
                            applyMapConfig()
                        }
                    )
                    OutlinedButton(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("打开开发者选项") }
                    Text(
                        "使用前请先在「开发者选项」中把本应用选为「模拟位置应用」。" +
                            "小米/HyperOS 还建议：设置→应用设置→本应用→省电策略选「无限制」、" +
                            "打开「自启动」，并在最近任务中锁定本应用，避免后台被杀导致推送中断。" +
                            Edition.settingsNote +
                            "部分 App 使用自有定位 SDK" +
                            "（Wi-Fi/基站/IP 网络定位）或检测模拟定位，无法保证全部生效；" +
                            "底部「自检」回读与注入一致且 mock=是，说明系统注入正常。" +
                            "目标 App 跳回真实位置时可对照尝试：关闭系统定位服务中的" +
                            "「Wi-Fi 扫描」与「蓝牙扫描」、关 Wi-Fi 或开飞行模式（再单独开 Wi-Fi）、" +
                            "先设好位置再用小窗/分屏打开目标 App 且不要划掉其后台（热启动更稳）。" +
                            "本应用仅供开发测试使用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = { showSettings = false },
                        modifier = Modifier.align(Alignment.End)
                    ) { Text("关闭") }
                }
            }
        }

        // Bottom card: status, selected point, start/stop.
        Card(
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(
                                if (isRunning) Color(0xFF2E7D32) else Color(0xFF9E9E9E),
                                CircleShape
                            )
                    )
                    Text(
                        text = status,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (baseLayer in Edition.gcjBaseLayers)
                            "GCJ-02" else "WGS-84",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "选点 ${fmt(wgsLatitude)}, ${fmt(wgsLongitude)}" +
                        "（GCJ-02 ${fmt(gcj.latitude)}, ${fmt(gcj.longitude)}）",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (isRunning) {
                    val current = injected
                    Text(
                        text = if (current == null) {
                            "已注入：—"
                        } else if (
                            kotlin.math.abs(current.first - wgsLatitude) > 1e-7 ||
                            kotlin.math.abs(current.second - wgsLongitude) > 1e-7
                        ) {
                            "已注入 ${fmt(current.first)}, ${fmt(current.second)}" +
                                "（选点已变更，正在自动更新…）"
                        } else {
                            "已注入 ${fmt(current.first)}, ${fmt(current.second)}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                diagnostics?.let { diag ->
                    Text(
                        diag,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                mapStatus?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                mapTileError?.let { message ->
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (baseLayer != Edition.fallbackBaseLayer) {
                        OutlinedButton(
                            onClick = {
                                baseLayer = Edition.fallbackBaseLayer
                                saveLayerPrefs()
                                applyMapConfig()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(Edition.fallbackLabel) }
                    }
                }
                errorText?.let { error ->
                    Text(
                        error,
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
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                    ) {
                        Text(
                            if (isRunning) "更新位置" else "开始模拟",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            autoUpdateJob?.cancel()
                            try {
                                context.startService(
                                    MockLocationService.stopIntent(context)
                                )
                            } catch (e: Exception) {
                                errorText =
                                    "停止失败：${e.message ?: e.javaClass.simpleName}"
                            }
                        },
                        enabled = isRunning,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                    ) {
                        Text("停止", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}
