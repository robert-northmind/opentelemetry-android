/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.agent.dsl.instrumentation

import io.opentelemetry.android.Incubating
import io.opentelemetry.android.agent.dsl.OpenTelemetryDslMarker
import io.opentelemetry.android.config.OtelRumConfig
import io.opentelemetry.android.instrumentation.processusage.ProcessUsageInstrumentation
import kotlin.time.Duration
import kotlin.time.toJavaDuration

private const val NAME = "processUsage"

/**
 * Type-safe config DSL that controls the app CPU and memory readings. Off by default. Once
 * enabled, the readings are stamped on every span and log record, and the periodic `app.process.usage`
 * event is off.
 */
@Incubating
@OpenTelemetryDslMarker
class ProcessUsageConfiguration internal constructor(
    private val config: OtelRumConfig,
) : CanBeEnabledAndDisabled {
    private var enabled = false
    private var stampTelemetry = true
    private var periodicEvents = false
    private var periodicEventInterval: Duration? = null

    override fun enabled(enabled: Boolean) {
        this.enabled = enabled
        if (enabled) config.allowInstrumentation(NAME) else config.suppressInstrumentation(NAME)
    }

    /** Controls whether every span and log record carries the readings. Defaults to true. */
    fun stampTelemetry(enabled: Boolean) {
        stampTelemetry = enabled
    }

    /**
     * Controls whether an `app.process.usage` event is emitted periodically while the app is visible.
     * Defaults to false.
     */
    fun periodicEvents(enabled: Boolean) {
        periodicEvents = enabled
    }

    /** Sets the interval for [periodicEvents] without enabling them. Defaults to 30 seconds, minimum one second. */
    fun periodicEventInterval(value: Duration) {
        periodicEventInterval = value
    }

    internal val isStampingEnabled: Boolean get() = stampTelemetry

    internal fun createInstrumentation(loggingEnabled: Boolean): ProcessUsageInstrumentation? {
        val periodic = periodicEvents && loggingEnabled
        if (!enabled || config.isSuppressed(NAME)) return null
        if (!stampTelemetry && !periodic) return null
        return ProcessUsageInstrumentation().setPeriodicEventsEnabled(periodic).apply {
            if (periodic) periodicEventInterval?.let { setPeriodicEventInterval(it.toJavaDuration()) }
        }
    }
}
