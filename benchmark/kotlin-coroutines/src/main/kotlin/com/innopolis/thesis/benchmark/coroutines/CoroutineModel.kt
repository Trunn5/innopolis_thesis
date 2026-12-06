package com.innopolis.thesis.benchmark.coroutines

import com.innopolis.thesis.benchmark.harness.ConcurrencyModel
import com.innopolis.thesis.benchmark.harness.CpuWork
import com.innopolis.thesis.benchmark.harness.RequestTimedOutException
import com.innopolis.thesis.benchmark.harness.ResultSink
import com.innopolis.thesis.benchmark.harness.StubExternalService
import com.innopolis.thesis.benchmark.harness.WorkerBuffer
import com.innopolis.thesis.benchmark.harness.Workload
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Coroutines run on a fixed dispatcher. stub.call() blocks that dispatcher thread.
 * The parent runBlocking stays on the caller thread, so it does not occupy a worker.
 */
class CoroutineModel(poolSize: Int) : ConcurrencyModel {

    private val dispatcher: ExecutorCoroutineDispatcher

    init {
        require(poolSize >= 1) { "pool-size must be >= 1" }
        val threadId = AtomicInteger()
        val pool = Executors.newFixedThreadPool(poolSize) { task ->
            Thread(task, "kotlin-worker-${threadId.incrementAndGet()}").apply { isDaemon = true }
        }
        dispatcher = pool.asCoroutineDispatcher()
    }

    override fun name(): String = "kotlin-coroutines"

    override fun run(workers: Int, deadlineNanos: Long, workload: Workload, sink: ResultSink) {
        runBlocking {
            coroutineScope {
                repeat(workers) {
                    launch(dispatcher) {
                        val buffer = WorkerBuffer()
                        try {
                            while (System.nanoTime() < deadlineNanos) {
                                val arrivalNanos = System.nanoTime()
                                try {
                                    yield()
                                    val wait = handle(workload, buffer, arrivalNanos)
                                    buffer.recordSuccess(System.nanoTime() - arrivalNanos, wait)
                                } catch (ex: RequestTimedOutException) {
                                    buffer.recordTimeout()
                                } catch (ex: CancellationException) {
                                    throw ex
                                } catch (ex: Exception) {
                                    buffer.recordFailure()
                                }
                            }
                        } finally {
                            buffer.flushTo(sink)
                        }
                    }
                }
            }
        }
    }

    private suspend fun handle(workload: Workload, buffer: WorkerBuffer, arrivalNanos: Long): Long {
        CpuWork.run(workload.computeIterations(), buffer)
        if (workload.fanOut()) {
            return fanOutCalls(workload, arrivalNanos)
        }
        if (workload.nonBlockingWait()) {
            return asyncExternalCalls(workload, arrivalNanos)
        }
        var wait = 0L
        repeat(workload.externalCallCount()) {
            wait += workload.external().call()
        }
        return wait
    }

    private suspend fun asyncExternalCalls(workload: Workload, arrivalNanos: Long): Long {
        val body: suspend () -> Long = {
            var wait = 0L
            repeat(workload.externalCallCount()) {
                wait += awaitCall(workload.external().callAsync())
            }
            wait
        }
        if (workload.timeoutNanos() == 0L) return body()
        val remainingNanos = workload.timeoutNanos() - (System.nanoTime() - arrivalNanos)
        if (remainingNanos <= 0L) throw RequestTimedOutException()
        return try {
            withTimeout(maxOf(1L, (remainingNanos + 999_999L) / 1_000_000L)) { body() }
        } catch (ex: kotlinx.coroutines.TimeoutCancellationException) {
            throw RequestTimedOutException()
        }
    }

    private suspend fun fanOutCalls(workload: Workload, arrivalNanos: Long): Long {
        val calls = List(workload.externalCallCount()) { workload.external().callAsync() }
        return try {
            val body: suspend () -> Long = {
                coroutineScope {
                    calls.map { call -> async { awaitCall(call) } }.sumOf { it.await() }
                }
            }
            if (workload.timeoutNanos() == 0L) {
                body()
            } else {
                val remainingNanos = workload.timeoutNanos() - (System.nanoTime() - arrivalNanos)
                if (remainingNanos <= 0L) throw RequestTimedOutException()
                withTimeout(maxOf(1L, (remainingNanos + 999_999L) / 1_000_000L)) { body() }
            }
        } catch (ex: RequestTimedOutException) {
            calls.forEach { it.cancel() }
            throw ex
        } catch (ex: kotlinx.coroutines.TimeoutCancellationException) {
            calls.forEach { it.cancel() }
            throw RequestTimedOutException()
        } catch (ex: CancellationException) {
            calls.forEach { it.cancel() }
            throw ex
        }
    }

    private suspend fun awaitCall(call: StubExternalService.AsyncCall): Long =
        suspendCancellableCoroutine { continuation ->
            call.completion().whenComplete { value, error ->
                if (error == null) {
                    continuation.resume(value ?: 0L)
                } else {
                    continuation.resumeWithException(error)
                }
            }
            continuation.invokeOnCancellation { call.cancel() }
        }

    override fun close() {
        dispatcher.close()
    }
}
