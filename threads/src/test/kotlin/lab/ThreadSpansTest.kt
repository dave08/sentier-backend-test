@file:OptIn(opensavvy.sentier.threads.DelicateSpanApi::class)

package lab

import java.util.concurrent.Executors
import kotlinx.coroutines.*
import opensavvy.sentier.Sentier
import opensavvy.sentier.common.noOp
import opensavvy.sentier.coroutines.currentSpan
import opensavvy.sentier.coroutines.span
import opensavvy.sentier.threads.currentSpanOrNull as threadSpan
import opensavvy.sentier.threads.span as threadTask
import kotlin.test.*

class ThreadSpansTest {
    @Test
    fun cancellationRestoresTheReusedThread() = runBlocking {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { worker ->
            val started = CompletableDeferred<Boolean>()
            val job = launch(worker) {
                Sentier.fanOut(Sentier.noOp()).withRoot(ThreadSpans) {
                    span({ "waiting" }) {
                        started.complete(currentSpan() === threadSpan())
                        awaitCancellation()
                    }
                }
            }
            withTimeout(5_000) {
                assertTrue(started.await())
                job.cancelAndJoin()
            }
            withContext(worker) { assertNull(threadSpan()) }
        }
    }

    @Test
    fun nestedBlockingCallsAndWorkerReuse() = runBlocking {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { worker ->
            // A group provides distinct handles even when its only destination ignores data.
            Sentier.fanOut(Sentier.noOp()).withRoot(ThreadSpans) {
                val root = currentSpan()
                assertSame(root, threadSpan())
                span({ "operation" }) {
                    val task = currentSpan()
                    assertNotSame(root, task)
                    withContext(worker) {
                        yield()
                        assertSame(task, threadSpan())
                        assertFailsWith<IllegalStateException> {
                            threadTask({ "blocking" }) {
                                assertSame(task, threadSpan()?.parent)
                                error("stop")
                            }
                        }
                        assertSame(task, threadSpan())
                    }
                }
                assertSame(root, threadSpan())
            }
            assertNull(threadSpan())
            withContext(worker) { assertNull(threadSpan()) }
        }
    }
}
