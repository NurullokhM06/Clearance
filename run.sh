#!/usr/bin/env bash
# Build (if needed) and run Clearance locally. Requires Java 17+ and Maven.
#   ./run.sh                      -> dev mode: embedded cluster + demo data + API on :8080
#   ./run.sh benchmark --records 1000000
set -euo pipefail
cd "$(dirname "$0")"

if [[ ! -f target/clearance.jar || -n "$(find src pom.xml -newer target/clearance.jar -print -quit)" ]]; then
  mvn -B -q -DskipTests package
fi

if [[ $# -eq 0 ]]; then
  set -- dev
fi

exec java -Xmx2g -cp "target/clearance.jar:target/lib/*" com.nurullokh.clearance.App "$@"
