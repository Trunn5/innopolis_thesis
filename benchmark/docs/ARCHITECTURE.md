# Архитектура бенчмарка

Рабочий план реализации. Сначала правим этот документ, потом код. Если код разошёлся с документом — чиним одно из двух в том же коммите.

## Назначение

Сравнение пяти моделей конкурентности на **одной логике запроса**: CPU → параллельные вызовы stub → опционально отмена по таймауту.

**Harness** задаёт общие условия прогона: stub (задержка, лимит слотов), параметры запроса, in-flight, прогрев и окно измерения, приёмник метрик. **Модель** решает только *механику*: на чём крутить worker’ы, как параллелить fan-out, как отменять.

## От вопросов к сценариям

| RQ / гипотеза | Сценарий | Что смотрим |
|---|---|---|
| RQ1, H1: что насыщается первым — пул или лимит stub | `io-below`, `io-pool-bound`, `io-stub-bound` + развёртка `pool × limit × in-flight` | throughput, peak occupied slots, ожидание слота |
| RQ2, H2: CPU-only сходится, остаются накладные расходы | `cpu` | throughput, OS-потоки, CPU, heap |
| RQ3: tail latency при in-flight > лимита | `io-stub-bound` с ростом in-flight | p95/p99 при сопоставимом throughput |
| RQ4, H4: освобождает ли отмена слоты и братские вызовы | `fanout`, `cancel` | занятые слоты при таймауте, «хвост» вызовов после отмены |
| RQ5: предсказывает ли простая оценка узкое место | все IO-сценарии | измеренный throughput vs `min(pool / t_req, N / D)` |

## Слои и модули

| Каталог | Роль |
|---|---|
| `harness/` (Java) | `StubExternalService`, `Workload`, `CpuWork`, `ConcurrencyModel`, `Meter`, `MetricsCollector`, `ResultSink`, CSV, `LiveStatus` |
| `platform/` | фиксированный пул платформенных потоков, блокирующий запрос |
| `virtual/` | виртуальный поток на worker’а, тот же блокирующий запрос |
| `scala-future/` | `Future` на фиксированном `ExecutionContext` |
| `zio/` | файберы на фиксированном пуле |
| `kotlin-coroutines/` | корутины на фиксированном dispatcher |
| `runner/` | CLI (`Main`), пресеты сценариев, страница с живыми прогонами (`DashboardMain`) |
| `run-matrix.sh`, `docker-matrix.sh` | матрица прогонов → `results/*.csv` (`results/` в `.gitignore`) |

Зависимости только в одну сторону: `harness` ← модели ← `runner`. `harness` не знает ни одной модели, модели не знают друг о друге, `runner` собирает всё вместе.

## Как проходит один прогон

```
runner/Main
 ├─ new StubExternalService(D, N)            один stub на прогон
 ├─ new Workload(cpuIterations, calls, stub)  что делает один запрос
 ├─ model = createModel(--model, --pool-size) одна из пяти ConcurrencyModel
 └─ new Meter(stub).measure(model, RunConfig, workload, LiveStatus)
      │
      ├─ 1. поток metrics-sampler, раз в 100 мс:
      │       ThreadMXBean.threadCount, stub.occupiedSlots → MetricsCollector.sample
      ├─ 2. прогрев:   model.run(inFlight, deadline, workload, DiscardSink)
      ├─ 3. сброс:     MetricsCollector, пик слотов stub, счётчик WorkerBuffer
      ├─ 4. измерение: model.run(inFlight, deadline, workload, MetricsCollector)
      └─ 5. summarize → RunResult (p50/p95/p99, throughput, …) → stdout, CSV

внутри model.run — in-flight worker-циклов, каждый до дедлайна:
      arrival = nanoTime
      submit request to the model executor
      CpuWork.run(…); wait = stub.call() …        тело запроса, своё у каждой модели
      record finish − arrival                 очередь executor'а входит в latency
      WorkerBuffer.recordSuccess(finish - arrival, wait)
  при выходе из цикла: WorkerBuffer.flushTo(sink)  один раз, без общей блокировки на каждый запрос
```

Модель отвечает только за то, что внутри `model.run`. Время, прогрев, сбор и агрегацию делает `Meter`.

## Классы

Колонка «Шаг» — номер коммита из раздела «Статус и итерации», в котором класс появляется.

### `harness`: контракт между измерителем и моделью

