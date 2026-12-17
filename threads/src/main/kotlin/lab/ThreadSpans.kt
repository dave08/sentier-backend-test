package lab

import kotlinx.coroutines.ThreadContextElement
import opensavvy.sentier.Span
import opensavvy.sentier.coroutines.SentierContext
import opensavvy.sentier.threads.popCurrentSpan
import opensavvy.sentier.threads.pushCurrentSpan
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Mirror the current coroutine span for synchronous functions on every resume.
 * Experimental on JVM 0.3.0. The common contract forbids pushing a root,
 * although the JVM implementation accepts it. See the discussion in the README.
 */
@opensavvy.sentier.threads.DelicateSpanApi
object ThreadSpans : AbstractCoroutineContextElement(Key), ThreadContextElement<Span?> {
    private object Key : CoroutineContext.Key<ThreadSpans>

    override fun updateThreadContext(context: CoroutineContext): Span? =
        context[SentierContext]?.span?.also(::pushCurrentSpan)

    override fun restoreThreadContext(context: CoroutineContext, oldState: Span?) {
        if (oldState != null) popCurrentSpan(oldState)
    }
}
