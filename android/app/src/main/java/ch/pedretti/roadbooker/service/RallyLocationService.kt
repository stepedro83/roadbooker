package ch.pedretti.roadbooker.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import ch.pedretti.roadbooker.R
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
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_channel_desc)
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_tracking_active))
            .setOngoing(true)
            .build()

    companion object {
        private const val CHANNEL_ID = "roadbooker_gnss"
        private const val NOTIF_ID = 42
    }
}
