# Бенчмарк: один измеритель, пять моделей

[Пилот масштабируемости и open-loop](docs/SCALING.md)

Измеритель (`harness`) задаёт сценарий, прогрев, число воркеров, семплы потоков ОС, слоты stub и CSV.
Модель сама выполняет запрос: как ждать внешний сервис и на каком пуле это происходит.

| Модуль | Модель |
|---|---|
| `platform` | фиксированный пул обычных потоков, блокирующий вызов |
| `virtual` | виртуальный поток на воркера, тот же блокирующий вызов |
| `scala-future` | `Future` на фиксированном пуле; режим `nonblocking` ждёт `callAsync()` без блокировки пула |
| `zio` | файберы на фиксированном пуле; режим `nonblocking` ждёт `callAsync()` без блокировки пула |
| `kotlin-coroutines` | корутины на фиксированном dispatcher; режим `nonblocking` ждёт `callAsync()` без блокировки dispatcher |

CPU-цикл один на всех: `CpuWork`. Stub один: семафор и `sleep`.

## Запуск

Нужен JDK 21.

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21   # если java не в PATH
./run-matrix.sh
```

Один прогон:

```bash
./gradlew :runner:installDist
./runner/build/install/benchmark/bin/benchmark \
  --model zio --scenario io-pool-bound --duration-sec 5 --warmup-sec 1
```

`--model`: `platform`, `virtual`, `scala-future`, `zio`, `kotlin`.
`--scenario`: `cpu`, `io-below`, `io-nonblocking`, `io-pool-bound`, `io-stub-bound`, `fanout`, `cancel`, `custom`.
Для `io-nonblocking` модели Scala Future, ZIO и Kotlin Coroutines используют
неблокирующее ожидание cancellable async handle; `virtual` запускается как
референс, а `platform` — с тем же общим контрактом.
Явный флаг перекрывает значение сценария. У `virtual` в CSV `pool_size=0`: пула нет.

Для отдельной проверки композиции и отмены можно запустить edge-матрицу:

```bash
./run-edge-cases.sh
```

Она пишет raw `results/edge-cases.csv`, validated `results/edge-cases.validated.csv`
и агрегат `results/edge-cases.summary.csv`. В `fanout` четыре вызова stub
запускаются параллельно; в `cancel` четыре вызова работают с таймаутом 15 мс
при задержке 50 мс. CSV содержит `timed_out` и `slots_after_cancel`; последняя
метрика фиксирует наблюдение в момент распространения отмены и не доказывает
освобождение слота после quiescence.

`run-matrix.sh` пишет raw evidence в `results/matrix.csv`, provenance в
`results/matrix-manifest.json`, проверенную копию в
`results/matrix.validated.csv` и агрегаты в `results/matrix.summary.csv`.
PNG-графики в `results/graphs/` строятся только из summary: столбец — медиана,
усики — 95% bootstrap CI для медианы. Длительность одного прогона —
`DURATION_SEC` (по умолчанию 5), число повторов — `REPEATS` (по умолчанию 5).
`REPEATS=1` разрешён только для exploratory smoke-test и явно помечается как
нефинальный; он не является evidence для выводов диплома.

Проверка и агрегация выполняются стандартным Python-скриптом
`scripts/evidence.py`. Он строго проверяет CSV-схему, provenance, дубликаты и
полную матрицу model × scenario × repeat. В summary для каждой метрики
сохраняются median, IQR и 95% bootstrap CI. Для edge-сценариев используется
тот же pipeline: `edge-cases.csv`, `edge-cases.validated.csv` и
`edge-cases.summary.csv`.

Для изолированного smoke-test можно задать `RESULTS_DIR=/tmp/benchmark-results`;
это не меняет формат и порядок проверки.

Текущая ВКР использует только closed-loop capacity scenarios. Open-loop
overload, offered-rate goodput, CPU/heap profiling и quiescent cancellation
release вынесены за границы выводов.

## Контейнер

Лимит ядер и памяти задаётся контейнеру, одинаковый для каждой модели:

```bash
CPUS=4 MEMORY=2g ./docker-matrix.sh
```

`--memory-swap` равен `--memory`, чтобы контейнер не уходил в swap. Внутри JVM включён `-XX:MaxRAMPercentage=75`, куча остаётся внутри лимита памяти. JDK 21 видит квоту CPU контейнера.

## Страница с запусками

```bash
docker-compose up --build
```

Страница открывается на `http://localhost:8080`. Контейнеру заданы 4 ядра и 2 ГБ памяти, без swap. Выберите сценарий и нажмите одну кнопку: внутри batch последовательно запускаются все пять моделей с одинаковыми параметрами. Пока batch идёт, страница показывает текущую модель, скорость, занятые слоты и число потоков ОС. После завершения в таблицы попадают последние p50, p99 и ожидание слота по каждой модели и сценарию.

Живые цифры пишутся в `results/status.json` только если передан `--status-file`. `./run-matrix.sh` и `./docker-matrix.sh` этот флаг не ставят: файл раз в 100 мс не входит в цифры для диплома.

Prometheus и Grafana здесь не используются. Прогон длится несколько секунд и сам завершается, а Prometheus забирает метрики по своему интервалу. Для такого замера достаточно файла, который пишет сам процесс.

## Сравнение при фиксированном API

[Протокол и команды запуска](docs/VARIANT_B.md) · [Измерения](evidence/paired/runs.csv) · [Медианы и IQR](evidence/paired/summary.csv) · [Парные отношения](evidence/paired/pairs.csv)
