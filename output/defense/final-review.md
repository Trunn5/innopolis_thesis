# Независимая репетиция защиты бакалаврской ВКР

15 декабря 2026 года. Резюме двух проходов ИИ-рецензента с чистым контекстом. Рецензент изучил текст, аннотацию, презентацию, речь и данные, повторил проверку пакета и пересчитал ключевые медианы. Новые эксперименты рецензент не запускал. Оценка относится к письменным материалам. Она не устанавливает авторство и не заменяет решение комиссии.

**Вердикт рецензента — рекомендовать к защите.** Задача актуальна для команд, которые выбирают способ обработки запросов при миграции на виртуальные потоки. Исследовательский вклад состоит в проверке конкурирующих объяснений через размер пула, границы измерительного окна и планирование продолжений. Практический результат — воспроизводимый стенд для диагностики причины задержки.

## Что исправлено после рецензии

- Вопрос об отмене ограничен наблюдаемой попыткой. На слайде 14 разделены исходная серия и аудит с другим временем вызова.
- В речи сужено утверждение о пробеле в литературе. Сокращены объяснения на слайдах 12 и 14. План отводит 9 минут 30 секунд на доклад и 30 секунд на паузы. Устное выступление не замерялось.
- В §4.8 отдельно объяснено различие медианы пяти долей и объединённой доли своевременных ответов.

При повторной проверке рецензент принял исправления без новых существенных замечаний.

## Follow-up questions for the defence

**What did you learn beyond the capacity bound?** With eight permits, increasing the Java pool from eight to 64 workers moved the mean permit wait from almost zero to 343 ms at similar throughput. The bound alone gives neither the location of the queue nor the tail latency.

**Why compare four workers with 64 virtual threads?** This tests the effect of removing a specific limit. I then let both Java paths reach 64 active calls. Their rates differed by less than 0.6% inside each longer paired window. This does not prove equivalence.

**Should Scala callbacks always run inline?** In the fused task, p99 fell from 1,649 to 871 ms, but p50 rose from 812 to 859 ms. The original chain retained another continuation. Its p99 rose in five of six pairs. Test the actual task structure.

**How can 375 timely Kotlin responses out of 3,312 be below ten percent?** That pooled fraction is 11.32%. The slide reports the median of five run percentages, 9.64%. The highest run reached 23.82%. The distinction matters near a timer boundary.

**Why not try every pool size?** The design tests both sides of predicted limits, including points beyond saturation. It cannot identify an optimal pool size. For deployment I would sample more densely near the observed change, vary arrival rates independently and check timely responses and resource use with the real dependency.
