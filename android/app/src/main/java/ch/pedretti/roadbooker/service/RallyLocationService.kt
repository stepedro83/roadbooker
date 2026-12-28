package ch.pedretti.roadbooker.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import ch.pedretti.roadbooker.R
import ch.pedretti.roadbooker.ui.MainActivity
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

class RallyLocationService : Service() {
    private lateinit var fusedClient: FusedLocationProviderClient
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val batch = result.locations.ifEmpty { listOfNotNull(result.lastLocation) }
                .sortedBy { it.time }
            for (loc in batch) {
                RallySessionManager.onLiveLocation(
                    lat = loc.latitude,
                    lon = loc.longitude,
                    speedMps = loc.speed,
                    bearingDeg = loc.bearing,
                    altitudeM = if (loc.hasAltitude()) loc.altitude else null,
                    hasBearing = loc.hasBearing(),
                    accuracyM = if (loc.hasAccuracy()) loc.accuracy else null,
                    hasSpeed = loc.hasSpeed(),
                    fixTimeMs = loc.time,
                )
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        RallySessionManager.init(this)
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        createChannel()
        startForeground(NOTIF_ID, buildNotification())
        startLocationUpdates()
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 500L)
            .setMinUpdateIntervalMillis(250L)
            .build()
        runCatching {
            fusedClient.requestLocationUpdates(req, callback, Looper.getMainLooper())
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { fusedClient.removeLocationUpdates(callback) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_car_arrow_up)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_tracking_active))
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val LEGACY_CHANNEL_ID = "roadbooker_gnss"
        private const val CHANNEL_ID = "roadbooker_gnss_v2"
        private const val NOTIF_ID = 42
    }
}
