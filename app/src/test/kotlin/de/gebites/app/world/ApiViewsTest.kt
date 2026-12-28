package de.gebites.app.world

import de.gebites.app.account.Identity
import de.gebites.app.imports.garmin.FakeGarminServer
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.core.api.HistoryFrameDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class ApiViewsTest {
    @Test
    fun aClaimTheServerNoLongerHasAsksForASync() =
        runBlocking {
            var error = ApiError.Http(404, "no_claim")
            val api =
                object : GebitesApi by FakeGarminServer() {
                    override fun historyAt(
                        seq: Long,
                        atMs: Long?,
                        land: Boolean,
                    ): HistoryFrameDto = throw error
                }
            var gone = 0
            val me = MutableStateFlow<Identity?>(Identity("http://localhost", "p1", "t", "Ann", 0))
            val views = ApiViews(CoroutineScope(Dispatchers.Default), me, { _, _ -> api }, onGone = { gone++ })
            assertEquals(Fetched.Failed, views.historyAt(3))
            assertEquals(1, gone)
            // Any other error is no news about the claim
            error = ApiError.Http(500, "internal")
            assertEquals(Fetched.Failed, views.historyAt(3))
            assertEquals(1, gone)
        }
}
