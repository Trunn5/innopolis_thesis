[Bachelor’s thesis (PDF)](text/latex/thesis/thesis.pdf)

- [Defense slides (PDF)](talk/build/slides.pdf)
- [Thesis Description](text/Thesis%20PreDescription.md)
- [Research Proposal](text/Research%20Proposal.md)
- [Introduction and Literature Review](text/Introduction%20and%20Literature%20Review.md)
- [Thesis (LaTeX)](text/latex/thesis/thesis.tex)
- [Russian abstract (LaTeX)](text/latex/thesis/annotation.tex)
- [Defense slides (Typst)](talk/slides.typ)
- [Benchmark](benchmark/README.md)
- [Original benchmark results (CSV)](benchmark/results/matrix.summary.csv)
- [Paired comparison (CSV)](benchmark/evidence/paired/summary.csv)
- [Within-block ratios (CSV)](benchmark/evidence/paired/pairs.csv)

## Run the benchmark (JDK 21)

```bash
cd benchmark
./gradlew :runner:installDist
./runner/build/install/benchmark/bin/benchmark \
  --model scala-future --scenario io-pool-bound --warmup-sec 1 --duration-sec 2
```

## Run the paired comparison (JDK 21, Python 3.10+)

```bash
cd benchmark
./gradlew :runner:installDist
python3 -B scripts/compare.py results/paired
python3 -B scripts/compare_summary.py results/paired
```

## Run the [dashboard](http://localhost:8080)

```bash
docker-compose -f benchmark/docker-compose.yml up --build
```

## Build the thesis and abstract

```bash
bash text/latex/thesis/build.sh
```