| Класс | Что это | Ответственность | Шаг |
|---|---|---|---|
| `ConcurrencyModel` | интерфейс | `name()`, `run(workers, deadlineNanos, workload, sink)` — запустить `workers` циклов до дедлайна и вернуться, когда все остановились; `close()` — освободить пул | 1 |
| `Workload` | неизменяемые данные | параметры одного запроса: `computeIterations`, `externalCallCount`, fan-out, таймаут и ссылка на stub. Один экземпляр на прогон, общий для всех моделей | 1 |
| `ResultSink` | интерфейс | куда worker сдаёт свои замеры: `addWorker(latencies, waits, failures, timedOut)` | 1 |

### `harness`: нагрузка

| Класс | Что это | Ответственность | Шаг |
|---|---|---|---|
| `StubExternalService` | stub внешнего сервиса | `call()`: занять слот (справедливый `Semaphore` на `N`), `sleep(D)`, отпустить слот; `callAsync()` возвращает отменяемый handle. Считает занятые слоты, пик и занятость при отмене | 1 |
| `CpuWork` | статический метод | одинаковый CPU-цикл на `n` итераций; пишет в `WorkerBuffer` текущего worker'а, чтобы JIT не выбросил цикл и worker'ы не делили sink | 1 |

### `harness`: измерение

| Класс | Что это | Ответственность | Шаг |
|---|---|---|---|
| `Meter` | оркестратор прогона | шаги 1–5 из схемы выше; запускает и останавливает семплер; считает перцентили; пишет CSV | 1 |
| `Meter.RunConfig` | record | параметры прогона для отчёта: сценарий, pool, limit, D, k, fan-out, timeout, in-flight, длительность, прогрев, путь к CSV | 1 |
| `Meter.RunResult` | record | итог прогона: метрики нагрузки плюс `run_id`, `repeat_id` и provenance (JDK, commit, host/CPU, command, manifest); `csvHeader()`, `toCsvRow()` | 1 |
| `MetricsCollector` | `ResultSink` + хранилище | накапливает латентности и ожидания от всех worker’ов и семплы потоков/слотов; отдаёт средние и максимумы | 1 |
| `DiscardSink` | `ResultSink` | выбрасывает замеры прогрева | 1 |
| `WorkerBuffer` | буфер одного worker’а | локальные списки латентностей и ожиданий, счётчик ошибок; сдаёт всё в `ResultSink` один раз в конце. С шага 8 — глобальный счётчик `liveCompleted` для живой страницы | 1 |
| `LiveStatus` | файл статуса | пишет `status.json` во время прогона и строку в `runs.jsonl` в конце. Только для страницы; `disabled()` по умолчанию, в цифры для диплома не входит | 8 |

### `harness`: общий код блокирующих моделей

Нужен `platform` и `virtual`: у них одинаковое тело запроса, отличается только executor.

| Класс | Ответственность | Шаг |
|---|---|---|
| `BlockingRequest` | тело запроса: CPU + параллельный fan-out через cancellable async handles; для обычных сценариев сохраняет последовательный `call()` | 1 |
| `BlockingWorkers` | closed loop: отправить `workers` циклов в данный `ExecutorService`, ждать их через `CountDownLatch` | 1 |
| `Deadlines` | ждать latch до дедлайна + 30 с, иначе ошибка «возможный дедлок пула» | 1 |

### Модели

| Модуль | Класс | Как устроена | Шаг |
|---|---|---|---|
| `platform` | `PlatformModel` | `Executors.newFixedThreadPool(pool)` + `BlockingWorkers` | 1 |
| `virtual` | `VirtualModel` | `newVirtualThreadPerTaskExecutor()` + `BlockingWorkers` | 2 |
| `scala-future` | `FutureModel` | цепочка `Future` на фиксированном `ExecutionContext`; `call()` блокирует поток пула | 3 |
| `zio` | `ZioModel` | файберы на фиксированном executor’е; `ZIO.attempt(call())` | 4 |
| `kotlin-coroutines` | `CoroutineModel` | корутины на `Executor.asCoroutineDispatcher()`; `call()` блокирует поток dispatcher’а | 5 |

### `runner`

| Класс / файл | Ответственность | Шаг |
|---|---|---|
| `Main` | разбор `--key value`, пресеты сценариев (`applyScenarioDefaults`), сборка stub/Workload/модели, вызов `Meter` | 1 |
| `DashboardMain` | HTTP-страница на `:8080`: запускает `Main` дочерним процессом со `--status-file`, отдаёт статус и историю | 8 |
| `resources/dashboard/index.html` | сама страница | 8 |

### Тесты `harness` (`harness/src/test`)

