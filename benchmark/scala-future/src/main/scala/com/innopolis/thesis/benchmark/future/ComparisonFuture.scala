package com.innopolis.thesis.benchmark.future

import com.innopolis.thesis.benchmark.harness.{ComparisonAdapter, ComparisonService}
import java.util.concurrent.{CompletableFuture, Executors}
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.FutureConverters.*

final class ComparisonFuture(async: Boolean) extends ComparisonAdapter {
  private val pool = Executors.newFixedThreadPool(if (async) 8 else 32)
  private given ExecutionContext = ExecutionContext.fromExecutor(pool)

  override def submit(r: ComparisonService#Request): CompletableFuture[Void] = {
    val task = if (async) Future(r.compute()).flatMap(_ => r.async().asScala)
      else Future[Void] { r.compute(); r.blocking(); null }
    task.asJava.toCompletableFuture
  }

  override def close(): Unit = pool.close()
}
