# Comparative Analysis of Concurrency Models for JVM-based Backend Services

Бакалаврская работа Университета Иннополис. Сравниваем пять реализаций одного запроса на JVM. Проверяем, когда скорость ограничивает пул рабочих потоков, когда её ограничивает внешний сервис и как способ ожидания влияет на p99 и соблюдение срока ответа.

## Материалы для сдачи и защиты

| Материал | Готовая версия | Исходники |
|---|---|---|
| Bachelor’s thesis, 73 страницы | [PDF](output/pdf/innopolis-thesis-final.pdf) | [LaTeX](text/latex/thesis/thesis.tex), [главы](text/latex/thesis/chapters/), [литература](text/latex/thesis/ref.bib) |
| Русская аннотация, 14 страниц | [PDF](output/pdf/innopolis-annotation-ru.pdf) | [LaTeX](text/latex/thesis/annotation.tex) |
| Презентация, 15 слайдов | [PDF](output/pdf/innopolis-thesis-defense-slides.pdf) | [Typst](talk/slides.typ), [сборка](talk/README.md) |
| Выступление на английском, до 10 минут | [Речь с таймингом](output/defense/speech.md) | [Вопросы и ответы](output/defense/questions.md), [репетиция с ИИ-рецензентом](output/defense/final-review.md) |

[Комплект для сдачи](output/innopolis-submission.zip) · [Код, данные, документы и контрольные суммы](output/innopolis-reproduction.zip) · [Исходники LaTeX](output/pdf/innopolis-latex.zip) · [Критерии защиты](output/defense/criteria.md)

Методика описана в [главе 3](text/latex/thesis/chapters/chapter3.tex), результаты в [главе 4](text/latex/thesis/chapters/chapter4.tex), рекомендации и ограничения в [главе 5](text/latex/thesis/chapters/chapter5.tex), выводы в [главе 6](text/latex/thesis/chapters/chapter6.tex). Для пересборки обоих PDF из корня проекта запустите `bash text/latex/thesis/build.sh`. Нужен Docker с образом TeX Live. Сборка пишет в каталог LaTeX. В output/pdf лежат копии для сдачи.

## Быстрый запуск

Из корня проекта на этом Mac выполните команды ниже. На другой машине задайте путь к своему JDK 21. Первый запуск Gradle может потребовать загрузки зависимостей.

~~~bash
cd benchmark
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
export PATH="$JAVA_HOME/bin:$PATH"
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-/private/tmp/innopolis-gradle}"
./gradlew :runner:installDist
./runner/build/install/benchmark/bin/benchmark \
  --model scala-future --scenario io-pool-bound --warmup-sec 1 --duration-sec 2
~~~

Команда выводит результат в терминал. В этом сценарии 64 клиента делят четыре рабочих потока, сервис допускает 128 одновременных вызовов по 50 мс. Для сравнения смените `--model` на `virtual`, затем на `platform` с `--pool-size 64`. Смотрите на throughput, p99 и максимум occupiedSlots.

