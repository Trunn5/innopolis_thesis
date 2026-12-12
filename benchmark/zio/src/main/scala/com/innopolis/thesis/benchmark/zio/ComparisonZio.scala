package com.innopolis.thesis.benchmark.zio

import com.innopolis.thesis.benchmark.harness.{ComparisonAdapter, ComparisonService}
import java.util.concurrent.{CompletableFuture, Executors, ThreadPoolExecutor}
import zio.{Executor, Runtime, Unsafe, ZIO}

final class ComparisonZio(async: Boolean) extends ComparisonAdapter {
  private val pool = Executors.newFixedThreadPool(8).asInstanceOf[ThreadPoolExecutor]
  private val executor = Executor.fromThreadPoolExecutor(pool)

  override def submit(r: ComparisonService#Request): CompletableFuture[Void] = {
    val result = new CompletableFuture[Void]()
    val io = if (async) ZIO.fromCompletionStage(r.async()).unit else ZIO.attemptBlocking(r.blocking())
    val task = (ZIO.attempt(r.compute()) *> io).onExecutor(executor)
      .foldCauseZIO(c => ZIO.succeed(result.completeExceptionally(c.squash)),
        _ => ZIO.succeed(result.complete(null)))
    Unsafe.unsafe { implicit unsafe => Runtime.default.unsafe.fork(task) }
    result
  }

  override def close(): Unit = pool.close()
}
