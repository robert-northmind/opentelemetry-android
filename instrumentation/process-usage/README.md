# App CPU and memory

This incubating instrumentation adds process CPU and resident memory readings to spans and logs.
It is off by default. In the Android agent, annotate the function that initializes the SDK
with `@OptIn(Incubating::class)` and enable `processUsage` in the initializer.

```kotlin
import android.content.Context
import io.opentelemetry.android.Incubating
import io.opentelemetry.android.agent.OpenTelemetryRumInitializer

@OptIn(Incubating::class)
fun initializeTelemetry(context: Context) {
    OpenTelemetryRumInitializer.initialize(context) {
        httpExport { baseUrl = "https://collector.example.com" } // Use your collector URL.
        instrumentations {
            processUsage {
                enabled(true) // stamps spans and logs
            }
        }
    }
}
```

### Manual setup without the Android agent

Adding the module alone leaves stamping off. With an `OpenTelemetryRumBuilder`, register both
processors before calling `build()`. Use one instance so they share readings and the SDK
can stop the background worker on shutdown.

```kotlin
val processUsage = ProcessUsageInstrumentation()
builder.addInstrumentation(
    processUsage,
    spanProcessor = processUsage.createSpanProcessor(),
    logRecordProcessor = processUsage.createLogRecordProcessor(),
)
```

## Readings

| Attribute | Meaning |
| --- | --- |
| `process.cpu.utilization` | Used time divided by available time, from 0 to 1 |
| `process.cpu.used_time` | Process user and system CPU seconds in the window, from `Process.getElapsedCpuTime()` |
| `process.cpu.available_time` | Elapsed seconds including sleep, times `Runtime.availableProcessors()` at the window end |
| `process.memory.usage` | Resident set size in bytes, from `VmRSS` in `/proc/self/status` |

The [development conventions](../../semconv/model/android/process-usage.yaml) define these attributes.

CPU is omitted when the processor count differs between the start and end of a window.
CPU utilization reflects the entire app process. One busy core out of eight gives a utilization
of 0.125. A slow span can have low CPU utilization if it spends most of its time waiting.
The reading cannot tell how much CPU the span itself used.

### Stamping

Readings reflect when the processor runs, even for backdated spans or logs.
The main thread queues refreshes and uses cached readings up to a minute old.
Other threads refresh directly at most once per second. CPU requires two samples
at most a minute apart. A queued refresh can leave the previous window on the record.

Native crash reports replayed on the next launch skip stamping because they describe an earlier process.
Missing readings are omitted. Existing attributes are preserved. If any CPU attribute is
already present, including `process.cpu.count`, the processor skips the whole CPU group to keep
the measurement consistent. It skips memory if `process.memory.usage` or `process.memory.basis`
is present.
