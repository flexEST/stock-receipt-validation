# Stock Receipt Validation

Reconcile a purchase order against one or more dock receiving exports before posting inventory. Catch split shipments that are still short, over-deliveries, SKU substitutions, unknown order lines, and re-imported scans in one auditable report. Runs offline, makes no inventory changes, and uses only the JDK.

## Run the demo

Requires JDK 21 or later. Run from the repository root:

```sh
java StockReceipt.java examples/order.tsv examples/dock-morning.tsv examples/dock-afternoon.tsv
```

The demo exits **2** on purpose. Eight of twelve white mugs arrived; black mugs did not count toward that line. Seven of five rolls of tape arrived after counting a replayed event just once. The binder scan is not linked to this order. See [the full report](examples/expected-report.tsv).

To save a report, append `> report.tsv`. To run the tests, use `sh test.sh`; its only dependencies are the JDK and standard Unix shell utilities.

## Import your exports

Use one UTF-8 tab-separated purchase order and one or more UTF-8 tab-separated receipt batches. Headers must match exactly; fields must not be empty or contain tabs or line breaks. Quantities are positive whole units, not fractions or corrections.

| File | Columns in order |
| --- | --- |
| Purchase order | `line_id`, `sku`, `quantity` |
| Receipt batch | `receipt_event_id`, `line_id`, `sku`, `quantity` |

A receipt event ID identifies one scan line, not an entire delivery. Use a stable identifier such as a shipment number plus a scan line number. Line IDs are unique within the order; a SKU can appear on multiple lines. IDs and SKUs are matched exactly. Every run reads a complete snapshot of the order and all cumulative receipt batches.

- **MATCH**, **SHORT**, **EXCESS** summarize accepted units per purchase-order line. The delta is received minus expected.
- **SUBSTITUTE** and **UNKNOWN_LINE** list rejected scans; those units do not reduce shortages. A substitute must be reviewed and resolved outside this tool.
- **DUPLICATE** flags an identical event seen more than once; it is counted at most once. A changed payload for the same event ID is an input error, not a second receipt.
- Summary rows are sorted by line ID, then exception rows by receipt event ID. On successful parsing, batch and row order do not change the report. The event rows report scanned quantities; expected quantity and delta are left blank because they appear on the summary row.

| Exit code | Meaning |
| --- | --- |
| 0 | Every line matched, with no exceptions |
| 1 | Invalid input or file error; no report emitted |
| 2 | Report emitted; review shortages, surpluses, or exceptions |

This tool compares snapshots, not live inventory. Do not use it to post receipts, authorize substitutes, or infer which order a scan belongs to.

## License

[MIT](LICENSE).
