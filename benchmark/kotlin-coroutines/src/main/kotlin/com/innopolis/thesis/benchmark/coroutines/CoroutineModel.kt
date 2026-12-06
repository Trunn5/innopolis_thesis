package com.innopolis.thesis.benchmark.coroutines

import com.innopolis.thesis.benchmark.harness.ConcurrencyModel
import com.innopolis.thesis.benchmark.harness.CpuWork
import com.innopolis.thesis.benchmark.harness.ResultSink
import com.innopolis.thesis.benchmark.harness.WorkerBuffer
import com.innopolis.thesis.benchmark.harness.Workload
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
                                val start = System.nanoTime()
                                try {
                                    val wait = handle(workload)
                                    buffer.recordSuccess(System.nanoTime() - start, wait)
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

    private fun handle(workload: Workload): Long {
        CpuWork.run(workload.computeIterations())
        var wait = 0L
        repeat(workload.externalCallCount()) {
            wait += workload.external().call()
        }
        return wait
    }

    override fun close() {
        dispatcher.close()
    }
}
