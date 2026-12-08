#!/usr/bin/env bash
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
CSV="$RESULTS_DIR/edge-cases.csv"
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
MANIFEST="$RESULTS_DIR/edge-manifest.json"
MANIFEST_REF="$(basename "$MANIFEST")"
VALIDATED="$RESULTS_DIR/edge-cases.validated.csv"
SUMMARY="$RESULTS_DIR/edge-cases.summary.csv"
COMMAND_TEMPLATE="$BIN --model <model> --scenario <scenario> --duration-sec $DURATION --warmup-sec $WARMUP --csv $CSV"

python3 "$ROOT/scripts/evidence.py" manifest \
  --output "$MANIFEST" \
  --dataset edge \
  --run-id "$RUN_ID" \
  --repeats "$REPEATS" \
  --models platform,virtual,scala-future,zio,kotlin \
  --scenarios fanout,cancel \
  --jdk-version "$JDK_VERSION" \
  --git-commit "$GIT_COMMIT" \
  --host "$HOST_NAME" \
  --cpu-count "$CPU_COUNT" \
  --command "$COMMAND_TEMPLATE"

for scenario in fanout cancel; do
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
    done
  done
done

EXPECTED_ROWS=$((5 * 2 * REPEATS))
ACTUAL_ROWS=$(($(wc -l < "$CSV") - 1))
if [[ "$ACTUAL_ROWS" -ne "$EXPECTED_ROWS" ]]; then
  echo "Expected $EXPECTED_ROWS data rows in $CSV, found $ACTUAL_ROWS" >&2
  exit 1
fi

python3 "$ROOT/scripts/evidence.py" validate \
  --input "$CSV" --dataset edge --repeats "$REPEATS" --output "$VALIDATED"
python3 "$ROOT/scripts/evidence.py" aggregate \
  --input "$VALIDATED" --dataset edge --repeats "$REPEATS" --output "$SUMMARY"

echo "Edge-case results written to $CSV"
echo "Validated raw evidence written to $VALIDATED"
echo "Aggregated evidence written to $SUMMARY"
