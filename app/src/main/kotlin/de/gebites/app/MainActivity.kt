package de.gebites.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import de.gebites.app.run.LocationService
import de.gebites.app.run.RecordingState
import de.gebites.app.ui.GebitesRoot
import de.gebites.app.ui.MainViewModel
import de.gebites.app.ui.theme.GebitesTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val SYNC_INTERVAL_MS = 60_000L

class MainActivity : ComponentActivity() {
    private lateinit var vm: MainViewModel
    private var resumeJob: Job? = null

    private val permissionRequest =
        registerForActivityResult(RequestMultiplePermissions()) { result ->
            if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true || hasFineLocation()) {
                startRun()
            } else {
                // Only approximate location, or asking again shows nothing: the settings are the way out
                val coarseOnly = result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                val rationale = shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
                vm.showPermissionProblem(openSettings = coarseOnly || !rationale)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm = ViewModelProvider(this, MainViewModel.factory(graph))[MainViewModel::class.java]
        setContent {
            GebitesTheme {
                val ui by vm.ui.collectAsStateWithLifecycle()
                val score by vm.score.collectAsStateWithLifecycle()
                val firstStart by vm.firstStart.collectAsStateWithLifecycle()
                GebitesRoot(
                    ui = ui,
                    score = score,
                    firstStart = firstStart,
                    prefill = vm.prefill,
                    onCheckServer = vm::checkServer,
                    onJoin = vm::join,
                    onSync = vm::requestSync,
                    onJoinAgain = vm::rejoin,
                    onRun = ::onRun,
                    onStop = vm::stopRun,
                    onDismissSummary = vm::dismissSummary,
                    onOpenAppSettings = ::openAppSettings,
                    onTurnOnLocation = ::openLocationSettings,
                    onOpenLeaderboard = vm::openLeaderboard,
                    onCloseLeaderboard = vm::closeLeaderboard,
                )
            }
        }
        // Sync while visible: now (app start included) and every minute
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    graph.sync.requestSync()
                    delay(SYNC_INTERVAL_MS)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The recorder restores a run cut off by the process dying off the main thread: decide once that is done
        resumeJob?.cancel()
        resumeJob =
            lifecycleScope.launch {
                graph.recorder.isRestored.first { it }
                onResumeRestored()
            }
    }

    override fun onPause() {
        resumeJob?.cancel()
        resumeJob = null
        super.onPause()
    }

    private fun onResumeRestored() {
        val recording = graph.recorder.state.value is RecordingState.Recording
        if (!hasFineLocation()) {
            // A run restored after the permission was taken away records nothing: say so on the Run screen
            if (recording) {
                graph.recorder.setGpsOff(true)
                vm.showPermissionProblem(openSettings = true)
            }
            return
        }
        vm.clearPermissionProblem()
        // After the process died during a run the recorder restored it; the service was not restarted
        if (recording) LocationService.start(this)
    }

    private fun onRun() {
        if (hasFineLocation()) {
            startRun()
            return
        }
        val permissions =
            buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }
        permissionRequest.launch(permissions.toTypedArray())
    }

    private fun startRun() {
        if (vm.startRun()) LocationService.start(this)
    }

    private fun hasFineLocation(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun openAppSettings() {
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    private fun openLocationSettings() {
        open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // No settings screen for it on this device
        }
    }
}
