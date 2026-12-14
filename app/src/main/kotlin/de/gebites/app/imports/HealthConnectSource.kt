package de.gebites.app.imports

import android.content.Context
import android.content.pm.PackageManager
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import de.gebites.core.imports.Imports
import java.time.Instant

/** Whether Health Connect can be used on this phone. */
enum class HealthStatus {
    Available,

    /** The Health Connect app is missing or too old (API 29 to 33, from the Play Store). */
    NeedsInstall,
    Unavailable,
}

/** The on-foot session types listed for import (a nudge, not enforcement: GPX import takes anything). */
enum class SessionType { Run, Walk, Hike }

/**
 * An exercise session of the last 7 days. [source] is the writing app's label, or its package name; [appLabel] the
 * label only, null when the app is not visible to gebites (then texts about the app stay generic).
 */
data class HealthSession(
    val id: String,
    val type: SessionType,
    val startMs: Long,
    val endMs: Long,
    val source: String,
    val appLabel: String? = null,
)

/** The route of a session. */
sealed interface RouteRead {
    data class Points(
        val points: List<RoutePoint>,
    ) : RouteRead

    /** The user has to allow this session's route in Health Connect's dialog first. */
    data object NeedsConsent : RouteRead

    data object NoRoute : RouteRead
}

/** What the Import screen reads from Health Connect (the SDK's calls throw on trouble). */
interface HealthReader {
    fun status(): HealthStatus

    suspend fun hasPermission(): Boolean

    /** On-foot sessions that ended in the last 7 days ([Imports.MAX_AGE_MS]) before [nowMs], newest first. */
    suspend fun recentSessions(nowMs: Long): List<HealthSession>

    /** The route of session [id]. */
    suspend fun route(id: String): RouteRead
}

/**
 * The one class that touches the Health Connect SDK. Reads happen only in the foreground and only for the last 8
 * days (so no history permission). Routes come through Health Connect's per-session consent: 1.1.0 has no constant
 * for the "always allow" route permission.
 */
class HealthConnectSource(
    context: Context,
) : HealthReader {
    private val context = context.applicationContext
    private val client by lazy { HealthConnectClient.getOrCreate(this.context) }

    override fun status(): HealthStatus =
        when (HealthConnectClient.getSdkStatus(context)) {
            HealthConnectClient.SDK_AVAILABLE -> HealthStatus.Available
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthStatus.NeedsInstall
            else -> HealthStatus.Unavailable
        }

    override suspend fun hasPermission(): Boolean =
        READ_PERMISSION in client.permissionController.getGrantedPermissions()

    /** On-foot sessions that ended in the last 7 days ([Imports.MAX_AGE_MS]) before [nowMs], newest first. */
    override suspend fun recentSessions(nowMs: Long): List<HealthSession> {
        val now = Instant.ofEpochMilli(nowMs)
        val request =
            ReadRecordsRequest(
                ExerciseSessionRecord::class,
                TimeRangeFilter.between(now.minusMillis(LOOKBACK_MS), now),
            )
        val labels = HashMap<String, String?>()
        return client
            .readRecords(request)
            .records
            .filter { it.endTime.toEpochMilli() >= nowMs - Imports.MAX_AGE_MS }
            .mapNotNull { record ->
                val type = typeOf(record.exerciseType) ?: return@mapNotNull null
                val pkg = record.metadata.dataOrigin.packageName
                val label = labels.getOrPut(pkg) { labelOf(pkg) }
                HealthSession(
                    id = record.metadata.id,
                    type = type,
                    startMs = record.startTime.toEpochMilli(),
                    endMs = record.endTime.toEpochMilli(),
                    source = label ?: pkg,
                    appLabel = label,
                )
            }.sortedByDescending { it.endMs }
    }

    /** The route of session [id]. */
    override suspend fun route(id: String): RouteRead {
        val record = client.readRecord(ExerciseSessionRecord::class, id).record
        return when (val result = record.exerciseRouteResult) {
            is ExerciseRouteResult.Data -> RouteRead.Points(pointsOf(result.exerciseRoute))
            is ExerciseRouteResult.ConsentRequired -> RouteRead.NeedsConsent
            else -> RouteRead.NoRoute
        }
    }

    /** The app's label; null when it is not visible to this app (package visibility) or uninstalled. */
    private fun labelOf(pkg: String): String? =
        try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().takeIf { it.isNotBlank() }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }

    companion object {
        val READ_PERMISSION = HealthPermission.getReadPermission(ExerciseSessionRecord::class)

        /** Sessions are read from a day before the 7 days, so one that started before them but ended within is found. */
        private const val LOOKBACK_MS = Imports.MAX_AGE_MS + 24 * 60 * 60 * 1000L

        /** The Health Connect app (API 29 to 33). */
        const val PROVIDER_PACKAGE = "com.google.android.apps.healthdata"

        fun pointsOf(route: ExerciseRoute): List<RoutePoint> =
            route.route.map {
                RoutePoint(it.time.toEpochMilli(), it.latitude, it.longitude, it.horizontalAccuracy?.inMeters)
            }

        private fun typeOf(exerciseType: Int): SessionType? =
            when (exerciseType) {
                ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> SessionType.Run
                ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> SessionType.Walk
                ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> SessionType.Hike
                else -> null
            }
    }
}
