#!/bin/sh
set -eu
cd "$(dirname "$0")"
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT HUP INT TERM
run() {
  wanted="$1"; shift
  rc=0
  java StockReceipt.java "$@" > "$scratch/out" 2> "$scratch/err" || rc=$?
  if [ "$rc" -ne "$wanted" ]; then cat "$scratch/err" >&2; echo "Expected exit $wanted, got $rc" >&2; exit 1; fi
}
no_partial() { test ! -s "$scratch/out"; }
receipt_header() { printf 'receipt_event_id\tline_id\tsku\tquantity\n'; }
order_header() { printf 'line_id\tsku\tquantity\n'; }
run 2 examples/order.tsv examples/dock-morning.tsv examples/dock-afternoon.tsv
diff -u examples/expected-report.tsv "$scratch/out"
run 2 examples/order.tsv examples/dock-afternoon.tsv examples/dock-morning.tsv
diff -u examples/expected-report.tsv "$scratch/out"
{ order_header; printf 'L1\tSAME\t2\nL2\tSAME\t1\n'; } > "$scratch/order"
{ receipt_header; printf 'A\tL1\tSAME\t1\nB\tL1\tSAME\t1\nC\tL2\tSAME\t1\n'; } > "$scratch/batch"
run 0 "$scratch/order" "$scratch/batch"
test "$(grep -c '^MATCH' "$scratch/out")" -eq 2
receipt_header > "$scratch/empty"
run 2 "$scratch/order" "$scratch/empty"
test "$(grep -c '^SHORT' "$scratch/out")" -eq 2
{ receipt_header; printf 'A\tL1\tSAME\t2\n'; } > "$scratch/conflict"
run 1 "$scratch/order" "$scratch/batch" "$scratch/conflict"
no_partial
grep -q 'conflicting payload' "$scratch/err"
{ receipt_header; printf 'A\tL1\tSAME\t0\n'; } > "$scratch/invalid"
run 1 "$scratch/order" "$scratch/invalid"
no_partial
grep -q 'positive 64-bit integer' "$scratch/err"
{ order_header; printf 'L1\tSAME\t2\nL1\tOTHER\t3\n'; } > "$scratch/bad-order"
run 1 "$scratch/bad-order" "$scratch/batch"
no_partial
grep -q 'duplicate purchase-order line' "$scratch/err"
{ receipt_header; printf 'A\tL1\tSAME\t9223372036854775807\nB\tL1\tSAME\t1\n'; } > "$scratch/overflow"
run 1 "$scratch/order" "$scratch/overflow"
no_partial
grep -q 'overflow' "$scratch/err"
printf 'unexpected\theader\n' > "$scratch/header"
run 1 "$scratch/order" "$scratch/header"
no_partial
grep -q 'expected header' "$scratch/err"
run 1 "$scratch/order" "$scratch/nonexistent"
no_partial
echo '10 CLI scenarios passed.'
