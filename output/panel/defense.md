> Архив предыдущей итерации. Новые серии описаны в [README](README.md).

# Пробная защита бакалаврской ВКР

Независимый ИИ-экзаменатор получил только 13 обновлённых слайдов и английскую речь. Он задал семь вопросов, получил ответы по данным работы и задал уточнение о границах окна измерения. Это письменная симуляция. Оценка выступления вживую, личного вклада и решение ГЭК в неё не входят.

**Итог экзаменатора после ответов.** Работа соответствует уровню бакалавриата. Сильные аргументы дают сравнение двух размеров Java-пула, анализ медленных ответов Scala и проверка границ измерений. Главный риск связан с короткими прогонами. Для цели работы полный перебор параметров не требуется.

Первые семь вопросов ниже переданы по смыслу. Под ними даны короткие английские ответы для репетиции. Дополнительные эксперименты приведены отдельно. Они проведены после первого вердикта.

## Что исправить в докладе

| Слайд | Что может понять комиссия | Точная замена или реплика |
|---|---|---|
| 4 | Любой запас внешнего сервиса гарантирует ускорение | “If requests are waiting for workers and service slots are free, releasing workers can improve throughput.” Восемь клиентов при 16 работниках дают контрпример более широкому утверждению. |
| 7 | Четыре и 64 работника также ограничивают виртуальные потоки | “Pool sizes apply to fixed pools only. Each run has one second of warm-up and two seconds for new requests, followed by drain.” |
| 8 | Докладчик пропустил 1421 мс в столбце p99 | “Scala had a longer tail in every run. Each run had only about two hundred completions, so I would trace the scheduler before explaining why.” |
| 9 | По двум медианам можно установить разницу в каждой паре | “Across six blocks, virtual throughput ranged from 95.5% to 101.5% of the large pool’s rate.” Процент вычислен по парам, см. таблицу ниже. |
| 12 | Сплошная линия заканчивается на дедлайне, значит вызов остановился | “The line marks the parent’s deadline. We did not observe the child’s release time.” На схеме можно провести пунктир до конца и подписать дедлайн отдельно. |
| 13 | Установка лимита в одной точке доказана лучшей стратегией | “I would test this policy with real traffic. The benchmark did not compare admission policies.” |

Реплики лучше подставить вместо пересказа диаграмм. Цифры дополнительных проверок пригодятся в дискуссии. Самостоятельно подтвердите свой вклад в проект, приведя конкретное решение и его проверку.

## 1. Зачем эксперимент, если 80 и 160 запросов в секунду можно вычислить?

The calculation gives an ideal ceiling. It cannot tell us whether an implementation reaches it, how long the slowest requests take, or how many platform threads the JVM uses. The Java control showed that widening the pool closed the large throughput gap. If one implementation consistently used only four of eight slots despite a queue and enough workers, I would reconsider my prediction that all five can saturate the service.

**Опора.** Для одного прямого вызова, удерживающего работника, ориентир равен min(C, P, N) / D. Здесь C — клиенты, P — рабочие потоки, N — разрешения, D — номинальная задержка в секундах. Для виртуальных потоков нет заданного P. Планирование, вычисления и паузы между вызовами снижают достижимую скорость. Формула не предсказывает хвост задержки.

## 2. Что ограничивают числа 4 и 14? Почему асинхронный вызов занимает работника?

They limit the application executor used by the adapter. Scala uses an execution context, ZIO an executor and Kotlin a dispatcher. Virtual threads have no fixed application pool here. Both Java implementations call get on a future. That holds a platform worker or parks a virtual thread. The simulated service has a separate executor. A different Java adapter could use callbacks. I would compare matched versions with the same API and resource budgets to isolate the waiting strategy.

**Опора.** В строках с четырьмя и четырнадцатью работниками также различаются задержка, лимит сервиса, вычислительная нагрузка и способ вызова. Сопоставление этих строк не доказывает причинный эффект перехода на асинхронность внутри одного языка.

## 3. Почему у Scala Future p99 составляет 1421 мс?

Across five runs, Scala’s p99 ranged from 1,271 to 1,659 milliseconds. The other fixed pools stayed below 883. The p95 was higher too. The continuation shares a queue with request work, which could delay completion. I did not trace those events, so the cause remains open. With only 186 to 202 successes per run, a few requests strongly affect p99.

