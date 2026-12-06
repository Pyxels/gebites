package de.gebites.app.feedback

import de.gebites.core.api.FeedbackDiagnostics
import de.gebites.core.api.FeedbackKind
import de.gebites.core.api.FeedbackUpload
import java.util.UUID

val DIAGNOSTICS =
    FeedbackDiagnostics(
        appVersion = "1.0.0",
        appVersionCode = 10000,
        sdkInt = 35,
        manufacturer = "Google",
        model = "Pixel",
        screenWidthPx = 1080,
        screenHeightPx = 2400,
        densityDpi = 420,
        fontScale = 1f,
        locale = "de-DE",
        zone = "Europe/Berlin",
        screen = "map",
        syncStatus = "ok",
        runState = "idle",
    )

fun report(
    createdAtMs: Long = 1_000,
    id: String = UUID.randomUUID().toString(),
) = FeedbackUpload(id, createdAtMs, FeedbackKind.Bug, "Broken", DIAGNOSTICS)
