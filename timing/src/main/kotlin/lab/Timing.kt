package lab

import opensavvy.sentier.AbstractSentierValue
import opensavvy.sentier.Sentier
import opensavvy.sentier.SentierConfig
import opensavvy.sentier.SentierValues
import opensavvy.sentier.Span
import opensavvy.sentier.with
import kotlin.time.Duration
import kotlin.time.TimeSource

/** Elapsed time of a task, available only at completion. */
object Elapsed : AbstractSentierValue<Duration>("lab.elapsed")

/** Start a timer after the underlying start callback, before returning control to the caller. */
fun Sentier.timed(clock: TimeSource = TimeSource.Monotonic): Sentier = object : Sentier {
    override fun createRootSpan(config: SentierConfig.() -> Unit): Span =
        TimedSpan(null, this@timed.createRootSpan(config), clock)
}

private class TimedSpan(
    override val parent: Span?,
    private val delegate: Span,
    private val clock: TimeSource,
) : TransparentSpan {
    private val start = clock.markNow()

    override fun forceStart(values: SentierValues): Span =
        TimedSpan(this, delegate.forceStart(values), clock)

    override fun forceEvent(values: SentierValues) = delegate.forceEvent(values)

    override fun forceEnd(values: SentierValues) =
        delegate.forceEnd(values.with(Elapsed) { start.elapsedNow() })

    override fun <T : Any> lookup(query: SpanQuery<T>): T? = delegate.find(query)
}