**Опора.** Медианы p50 у Scala и Platform равны 816,96 и 852,21 мс. У p95 порядок обратный, 1035,26 против 864,81 мс. Для выяснения причин нужны метки постановки в очередь, начала задачи, возврата вызова и запуска продолжения.

## 4. Откуда «меньше 5%»? Доказана ли эквивалентность?

The main matrix used a fixed order. The follow-up used all six orders of the three configurations. In each block I divided virtual throughput by the rate of the 64-worker pool and subtracted one. The largest absolute deviation was about 4.5 percent. I did not set an equivalence margin before testing. This is a description of six blocks on one host.

| Блок | Пул 64, запросов/с | Виртуальные, запросов/с | Отклонение от пула 64 |
|---:|---:|---:|---:|
| 1 | 1169,24 | 1186,48 | +1,47% |
| 2 | 1172,46 | 1186,57 | +1,20% |
| 3 | 1172,95 | 1120,16 | −4,50% |
| 4 | 1094,36 | 1107,33 | +1,19% |
| 5 | 1089,23 | 1091,54 | +0,21% |
| 6 | 1106,75 | 1110,61 | +0,35% |

По [исходным строкам](../defense/control/control.csv) в третьем блоке отклонение равно −4,50062%. Отношение отдельных медиан около 0,980 отличается от медианы внутриблочных отношений около 1,008. Утверждать победу одной модели на этом основании нельзя.

## 5. Почему 64 / 149 даёт 430 мс, а ожидание и обслуживание дают только 391 мс?

Take one platform run. Dividing 64 by its measured rate gives 431 milliseconds. The average request timer recorded 396. About 35 milliseconds per completion came from client time outside those timers, including startup and drain. Within each timer, waiting took 342 milliseconds and the nominal service delay was 50. I cannot assign the remaining four milliseconds to one cause.

**Опора.** Прогон 4, io-stub-bound, Platform. X = 148,48, S = 360. Из 395,72 мс измеренного среднего вычитаем 341,84 и 50, остаётся 3,88 мс. Величина C/X − средняя задержка равна (CT − Σlᵢ)/S при одних успехах. В конце теста часть клиентов уже закончила работу, а часы прогона ещё идут. Использовать постоянное C как фактическое среднее число активных запросов здесь некорректно.

## 6. Что изменится при независимом потоке запросов?

If arrivals continue at 200 requests per second and only 160 can finish, an unlimited queue grows by at least 40 requests per second in the idealized model. There is no stable p99 under sustained overload. I would bound the queue, record rejections and timeouts, and measure successful responses within the deadline from the planned arrival time. The location of the bottleneck still matters. The measured latency values cannot be transferred directly.

Это мысленный эксперимент. В исходной работе и дополнительных сериях каждый клиент ждёт результат, прежде чем отправить следующий запрос.

## 7. Что означает 25 из 25 при отмене?

Every timeout run contained evidence of at least one attempt. The handle checks whether the task has finished, samples global occupancy, then requests interruption. We retain the largest snapshot. That cannot tell us what fraction of children received a request or stopped. I would link parent and child IDs and record the actual slot release, including after admissions stop.

**Опора.** Поле slots_after_cancel фактически измеряется перед cancel(true). Восемь клиентов по четыре вызова дают 32 дочерние операции одной группы. Снимки выше 32 совместимы с пересечением групп. Они не доказывают утечку.

## Уточнение экзаменатора о длительности окна и вопрос о переборе

См. [дополнительные измерения](results.md). В них отдельно проверены смена ограничения при изменении P и чувствительность к границам окна. Эти результаты не включены в исходные 175 прогонов и 18 контрольных запусков.

## Где проверять ответы

- [Слайды](../pdf/innopolis-thesis-defense-slides.pdf) и [доклад](../defense/speech.md).
- [Главы 3–5 ВКР](../pdf/innopolis-thesis-final.pdf), [основная серия](../../benchmark/results/matrix.csv), [тайм-ауты](../../benchmark/results/edge-cases.csv).
- В исходниках стенда измерение времени находится в Meter.measure и BlockingWorkers.worker, отмена в StubExternalService.AsyncCall.cancel, возврат разрешения в StubExternalService.call.

**Итог второго раунда.** После проверки шести пар по CSV экзаменатор принял ответ о границах окна. Максимальное расхождение внутри окна составило 0,5794%, за полный прогон 0,5403%. Вывод ограничен близостью пропускной способности в данной конфигурации.
