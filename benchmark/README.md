# Бенчмарк: один измеритель, пять моделей

Измеритель (`harness`) задаёт сценарий, прогрев, число воркеров, семплы потоков ОС, слоты stub и CSV.
Модель сама выполняет запрос: как ждать внешний сервис и на каком пуле это происходит.

| Модуль | Модель |
|---|---|
| `platform` | фиксированный пул обычных потоков, блокирующий вызов |
| `virtual` | виртуальный поток на воркера, тот же блокирующий вызов |
| `scala-future` | `Future` на фиксированном пуле; `call()` блокирует поток пула |
| `zio` | файберы на фиксированном пуле; `ZIO.attempt`, без отдельного blocking-пула |
| `kotlin-coroutines` | корутины на фиксированном dispatcher; `call()` блокирует поток dispatcher |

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
`--scenario`: `cpu`, `io-below`, `io-pool-bound`, `io-stub-bound`, `custom`.
Явный флаг перекрывает значение сценария. У `virtual` в CSV `pool_size=0`: пула нет.

`run-matrix.sh` пишет `results/matrix.csv`. Длительность одного прогона — `DURATION_SEC` (по умолчанию 5).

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

Страница открывается на `http://localhost:8080`. Контейнеру заданы 4 ядра и 2 ГБ памяти, без swap. Кнопка запускает один прогон внутри того же контейнера. Пока он идёт, страница показывает скорость, занятые слоты и число потоков ОС. После завершения в таблицу попадают p50, p99 и ожидание слота.

Живые цифры пишутся в `results/status.json` только если передан `--status-file`. `./run-matrix.sh` и `./docker-matrix.sh` этот флаг не ставят: файл раз в 100 мс не входит в цифры для диплома.

Prometheus и Grafana здесь не используются. Прогон длится несколько секунд и сам завершается, а Prometheus забирает метрики по своему интервалу. Для такого замера достаточно файла, который пишет сам процесс.
