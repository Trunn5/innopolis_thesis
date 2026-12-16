package com.innopolis.thesis.benchmark.future

import com.innopolis.thesis.benchmark.harness.{ComparisonAdapter, ComparisonService}
import java.util.concurrent.{CompletableFuture, Executors}
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.FutureConverters.*

final class ComparisonFuture(async: Boolean, workers: Int) extends ComparisonAdapter {
  def this(async: Boolean) = this(async, 32)
  private val pool = Executors.newFixedThreadPool(if (async) 8 else workers)
  private given ExecutionContext = ExecutionContext.fromExecutor(pool)

  override def submit(r: ComparisonService#Request): CompletableFuture[Void] = {
    val task = if (async) Future(r.compute()).flatMap(_ => r.async().asScala)
      else Future[Void] { r.compute(); r.blocking(); null }
    task.asJava.toCompletableFuture
  }

  override def close(): Unit = pool.close()
}
