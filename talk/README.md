# Защита бакалаврской ВКР

Англоязычный доклад на 10 минут, 15 слайдов. Для сборки из корня проекта нужны Typst и Polylux 0.4.0.

~~~bash
mkdir -p talk/build
typst compile --root . talk/slides.typ talk/build/slides.pdf
typst compile --root . --ppi 200 talk/pools.typ text/latex/thesis/figs/pools.png
~~~

Вторая команда обновляет рисунок для главы 4 перед сборкой LaTeX. Воспроизводимый комплект данных и исходников находится в output/innopolis-reproduction.zip.

[Доклад](../output/defense/speech.md) рассчитан на 9 минут 30 секунд при темпе около 107 слов в минуту. Оставшиеся 30 секунд отведены на паузы. К 2:05 завершите объяснение гипотезы, к 3:55 перейдите к результатам, к 8:45 вернитесь к решению для интернет-магазина. Если к началу слайда 13 прошло больше 8 минут, оставьте на нём только сравнение выигрыша при 64 и 4 разрешениях.

Слайды 8 и 11 используют benchmark/results/matrix.summary.csv, слайд 9 использует output/defense/control/summary.csv. Для графиков на слайдах 10, 12 и 13 нужны output/panel/sensitivity/runs.csv, output/panel/scala-summary.csv и output/panel/cases-summary.csv соответственно. Слайд 13 показывает отношение медиан пропускной способности. На слайде 14 пунктир обозначает плановую длительность без отмены в исходной серии benchmark/results/edge-cases.csv.

[Проверка данных](../output/panel/README.md) · [Вопросы комиссии](../output/defense/questions.md)
