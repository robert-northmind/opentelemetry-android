/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl

import android.os.Looper
import android.os.Process
import android.os.SystemClock
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import io.opentelemetry.android.Incubating
import io.opentelemetry.android.OpenTelemetryRumBuilder
import io.opentelemetry.android.agent.FakeClock
import io.opentelemetry.android.agent.FakeInstrumentationLoader
import io.opentelemetry.android.agent.OpenTelemetryRumInitializer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(Incubating::class)
class ProcessUsageConfigurationTest {
    private val otelConfig =
        OpenTelemetryConfiguration(
            clock = FakeClock(),
            instrumentationLoader = FakeInstrumentationLoader(),
        )
    private val processUsage get() = otelConfig.instrumentations.processUsage

    private val builder = mockk<OpenTelemetryRumBuilder>(relaxed = true)

    private fun configure() {
        mockkStatic(SystemClock::class, Process::class, Looper::class) {
            every { Looper.myLooper() } returns null
            every { Looper.getMainLooper() } returns mockk()
            every { SystemClock.elapsedRealtimeNanos() } returns 0
            every { Process.getElapsedCpuTime() } returns 0
            OpenTelemetryRumInitializer.configureProcessUsage(builder, otelConfig, otelConfig.rumConfig)
        }
    }

    @Test
    fun `is off by default`() {
        configure()

        verify(exactly = 0) { builder.addInstrumentation(any()) }
        verify(exactly = 0) { builder.addInstrumentation(any(), any(), any()) }
    }

    @Test
    fun `only registers the log processor when tracing is disabled`() {
        otelConfig.disableTracing()
        otelConfig.instrumentations { processUsage { enabled(true) } }
        configure()

        verify { builder.addInstrumentation(any(), null, any()) }
    }

    @Test
    fun `only registers the span processor when logging is disabled`() {
        otelConfig.disableLogging()
        otelConfig.instrumentations { processUsage { enabled(true) } }
        configure()

        verify { builder.addInstrumentation(any(), any(), null) }
    }

    @Test
    fun `registers both processors when enabled`() {
        otelConfig.instrumentations { processUsage { enabled(true) } }
        configure()

        verify { builder.addInstrumentation(any(), any(), any()) }
    }

    @Test
    fun `disabling turns off both parts`() {
        otelConfig.instrumentations {
            processUsage {
                enabled(true)
                periodicEvents(true)
                enabled(false)
            }
        }
        configure()

        verify(exactly = 0) { builder.addInstrumentation(any()) }
        verify(exactly = 0) { builder.addInstrumentation(any(), any(), any()) }
        assertThat(otelConfig.rumConfig.isSuppressed("processUsage")).isTrue()
    }

    @Test
    fun `the last of suppressing and enabled wins`() {
        otelConfig.instrumentations {
            processUsage { enabled(true) }
            suppressing("processUsage")
        }
        assertThat(processUsage.createInstrumentation(loggingEnabled = true)).isNull()

        otelConfig.instrumentations { processUsage { enabled(true) } }
        assertThat(processUsage.createInstrumentation(loggingEnabled = true)).isNotNull()
    }

    @Test
    fun `periodic events alone need logging`() {
        otelConfig.instrumentations {
            processUsage {
                enabled(true)
                stampTelemetry(false)
                periodicEvents(true)
                periodicEventInterval(10.seconds)
            }
        }

        assertThat(processUsage.createInstrumentation(loggingEnabled = true)).isNotNull()
        assertThat(processUsage.createInstrumentation(loggingEnabled = false)).isNull()
        configure()
        verify(exactly = 1) { builder.addInstrumentation(any()) }
        verify(exactly = 0) { builder.addInstrumentation(any(), any(), any()) }
    }
}
