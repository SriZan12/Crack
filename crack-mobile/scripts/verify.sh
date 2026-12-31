#!/usr/bin/env bash
# Run only against a fresh, isolated copy of the reviewed local backend.
set -euo pipefail
cd "$(dirname "$0")/.."
source_dir="${1:-../crack-backend}"
test -f "$source_dir/.env.example" && test -f "$source_dir/compose.yaml" || {
    echo "Provide the path to the reviewed Phase 04 backend as the first argument." >&2
    exit 1
}
test_dir="$(mktemp -d)"
project="crack-check-$(date +%s)-$$"
tar -C "$source_dir" -cf - Dockerfile .dockerignore compose.yaml .env.example manage.py requirements.txt accounts config common conversations safety | tar -C "$test_dir" -xf -
cp "$test_dir/.env.example" "$test_dir/.env"
export API_PORT="${CHECK_PORT:-18051}" PG_HOST_PORT="${CHECK_PG_PORT:-55451}" REDIS_HOST_PORT="${CHECK_REDIS_PORT:-56351}"
export CRACK_TEST_ORIGIN="http://127.0.0.1:$API_PORT"
export CRACK_SCREENSHOTS="$PWD/build/screens"
export CRACK_QA_TIMINGS="$PWD/build/timings.csv"
mkdir -p "$CRACK_SCREENSHOTS"
stack() { docker compose -p "$project" -f "$test_dir/compose.yaml" --env-file "$test_dir/.env" "$@"; }
cleanup() {
    stack down --volumes
    python3 -c 'import shutil,sys; shutil.rmtree(sys.argv[1])' "$test_dir"
}
trap cleanup EXIT
stack up --build --wait -d
./gradlew :domain:desktopTest :data:desktopTest :presentation:desktopTest :composeApp:desktopTest --rerun
python3 scripts/timings.py "$CRACK_QA_TIMINGS"
