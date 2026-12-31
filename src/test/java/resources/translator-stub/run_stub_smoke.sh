#!/usr/bin/env bash
# Manual smoke test for the translator stub (phase 2).
# Usage:
#   ./run_stub_smoke.sh                             # looks for fake_translator.py next to this script
#   ./run_stub_smoke.sh /path/to/fake_translator.py  # or pass the path explicitly
#   STUB=/path/to/fake_translator.py ./run_stub_smoke.sh

# Intentionally WITHOUT `set -e`: on error scenarios we want to see `exit=...` and keep going,
# instead of aborting on the first non-zero exit code.
set -u
set -o pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
STUB="${1:-${STUB:-$SCRIPT_DIR/fake_translator.py}}"
WORK_DIR="/tmp/stubtest"

if [[ ! -f "$STUB" ]]; then
  echo "ERROR: stub script not found: $STUB" >&2
  echo "Pass the path as an argument: $0 /path/to/fake_translator.py" >&2
  exit 1
fi

# The stub reads its schema from its own directory (Path(__file__).parent / 'schema.sql').
STUB_DIR="$(cd -- "$(dirname -- "$STUB")" && pwd)"
if [[ ! -f "$STUB_DIR/schema.sql" ]]; then
  echo "ERROR: schema.sql is missing next to $STUB — both phase 2 files must be in the same directory." >&2
  exit 1
fi

# Clean start: translator.log is opened in append mode ('a'), so without cleanup it would grow across runs.
rm -rf "$WORK_DIR"
mkdir -p "$WORK_DIR"
cd "$WORK_DIR" || exit 1
touch book.epub

echo "== 1) --prepare =="
python3 "$STUB" book.epub --project-dir "$WORK_DIR/proj" --prepare
rc1=$?
echo "exit=$rc1"

echo
echo "== 2) --translate --resume (same project dir) =="
python3 "$STUB" book.epub --project-dir "$WORK_DIR/proj" --translate --resume
rc2=$?
echo "exit=$rc2"

echo
echo "== 3) STUB_MODE=noop_glossary --all (separate proj2 dir) =="
STUB_MODE=noop_glossary python3 "$STUB" book.epub --project-dir "$WORK_DIR/proj2" --all
rc3=$?
echo "exit=$rc3"

echo
echo "Exit codes: $rc1 $rc2 $rc3 (expected: 0 0 0 — including the intentional glossary-gate trap in step 3)."
if [[ "$rc1" -eq 0 && "$rc2" -eq 0 && "$rc3" -eq 0 ]]; then
  exit 0
fi
exit 1