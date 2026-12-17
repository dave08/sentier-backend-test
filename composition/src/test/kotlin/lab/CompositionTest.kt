package lab

import kotlinx.coroutines.runBlocking
import opensavvy.sentier.Sentier
import opensavvy.sentier.SentierConfig
import opensavvy.sentier.SentierValues
import opensavvy.sentier.Span
import opensavvy.sentier.coroutines.currentSpan
import opensavvy.sentier.coroutines.currentSpanOrNull
import opensavvy.sentier.coroutines.info
import opensavvy.sentier.coroutines.span
import opensavvy.sentier.data.Message
import opensavvy.sentier.data.Output
import kotlin.test.*

class CompositionTest {
    @Test
    fun emptyCompositionInstallsAnInertRootAndRestoresTheCaller() = runBlocking {
        Sentier.fanOut().withRoot {
            info { "ready" }
            assertEquals(7, span({ "sample" }) { 7 })
        }
        assertNull(currentSpanOrNull())
    }

    @Test
    fun failedStartOnlySuppressesOneSubtree() = runBlocking {
        val healthy = Recorder()
        val flaky = Recorder("first")
        val failures = mutableListOf<Int>()
        val broken = object : Sentier {
            override fun createRootSpan(config: SentierConfig.() -> Unit): Span = error("offline")
        }
        Sentier.fanOut(broken, flaky, healthy) { slot, _ -> failures.add(slot) }.withRoot {
            val root = currentSpan()
            span({ "first" }) {
                assertSame(root, currentSpan().parent)
                span({ "inner" }) { info { "hello" } }
            }
            span({ "second" }) { 42 }
        }
        assertEquals(listOf(0, 1), failures)
        assertEquals(listOf("second", "root"), flaky.closed)
        assertEquals(listOf("inner", "first", "second", "root"), healthy.closed)
        assertEquals(listOf("hello"), healthy.events)
        assertEquals(42, healthy.results["second"]?.getOrNull())
    }

    @Test
    fun throwingObserverAndReporterCannotRetryBusinessWorkOrReplaceItsError() = runBlocking {
        val broken = Recorder(failCallbacks = true)
        val healthy = Recorder()
        var calls = 0
        class ApplicationFailure(val code: Int) : Exception()
        val original = ApplicationFailure(3)
        val guarded = Sentier.fanOut(broken, healthy) { _, _ -> error("reporting failed") }
        guarded.withRoot {
            val result = span({ "ok" }) {
                calls++
                info { "progress" }
                42
            }
            assertEquals(42, result)
            val caught = assertFailsWith<ApplicationFailure> {
                span({ "fail" }) {
                    calls++
                    throw original
                }
            }
            assertSame(original, caught)
        }
        assertEquals(2, calls)
        assertEquals(listOf("progress"), healthy.events)
        assertEquals(listOf("ok", "fail", "root"), broken.closed)
        assertEquals(broken.closed, healthy.closed)
        assertSame(original, healthy.results["fail"]?.exceptionOrNull())
    }

    @Test
    fun fatalLinkageErrorIsNotSwallowed() {
        val broken = object : Sentier {
            override fun createRootSpan(config: SentierConfig.() -> Unit): Span = throw LinkageError()
        }
        assertFailsWith<LinkageError> { Sentier.fanOut(broken).createRootSpan() }
    }

    private class Recorder(
        val skip: String? = null,
        val failCallbacks: Boolean = false,
    ) : Sentier {
        val closed = mutableListOf<String>()
        val events = mutableListOf<String>()
        val results = mutableMapOf<String, Result<Any?>?>()
        override fun createRootSpan(config: SentierConfig.() -> Unit): Span = Entry(null, "root")

        private inner class Entry(override val parent: Span?, val name: String) : Span {
            override fun forceStart(values: SentierValues): Span {
                val label = values[Message]!!
                if (label == skip) error("start")
                return Entry(this, label)
            }

            override fun forceEvent(values: SentierValues) {
                if (failCallbacks) error("event")
                events += values[Message]!!
            }

            override fun forceEnd(values: SentierValues) {
                closed += name
                if (failCallbacks) error("end")
                results[name] = values[Output]
            }
        }
    }
}
