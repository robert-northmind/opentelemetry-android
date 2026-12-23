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
import io.opentelemetry.api.common.AttributeKey

internal val MEMORY_KEYS = listOf(PROCESS_MEMORY_USAGE_KEY, PROCESS_MEMORY_BASIS_KEY)
internal val CPU_KEYS =
    listOf(PROCESS_CPU_UTILIZATION_KEY, PROCESS_CPU_USED_TIME_KEY, PROCESS_CPU_AVAILABLE_TIME_KEY, PROCESS_CPU_COUNT_KEY)

internal inline fun CpuReading.writeCpu(put: (AttributeKey<Double>, Double) -> Unit) {
    put(PROCESS_CPU_UTILIZATION_KEY, utilization)
    put(PROCESS_CPU_USED_TIME_KEY, usedTime)
    put(PROCESS_CPU_AVAILABLE_TIME_KEY, availableTime)
}

/** The CPU attributes form one measurement, as do the memory attributes. Skip a group if any of its keys is present. */
internal inline fun ProcessUsageManager.stamp(
    has: (AttributeKey<*>) -> Boolean,
    putCpu: (AttributeKey<Double>, Double) -> Unit,
    putMemory: (AttributeKey<Long>, Long) -> Unit,
) {
    if (MEMORY_KEYS.none(has)) memoryUsage?.let { putMemory(PROCESS_MEMORY_USAGE_KEY, it) }
    if (CPU_KEYS.none(has)) cpu?.writeCpu(putCpu)
}
