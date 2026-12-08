# Чеклист

`[x]` ставим только по выполненному критерию, `◐` — кодовый путь и smoke-проверка есть, но финальное evidence не закрыто. Критерий проверяет **стенд**, а не исход эксперимента: гипотезы (сдвиг узкого места, освобождение слота) подтверждаются или опровергаются в S8–S11.
Все пять моделей подключаются к S6, чтобы раньше получить полноценное сравнение. Сценарии описаны в [EXPERIMENTS.md](EXPERIMENTS.md).

| | Этап | Критерий | RQ |
|---|---|---|---|
| ✅ | v0: каркас, 2 модели, запуск | `./gradlew run --args="--model virtual --duration-sec 1"` печатает метрики | — |
| ✅ | DESIGN.md + TASKS.md | документы в `benchmark/docs/` | — |
| ✅ | **S1. Измеритель** — latency от `arrivalNanos`, per-worker CPU sink, прогрев, throughput по `elapsed`, p95/p99 | реализовано в CSV и проверено тестами; closed-loop throughput и tail latency измеряются отдельно | RQ2, RQ3 |
| ✅ | **S2. Стаб** — `StubExternalService`: слоты, пик, ожидание | слоты, задержка и валидация лимита покрыты тестами и отражены в метриках | H1, H3, RQ5 |
| ✅ | **S3. Сценарии `cpu`, `io-below` + CSV** | одна команда → raw-строки с параметрами, версиями и метриками | RQ1, RQ2 |
| ✅ | **S4. Scala Future** — мультимодуль, `scala-future` | проходит общий контракт в CPU, blocking и nonblocking paths | RQ0 |
| ✅ | **S5. ZIO** — `zio` | проходит общий контракт в CPU, blocking и nonblocking paths | RQ0 |
| ✅ | **S6. Kotlin Coroutines** — `kotlin-coroutines` | проходит общий контракт; 5 моделей подключены к финальной матрице | RQ0 |
| ◐ | **S7. Неблокирующее ожидание** — `callAsync()`, колонка `wait_mode`, сценарий `io-nonblocking` | adapters и smoke работают; финальная thread attribution не закрыта: `ThreadMXBean` смешивает model/runtime/stub threads | Intro §1.4 |
| ✅ | **S8. Сравнительные эксперименты** | финальная матрица 5 × 5 × 5, validated raw CSV, summary и графики throughput/p99 | RQ1, RQ2 |
| — | **S9. Open-loop overload** | вынесен за границы текущей ВКР; closed-loop данные не интерпретируются как offered-rate overload | — |
| ◐ | **S10. Fan-out, ошибки, отмена** — `k` вызовов, таймаут, `timed_out`, `slots_after_cancel` | fan-out/timeout smoke работает и CSV помечает `wait_mode=fanout`; controlled child failure, quiescent release и release latency не измеряются | RQ4, H4 |
| ✅ | **S11. Повторы и статистика** — R ≥ 5, медиана, IQR, bootstrap CI; Python: raw CSV → validated CSV → summary | финальные matrix/edge прогоны выполнены с provenance и полным покрытием ячеек | все |
| ✅ | **S12. Итог** — таблица «модель × свойство», рекомендации; графики подключены в LaTeX и talk | полный PDF и 18-слайдовая колода собраны и визуально проверены; ограничения явно указаны | RQ0 |

Release gate — **S11 + provenance + synchronized thesis package** закрыт финальными прогонами и аудитом. S9 явно исключён из scope. S7/S10 остаются ограниченными: `ThreadMXBean` не является чистой атрибуцией model workers, а `slots_after_cancel` не является доказательством quiescent release.

## Что исправлено относительно прошлой версии

- Сдвиг узкого места (старый S3) — гипотеза H1, а не критерий готовности.
- «platform ≈ `pool-size` потоков, virtual ≈ in-flight» (старый S4): виртуальные потоки не равны потокам ОС; для virtual ожидается ≈ число carrier-потоков, а не in-flight.
- «`k=4`, `D=20 мс` → ≈ 20 мс» (старый S5) верно только при `N ≥ k · in-flight` и достаточном пуле; это условие сценария, а не критерий.
- «Слот свободен после таймаута» (старый S6) — предмет исследования (H4), а не обязательный результат.
