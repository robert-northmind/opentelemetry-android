/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl

import android.app.Activity
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockkStatic
import io.opentelemetry.android.Incubating
import io.opentelemetry.android.RumBuilder
import io.opentelemetry.android.agent.FakeInstrumentationLoader
import io.opentelemetry.android.agent.OpenTelemetryRumInitializer
import io.opentelemetry.android.session.SessionProvider
import io.opentelemetry.api.common.AttributeKey.longKey
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.logs.Severity
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.time.Duration.Companion.seconds

@OptIn(Incubating::class)
@RunWith(AndroidJUnit4::class)
class ProcessUsagePeriodicTest {
    @Test
    fun `periodic events reach the SDK without looking up a session`() {
        val logs = InMemoryLogRecordExporter.create()
        val cfg = OpenTelemetryConfiguration(instrumentationLoader = FakeInstrumentationLoader())
        val config =
            cfg.rumConfig
                .disableNetworkAttributes()
                .disableScreenAttributes()
                .disableInstrumentationDiscovery()
        config.setGlobalAttributes { Attributes.of(longKey("process.cpu.count"), 99L) }
        cfg.instrumentations {
            processUsage {
                enabled(true)
                periodicEvents(true)
                periodicEventInterval(1.seconds)
            }
        }
        val builder =
            RumBuilder
                .builder(RuntimeEnvironment.getApplication(), config)
                .setSessionProvider(SessionProvider { "looked-up" })
        OpenTelemetryRumInitializer.configureProcessUsage(builder, cfg, config)
        builder.registerLoggerProviderCustomizer { b, _ -> b.addLogRecordProcessor(SimpleLogRecordProcessor.create(logs)) }

        mockkStatic(Process::class) {
            every { Process.getElapsedCpuTime() } returns 100L
            val rum = builder.build()
            try {
                Robolectric.buildActivity(Activity::class.java).setup()
                val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
                while (logs.finishedLogRecordItems.isEmpty() && System.nanoTime() < deadline) {
                    Thread.sleep(50)
                    ShadowSystemClock.advanceBy(Duration.ofMillis(50))
                }

                val event = logs.finishedLogRecordItems.first()
                assertThat(event.eventName).isEqualTo("app.process.usage")
                assertThat(event.severity).isEqualTo(Severity.INFO)
                assertThat(event.attributes.get(longKey("process.cpu.count"))).isPositive().isNotEqualTo(99L)
                assertThat(event.attributes.get(stringKey("session.id"))).isNull()
            } finally {
                rum.shutdown()
            }
        }
    }
}
