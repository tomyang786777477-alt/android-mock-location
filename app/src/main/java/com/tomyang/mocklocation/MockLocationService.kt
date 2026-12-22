package com.tomyang.mocklocation

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.location.LocationManagerCompat
import kotlin.math.cos
import kotlin.random.Random

/**
 * Foreground service that registers test providers (GPS, NETWORK, on
 * API 31+ FUSED, plus any vendor-specific system providers) and pushes
 * the user-selected coordinates at 4 Hz.
 *
 * v1.7 follows current no-root practice: higher push rate so fused
 * location treats the mock fix as freshest, `satellites`/`meanCn0`/
 * `maxCn0` extras (some location SDKs discard GPS fixes without a
 * satellite count), and small natural variation in accuracy/altitude/
 * speed/bearing. Coordinates themselves stay on the selected point
 * (sub-metre jitter only). This is all public test-provider API: the
 * mock flag stays visible to other apps, and apps using their own
 * Wi-Fi/cell/IP network positioning can still override the result.
 *
 * Only works when the user has selected this app as the mock location
 * app in Developer options; otherwise [LocationManager.addTestProvider]
 * throws [SecurityException], surfaced to the UI as a status message.
 */
class MockLocationService : Service() {

    private lateinit var locationManager: LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private var latitude: Double = 0.0
    private var longitude: Double = 0.0
    private val registeredProviders = mutableListOf<String>()

    /**
     * True once a terminal status (failure reason or explicit stop) has
     * been published. Cleanup in [onDestroy] must never overwrite it:
     * in v1.5 a startup failure message was immediately replaced by
     * "已停止" from onDestroy, so the user never saw why it failed.
     */
    private var terminalStatusPublished = false

    /** Consecutive pushes where every main provider failed. */
    private var consecutivePushFailures = 0

    /** Total pushes attempted since start; shown in the self-check. */
    private var pushCount = 0

    /** Last time diagnostics were published (throttled to ~1 Hz). */
    private var lastDiagnosticsAtMs = 0L

    /** Per-provider bookkeeping for the self-check. */
    private val registrationErrors = mutableMapOf<String, String>()
    private val lastPushErrors = mutableMapOf<String, String>()
    private val lastPushOkElapsedMs = mutableMapOf<String, Long>()

    // Naturalisation state: slow random walks, reset on each start.
    private var satellites = 18
    private var meanCn0 = 33.0
    private var accuracyMeters = 5f
    private var altitudeMeters = 500.0
    private var bearingDegrees = 0f
    private var jitterLatDeg = 0.0
    private var jitterLngDeg = 0.0

