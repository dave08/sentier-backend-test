@file:OptIn(opensavvy.sentier.threads.DelicateSpanApi::class)

package lab

import io.opentelemetry.api.trace.Span as JavaSpan
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import opensavvy.sentier.Sentier
import opensavvy.sentier.SentierConfig
import opensavvy.sentier.SentierValues
import opensavvy.sentier.Span
import opensavvy.sentier.coroutines.currentSpan
import opensavvy.sentier.coroutines.info
import opensavvy.sentier.coroutines.span
import opensavvy.sentier.data.Message
import opensavvy.sentier.threads.currentSpan as threadSpan

fun main() {
    val exporter = InMemorySpanExporter.create()
    SdkTracerProvider.builder()
        .addSpanProcessor(SimpleSpanProcessor.create(exporter))
        .build().use { sdk ->
            val tracer = sdk.get("example")
            val tracing = OpenTelemetryDriver(tracer)
            val telemetry = Sentier.fanOut(Console, tracing).timed()
            val incoming = tracer.spanBuilder("request").setNoParent().startSpan()
            try {
                incoming.makeCurrent().use {
                    runBlocking {
                        telemetry.withRoot(tracing.bridge(), ThreadSpans) {
                            span({ "render" }) {
                                withContext(Dispatchers.Default) {
                                    span({ "layout" }) {
                                        check(currentSpan() === threadSpan())
                                        info { "font ready" }
                                        tracer.spanBuilder("java.draw").startSpan().end()
                                    }
                                }
                            }
                        }
                    }
                    check(JavaSpan.current() === incoming && incoming.isRecording)
                }
            } finally {
                incoming.end()
            }

            val spans = exporter.finishedSpanItems.associateBy { it.spanId }
            val chain = generateSequence(spans.values.single { it.name == "java.draw" }) {
                spans[it.parentSpanId]
            }.map { it.name }.toList().asReversed()
            check(chain == listOf("request", "render", "layout", "java.draw"))
            println(chain.joinToString(" -> "))
        }
}

private object Console : Sentier {
    override fun createRootSpan(config: SentierConfig.() -> Unit): Span = Entry(null, "root")

    private class Entry(override val parent: Span?, val name: String) : Span {
        override fun forceStart(values: SentierValues): Span = Entry(this, values[Message] ?: "task")
        override fun forceEvent(values: SentierValues) = println(values[Message])
        override fun forceEnd(values: SentierValues) = println("$name took ${values[Elapsed]}")
    }
}
