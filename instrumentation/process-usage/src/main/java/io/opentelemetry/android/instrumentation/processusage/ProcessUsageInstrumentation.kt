/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.processusage

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.ProcessLifecycleOwner
import io.opentelemetry.android.OpenTelemetryRum
import io.opentelemetry.android.instrumentation.AndroidInstrumentation
import io.opentelemetry.android.internal.PassiveSessionProvider
import io.opentelemetry.android.internal.SessionSnapshot
import io.opentelemetry.android.semconv.events.AppProcessUsageEvent.Companion.APP_PROCESS_USAGE_EVENT_NAME
import io.opentelemetry.api.logs.LoggerProvider
import io.opentelemetry.api.logs.Severity
import io.opentelemetry.sdk.logs.LogRecordProcessor
import io.opentelemetry.sdk.trace.SpanProcessor
import java.time.Duration
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit.NANOSECONDS
import io.opentelemetry.context.Context as OtelContext

internal const val PROCESS_USAGE_SCOPE = "io.opentelemetry.process-usage"

/**
 * Reads the app's CPU and memory use.
 *
 * The processors from [createSpanProcessor] and [createLogRecordProcessor] stamp the readings on
 * every span and log record. They must be added while the SDK is built. Installing the
 * instrumentation also emits a periodic `app.process.usage` event while the app is visible, if
 * [setPeriodicEventsEnabled] turned that on.
 */
class ProcessUsageInstrumentation : AndroidInstrumentation {
    private val scheduler: Lazy<ScheduledExecutorService> =
        lazy {
            ScheduledThreadPoolExecutor(1) { runnable ->
                Thread(runnable, "otel-process-usage").apply { isDaemon = true }
            }.apply { removeOnCancelPolicy = true }
        }
    private val manager: ProcessUsageManager by lazy { ProcessUsageManager(SystemProcessReader(), scheduler.value) }
    private var periodicEventsEnabled = false
    private var periodicEventInterval: Duration = DEFAULT_INTERVAL

    @Volatile
    private var periodicProcessUsage: PeriodicProcessUsage? = null
    private var visibility: ProcessUsageVisibility? = null

    /** Turns the periodic `app.process.usage` event on or off. Off by default. */
    fun setPeriodicEventsEnabled(enabled: Boolean): ProcessUsageInstrumentation {
        periodicEventsEnabled = enabled
        return this
    }

    /** Sets how often the periodic `app.process.usage` event is emitted. Defaults to 30 seconds with a minimum of one second. */
    fun setPeriodicEventInterval(interval: Duration): ProcessUsageInstrumentation {
        // The cutoff for a delayed window is twice the interval, also in nanoseconds.
        periodicEventInterval = interval.coerceIn(Duration.ofSeconds(1), Duration.ofNanos(Long.MAX_VALUE / 2))
        return this
    }

    /** Creates a span processor that stamps the readings on every span as it starts. */
    fun createSpanProcessor(): SpanProcessor = ProcessUsageSpanProcessor(manager)

    /** Creates a log record processor that stamps the readings on every log record. */
    fun createLogRecordProcessor(): LogRecordProcessor = ProcessUsageLogRecordProcessor(manager)

    override fun install(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        if (!periodicEventsEnabled || periodicProcessUsage != null) return
        val application = context as? Application ?: context.applicationContext as? Application ?: return
        val provider = openTelemetryRum.openTelemetry.logsBridge
        if (provider === LoggerProvider.noop()) return
        val logger = provider.get(PROCESS_USAGE_SCOPE)
        val clock = openTelemetryRum.androidClock
        val sessions = openTelemetryRum.sessionProvider as? PassiveSessionProvider
        val periodic =
            PeriodicProcessUsage(
                processReader = SystemProcessReader(),
                scheduler = scheduler.value,
                interval = periodicEventInterval.toNanos(),
                memoryDelay = MEMORY_DELAY.toNanos(),
                snapshot = { sessions?.snapshot() ?: SessionSnapshot(clock.now(), null) },
            ) { attributes, sample ->
                logger
                    .logRecordBuilder()
                    .setEventName(APP_PROCESS_USAGE_EVENT_NAME)
                    .setSeverity(Severity.INFO)
                    .setTimestamp(sample.timestamp, NANOSECONDS)
                    .setContext(OtelContext.current().with(SessionSnapshot.KEY, sample))
                    .setAllAttributes(attributes)
                    .emit()
            }
        periodicProcessUsage = periodic
        runOnMainThread {
            // Uninstalled before this ran.
            if (periodicProcessUsage !== periodic) return@runOnMainThread
            visibility =
                ProcessUsageVisibility(periodic).also {
                    application.registerActivityLifecycleCallbacks(it)
                    ProcessLifecycleOwner.get().lifecycle.addObserver(it)
                }
        }
    }

    override fun uninstall(
        context: Context,
        openTelemetryRum: OpenTelemetryRum,
    ) {
        val periodic = periodicProcessUsage
        periodicProcessUsage = null
        if (periodic != null) {
            periodic.stop()
            runOnMainThread {
                visibility?.let {
                    it.cancelRecheck()
                    ProcessLifecycleOwner.get().lifecycle.removeObserver(it)
                    val application = context as? Application ?: context.applicationContext as? Application
                    application?.unregisterActivityLifecycleCallbacks(it)
                }
                visibility = null
            }
        }
        if (scheduler.isInitialized()) scheduler.value.shutdownNow()
    }

    override val name: String = "processUsage"

    private fun runOnMainThread(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else Handler(Looper.getMainLooper()).post(action)
    }

    private companion object {
        val DEFAULT_INTERVAL: Duration = Duration.ofSeconds(30)
        val MEMORY_DELAY: Duration = Duration.ofSeconds(2)
    }
}
