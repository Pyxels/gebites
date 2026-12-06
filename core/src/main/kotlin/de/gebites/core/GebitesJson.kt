package de.gebites.core

import kotlinx.serialization.json.Json

/** The one JSON configuration for files on the device and, later, the wire. */
val GebitesJson =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }
