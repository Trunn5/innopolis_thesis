#!/usr/bin/env bash
# Five models x four scenarios. Writes results/matrix.csv.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
if [[ -z "${JAVA_HOME:-}" ]]; then
  if [[ -x /opt/homebrew/opt/openjdk@21/bin/java ]]; then
    JAVA_HOME="/opt/homebrew/opt/openjdk@21"
  else
    echo "JDK 21 not found. Set JAVA_HOME." >&2
    exit 1
  fi
fi
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

cd "$ROOT"
./gradlew --no-daemon :runner:installDist

BIN="$ROOT/runner/build/install/benchmark/bin/benchmark"
CSV="$ROOT/results/matrix.csv"
rm -f "$CSV"
mkdir -p "$ROOT/results"

DURATION="${DURATION_SEC:-5}"
WARMUP="${WARMUP_SEC:-1}"
REPEATS="${REPEATS:-1}"

if ! [[ "$REPEATS" =~ ^[1-9][0-9]*$ ]]; then
  echo "REPEATS must be a positive integer" >&2
  exit 1
fi

for scenario in cpu io-below io-pool-bound io-stub-bound; do
  for model in platform virtual scala-future zio kotlin; do
    for repeat in $(seq 1 "$REPEATS"); do
      echo "scenario=$scenario model=$model repeat=$repeat/$REPEATS"
      "$BIN" \
        --model "$model" \
        --scenario "$scenario" \
        --duration-sec "$DURATION" \
        --warmup-sec "$WARMUP" \
        --csv "$CSV"
      echo
    done
  done
done

"$JAVA_HOME/bin/java" -Djava.awt.headless=true -cp "$ROOT/runner/build/install/benchmark/lib/*" \
  com.innopolis.thesis.benchmark.GraphMain --csv "$CSV" --out "$ROOT/results/graphs"

python3 - "$CSV" <<'PY'
import csv, sys
path = sys.argv[1]
rows = list(csv.DictReader(open(path)))
header = f"{'scenario':<16} {'model':<20} {'rps':>8} {'p99ms':>8} {'threads':>8} {'slots':>6}"
print(header)
print("-" * len(header))
for row in rows:
    print(
        f"{row['scenario']:<16} {row['model']:<20} {float(row['throughput_rps']):8.1f} "
        f"{float(row['p99_ms']):8.1f} {float(row['avg_platform_threads']):8.1f} "
        f"{int(row['max_occupied_slots']):6d}"
    )
PY
