package lab

import kotlinx.coroutines.runBlocking
import opensavvy.sentier.Sentier
import opensavvy.sentier.SentierConfig
import opensavvy.sentier.SentierValues
import opensavvy.sentier.Span
import opensavvy.sentier.coroutines.info
import opensavvy.sentier.coroutines.span
import opensavvy.sentier.data.Output
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

class TimingTest {
    @Test
    fun elapsedIsLocalToEachSpanAndLeavesTheOriginalOutputIntact() = runBlocking {
        val clock = TestTimeSource()
        val ends = mutableListOf<SentierValues>()
        val sink = object : Sentier, Span {
            override val parent: Span? = null
            override fun createRootSpan(config: SentierConfig.() -> Unit) = this
            override fun forceStart(values: SentierValues): Span {
                assertNull(values[Elapsed])
                return this
            }
            override fun forceEvent(values: SentierValues) = assertNull(values[Elapsed])
            override fun forceEnd(values: SentierValues) { ends.add(values) }
        }

        sink.timed(clock).withRoot {
            span({ "outer" }) {
                clock += 3.milliseconds
                val answer = span({ "inner" }) {
                    info { "ready" }
                    clock += 7.milliseconds
                    42
                }
                assertEquals(42, answer)
                clock += 2.milliseconds
                assertFailsWith<IllegalStateException> {
                    span({ "failed" }) {
                        clock += 1.milliseconds
                        error("boom")
                    }
                }
            }
        }

        assertEquals(listOf(7, 1, 13, 13).map { it.milliseconds }, ends.map { it[Elapsed]!! })
        assertEquals(42, ends[0][Output]?.getOrNull())
        assertTrue(ends[1][Output]!!.isFailure)
        assertNull(ends.last()[Output])
    }
}
