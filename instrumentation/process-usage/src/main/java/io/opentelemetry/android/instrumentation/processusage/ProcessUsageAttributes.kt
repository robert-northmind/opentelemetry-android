/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.processusage

import io.opentelemetry.android.semconv.ProcessAttributes.PROCESS_MEMORY_USAGE_KEY
import io.opentelemetry.api.common.AttributeKey

internal inline fun ProcessUsageManager.stamp(
    has: (AttributeKey<*>) -> Boolean,
    putMemory: (AttributeKey<Long>, Long) -> Unit,
) {
    if (!has(PROCESS_MEMORY_USAGE_KEY)) memoryUsage?.let { putMemory(PROCESS_MEMORY_USAGE_KEY, it) }
}