Для веб-демонстрации из benchmark/ запустите `docker-compose up --build` и откройте [localhost:8080](http://localhost:8080). Контейнер ограничен четырьмя CPU и 2 ГБ памяти. Его результаты следует рассматривать отдельно от локальной серии. [Параметры стенда](benchmark/README.md) · [Код веб-интерфейса](benchmark/runner/src/main/resources/dashboard/index.html)

## Где находится код

[Точка входа](benchmark/runner/src/main/java/com/innopolis/thesis/benchmark/Main.java) · [Измеритель](benchmark/harness/src/main/java/com/innopolis/thesis/benchmark/harness/Meter.java) · [Имитатор сервиса](benchmark/harness/src/main/java/com/innopolis/thesis/benchmark/harness/StubExternalService.java)

| Модель | Файл | Аргумент модели |
|---|---|---|
| Java Platform Threads | [PlatformModel.java](benchmark/platform/src/main/java/com/innopolis/thesis/benchmark/platform/PlatformModel.java) | `platform` |
| Java Virtual Threads | [VirtualModel.java](benchmark/virtual/src/main/java/com/innopolis/thesis/benchmark/virtualthreads/VirtualModel.java) | `virtual` |
| Scala Future | [FutureModel.scala](benchmark/scala-future/src/main/scala/com/innopolis/thesis/benchmark/future/FutureModel.scala) | `scala-future` |
| ZIO | [ZioModel.scala](benchmark/zio/src/main/scala/com/innopolis/thesis/benchmark/zio/ZioModel.scala) | `zio` |
| Kotlin Coroutines | [CoroutineModel.kt](benchmark/kotlin-coroutines/src/main/kotlin/com/innopolis/thesis/benchmark/coroutines/CoroutineModel.kt) | `kotlin` |

## Проверка и повторение измерений

Из benchmark/ выполните `python3 -B ../output/panel/check.py`. Проверка читает сохранённые результаты, восстанавливает сводные таблицы и сверяет данные. Она не запускает новые измерения JVM.

**Всего в работе 717 запусков JVM.** Отдельный тест из инструкции выше в это число не входит.

| Серия | Запуски | Данные |
|---|---:|---|
| Пять моделей × пять сценариев × пять повторов | 125 | [CSV](benchmark/results/matrix.csv), [сводка](benchmark/results/matrix.summary.csv) |
| Параллельные вызовы и отмена | 50 | [CSV](benchmark/results/edge-cases.csv), [сводка](benchmark/results/edge-cases.summary.csv) |
| Контроль размера пула Java | 18 | [Сводка](output/defense/control/summary.csv) |
| Размер пула и длительность наблюдения | 132 | [Java](output/panel/sensitivity/runs.csv), [Scala, ZIO и Kotlin](output/panel/adapters/runs.csv), [длинные прогоны](output/panel/window/windows.csv) |
| Причины высокого p99 Scala | 42 | [Сводка](output/panel/scala-summary.csv), [трассировка](output/panel/scala_tail.py), [эксперимент с обработчиком](output/panel/callback.py) |
| 13 конфигураций нагрузки для пяти моделей | 325 | [Сводка](output/panel/cases-summary.csv), [настройки](output/panel/cases.py) |
| Проверка срока ответа 23 мс | 25 | [Сводка](output/panel/deadline-summary.csv), [время успешных ответов](output/panel/deadline/successes.csv) |

Для повторения первых двух серий с параметрами диплома выполните из benchmark/ после настройки JDK. **Без RESULTS_DIR скрипты перезаписывают исходные CSV в benchmark/results.**

~~~bash
run_dir=$(mktemp -d "$PWD/results/replay.XXXXXX") || exit 1
RESULTS_DIR="$run_dir" WARMUP_SEC=1 DURATION_SEC=2 REPEATS=5 ./run-matrix.sh
RESULTS_DIR="$run_dir" WARMUP_SEC=1 DURATION_SEC=2 REPEATS=5 ./run-edge-cases.sh
echo "$run_dir"
~~~

[Основная серия](benchmark/run-matrix.sh) · [Параллельные вызовы](benchmark/run-edge-cases.sh) · [Контроль Java](benchmark/scripts/worker_control.py) · [Остальные эксперименты](output/panel/README.md) · [Валидация и агрегация](benchmark/scripts/evidence.py)

## Графики

[Пропускная способность](benchmark/results/graphs/throughput-by-scenario.png) · [Задержка p99](benchmark/results/graphs/p99-by-scenario.png) · [Платформенные потоки JVM](benchmark/results/graphs/platform-threads-by-scenario.png) · [Размер пула и ожидание разрешения](text/latex/thesis/figs/pools.png)

Первые три строит [GraphMain.java](benchmark/runner/src/main/java/com/innopolis/thesis/benchmark/GraphMain.java), четвёртый — [pools.typ](talk/pools.typ). Результаты относятся к одному стенду, JDK 21 и фиксированному числу клиентов с имитатором сервиса.

## Ранние материалы

[Описание темы](text/Thesis%20PreDescription.md) · [Research Proposal](text/Research%20Proposal.md) · [Черновик глав 1–2](text/Introduction%20and%20Literature%20Review.md)
