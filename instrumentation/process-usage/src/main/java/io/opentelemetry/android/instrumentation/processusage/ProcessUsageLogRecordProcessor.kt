/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.processusage

import io.opentelemetry.context.Context
import io.opentelemetry.sdk.logs.LogRecordProcessor
import io.opentelemetry.sdk.logs.ReadWriteLogRecord

private const val NATIVE_CRASH_SCOPE = "io.opentelemetry.native-crash"

internal class ProcessUsageLogRecordProcessor(
    private val manager: ProcessUsageManager,
) : LogRecordProcessor {
    override fun onEmit(
        context: Context,
        logRecord: ReadWriteLogRecord,
    ) {
        // Native crashes are replayed on the next launch, in a different process.
        if (logRecord.instrumentationScopeInfo.name == NATIVE_CRASH_SCOPE) return
        val keys = logRecord.attributes.asMap().keys
        manager.stamp(
            has = { key -> keys.any { it.key == key.key } },
            putCpu = logRecord::setAttribute,
            putMemory = logRecord::setAttribute,
        )
    }
}
