# Local printer validation

## Implemented adapter

The local API enumerates printers registered with the operating system through Java Print Service and submits customer receipts, kitchen tickets, and test pages using the selected installed driver. Supported page widths are 58 mm and 80 mm.

- GET /api/v1/printing/printers — list OS printer queues and the OS default printer.
- POST /api/v1/printing/test — submit an Arabic/English printer test page.
- POST /api/v1/printing/jobs/{id}/dispatch — send a queued or failed customer receipt or kitchen-ticket job to a selected printer. A kitchen ticket is accepted only after the customer receipt has been handed to the OS spooler.
- GET /api/v1/print-jobs — inspect queued, dispatched, failed, and cancelled jobs.

The current adapter uses the OS driver and spooler. It does not send raw ESC/POS commands or configure printer-specific cutters, drawers, logos, barcodes, or vendor status sensors.

## Status semantics

- QUEUED: durable customer-receipt and kitchen-ticket jobs are created with the order transaction.
- DISPATCHED: the local API submitted the job through the operating-system print API. The kitchen ticket requires the customer receipt job to be DISPATCHED first. This is not proof that paper physically emerged.
- FAILED: document preparation or OS spooler dispatch failed; inspect lastError and correct the cause before retrying.
- CANCELLED: the order was cancelled before that queued/failed ticket was dispatched. A DISPATCHED job is retained as evidence and is not rewritten as cancelled.
- PRINTED: reserved by the schema; this adapter does not claim it because it cannot independently confirm physical output.

A DISPATCHED job is not automatically dispatched again. If paper output is uncertain, inspect the printer/spooler before creating an explicit reprint; otherwise a retry can produce a duplicate receipt.

## Physical acceptance checklist

Run this checklist on each supported Windows and macOS release candidate with the actual printer model and driver. Record OS build, printer model, driver/version, paper width, result, and a photo of the paper output (without real customer data).

1. Select the intended printer from the OS printer list and print the test page.
2. Confirm both Arabic and English are legible, correctly shaped, and not clipped.
3. Print short, typical, and long customer receipts at 58 mm and/or 80 mm as applicable.
4. Verify the customer receipt has the business name, invoice label, order number, customer, date, item names, line amounts, totals, and footer; it must not show product numbers, quantities, unit prices, or wallet sender phone.
5. Verify the kitchen ticket shows item names and quantities without financial amounts or wallet sender data.
6. Confirm the cashier dispatches the customer receipt before the kitchen ticket; verify the API rejects a kitchen-ticket dispatch before that handoff.
7. Cancel an order before dispatch and verify its queued/failed tickets become CANCELLED; cancel after dispatch and verify the dispatched event remains auditable.
8. Disconnect the printer or make it unavailable; verify the API reports FAILED and the order remains saved.
9. Restore the printer, retry only the failed job, and confirm only one paper copy is produced.
10. Simulate out-of-paper/cover-open conditions with the driver's controls and document whether the OS reports the condition.
11. Reboot the app and OS, then print again to verify discovery and queue behavior.

## Release limitation

No physical printer was attached to the GitHub runners. CI can compile the adapter and test receipt formatting, but cannot validate paper feed, Arabic fonts, cutter behavior, driver status, or the actual printed result. Do not mark physical printer verification complete until the checklist has been executed on real hardware.