| Класс | Что проверяет | Шаг |
|---|---|---|
| `StubExternalServiceTest` | вызов длится ≥ `D` и без очереди не ждёт; 32 параллельных вызова при `N=4` дают пик ровно 4; `N<1` отклоняется | 1 |
| `MeterTest` | `Meter` с тестовой моделью воспроизводит закон Литтла: throughput ≈ `min(workers, N) / D` в двух режимах (упор в лимит и упор в worker’ов); CSV — один заголовок и строка на прогон | 1 |
| `MeterTest.ThreadPerWorkerModel` | **тестовая** модель: один платформенный поток на worker’а, один вызов stub на запрос. Существует только в тестах: `harness` не может зависеть от модуля `platform`, а измеритель нужно проверить отдельно от настоящих моделей | 1 |

## Логика запроса (контракт)

Одинаковая для всех моделей:

1. `CpuWork.run(computeIterations, workerSink)`; sink принадлежит одному worker'у.
2. `externalCalls` вызовов `stub.call()`, **запущенных параллельно** внутри запроса (fan-out). Запрос ждёт все.
3. В fan-out и non-blocking sequential paths, если `timeoutMs > 0` и запрос не уложился, запрос отменяется вместе со всеми незавершёнными вызовами и считается `timed_out`. Обычный sequential `blocking` path использует прямой blocking client без request-level deadline и не входит в этот timeout-equivalence claim.

Stub — in-process: справедливый семафор на `N` слотов + `sleep(D)` + учёт занятых слотов. Не HTTP.

### Чеклист эквивалентности моделей

- [x] один и тот же `CpuWork` и один и тот же экземпляр stub;
- [x] fan-out действительно параллельный (проверяется тестом: `externalCalls=k`, латентность ≈ `D`, а не `k·D`);
- [x] размер пула задаётся одним параметром `--pool-size`; `virtual` пула не имеет;
- [x] отмена — идиоматичная для модели (interrupt / cancellable Java handle / `ZIO.timeout` / `withTimeout`);
- [x] sequential paths помечены в CSV как `blocking` или `nonblocking`; fan-out получает отдельное значение `wait_mode=fanout`, потому что все adapters используют cancellable async handle, но Java/virtual могут блокироваться на его completion по-разному.

### Варианты ожидания stub

- **blocking** (основной): `call()` держит поток пула. Проверяет H1 — модели 1, 3, 4, 5 упираются в пул.
- **non-blocking** (контрольный, S7): модели ждут cancellable `callAsync()` через Future/ZIO CompletionStage/Kotlin suspension; поток модели не блокируется. Проверяет утверждение из Intro, что тогда они ведут себя по масштабированию ближе к virtual.
- **fanout** (отдельная composition mode): вызовы запускаются через `callAsync()` во всех adapters; CSV не должен выдавать этот сценарий за sequential blocking или sequential non-blocking comparison.

## Нагрузка

Closed-loop: `in-flight` независимых worker-циклов «запрос за запросом» до дедлайна. Прогрев (результаты в `DiscardSink`), затем окно измерения. Open-loop (фиксированный arrival rate) — вне scope, упоминается в threats to validity (coordinated omission).

## Метрики

Один сборщик в `harness`. Модели пишут в `ResultSink` через `WorkerBuffer`.

| Метрика | Статус |
|---|---|
| completed, failed, throughput | есть |
| p50 / p95 / p99 / avg латентности | есть |
| ожидание слота stub | есть |
| peak occupied slots | есть |
| среднее/пик OS-потоков (`ThreadMXBean`) | есть |
| `timed_out` — число отменённых запросов | есть |
| `slots_after_cancel` — максимальная занятость слотов в момент распространения отмены | есть |
| вызовы stub, начавшиеся после отмены запроса | нет |
| CPU процесса, heap после GC | нет |
| предсказанный throughput (RQ5) | нет, считается в анализе |

Итог прогона — строка stdout и строка CSV. Живой `status.json` пишется только с `--status-file` и в цифры для диплома не идёт.

## Протокол экспериментов

- Фиксированная среда: Docker, `CPUS`/`MEMORY`, без swap; версии JDK/Scala/Kotlin/ZIO в CSV или в отдельном `env.txt`.
- Каждая ячейка матрицы — **R повторов** в отдельных JVM (R ≥ 5, уточнить), в отчёте медиана и разброс.
- Развёртка для RQ1: `pool ∈ {4, 16, 64}`, `limit ∈ {8, 64}`, `in-flight ∈ {8, 64, 256}` — уточнить.

## Проверка самого harness

Тесты в `harness/src/test` (JUnit 5), без них цифрам не верим. Запуск: `./gradlew :harness:test`.

