# Process memory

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

Spans and log records receive `process.memory.usage` in bytes (VmRSS from `/proc/self/status`).
The main thread schedules a background refresh and reuses readings up to one minute old.
Other threads refresh at most once per second. Missing readings are omitted. Existing
values and native crashes replayed from an earlier process are left alone.
