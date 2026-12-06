package de.gebites.app.net

import kotlin.test.Test
import kotlin.test.assertEquals

class ServerUrlTest {
    @Test
    fun normalises() {
        assertEquals(ServerUrl.Ok("https://gebites.example.org"), normalizeServerUrl(" gebites.example.org/ ", false))
        assertEquals(ServerUrl.Ok("https://example.org/game"), normalizeServerUrl("https://example.org/game//", false))
        assertEquals(ServerUrl.Ok("http://127.0.0.1:8473"), normalizeServerUrl("http://127.0.0.1:8473", true))
    }

    @Test
    fun releaseRefusesHttp() {
        assertEquals(ServerUrl.Insecure, normalizeServerUrl("http://192.168.1.2:8473", false))
        assertEquals(ServerUrl.Insecure, normalizeServerUrl("HTTP://example.org", false))
    }

    @Test
    fun invalid() {
        listOf("", "   ", "ftp://example.org", "https://", "https://exa mple.org", "https://example.org?x=1").forEach {
            assertEquals(ServerUrl.Invalid, normalizeServerUrl(it, true), it)
        }
    }
}
