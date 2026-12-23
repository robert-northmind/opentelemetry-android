/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.processusage

import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_AVAILABLE_TIME_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_COUNT_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_USED_TIME_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_CPU_UTILIZATION_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_BASIS_KEY
import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_USAGE_KEY
import io.opentelemetry.android.semconv.events.AppProcessUsageEvent.Companion.APP_PROCESS_USAGE_EVENT_NAME
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.sdk.logs.SdkLoggerProvider
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.Executor

class ProcessUsageProcessorsTest {
    private val reader = FakeProcessReader()
    private val manager = ProcessUsageManager(reader, Executor { it.run() }) { false }

    init {
        assertThat(manager.cpu).isNull()
        reader.advance(millis = 1000, busyMillis = 400)
    }

    @Test
    fun `stamps spans as they start`() {
        val exporter = InMemorySpanExporter.create()
        val tracer =
            SdkTracerProvider
                .builder()
                .addSpanProcessor(ProcessUsageSpanProcessor(manager))
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                .build()
                .get("test")

        tracer.spanBuilder("plain").startSpan().end()
        tracer
            .spanBuilder("preset")
            .setAttribute(PROCESS_CPU_USED_TIME_KEY, 9.0)
            .setAttribute(PROCESS_MEMORY_USAGE_KEY, 1L)
            .startSpan()
            .end()

        tracer
            .spanBuilder("cpu only")
            .setAttribute(PROCESS_CPU_AVAILABLE_TIME_KEY, 3.0)
            .startSpan()
            .end()

        val (plain, preset, cpuOnly) = exporter.finishedSpanItems
        assertThat(plain.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
        assertThat(plain.attributes.get(PROCESS_CPU_USED_TIME_KEY)).isEqualTo(0.4)
        assertThat(plain.attributes.get(PROCESS_CPU_AVAILABLE_TIME_KEY)).isEqualTo(4.0)
        assertThat(plain.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
        assertThat(plain.attributes.get(PROCESS_CPU_COUNT_KEY)).isNull()
        // A CPU attribute already there keeps the whole group off; memory is left alone.
        assertThat(preset.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isNull()
        assertThat(preset.attributes.get(PROCESS_CPU_USED_TIME_KEY)).isEqualTo(9.0)
        assertThat(preset.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(1L)
        assertThat(cpuOnly.attributes.get(PROCESS_CPU_AVAILABLE_TIME_KEY)).isEqualTo(3.0)
        assertThat(cpuOnly.attributes.get(PROCESS_CPU_USED_TIME_KEY)).isNull()
        assertThat(cpuOnly.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
    }

    @Test
    fun `preserves a memory attribute of another type`() {
        val key = AttributeKey.stringKey(PROCESS_MEMORY_USAGE_KEY.key)
        val exporter = InMemorySpanExporter.create()
        SdkTracerProvider
            .builder()
            .addSpanProcessor(ProcessUsageSpanProcessor(manager))
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build()
            .use { provider ->
                provider
                    .get("test")
                    .spanBuilder("preset")
                    .setAttribute(key, "unknown")
                    .startSpan()
                    .end()
                val span = exporter.finishedSpanItems.single()
                assertThat(span.attributes.get(key)).isEqualTo("unknown")
            }
    }

    @Test
    fun `skips a group when its memory basis or processor count is already present`() {
        val spans = InMemorySpanExporter.create()
        val logs = InMemoryLogRecordExporter.create()
        val tracer =
            SdkTracerProvider
                .builder()
                .addSpanProcessor(ProcessUsageSpanProcessor(manager))
                .addSpanProcessor(SimpleSpanProcessor.create(spans))
                .build()
                .get("test")
        val logger =
            SdkLoggerProvider
                .builder()
                .addLogRecordProcessor(ProcessUsageLogRecordProcessor(manager))
                .addLogRecordProcessor(SimpleLogRecordProcessor.create(logs))
                .build()
                .get("test")
        val basis = Attributes.of(PROCESS_MEMORY_BASIS_KEY, "pss")
        val count = Attributes.of(PROCESS_CPU_COUNT_KEY, 2L)

        for (existing in listOf(basis, count)) {
            tracer
                .spanBuilder("span")
                .setAllAttributes(existing)
                .startSpan()
                .end()
            logger.logRecordBuilder().setAllAttributes(existing).emit()
        }

        val (spanBasis, spanCount) = spans.finishedSpanItems.map { it.attributes }
        val (logBasis, logCount) = logs.finishedLogRecordItems.map { it.attributes }
        for (attributes in listOf(spanBasis, logBasis)) {
            assertThat(attributes.get(PROCESS_MEMORY_BASIS_KEY)).isEqualTo("pss")
            assertThat(attributes.get(PROCESS_MEMORY_USAGE_KEY)).isNull()
            assertThat(attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
        }
        for (attributes in listOf(spanCount, logCount)) {
            assertThat(attributes.get(PROCESS_CPU_COUNT_KEY)).isEqualTo(2L)
            assertThat(attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isNull()
            assertThat(attributes.get(PROCESS_CPU_USED_TIME_KEY)).isNull()
            assertThat(attributes.get(PROCESS_CPU_AVAILABLE_TIME_KEY)).isNull()
            assertThat(attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
        }
    }

    @Test
    fun `only stamps crashes from the current process`() {
        val exporter = InMemoryLogRecordExporter.create()
        val provider =
            SdkLoggerProvider
                .builder()
                .addLogRecordProcessor(ProcessUsageLogRecordProcessor(manager))
                .addLogRecordProcessor(SimpleLogRecordProcessor.create(exporter))
                .build()

        val recovery = provider.get("io.opentelemetry.native-crash")
        recovery
            .logRecordBuilder()
            .setEventName("app.crash")
            .setTimestamp(Instant.now().minusSeconds(10))
            .emit()
        recovery
            .logRecordBuilder()
            .setEventName("device.crash")
            .setTimestamp(Instant.now())
            .emit()
        provider
            .get("io.opentelemetry.crash")
            .logRecordBuilder()
            .setEventName("app.crash")
            .emit()

        val (replayed, legacy, live) = exporter.finishedLogRecordItems
        assertThat(replayed.attributes.isEmpty).isTrue()
        assertThat(legacy.attributes.isEmpty).isTrue()
        assertThat(live.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
        assertThat(live.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
    }

    @Test
    fun `stamps log records and preserves existing readings`() {
        val exporter = InMemoryLogRecordExporter.create()
        val logger =
            SdkLoggerProvider
                .builder()
                .addLogRecordProcessor(ProcessUsageLogRecordProcessor(manager))
                .addLogRecordProcessor(SimpleLogRecordProcessor.create(exporter))
                .build()
                .get(PROCESS_USAGE_SCOPE)

        val key = AttributeKey.longKey(PROCESS_CPU_USED_TIME_KEY.key)
        logger.logRecordBuilder().setAttribute(key, 9L).emit()
        val custom = exporter.finishedLogRecordItems.single()
        assertThat(custom.attributes.get(key)).isEqualTo(9L)
        assertThat(custom.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isNull()
        exporter.reset()
        logger.logRecordBuilder().setBody("plain").emit()
        logger
            .logRecordBuilder()
            .setAttribute(PROCESS_CPU_UTILIZATION_KEY, 0.6)
            .setAttribute(PROCESS_MEMORY_USAGE_KEY, 5L)
            .emit()

        logger.logRecordBuilder().setAttribute(PROCESS_MEMORY_USAGE_KEY, 7L).emit()

        val (plain, preset, memoryOnly) = exporter.finishedLogRecordItems
        assertThat(plain.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
        assertThat(plain.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
        assertThat(preset.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.6)
        assertThat(preset.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(5L)
        assertThat(memoryOnly.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(7L)
        assertThat(memoryOnly.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
    }

    @Test
    fun `skips periodic events only from the process usage scope`() {
        val exporter = InMemoryLogRecordExporter.create()
        val provider =
            SdkLoggerProvider
                .builder()
                .addLogRecordProcessor(ProcessUsageLogRecordProcessor(manager))
                .addLogRecordProcessor(SimpleLogRecordProcessor.create(exporter))
                .build()

        provider
            .get(PROCESS_USAGE_SCOPE)
            .logRecordBuilder()
            .setEventName(APP_PROCESS_USAGE_EVENT_NAME)
            .setAttribute(PROCESS_MEMORY_USAGE_KEY, 5L)
            .emit()

        provider
            .get("app")
            .logRecordBuilder()
            .setEventName(APP_PROCESS_USAGE_EVENT_NAME)
            .emit()

        val (periodicEvent, appEvent) = exporter.finishedLogRecordItems
        assertThat(appEvent.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isEqualTo(0.1)
        assertThat(periodicEvent.attributes.get(PROCESS_CPU_UTILIZATION_KEY)).isNull()
        assertThat(periodicEvent.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(5L)
    }

    @Test
    fun `omits readings that are missing`() {
        reader.cpuTime = null
        reader.rss = null
        val manager = ProcessUsageManager(reader, Executor { it.run() }) { false }
        reader.advance(millis = 1000)
        val exporter = InMemorySpanExporter.create()
        SdkTracerProvider
            .builder()
            .addSpanProcessor(ProcessUsageSpanProcessor(manager))
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build()
            .get("test")
            .spanBuilder("span")
            .startSpan()
            .end()

        assertThat(
            exporter.finishedSpanItems
                .single()
                .attributes.isEmpty,
        ).isTrue()
    }
}
