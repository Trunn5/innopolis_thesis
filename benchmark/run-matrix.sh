#!/usr/bin/env bash
# Five models x five scenarios. Writes results/matrix.csv.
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
GRADLE_USER_HOME="${GRADLE_USER_HOME:-${TMPDIR:-/tmp}/innopolis-gradle}"
export GRADLE_USER_HOME

cd "$ROOT"
./gradlew --no-daemon :runner:installDist

BIN="$ROOT/runner/build/install/benchmark/bin/benchmark"
RESULTS_DIR="${RESULTS_DIR:-$ROOT/results}"
CSV="$RESULTS_DIR/matrix.csv"
rm -f "$CSV"
mkdir -p "$RESULTS_DIR"

DURATION="${DURATION_SEC:-5}"
WARMUP="${WARMUP_SEC:-1}"
REPEATS="${REPEATS:-5}"

if ! [[ "$REPEATS" =~ ^[1-9][0-9]*$ ]]; then
  echo "REPEATS must be a positive integer" >&2
  exit 1
fi

if [[ "$REPEATS" -lt 5 ]]; then
  echo "WARNING: R=$REPEATS is exploratory; it is not final thesis evidence." >&2
fi

RUN_ID="$(date -u +%Y%m%dT%H%M%SZ)-$$"
JDK_VERSION="$("$JAVA_HOME/bin/java" -XshowSettings:properties -version 2>&1 | awk -F'= ' '/java.version =/ {print $2; exit}')"
GIT_COMMIT="$(git -C "$ROOT" describe --always --dirty 2>/dev/null || echo unknown)"
HOST_NAME="$(hostname 2>/dev/null || echo unknown)"
CPU_COUNT="$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 1)"
MANIFEST="$RESULTS_DIR/matrix-manifest.json"
MANIFEST_REF="$(basename "$MANIFEST")"
VALIDATED="$RESULTS_DIR/matrix.validated.csv"
SUMMARY="$RESULTS_DIR/matrix.summary.csv"
COMMAND_TEMPLATE="$BIN --model <model> --scenario <scenario> --duration-sec $DURATION --warmup-sec $WARMUP --csv $CSV"

python3 "$ROOT/scripts/evidence.py" manifest \
  --output "$MANIFEST" \
  --dataset matrix \
  --run-id "$RUN_ID" \
  --repeats "$REPEATS" \
  --models platform,virtual,scala-future,zio,kotlin \
  --scenarios cpu,io-below,io-nonblocking,io-pool-bound,io-stub-bound \
  --jdk-version "$JDK_VERSION" \
  --git-commit "$GIT_COMMIT" \
  --host "$HOST_NAME" \
  --cpu-count "$CPU_COUNT" \
  --command "$COMMAND_TEMPLATE"

for scenario in cpu io-below io-nonblocking io-pool-bound io-stub-bound; do
  for model in platform virtual scala-future zio kotlin; do
    for repeat in $(seq 1 "$REPEATS"); do
      echo "scenario=$scenario model=$model repeat=$repeat/$REPEATS"
      COMMAND="$BIN --model $model --scenario $scenario --duration-sec $DURATION --warmup-sec $WARMUP --csv $CSV"
      "$BIN" \
        --model "$model" \
        --scenario "$scenario" \
        --duration-sec "$DURATION" \
        --warmup-sec "$WARMUP" \
        --run-id "$RUN_ID" \
        --repeat-id "$repeat" \
        --jdk-version "$JDK_VERSION" \
        --git-commit "$GIT_COMMIT" \
        --host "$HOST_NAME" \
        --cpu-count "$CPU_COUNT" \
        --command "$COMMAND" \
        --manifest "$MANIFEST_REF" \
        --csv "$CSV"
      echo
    done
  done
done

EXPECTED_ROWS=$((5 * 5 * REPEATS))
ACTUAL_ROWS=$(($(wc -l < "$CSV") - 1))
if [[ "$ACTUAL_ROWS" -ne "$EXPECTED_ROWS" ]]; then
  echo "Expected $EXPECTED_ROWS data rows in $CSV, found $ACTUAL_ROWS" >&2
  exit 1
fi

python3 "$ROOT/scripts/evidence.py" validate \
  --input "$CSV" --dataset matrix --repeats "$REPEATS" --output "$VALIDATED"
python3 "$ROOT/scripts/evidence.py" aggregate \
  --input "$VALIDATED" --dataset matrix --repeats "$REPEATS" --output "$SUMMARY"

"$JAVA_HOME/bin/java" -Djava.awt.headless=true -cp "$ROOT/runner/build/install/benchmark/lib/*" \
  com.innopolis.thesis.benchmark.GraphMain --validated-raw "$VALIDATED" --summary "$SUMMARY" --out "$RESULTS_DIR/graphs"

python3 - "$SUMMARY" <<'PY'
import csv, sys
path = sys.argv[1]
rows = list(csv.DictReader(open(path)))
header = f"{'scenario':<16} {'model':<20} {'rps-med':>8} {'p99-med':>8} {'threads':>8} {'n':>4}"
print(header)
print("-" * len(header))
for row in rows:
    print(
        f"{row['scenario']:<16} {row['model']:<20} {float(row['throughput_rps_median']):8.1f} "
        f"{float(row['p99_ms_median']):8.1f} {float(row['avg_platform_threads_median']):8.1f} "
        f"{int(row['n']):4d}"
    )
PY
