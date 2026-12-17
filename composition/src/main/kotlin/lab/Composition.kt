package lab

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.withContext
import opensavvy.sentier.Sentier
import opensavvy.sentier.SentierConfig
import opensavvy.sentier.SentierValues
import opensavvy.sentier.Span
import opensavvy.sentier.common.noOp
import opensavvy.sentier.coroutines.asCoroutineContext
import kotlin.coroutines.CoroutineContext

/**
 * A failed start silences just that destination's subtree. An event or end failure
 * leaves the other callbacks intact. Slot indices follow the supplied order.
 * Each destination receives the same configuration function, so keep it repeatable.
 */
fun Sentier.Companion.fanOut(
    vararg destinations: Sentier,
    onFailure: (index: Int, error: Throwable) -> Unit = { _, _ -> },
): Sentier = if (destinations.isEmpty()) noOp() else FanOut(destinations.toList(), onFailure)

private class FanOut(
    val destinations: List<Sentier>,
    val report: (Int, Throwable) -> Unit,
) : Sentier {
    private inline fun <T> attempt(index: Int, action: () -> T): T? = try {
        action()
    } catch (error: Throwable) {
        error.rethrowIfFatal()
        try {
            report(index, error)
        } catch (reportingError: Throwable) {
            reportingError.rethrowIfFatal()
        }
        null
    }

    override fun createRootSpan(config: SentierConfig.() -> Unit): Span =
        Group(null, Array(destinations.size) { i -> attempt(i) { destinations[i].createRootSpan(config) } })

    private inner class Group(
        override val parent: Span?,
        private val slots: Array<Span?>,
    ) : TransparentSpan {
        override fun forceStart(values: SentierValues): Span =
            Group(this, Array(slots.size) { i -> attempt(i) { slots[i]?.forceStart(values) } })

        override fun forceEvent(values: SentierValues) {
            for (i in slots.indices) attempt(i) { slots[i]?.forceEvent(values) }
        }

        override fun forceEnd(values: SentierValues) {
            for (i in slots.indices) attempt(i) { slots[i]?.forceEnd(values) }
        }

        override fun <T : Any> lookup(query: SpanQuery<T>): T? {
            for (i in slots.indices) {
                val match = attempt(i) { slots[i]?.find(query) }
                if (match != null) return match
            }
            return null
        }
    }
}

@Suppress("DEPRECATION")
internal fun Throwable.rethrowIfFatal() {
    if (this is VirtualMachineError || this is ThreadDeath || this is LinkageError) throw this
}

/** Own just the root created here. A caller that already has a root can use asCoroutineContext(). */
suspend fun <T> Sentier.withRoot(
    vararg bridges: ThreadContextElement<*>,
    block: suspend CoroutineScope.() -> T,
): T {
    val root = createRootSpan()
    return try {
        var context: CoroutineContext = root.asCoroutineContext()
        for (bridge in bridges) context += bridge
        withContext(context, block)
    } finally {
        root.forceEnd(SentierValues.Empty)
    }
}
