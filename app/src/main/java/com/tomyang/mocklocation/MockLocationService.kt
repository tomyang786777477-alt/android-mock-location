package com.tomyang.mocklocation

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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat

/**
 * Foreground service that registers test providers for GPS and NETWORK and
 * periodically pushes the user-selected coordinates.
 *
 * This only works when the user has selected this app as the mock location
 * app in Developer options; otherwise [LocationManager.addTestProvider]
 * throws [SecurityException], which is surfaced to the UI as a status message.
 */
class MockLocationService : Service() {

    private lateinit var locationManager: LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private var latitude: Double = 0.0
    private var longitude: Double = 0.0
    private val registeredProviders = mutableListOf<String>()

    private val pushRunnable = object : Runnable {
        override fun run() {
            pushLocation()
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
                stopMocking()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val lat = intent?.getDoubleExtra(EXTRA_LATITUDE, Double.NaN) ?: Double.NaN
                val lng = intent?.getDoubleExtra(EXTRA_LONGITUDE, Double.NaN) ?: Double.NaN
                if (!lat.isFinite() || !lng.isFinite() ||
                    lat !in -90.0..90.0 || lng !in -180.0..180.0
                ) {
                    MockLocationState.update(running = false, message = "启动失败：坐标无效")
                    stopSelf()
                    return START_NOT_STICKY
                }
                latitude = lat
                longitude = lng
                startForegroundWithNotification()
                startMocking()
            }
            else -> {
                // Unknown action or system restart with null intent:
                // never inject default coordinates.
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopMocking()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startMocking() {
        stopMocking(removeOnly = true)
        try {
            for (provider in PROVIDERS) {
                registerProvider(provider)
            }
        } catch (e: SecurityException) {
            MockLocationState.update(
                running = false,
                message = "启动失败：请先在开发者选项中把本应用选为「模拟位置应用」"
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        } catch (e: Exception) {
            MockLocationState.update(running = false, message = "启动失败：${e.message ?: e.javaClass.simpleName}")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        pushLocation()
        handler.removeCallbacks(pushRunnable)
        handler.postDelayed(pushRunnable, PUSH_INTERVAL_MS)
        MockLocationState.update(
            running = true,
            message = "正在模拟位置：$latitude, $longitude"
        )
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
        locationManager.setTestProviderEnabled(provider, true)
        registeredProviders.add(provider)
    }

    private fun pushLocation() {
        for (provider in registeredProviders) {
            val location = Location(provider).apply {
                latitude = this@MockLocationService.latitude
                longitude = this@MockLocationService.longitude
                altitude = 0.0
                accuracy = 5f
                speed = 0f
                bearing = 0f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            try {
                locationManager.setTestProviderLocation(provider, location)
            } catch (_: Exception) {
                // Provider may have been removed externally; the next
                // start will re-register it.
            }
        }
    }

    private fun stopMocking(removeOnly: Boolean = false) {
        handler.removeCallbacks(pushRunnable)
        for (provider in registeredProviders) {
            try {
                locationManager.setTestProviderEnabled(provider, false)
            } catch (_: Exception) {
            }
            try {
                locationManager.removeTestProvider(provider)
            } catch (_: Exception) {
            }
        }
        registeredProviders.clear()
        if (!removeOnly) {
            MockLocationState.update(running = false, message = "已停止")
        }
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
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText("$latitude, $longitude")
            .setContentIntent(openAppIntent)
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

        private const val CHANNEL_ID = "mock_location"
        private const val NOTIFICATION_ID = 1001
        private const val PUSH_INTERVAL_MS = 1000L
        private val PROVIDERS = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
        )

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
