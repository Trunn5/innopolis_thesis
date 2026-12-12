package com.innopolis.thesis.benchmark.coroutines

import com.innopolis.thesis.benchmark.harness.ComparisonAdapter
import com.innopolis.thesis.benchmark.harness.ComparisonService
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.future.await

class ComparisonCoroutine(private val async: Boolean) : ComparisonAdapter {
    private val dispatcher = Executors.newFixedThreadPool(8).asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    override fun submit(r: ComparisonService.Request): CompletableFuture<Void> {
        val result = CompletableFuture<Void>()
        scope.launch {
            try {
                r.compute()
                if (async) r.async().await() else withContext(Dispatchers.IO) { r.blocking() }
                result.complete(null)
            } catch (e: Throwable) {
                result.completeExceptionally(e)
            }
        }
        return result
    }

    override fun close() {
        scope.cancel()
        dispatcher.close()
    }
}
