package lab

import io.opentelemetry.api.trace.Span as JavaSpan
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import opensavvy.sentier.Sentier
import opensavvy.sentier.common.withTime
import opensavvy.sentier.coroutines.info
import opensavvy.sentier.coroutines.span
import kotlin.test.*
import kotlin.time.Clock

class BridgeTest {
    private fun record(block: (Tracer) -> Unit): List<SpanData> {
        val exporter = InMemorySpanExporter.create()
        return SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build().use { provider ->
                block(provider.get("test"))
                exporter.finishedSpanItems
            }
    }

    private fun Tracer.request(block: () -> Unit) {
        val original = JavaSpan.current()
        val server = spanBuilder("request").setNoParent().startSpan()
        try {
            server.makeCurrent().use {
                block()
                assertSame(server, JavaSpan.current())
                assertTrue(server.isRecording)
            }
        } finally {
            server.end()
        }
        assertSame(original, JavaSpan.current())
    }

    @Test
    fun sharedDriverIsolatesRequestsAndFollowsChildrenThroughTwoWrappers() {
        val spans = record { tracer ->
            val tracing = OpenTelemetryDriver(tracer)
            val shared = Sentier.fanOut(Sentier.fanOut(), tracing).timed()
            Executors.newFixedThreadPool(4).asCoroutineDispatcher().use { workers ->
                runBlocking {
                    repeat(16) {
                        launch(workers) {
                            tracer.request {
                                runBlocking {
                                    shared.withRoot(tracing.bridge()) {
                                        span({ "parse" }) {
                                            withContext(Dispatchers.Default) {
                                                yield()
                                                span({ "layout" }) {
                                                    info { "ready" }
                                                    tracer.spanBuilder("java.draw").startSpan().end()
                                                }
                                            }
                                            tracer.spanBuilder("java.after").startSpan().end()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val traces = spans.groupBy { it.traceId }
        assertEquals(16, traces.size)
        for (trace in traces.values) {
            assertEquals(5, trace.size)
            val byName = trace.associateBy { it.name }
            fun id(name: String) = byName.getValue(name).spanId
            fun parent(name: String) = byName.getValue(name).parentSpanId
            assertEquals(id("request"), parent("parse"))
            assertEquals(id("parse"), parent("layout"))
            assertEquals(id("layout"), parent("java.draw"))
            assertEquals(id("parse"), parent("java.after"))
            assertEquals("ready", byName.getValue("layout").events.single().name)
        }
    }

    @Test
    fun bridgeSelectsItsOwnDriverEvenWhenAnotherTracerComesFirst() {
        val spans = record { tracer ->
            val first = OpenTelemetryDriver(tracer)
            val second = OpenTelemetryDriver(tracer)
            tracer.request {
                runBlocking {
                    Sentier.fanOut(first, second).timed().withRoot(second.bridge()) {
                        span({ "task" }) {
                            tracer.spanBuilder("implicit").startSpan().end()
                        }
                    }
                }
            }
        }
        // Synchronous export reflects the deterministic branch end order.
        val tasks = spans.filter { it.name == "task" }
        assertEquals(2, tasks.size)
        assertEquals(tasks[1].spanId, spans.single { it.name == "implicit" }.parentSpanId)
    }

    @Test
    fun opaqueDecoratorKeepsExplicitAncestryButHidesItFromJava() {
        val spans = record { tracer ->
            val tracing = OpenTelemetryDriver(tracer)
            val opaque = tracing.withTime(Clock.System)
            tracer.request {
                runBlocking {
                    opaque.withRoot(tracing.bridge()) {
                        span({ "outer" }) {
                            span({ "inner" }) {
                                withContext(Dispatchers.Default) {
                                    tracer.spanBuilder("implicit").startSpan().end()
                                }
                            }
                        }
                    }
                }
            }
        }.associateBy { it.name }

        assertEquals(spans.getValue("outer").spanId, spans.getValue("inner").parentSpanId)
        assertEquals(spans.getValue("request").spanId, spans.getValue("implicit").parentSpanId)
    }

    @Test
    fun failureMarksTheOwnedSpanAndCancellationLeavesStatusUnset() {
        val spans = record { tracer ->
            val tracing = OpenTelemetryDriver(tracer)
            tracer.request {
                runBlocking {
                    Sentier.fanOut(tracing).withRoot(tracing.bridge()) {
                        assertFailsWith<IllegalArgumentException> {
                            span({ "failed" }) { throw IllegalArgumentException("private input") }
                        }
                        assertFailsWith<CancellationException> {
                            span({ "cancelled" }) { throw CancellationException("stop") }
                        }
                        val value = span({ "ok" }) { "unexported result" }
                        assertEquals("unexported result", value)
                    }
                }
            }
        }.associateBy { it.name }

        assertEquals(StatusCode.ERROR, spans.getValue("failed").status.statusCode)
        assertEquals(StatusCode.UNSET, spans.getValue("cancelled").status.statusCode)
        assertEquals(StatusCode.UNSET, spans.getValue("request").status.statusCode)
        for (span in spans.values) {
            assertTrue(span.attributes.isEmpty)
            assertTrue(span.events.isEmpty())
            assertEquals("", span.status.description)
        }
    }
}