    private val pushRunnable = object : Runnable {
        override fun run() {
            val mainOk = pushLocation()
            if (mainOk == 0) {
                consecutivePushFailures++
                publishDiagnostics(force = true)
                if (consecutivePushFailures < MAX_PUSH_FAILURES) {
                    MockLocationState.update(
                        running = true,
                        message = "位置推送失败（$consecutivePushFailures/$MAX_PUSH_FAILURES），" +
                            "请检查开发者选项中是否仍选本应用为「模拟位置应用」",
                        injectedLatitude = latitude,
                        injectedLongitude = longitude
                    )
                }
                if (consecutivePushFailures >= MAX_PUSH_FAILURES) {
                    // e.g. user turned off Developer options or picked a
                    // different mock location app while running: stop
                    // instead of falsely reporting "正在模拟".
                    failAndStop(
                        "模拟已中断：位置推送连续失败，请检查开发者选项中" +
                            "是否仍选本应用为「模拟位置应用」"
                    )
                    return
                }
            } else {
                if (consecutivePushFailures > 0) {
                    MockLocationState.update(
                        running = true,
                        message = "正在模拟位置：$latitude, $longitude",
                        injectedLatitude = latitude,
                        injectedLongitude = longitude
                    )
                }
                consecutivePushFailures = 0
                publishDiagnostics()
            }
            handler.postDelayed(this, PUSH_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                // In case this stop arrived via startForegroundService
                // on a not-yet-running service, go foreground first so
                // the startForeground deadline is satisfied.
                try {
                    startForegroundWithNotification()
                } catch (_: Exception) {
                }
                cleanupProviders()
                terminalStatusPublished = true
                MockLocationState.updateDiagnostics(null)
                MockLocationState.update(running = false, message = "已停止")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val lat = intent.getDoubleExtra(EXTRA_LATITUDE, Double.NaN)
                val lng = intent.getDoubleExtra(EXTRA_LONGITUDE, Double.NaN)
                if (lat.isFinite() && lng.isFinite()) {
                    latitude = lat
                    longitude = lng
                }
                terminalStatusPublished = false
                // Go foreground FIRST: this service is started with
                // startForegroundService, so every exit path (including
                // validation failures below) must have called
                // startForeground, otherwise the system may kill the
                // process with ForegroundServiceDidNotStartInTimeException.
                try {
                    startForegroundWithNotification()
                } catch (e: Exception) {
                    // Permission revoked after the UI check, background
                    // start restrictions, etc.
                    terminalStatusPublished = true
                    MockLocationState.update(
                        running = false,
                        message = "启动失败：无法启动前台服务" +
                            "（${e.message ?: e.javaClass.simpleName}）"
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!lat.isFinite() || !lng.isFinite() ||
                    lat !in -90.0..90.0 || lng !in -180.0..180.0
                ) {
                    failAndStop("启动失败：坐标无效")
                    return START_NOT_STICKY
                }
                if (!LocationManagerCompat.isLocationEnabled(locationManager)) {
                    failAndStop("启动失败：系统定位总开关已关闭，请先打开定位再重试")
                    return START_NOT_STICKY
                }
                startMocking()
            }
            else -> {
                // Unknown action or system restart with null intent:
                // never inject default coordinates. Still go foreground
                // briefly in case we were started as a foreground
                // service, then stop cleanly.
                try {
                    startForegroundWithNotification()
                } catch (_: Exception) {
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cleanupProviders()
        if (!terminalStatusPublished) {
            // Service ended without an explicit stop/failure (e.g.
            // killed by the system): reflect that instead of leaving a
            // stale "正在模拟" in the UI. A published failure reason or
            // "已停止" is left untouched.
            MockLocationState.update(running = false, message = "已停止")
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startMocking() {
        cleanupProviders()
        consecutivePushFailures = 0
        pushCount = 0
        registrationErrors.clear()
        lastPushErrors.clear()
        lastPushOkElapsedMs.clear()
        resetNaturalisation()
        try {
            for (provider in providers()) {
                try {
                    registerProvider(provider)
                } catch (e: Exception) {
                    if (provider in mainProviders()) {
                        throw e
                    }
                    // FUSED and vendor providers are best-effort: some
                    // devices reject a test provider under those names.
                    // Roll back a half-registration and degrade to the
                    // main providers, recording why for the self-check.
                    registrationErrors[provider] =
                        "${e.javaClass.simpleName}: ${e.message ?: ""}".trim()
                    if (provider in registeredProviders) {
                        try {
                            locationManager.removeTestProvider(provider)
                            registeredProviders.remove(provider)
                        } catch (_: Exception) {
                            // Keep the record so cleanup retries removal.
                        }
                    }
                }
            }
        } catch (e: SecurityException) {
            failAndStop("启动失败：请先在开发者选项中把本应用选为「模拟位置应用」")
            return
        } catch (e: Exception) {
            failAndStop("启动失败：${e.message ?: e.javaClass.simpleName}")
            return
        }
        if (pushLocation() == 0) {
            publishDiagnostics(force = true)
            failAndStop(
                "启动失败：位置推送失败（${lastPushErrors.values.firstOrNull() ?: "未知错误"}），" +
                    "请确认开发者选项中已选本应用为「模拟位置应用」"
            )
            return
        }
        publishDiagnostics(force = true)
        handler.removeCallbacks(pushRunnable)
        handler.postDelayed(pushRunnable, PUSH_INTERVAL_MS)
        persistInjected()
        MockLocationState.update(
            running = true,
            message = "正在模拟位置：$latitude, $longitude" +
                if (lastPushErrors.isEmpty()) "" else "（部分定位源推送失败）",
            injectedLatitude = latitude,
            injectedLongitude = longitude
        )
    }

    /** Publish a failure reason, clean up, and stop. Never overwritten later. */
    private fun failAndStop(message: String) {
        cleanupProviders()
        terminalStatusPublished = true
        MockLocationState.update(running = false, message = message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @Suppress("DEPRECATION")
    private fun registerProvider(provider: String) {
        // Remove a stale registration first so re-starting with new
        // coordinates does not fail with "provider already exists".
        try {
            locationManager.removeTestProvider(provider)
        } catch (_: Exception) {
            // Not registered yet; ignore.
        }
        locationManager.addTestProvider(
            provider,
            false, // requiresNetwork
            false, // requiresSatellite
            false, // requiresCell
            false, // hasMonetaryCost
            true,  // supportsAltitude
            true,  // supportsSpeed
            true,  // supportsBearing
            Criteria.POWER_LOW,
            Criteria.ACCURACY_FINE
        )
        // Record immediately: if enabling throws, cleanup must still
        // remove this provider instead of leaving it registered.
        // Guard against duplicates when an earlier cleanup failed and
        // left a stale entry for the same provider.
        if (provider !in registeredProviders) {
            registeredProviders.add(provider)
        }
        locationManager.setTestProviderEnabled(provider, true)
    }

    private fun resetNaturalisation() {
        satellites = Random.nextInt(14, 23)
        meanCn0 = Random.nextDouble(30.0, 37.0)
        accuracyMeters = Random.nextFloat() * 3f + 4f
        altitudeMeters = 500.0 + Random.nextDouble(-20.0, 20.0)
        bearingDegrees = Random.nextFloat() * 360f
        jitterLatDeg = 0.0
        jitterLngDeg = 0.0
    }

    /** Advance the slow random walks once per push tick. */
    private fun stepNaturalisation() {
        satellites = (satellites + Random.nextInt(-1, 2)).coerceIn(12, 24)
        meanCn0 = (meanCn0 + Random.nextDouble(-0.4, 0.4)).coerceIn(28.0, 38.0)
        accuracyMeters =
            (accuracyMeters + (Random.nextFloat() - 0.5f) * 0.6f).coerceIn(3f, 8f)
        altitudeMeters =
            (altitudeMeters + Random.nextDouble(-0.3, 0.3)).coerceIn(450.0, 550.0)
        bearingDegrees = (bearingDegrees + (Random.nextFloat() - 0.5f) * 2f + 360f) % 360f
        // Sub-metre coordinate jitter (~±0.3 m) so consecutive fixes are
        // not bit-identical, without moving the selected point.
        val maxJitterDeg = 3e-6
        jitterLatDeg = (jitterLatDeg + Random.nextDouble(-1e-6, 1e-6))
            .coerceIn(-maxJitterDeg, maxJitterDeg)
        val lngScale = cos(Math.toRadians(latitude)).coerceAtLeast(0.2)
        jitterLngDeg = (jitterLngDeg + Random.nextDouble(-1e-6, 1e-6) / lngScale)
            .coerceIn(-maxJitterDeg / lngScale, maxJitterDeg / lngScale)
    }

    /**
     * Push to every registered provider; returns how many of the MAIN
     * providers (GPS/NETWORK) succeeded. Vendor/FUSED failures are
     * recorded for the self-check but never fail the session.
     */
    private fun pushLocation(): Int {
        pushCount++
        stepNaturalisation()
        val nowMs = System.currentTimeMillis()
        val nowElapsedNs = SystemClock.elapsedRealtimeNanos()
        var mainSucceeded = 0
        for (provider in registeredProviders) {
            val location = Location(provider).apply {
                latitude = this@MockLocationService.latitude + jitterLatDeg
                longitude = this@MockLocationService.longitude + jitterLngDeg
                altitude = altitudeMeters
                accuracy = accuracyMeters
                verticalAccuracyMeters = 8f
                // Near-stationary: tiny non-zero speed with matching
                // accuracy, slowly drifting bearing.
                speed = Random.nextFloat() * 0.3f
                speedAccuracyMetersPerSecond = 0.5f
                bearing = bearingDegrees
                bearingAccuracyDegrees = 15f
                time = nowMs
                elapsedRealtimeNanos = nowElapsedNs
                extras = Bundle().apply {
                    putInt("satellites", satellites)
                    putDouble("meanCn0", meanCn0)
                    putDouble("maxCn0", meanCn0 + Random.nextDouble(8.0, 14.0))
                }
            }
            try {
                locationManager.setTestProviderLocation(provider, location)
                if (provider in mainProviders()) mainSucceeded++
                lastPushErrors.remove(provider)
                lastPushOkElapsedMs[provider] = SystemClock.elapsedRealtime()
            } catch (e: Exception) {
                // Counted by the caller for main providers; the error
                // itself is shown in the self-check, never dropped.
                lastPushErrors[provider] =
                    "${e.javaClass.simpleName}: ${e.message ?: ""}".trim()
            }
        }
        return mainSucceeded
    }

    /**
     * Read back what the system actually holds for each provider and
     * publish it for the UI, per provider: registration result, push
     * result/freshness, read-back coordinates + isMock. If the
     * read-back matches the injected coordinates with isMock=true,
     * system-level injection works and any app still showing the real
     * position is using its own location SDK (Wi-Fi/cell/IP network
     * positioning) instead of the system providers.
     */
    private fun publishDiagnostics(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastDiagnosticsAtMs < DIAGNOSTICS_INTERVAL_MS) return
        lastDiagnosticsAtMs = now
        val parts = mutableListOf<String>()
        parts.add("自检 推送#$pushCount（4次/秒）")
        parts.add("模拟权限=" + if (mockAppOpAllowed()) "允许" else "未允许")
        var verified = 0
        var total = 0
        for (provider in providers()) {
            total++
            val label = provider.uppercase()
            val regError = registrationErrors[provider]
            if (regError != null) {
                parts.add("$label 注册失败($regError)")
                continue
            }
            if (provider !in registeredProviders) {
                parts.add("$label 未注册")
                continue
            }
            val error = lastPushErrors[provider]
            if (error != null) {
                parts.add("$label 推送失败($error)")
                continue
            }
            val readBack = try {
                locationManager.getLastKnownLocation(provider)
            } catch (e: SecurityException) {
                parts.add("$label 回读无权限")
                continue
            } catch (_: Exception) {
                null
            }
            if (readBack == null) {
                parts.add("$label 回读为空")
            } else {
                val ageSec =
                    (System.currentTimeMillis() - readBack.time) / 1000.0
                val mock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    readBack.isMock
                } else {
                    @Suppress("DEPRECATION") readBack.isFromMockProvider
                }
                // Tolerance covers the sub-metre jitter; coarse-only
                // permission may blur the read-back further, which is
                // reported as mismatch rather than hidden.
                val matches =
                    kotlin.math.abs(readBack.latitude - latitude) < 2e-5 &&
                        kotlin.math.abs(readBack.longitude - longitude) < 2e-5
                if (matches && mock && ageSec in 0.0..5.0) verified++
                parts.add(
                    "$label 回读 ${"%.6f".format(readBack.latitude)}," +
                        "${"%.6f".format(readBack.longitude)}" +
                        " mock=${if (mock) "是" else "否"}" +
                        " ${"%.1f".format(ageSec)}秒前" +
                        if (matches) "" else "（与注入不一致）"
                )
            }
        }
        parts.add("已验证 $verified/$total 路")
        MockLocationState.updateDiagnostics(parts.joinToString(" · "))
    }

    private fun mockAppOpAllowed(): Boolean {
        return try {
            val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_MOCK_LOCATION,
                Process.myUid(),
                packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Remove the push loop and every registered test provider. Does not
     * touch the published status; callers decide what the UI shows.
     * Providers that fail to remove stay in the list for a later retry
     * instead of being silently forgotten.
     */
    private fun cleanupProviders() {
        handler.removeCallbacks(pushRunnable)
        val iterator = registeredProviders.iterator()
        while (iterator.hasNext()) {
            val provider = iterator.next()
            var removed = false
            try {
                locationManager.setTestProviderEnabled(provider, false)
            } catch (_: Exception) {
            }
            try {
                locationManager.removeTestProvider(provider)
                removed = true
            } catch (_: Exception) {
            }
            if (removed) iterator.remove()
        }
    }

    private fun persistInjected() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_INJECTED_LATITUDE, latitude.toString())
            .putString(KEY_INJECTED_LONGITUDE, longitude.toString())
            .apply()
    }

    private fun mainProviders(): List<String> = listOf(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER
    )

    /**
     * Main providers first, then FUSED (API 31+), then any other
     * system providers the device exposes (vendor-specific ones).
     * Passive is excluded: the system forbids mocking it and it
     * forwards other providers anyway.
     */
    private fun providers(): List<String> {
        val list = mainProviders().toMutableList()
        fusedProviderOrNull()?.let { list.add(it) }
        try {
            for (provider in locationManager.allProviders) {
                if (provider !in list &&
                    provider != LocationManager.PASSIVE_PROVIDER
                ) {
                    list.add(provider)
                }
            }
        } catch (_: Exception) {
            // Enumeration is best-effort; main providers still work.
        }
        return list
    }

    private fun fusedProviderOrNull(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            LocationManager.FUSED_PROVIDER
        } else {
            null
        }

    private fun startForegroundWithNotification() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            stopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText("$latitude, $longitude")
            .setContentIntent(openAppIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "停止",
                stopIntent
            )
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val ACTION_START = "com.tomyang.mocklocation.action.START"
        const val ACTION_STOP = "com.tomyang.mocklocation.action.STOP"
        const val EXTRA_LATITUDE = "extra_latitude"
        const val EXTRA_LONGITUDE = "extra_longitude"

        const val PREFS_NAME = "map_keys"
        const val KEY_INJECTED_LATITUDE = "injected_latitude"
        const val KEY_INJECTED_LONGITUDE = "injected_longitude"
        const val KEY_SELECTED_LATITUDE = "selected_latitude"
        const val KEY_SELECTED_LONGITUDE = "selected_longitude"

        private const val CHANNEL_ID = "mock_location"
        private const val NOTIFICATION_ID = 1001

        /** 4 Hz: fresh enough for fused location, modest power cost. */
        private const val PUSH_INTERVAL_MS = 250L
        private const val DIAGNOSTICS_INTERVAL_MS = 1000L

        /** ~3 seconds of total main-provider failure before stopping. */
        private const val MAX_PUSH_FAILURES = 12

        fun startIntent(context: Context, latitude: Double, longitude: Double): Intent {
            return Intent(context, MockLocationService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_LATITUDE, latitude)
                putExtra(EXTRA_LONGITUDE, longitude)
            }
        }

        fun stopIntent(context: Context): Intent {
            return Intent(context, MockLocationService::class.java).apply {
                action = ACTION_STOP
            }
        }
    }
}
