# Physical receipt-printer qualification

## Current capability boundary

The current desktop release uses the operating-system print dialog. It is not yet a certified direct ESC/POS transport, and successful browser or PDF rendering does not prove that a physical thermal printer prints correctly.

## Required test matrix

- Windows 11: install the printer's vendor driver, set it as a Windows printer, print a customer receipt and a kitchen/order slip, then verify paper width, margins, cutter, cash-drawer pulse (only when supported), and recovery after printer-offline.
- macOS: install the vendor driver or supported AirPrint/CUPS queue, print the same documents, and verify page scaling, RTL/Arabic shaping, and the selected paper profile.
- Test at least one 58 mm and one 80 mm printer if both widths are in the product's support scope.
- Test Arabic, Latin, digits, mixed direction text, long item names, discounts, tax, and totals that wrap at the right edge.
- Verify that cancellation after printing is recorded as cancelled and that reprints are explicitly marked in the audit trail.
- Disconnect USB/network during printing, restore the connection, and verify the operator can identify failed, pending, and completed jobs without silently duplicating a ticket.

## Evidence required to close this gate

Attach OS version, printer manufacturer/model, connection type, driver/firmware version, paper width, sample receipt photographs, print-job status evidence, and a pass/fail result for each scenario. Never mark this gate passed from a CI-only PDF build.

## Operator checks

Windows: inspect installed queues with `Get-Printer` and queue state with `Get-PrintJob -PrinterName '<name>'`.

macOS: inspect queues with `lpstat -p -d` and pending jobs with `lpstat -o`.

CI can validate receipt rendering and source-level contracts, but physical cutter, feed, darkness, drawer kick, and offline recovery require the actual device.