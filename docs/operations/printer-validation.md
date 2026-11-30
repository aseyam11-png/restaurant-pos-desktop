# Local printer validation

## Implemented adapter

The local API now enumerates printers registered with the operating system through Java Print Service and can submit a receipt/test page using the selected installed driver. Supported page widths in the adapter are 58 mm and 80 mm.

- GET /api/v1/printing/printers — list OS printer queues and the OS default printer.
- POST /api/v1/printing/test — submit an Arabic/English printer test page.
- POST /api/v1/printing/jobs/{id}/dispatch — send a queued or failed customer-order job to a selected printer.
- GET /api/v1/print-jobs — inspect queued, dispatched, and failed jobs.

The current adapter uses the OS driver and spooler. It does not send raw ESC/POS commands or configure printer-specific cutters, drawers, logos, barcodes, or vendor status sensors.

## Status semantics

- QUEUED: durable order print job created with the order transaction.
- DISPATCHED: the local API submitted the job through the operating-system print API. This is not proof that paper physically emerged.
- FAILED: the OS print API rejected the dispatch; inspect lastError and correct the printer/driver problem before retrying.
- PRINTED: reserved by the existing schema; this adapter does not claim this state because it cannot independently confirm physical output.

A DISPATCHED job is not automatically dispatched again. If paper output is uncertain, inspect the printer/spooler before creating an explicit reprint; otherwise a retry can produce a duplicate receipt.

## Physical acceptance checklist

Run this checklist on each supported Windows and macOS release candidate with the actual printer model and driver. Record OS build, printer model, driver/version, paper width, result, and a photo of the paper output (without real customer data).

1. Select the intended printer from the OS printer list and print the test page.
2. Confirm both Arabic and English are legible, correctly shaped, and not clipped.
3. Print short, typical, and long customer receipts at 58 mm and/or 80 mm as applicable.
4. Verify business name, invoice label, order number, customer name, date, quantities, unit prices, totals, and footer.
5. Confirm product identifiers and wallet sender phone numbers are absent from customer paper.
6. Disconnect the printer or make it unavailable; verify the API reports FAILED and the order remains saved.
7. Restore the printer, dispatch a failed job, and confirm only one paper copy is produced.
8. Simulate out-of-paper/cover-open conditions using the printer's supported driver controls and document whether the OS reports the condition.
9. Reboot the app and OS, then print again to verify printer discovery and queue behavior.

## Release limitation

No physical printer was attached to the GitHub runners. CI can compile the adapter and test receipt formatting, but cannot validate paper feed, Arabic fonts, cutter behavior, driver status, or the actual printed result. Do not mark physical printer verification complete until the checklist has been executed on real hardware.
