# Бенчмарк моделей конкурентности

Один и тот же запрос (CPU-цикл + вызов внешнего сервиса) прогоняется под разными моделями конкурентности; сравниваются пропускная способность и задержки (p50, p99).

## Архитектура

- `Workload` — запрос: CPU-цикл и заглушка внешнего сервиса (фиксированная задержка, семафор ограничивает число одновременных вызовов).
- `ConcurrencyModel` — модель: запускает `workers` циклов запросов до дедлайна и возвращает задержки.
- `BlockingExecutorModel` — общий блокирующий цикл на Java-executor; наследники `PlatformThreadModel` (фиксированный пул потоков) и `VirtualThreadModel` (виртуальный поток на воркера).
- `ExternalServiceStub` — заглушка внешнего сервиса за интерфейсом `ExternalService`.
- `ModelKind` — выбор модели по `--model`; сами модели лежат в пакете `model`.
- `Main` — разбор аргументов, запуск модели, вывод результата.

Следующие модели (Scala Future, ZIO, Kotlin coroutines) реализуют тот же интерфейс.

Подробный проект и расхождения текущего кода с текстом диплома — в [docs/DESIGN.md](docs/DESIGN.md); порядок этапов — в [docs/TASKS.md](docs/TASKS.md). Сейчас реализована версия v0: две модели, без сценариев, CSV и отмены.

## Запуск

Нужен JDK 21.

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21   # если java 21 не в PATH
./gradlew run --args="--model platform --workers 64 --pool-size 8"
./gradlew run --args="--model virtual --workers 64"
```

Параметры: `--model`, `--workers`, `--pool-size`, `--duration-sec`, `--cpu-iterations`, `--delay-ms`, `--external-limit`.
