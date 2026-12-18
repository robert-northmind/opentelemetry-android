/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.processusage

import io.opentelemetry.context.Context
import io.opentelemetry.sdk.trace.ReadWriteSpan
import io.opentelemetry.sdk.trace.ReadableSpan
import io.opentelemetry.sdk.trace.SpanProcessor

/** Adds CPU and memory readings to every span as it starts, leaving alone those it carries. */
internal class ProcessUsageSpanProcessor(
    private val manager: ProcessUsageManager,
) : SpanProcessor {
    override fun onStart(
        parentContext: Context,
        span: ReadWriteSpan,
    ) {
        val keys = span.attributes.asMap().keys
        manager.stamp(
            has = { key -> keys.any { it.key == key.key } },
            putCpu = span::setAttribute,
            putMemory = span::setAttribute,
        )
    }

    override fun isStartRequired(): Boolean = true

    override fun onEnd(span: ReadableSpan) {
        // nop
    }

    override fun isEndRequired(): Boolean = false
}
