#!/usr/bin/env bash
# Same matrix inside a container with a fixed CPU and memory cap.
# Limits apply to the container, not to individual thread pools.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
IMAGE="${IMAGE:-thesis-benchmark}"
CPUS="${CPUS:-4}"
MEMORY="${MEMORY:-2g}"
DURATION="${DURATION_SEC:-5}"
WARMUP="${WARMUP_SEC:-1}"
CSV_NAME="${CSV_NAME:-matrix-docker.csv}"

docker build -t "$IMAGE" "$ROOT"
mkdir -p "$ROOT/results"
rm -f "$ROOT/results/$CSV_NAME"

for scenario in cpu io-below io-pool-bound io-stub-bound; do
  for model in platform virtual scala-future zio kotlin; do
    docker run --rm \
      --cpus="$CPUS" \
      --memory="$MEMORY" \
      --memory-swap="$MEMORY" \
      -v "$ROOT/results:/results" \
      "$IMAGE" \
      --model "$model" \
      --scenario "$scenario" \
      --duration-sec "$DURATION" \
      --warmup-sec "$WARMUP" \
      --csv "/results/$CSV_NAME"
    echo
  done
done
