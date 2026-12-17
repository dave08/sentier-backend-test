# Sentier Lab

Four small experiments for [OpenSavvy Sentier](https://gitlab.com/opensavvy/groundwork/sentier) 0.3.0 on Kotlin/JVM. This is an independent discussion repo. Everything runs locally with an in-memory OpenTelemetry exporter.

**Can a Java library see the right parent span after a Kotlin coroutine switches threads, even when decorators wrap the tracing driver?** The demo tests this with a tiny document renderer. The most interesting comparison is between a cooperating decorator and an opaque one in [BridgeTest](opentelemetry/src/test/kotlin/lab/BridgeTest.kt).

## Try it

Use a JDK 17 installation. The wrapper supplies Gradle 9.4.1. The build uses Kotlin 2.5.0, coroutines 1.11.0 and published Sentier artifacts. The first run needs a network connection for the build dependencies.

```sh
./gradlew test :demo:run
```

On Windows use `gradlew.bat test :demo:run`. The demo prints an event, elapsed times and a trace reconstructed from exported span IDs. It checks this last line before printing it.

```text
request -> render -> layout -> java.draw
```

## The experiment

The caller already has a Java request span. A shared Sentier driver sends observations to a console and an OpenTelemetry tracer. A timing decorator wraps both. Inside a nested task, a Java library starts a span without an explicit parent.

```kotlin
val tracing = OpenTelemetryDriver(tracer)
val telemetry = Sentier.fanOut(console, tracing).timed()

// At request entry, while the incoming Java context is current
telemetry.withRoot(tracing.bridge()) {
    span({ "render" }) {
        withContext(Dispatchers.Default) {
            span({ "layout" }) {
                tracer.spanBuilder("java.draw").startSpan().end()
            }
        }
    }
}
```

The [runnable example](demo/src/main/kotlin/lab/Demo.kt) also opts into the thread-stack experiment and checks that synchronous Kotlin code sees the same logical span.

| Module | Idea | Smallest useful starting point |
| --- | --- | --- |
| [composition](composition/src/main/kotlin/lab/Composition.kt) | Fan out to independent destinations. Contain failures at each callback and give a caller a scoped root. | [Failure and nesting tests](composition/src/test/kotlin/lab/CompositionTest.kt) |
| [timing](timing/src/main/kotlin/lab/Timing.kt) | Add one typed Kotlin `Duration` when a span ends. Leave individual events alone. | [Deterministic clock test](timing/src/test/kotlin/lab/TimingTest.kt) |
| [opentelemetry](opentelemetry/src/main/kotlin/lab/OpenTelemetryDriver.kt) | Borrow a Java parent, own SDK children and restore the selected driver’s context on each resume. | [Two drivers, concurrent requests and an opaque wrapper](opentelemetry/src/test/kotlin/lab/BridgeTest.kt) |
| [threads](threads/src/main/kotlin/lab/ThreadSpans.kt) | Mirror a coroutine span into Sentier’s existing JVM thread stack for synchronous calls. | [Thread reuse and cancellation](threads/src/test/kotlin/lab/ThreadSpansTest.kt) |

The [lookup proposal](composition/src/main/kotlin/lab/Lookup.kt) is deliberately small. A cooperating wrapper can forward a query to its delegates at the **same logical depth**. Looking up a parent would move one level up the trace. The query belongs to a specific tracing driver, so callers can choose which of two destinations controls implicit Java parenting.

| Wrapping the tracing driver | Sentier tasks nest correctly | Parent of an implicit Java call inside the inner task |
| --- | --- | --- |
| `fanOut(...).timed()` in this sample | Yes | Inner task |
| Sentier 0.3.0 `withTime(Clock.System)` outside the driver | Yes | Incoming request |

The second case is a passing test of a known limitation. The upstream decorator has no reason to know about this experimental lookup. A practical alternative is to keep opaque decorators on other branches.

## Questions for upstream

1. Should failure isolation be an optional per-destination decorator, a policy of fan-out, or both?
2. Is an end-only elapsed duration useful alongside wall-clock timestamps? Should consumers be able to opt out before a timer starts?
3. Is there a narrower way to forward a driver-specific context through wrappers without exposing delegate spans to a query?
4. Should a JVM bridge be allowed to bind a root on a fresh thread? The common thread API documentation and the JVM implementation currently differ.

See [design notes](DESIGN.md) for the failure policy, limitations and test boundaries. No framework, agent, collector, credentials or external service is needed to run the examples.
