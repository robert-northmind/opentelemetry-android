/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.processusage

import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_USAGE_KEY
import io.opentelemetry.api.common.AttributeKey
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
            .setAttribute(PROCESS_MEMORY_USAGE_KEY, 1L)
            .startSpan()
            .end()

        val (plain, preset) = exporter.finishedSpanItems
        assertThat(plain.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
        assertThat(preset.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(1L)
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
                .get("test")

        logger.logRecordBuilder().setBody("plain").emit()
        logger
            .logRecordBuilder()
            .setAttribute(PROCESS_MEMORY_USAGE_KEY, 5L)
            .emit()

        logger.logRecordBuilder().setAttribute(PROCESS_MEMORY_USAGE_KEY, 7L).emit()

        val (plain, preset, memoryOnly) = exporter.finishedLogRecordItems
        assertThat(plain.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(100L * 1024 * 1024)
        assertThat(preset.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(5L)
        assertThat(memoryOnly.attributes.get(PROCESS_MEMORY_USAGE_KEY)).isEqualTo(7L)
    }

    @Test
    fun `omits readings that are missing`() {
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
