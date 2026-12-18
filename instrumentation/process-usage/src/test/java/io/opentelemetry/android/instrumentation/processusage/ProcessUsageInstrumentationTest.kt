/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.processusage

import android.app.Application
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.api.logs.LoggerProvider
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProcessUsageInstrumentationTest {
    private val app = mockk<Application>(relaxed = true)
    private val rum = mockk<OpenTelemetryRum>(relaxed = true)
    private val processUsage = ProcessUsageInstrumentation()

    @Test
    fun `manual periodic setup skips observation when logging is disabled`() {
        every { rum.openTelemetry.logsBridge } returns LoggerProvider.noop()
        processUsage.setPeriodicEventsEnabled(true)
        processUsage.install(app, rum)
        verify(exactly = 0) { app.registerActivityLifecycleCallbacks(any()) }
    }

    @Test
    fun `stamping alone does not observe activity starts`() {
        processUsage.install(app, rum)
        processUsage.uninstall(app, rum)

        verify(exactly = 0) { app.registerActivityLifecycleCallbacks(any()) }
    }

    @Test
    fun `periodic events register once and remove both lifecycle observers on uninstall`() {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        val initialCount = lifecycle.observerCount
        val callbacks = slot<Application.ActivityLifecycleCallbacks>()
        processUsage.setPeriodicEventsEnabled(true)
        try {
            processUsage.install(app, rum)
            processUsage.install(app, rum)

            verify(exactly = 1) { app.registerActivityLifecycleCallbacks(capture(callbacks)) }
            assertThat(lifecycle.observerCount).isEqualTo(initialCount + 1)
        } finally {
            processUsage.uninstall(app, rum)
        }
        processUsage.uninstall(app, rum)

        verify(exactly = 1) { app.unregisterActivityLifecycleCallbacks(callbacks.captured) }
        assertThat(lifecycle.observerCount).isEqualTo(initialCount)
    }
}
