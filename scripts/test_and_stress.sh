#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

MODE="${1:---full}"
FRAMES="${2:-2000000}"

echo "=== [1/4] Running JUnit 5 Core Unit Tests ==="
./gradlew :core:test -Ploader=none --rerun-tasks

echo ""
echo "=== [2/4] Running Maximum Stress-Test Harness (${FRAMES} frames + 12-thread gauntlet) ==="
./gradlew :core:stressRun -Ploader=none --args="${FRAMES}"

echo ""
if [[ "$MODE" == "--quick" ]]; then
  echo "=== [3/4] Building All 6 Fabric Minecraft Targets ==="
  ./gradlew collectJars -Ploader=fabric
else
  echo "=== [3/4] Building ALL 23 Loader x Minecraft Targets ==="
  ./gradlew collectJars
fi

echo ""
echo "=== [4/4] Running Cross-Version Mixin & Bytecode Jar Auditor ==="
python3 scripts/verify_jars.py

echo ""
echo "ALL CHECKS & STRESS TESTS PASSED!"
