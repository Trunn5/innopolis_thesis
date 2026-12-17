# Защита бакалаврской работы

[Доклад](../output/defense/speech.md) на английском, 16 слайдов. На выступление отведено 10 минут. Ориентиры для репетиции — к 3:55 перейти к первому графику, к 5:05 начать сравнение клиентских интерфейсов, к 8:25 перейти к проверке генератора, к 9:05 вернуться к примеру интернет-магазина.

## Сборка презентации

Из корня проекта с Typst и Polylux 0.4.0

~~~bash
mkdir -p talk/build
typst compile --root . talk/slides.typ talk/build/slides.pdf
~~~

Слайды 8 и 9 читают исходную сводку и контроль Java. Слайды 11–13 используют [парную серию](../benchmark/evidence/paired/). Слайд 14 использует проверку дедлайнов из output/panel/deadline-summary.csv.

Готовый рисунок для главы 4 хранится в text/latex/thesis/figs/pools.png. Для его повторной генерации нужны исходные данные output/panel/sensitivity/runs.csv из архива воспроизведения.

~~~bash
typst compile --root . --ppi 200 talk/pools.typ text/latex/thesis/figs/pools.png
~~~

[Протокол измерений](../benchmark/docs/VARIANT_B.md) · [Вопросы комиссии](../output/defense/questions.md)