- [x] stub никогда не превышает `N` занятых слотов;
- [x] один вызов длится ≥ `D`;
- [x] throughput ≈ `min(workers, N) / D` (Little’s law) в обоих режимах;
- [ ] для каждой модели — fan-out параллельный; классификация timeout проверена, но delayed release slot и controlled child failure ещё требуют отдельных acceptance-тестов.

## Вне scope

HTTP-сервер и HTTP-клиенты, Prometheus/Grafana, JMH, multi-node и `StructuredTaskScope` (preview) остаются вне основной модели. Open-loop генератор не реализован в текущем стенде и является отдельным незакрытым этапом S9.

## Статус и итерации

1. **Каркас** — harness, пять моделей (blocking), сценарии `cpu`, `io-*`, CSV, Docker, страница. Коммиты по шагам; после каждого что-то запускается:
   1. базовый вариант от начала до конца: Gradle, ядро `harness`, тесты `harness`, `platform`, `runner/Main` — работает `--model platform`;
   2. `virtual` — первое сравнение с `platform` на `io-pool-bound` (H1);
   3. `scala-future`;
   4. `zio`;
   5. `kotlin-coroutines`;
   6. `run-matrix.sh` — матрица пять моделей × пять сценариев, включая `io-nonblocking`;
   7. Docker — фиксированные CPU и память, `docker-matrix.sh`;
   8. страница с живыми прогонами — `LiveStatus`, `DashboardMain`, `docker-compose.yml`.
2. **Доверие к измерителю** — ~~тесты harness~~ (сделано), повторы в `run-matrix.sh`, версии окружения в выводе.
3. **Fan-out + отмена** — параллельные вызовы во всех моделях, `--timeout-ms`, сценарии `fanout` и `cancel`, метрики отмены (реализовано; quiescent release и child failure ещё не закрыты).
4. **Non-blocking вариант** для `scala-future`, `zio`, `kotlin-coroutines` (реализовано; потоковая атрибуция stub/runtime ещё нужна для финальных выводов).
5. **Развёртка RQ1/RQ3 + анализ** — скрипт графиков, сравнение с оценкой RQ5.

## Известные расхождения кода с контрактом

- `run-matrix.sh` делает один прогон на ячейку.
- Очередь executor'а входит в latency для всех пяти blocking-моделей: Java platform/virtual измеряют время до `submit`, Scala Future — до создания первой `Future`, ZIO и Kotlin — до `yield` перед выполнением тела запроса. Для non-blocking режима есть smoke-доказательство и единый timeout path, но финальная атрибуция потоков ещё не закрыта.

## Открытые вопросы

- Для Scala `Future` ручная отмена выполняется через cancellable handle stub; это не является встроенной отменой `scala.concurrent.Future`.
- Java-отмена: только interrupt или ещё вариант на `StructuredTaskScope` (preview в 21, финал позже)? Какую версию JDK фиксируем?
- `virtual`: ограничивать параллелизм семафором перед stub (как советует Java 21 guide) — отдельный вариант или нет?
- Нужен ли open-loop хотя бы для одного сценария RQ3.

---

## Словарь

| Термин | Значение |
|--------|----------|
| **stub** (`StubExternalService`) | Имитация внешнего API в том же JVM: задержка `D`, лимит `N` одновременных вызовов (слоты), учёт занятости и ожидания. Не сеть. |
| **harness** | Общий Java-модуль: stub, описание запроса, прогон (прогрев + окно), приём замеров, агрегация, CSV. Модель конкурентности не реализует. |
| **runner** | CLI: модель, сценарий, параметры нагрузки, запуск `Meter`; страница с живыми прогонами. |
| **модель** | Один из пяти вариантов; модуль с реализацией `ConcurrencyModel`. |
| **ConcurrencyModel** | «Запусти N worker-циклов до дедлайна, результаты отдай в `ResultSink`». |
| **Meter** | Прогрев → измерение, семплер OS-потоков, summarize, CSV. |
| **ResultSink** / **MetricsCollector** | Общий приёмник per-request данных; коллектор накапливает, `Meter` считает перцентили и throughput. |
| **запрос** | CPU → параллельные вызовы stub → опциональная отмена по таймауту. |
| **fan-out** | Несколько параллельных вызовов stub внутри одного запроса. |
| **in-flight** | Число независимых worker-циклов, то есть одновременных запросов. |
| **closed-loop** | Нагрузку создают сами worker’ы: следующий запрос — после окончания предыдущего. |
| **слот** | Одно место в лимите одновременных вызовов stub. |
| **сценарий** | Именованный пресет параметров (`cpu`, `io-pool-bound`, …). |
| **прогон** | Модель + сценарий + длительность → одна строка метрик. |
| **wait mode** | `blocking` — ожидание stub держит поток; `non-blocking` — не держит. |
