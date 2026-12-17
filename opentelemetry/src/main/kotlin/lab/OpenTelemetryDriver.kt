package lab

import io.opentelemetry.api.trace.Span as JavaSpan
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.context.Context
import io.opentelemetry.context.Scope
import kotlinx.coroutines.ThreadContextElement
import opensavvy.sentier.Sentier
import opensavvy.sentier.SentierConfig
import opensavvy.sentier.SentierValues
import opensavvy.sentier.Span
import opensavvy.sentier.coroutines.SentierContext
import opensavvy.sentier.data.Message
import opensavvy.sentier.data.Output
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * Borrow the Java context at each entry. A task owns its newly created SDK span.
 * Only use bounded public labels as messages. Results and exception text stay out of OTel.
 */
class OpenTelemetryDriver(private val tracer: Tracer) : Sentier {
    override fun createRootSpan(config: SentierConfig.() -> Unit): Span =
        Node(this, null, Context.current(), null)

    private val ownContext = SpanQuery { candidate ->
        (candidate as? Node)?.takeIf { it.owner === this }?.context
    }

    /** Create once per request, while the incoming Java context is current. */
    fun bridge(): ThreadContextElement<Scope?> = Bridge(ownContext, Context.current())

    private class Node(
        val owner: OpenTelemetryDriver,
        override val parent: Span?,
        val context: Context,
        val owned: JavaSpan?,
    ) : Span {
        override fun forceStart(values: SentierValues): Span {
            val child = owner.tracer.spanBuilder(values[Message] ?: "task")
                .setParent(context)
                .startSpan()
            return try {
                Node(owner, this, context.with(child), child)
            } catch (failure: Throwable) {
                child.end()
                throw failure
            }
        }

        override fun forceEvent(values: SentierValues) {
            val label = values[Message] ?: return
            JavaSpan.fromContext(context).addEvent(label)
        }

        override fun forceEnd(values: SentierValues) {
            val span = owned ?: return
            try {
                val failure = values[Output]?.exceptionOrNull()
                if (failure != null && failure !is CancellationException) span.setStatus(StatusCode.ERROR)
            } finally {
                span.end()
            }
        }
    }

    private class Bridge(
        val query: SpanQuery<Context>,
        val fallback: Context,
    ) : AbstractCoroutineContextElement(Key), ThreadContextElement<Scope?> {
        companion object Key : CoroutineContext.Key<Bridge>

        override fun updateThreadContext(context: CoroutineContext): Scope? {
            val selected = try {
                context[SentierContext]?.span?.find(query)
            } catch (_: Exception) {
                null
            }
            return (selected ?: fallback).makeCurrent()
        }

        override fun restoreThreadContext(context: CoroutineContext, oldState: Scope?) {
            oldState?.close()
        }
    }
}
