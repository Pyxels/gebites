package de.gebites.app.run

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import de.gebites.app.MainActivity
import de.gebites.app.R
import de.gebites.app.graph
import de.gebites.app.ui.formatKm
import de.gebites.app.ui.gpsLostForMs
import de.gebites.app.ui.loopClosed
import de.gebites.core.TrackPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

private const val CHANNEL_ID = "run_recording"
private const val NOTIFICATION_ID = 1
private const val FIX_INTERVAL_MS = 1_000L

/** Two short pulses (off, on, off, on in ms) when a loop closes. */
private val LOOP_BUZZ = longArrayOf(0, 60, 80, 60)

/** Loops closing closer together than this buzz once (a dense run can close several within seconds). */
private const val BUZZ_GAP_MS = 2_000L

/** How often the time since the last fix is checked. */
private const val GPS_CHECK_MS = 5_000L

/**
 * Runs while a run records: a foreground service of type location with an ongoing notification of the distance,
 * so recording goes on with the screen off. Fixes come from the platform GPS provider once per second on a thread
 * of their own and go to the [RunRecorder]. It ends itself when the recording stops. Not sticky: after the process
 * died, [MainActivity] starts it again on resume (asking first when the run's last fix is long ago), and the
 * background job posts "Run interrupted" meanwhile. The notification says "GPS lost" by the same rule as the Run
 * screen ([gpsLostForMs]), checked every [GPS_CHECK_MS].
 */
class LocationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var recorder: RunRecorder
    private lateinit var locationManager: LocationManager
    private val thread = HandlerThread("gps")
    private var watching = false

    /** [SystemClock.elapsedRealtime] of the last buzz, for [BUZZ_GAP_MS]. */
    private var lastBuzzMs: Long? = null

    // An explicit object, not a lambda: on API 29 the provider callbacks are abstract, and a lambda listener
    // crashes with AbstractMethodError when GPS is switched on or off
    private val listener =
        object : LocationListener {
            override fun onLocationChanged(location: Location) {
                recorder.onFix(location.toTrackPoint(), location.elapsedRealtimeNanos)
            }

            override fun onProviderEnabled(provider: String) = recorder.setGpsOff(false)

            override fun onProviderDisabled(provider: String) = recorder.setGpsOff(true)

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(
                provider: String?,
                status: Int,
                extras: Bundle?,
            ) = Unit
        }

    override fun onCreate() {
        super.onCreate()
        recorder = graph.recorder
        locationManager = getSystemService(LocationManager::class.java)
        thread.start()
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = getString(R.string.notification_channel_description) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                currentNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } catch (_: RuntimeException) {
            // Should not happen: start() only runs with location permission and from the foreground. If it does,
            // the system may still crash the app for not entering the foreground; stopping is all that is left.
            // The run stays recording, so the user can still stop it
            stopSelf()
            return START_NOT_STICKY
        }
        // Started again on resume while running: listen and watch only once
        if (watching) return START_NOT_STICKY
        watching = true
        running = true
        // Recording again: an earlier "Run interrupted" is over
        graph.interruptNotifier.cancel()
        listen()
        scope.launch {
            recorder.state.first { it == RecordingState.Idle }
            locationManager.removeUpdates(listener)
            ServiceCompat.stopForeground(this@LocationService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        // A short buzz for each loop closed, also with the screen off and the phone in a pocket
        scope.launch {
            var before: RecordingState? = null
            recorder.state.collect { now ->
                if (loopClosed(before, now) != null) buzz()
                before = now
            }
        }
        scope.launch {
            val ticks =
                flow {
                    while (true) {
                        emit(Unit)
                        delay(GPS_CHECK_MS)
                    }
                }
            combine(recorder.state.filterIsInstance<RecordingState.Recording>(), ticks) { run, _ ->
                RunLine(formatKm(run.distanceM), lineState(run))
            }.distinctUntilChanged()
                .collect { line ->
                    // Stopped meanwhile: the notification is going with the foreground, do not post it again
                    if (recorder.state.value !is RecordingState.Recording) return@collect
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(line))
                }
        }
        return START_NOT_STICKY
    }

    private fun listen() {
        val granted =
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            recorder.setGpsOff(true)
            return
        }
        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                FIX_INTERVAL_MS,
                0f,
                listener,
                thread.looper,
            )
        } catch (_: SecurityException) {
            recorder.setGpsOff(true)
            return
        } catch (_: IllegalArgumentException) {
            // No GPS provider on this device
            recorder.setGpsOff(true)
            return
        }
        recorder.setGpsOff(!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER))
    }

    /** A short haptic: a loop closed. Silently nothing on a phone without a vibrator. */
    private fun buzz() {
        val now = SystemClock.elapsedRealtime()
        val last = lastBuzzMs
        if (last != null && now - last < BUZZ_GAP_MS) return
        lastBuzzMs = now
        val vibrator =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            } ?: return
        if (!vibrator.hasVibrator()) return
        val effect = VibrationEffect.createWaveform(LOOP_BUZZ, -1)
        // As a notification, so silent mode, Do not disturb and the vibration settings for notifications apply
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION))
        } else {
            val audio =
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, audio)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        if (watching) locationManager.removeUpdates(listener)
        scope.cancel()
        thread.quitSafely()
        super.onDestroy()
    }

    private fun currentNotification(): Notification {
        val run = recorder.state.value as? RecordingState.Recording
        return build(RunLine(formatKm(run?.distanceM ?: 0.0), run?.let(::lineState) ?: LineState.Running))
    }

    /** What the notification line says besides the distance. */
    private enum class LineState { Running, Paused, LocationOff, GpsLost }

    private data class RunLine(
        val km: String,
        val state: LineState,
    )

    /** The line's state now: paused first, then location off, then GPS lost by the Run screen's rule. */
    private fun lineState(run: RecordingState.Recording): LineState =
        when {
            run.paused -> LineState.Paused
            run.gpsOff -> LineState.LocationOff
            gpsLostForMs(run, SystemClock.elapsedRealtime()) != null -> LineState.GpsLost
            else -> LineState.Running
        }

    /** "Recording run" with "3.2 km", "Paused · 3.2 km", "Location off · 3.2 km" or "GPS lost · 3.2 km". */
    private fun build(line: RunLine): Notification {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        val intent = Intent(this, MainActivity::class.java).addFlags(flags)
        val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_run)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(
                getString(
                    when (line.state) {
                        LineState.Paused -> R.string.notification_paused
                        LineState.LocationOff -> R.string.notification_location_off
                        LineState.GpsLost -> R.string.notification_gps_lost
                        LineState.Running -> R.string.km_value
                    },
                    line.km,
                ),
            ).setContentIntent(pending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        /**
         * Whether the service records in this process. It is gone with the process, so false after the process died:
         * a run that records then has no service ("Run interrupted").
         */
        @Volatile
        var running = false
            private set

        /** Starts (or touches) the service for the running recording; call from the foreground. */
        fun start(context: Context) {
            // Without it the service could not enter the foreground; the activity shows the problem instead
            val granted =
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
            if (!granted) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, LocationService::class.java))
            } catch (_: IllegalStateException) {
                // Not allowed from the background; the activity tries again on its next resume
            }
        }
    }
}

private fun Location.toTrackPoint() = TrackPoint(latitude, longitude, time, if (hasAccuracy()) accuracy else null)
