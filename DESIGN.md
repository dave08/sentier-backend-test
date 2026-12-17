# Design notes

## Entry and ownership

Construct drivers once. Create a fresh root for each logical operation while the incoming context is current. The helper owns that Sentier root. A Java server span borrowed through the OpenTelemetry API remains owned by its caller.

The helper installs the root with Sentier’s existing `asCoroutineContext()`. Structured coroutine children finish before the root is ended. Code that already has a Sentier span can use the regular `span { … }` overloads directly. An empty `Sentier.fanOut()` uses the upstream no-op driver, which still provides a context for Sentier calls.

This demo models an incoming request with an SDK span and keeps the Java scope on its opening thread. The coroutine bridge takes care of dispatcher switches. Create the bridge at entry, since it captures a fallback context. A detached job should establish its own scope. Carrying the whole request context into it can retain unrelated request data.

## Failure boundaries

Fan-out keeps one slot per destination, including inactive slots. Children preserve the same slot order. Each destination receives the supplied configuration function separately. Its effects should be repeatable.

| Callback failure | Local policy |
| --- | --- |
| Root creation or child start | Report the index and leave that slot inactive for this subtree. A sibling can try again after a failed child start. |
| Event or end | Report it and continue to later slots. |
| Failure reporter | Ignore ordinary reporter errors to avoid recursion. |
| JVM fatal error, thread death or linkage error | Propagate it. |

Use `Sentier.fanOut(driver)` to protect even one destination. The boundary covers synchronous driver callbacks. It never retries the application block. A cancellation thrown by the application still propagates. An exception from a synchronous recorder, including a recorder's own cancellation exception, is treated as a recorder failure.

The root helper assumes a reliable outermost driver. A throwing outer decorator can bypass the boundary. Slow callbacks still run inline. Use thread-safe destinations and reporters. An implementation that allocates a resource and then throws before returning a span must clean up that resource itself.

The official [explicit builder](https://gitlab.com/opensavvy/groundwork/sentier/-/blob/0.3.0/api-explicit/src/commonMain/kotlin/explicit/ExtensionBased.kt) owns ordinary child finalization. The sample keeps `Output.enabled` at its default. With it disabled in 0.3.0, the builder can run the body with its parent instead of its new child. The example does not change global configuration to work around that behavior.

## Timing and allocation

The [upstream time decorator](https://gitlab.com/opensavvy/groundwork/sentier/-/blob/0.3.0/api-explicit/src/commonMain/kotlin/common/StandardValues.kt) attaches wall-clock instants. The timing experiment measures elapsed time on a monotonic clock. A mark is taken after the delegate returns a span. Its duration is attached before the end callback, including on failure. The timer for a parent includes its children.

Placing `timed()` outside fan-out gives every destination the same duration. Placing it on one branch limits who sees it. Wrapping nested spans adds a handle and a clock mark. A generic time source and typed values can introduce boxing. The example favors a test clock and clear semantics. It makes no allocation or throughput claim.

A separate optimization question is whether the explicit builder could accept an already prepared, immutable start value for repeated operations. Precomputing constant labels could avoid adding the same message node every time. It would also need documented behavior when individual values are disabled. Dynamic data and exceptions must stay local to the operation.

## Context lookup

A Sentier span can represent several destinations. The OTel driver already knows its own Java context. The bridge needs to recover it from the currently active logical span on each resume. `Span.find` checks the current handle, then asks cooperating wrappers to search their delegates. Each group returns the first match in declaration order. Select one driver for the bridge and register that instance only once.

A query can access raw delegate spans. It must be cheap, side-effect free and trusted. Wrapper graphs must be acyclic. A typed key for an exported feature could narrow this API. The current version deliberately keeps that tradeoff visible. An opaque boundary falls back to the Java context captured at entry, which can give an implicit Java child a different parent from the explicit Sentier child.

Only one bridge should write the current Java context in a scope. A competing context element may override it. Arbitrary executors and callbacks outside the coroutine need separate propagation. This prototype assumes a working SDK context storage implementation and balanced scope closure.

The OTel driver uses messages as names and events. Use stable, non-sensitive labels. It marks ordinary failures as errors and leaves cancellation status unset. It does not export arbitrary results or exception messages. Other configured destinations still see the original Sentier values.

## Thread-stack question

The optional `ThreadSpans` experiment requires explicit opt-in to `DelicateSpanApi`. Sentier 0.3.0’s [common KDoc](https://gitlab.com/opensavvy/groundwork/sentier/-/blob/0.3.0/api-threads/src/commonMain/kotlin/CurrentSpan.kt) forbids pushing or popping a root. Its [JVM implementation](https://gitlab.com/opensavvy/groundwork/sentier/-/blob/0.3.0/api-threads/src/jvmMain/kotlin/CurrentSpanJvm.kt) accepts a balanced root pair. The tests record that observed behavior for this version.

Pinning a root this way needs clarification before production use. A supported scoped installation primitive would avoid depending on stack internals. The experiment is one-way. It lets synchronous Sentier code see the current coroutine span. A child created only by the synchronous thread API does not update the coroutine context or the OTel bridge.
