package com.restaurantpos.localapi.printing;

import java.util.List;
import java.util.UUID;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.auth.CurrentActor;
import com.restaurantpos.localapi.orders.OrderDtos.PrintJobView;
import com.restaurantpos.localapi.orders.OrderService;
import com.restaurantpos.localapi.settings.StoreSettingsService;
import com.restaurantpos.localapi.printing.PrinterDtos.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Service
public class PrinterService {
    private final JdbcTemplate jdbc;
    private final LocalPrintTransport transport;
    private final OrderService orders;
    private final StoreSettingsService settings;
    private final TransactionTemplate transactions;

    public PrinterService(
        JdbcTemplate jdbc,
        LocalPrintTransport transport,
        OrderService orders,
        StoreSettingsService settings,
        PlatformTransactionManager transactionManager
    ) {
        this.jdbc = jdbc;
        this.transport = transport;
        this.orders = orders;
        this.settings = settings;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public List<PrinterView> listPrinters() {
        return transport.listPrinters();
    }

    public PrinterSettingsView printerSettings() {
        List<PrinterView> available = transport.listPrinters();
        String defaultName = available.stream()
            .filter(PrinterView::defaultPrinter)
            .map(PrinterView::name)
            .findFirst()
            .orElseGet(() -> available.stream().findFirst().map(PrinterView::name).orElse(null));

        var saved = jdbc.query(
            "SELECT document_type, printer_name, paper_width_mm FROM printer_settings",
            rs -> {
                java.util.Map<String, PrinterProfile> result = new java.util.HashMap<>();
                while (rs.next()) {
                    result.put(rs.getString("document_type"), new PrinterProfile(
                        rs.getString("printer_name"),
                        rs.getInt("paper_width_mm")
                    ));
                }
                return result;
            }
        );
        PrinterProfile defaultProfile = defaultName == null ? null : new PrinterProfile(defaultName, 80);
        return new PrinterSettingsView(
            saved.getOrDefault("CUSTOMER_ORDER", defaultProfile),
            saved.getOrDefault("KITCHEN_TICKET", defaultProfile)
        );
    }

    @org.springframework.transaction.annotation.Transactional
    public PrinterSettingsView updatePrinterSettings(UpdatePrinterSettingsRequest request) {
        String role = CurrentActor.role();
        if (!"OWNER".equals(role) && !"MANAGER".equals(role)) {
            throw PosException.forbidden("Only the owner or a manager can change printer defaults.");
        }
        if (request == null || request.customerReceipt() == null || request.kitchenTicket() == null) {
            throw PosException.badRequest("INVALID_PRINTER_SETTINGS", "Both customer receipt and kitchen ticket printer profiles are required.");
        }
        validatePrinterProfile(request.customerReceipt());
        validatePrinterProfile(request.kitchenTicket());

        savePrinterProfile("CUSTOMER_ORDER", request.customerReceipt());
        savePrinterProfile("KITCHEN_TICKET", request.kitchenTicket());
        return printerSettings();
    }

    private void validatePrinterProfile(PrinterProfile profile) {
        JavaxPrintTransport.validateWidth(profile.paperWidthMm());
        boolean installed = transport.listPrinters().stream()
            .anyMatch(printer -> printer.name().equals(profile.printerName()));
        if (!installed) {
            throw PosException.badRequest(
                "PRINTER_NOT_AVAILABLE",
                "The selected printer is not currently registered with the operating system."
            );
        }
    }

    private void savePrinterProfile(String documentType, PrinterProfile profile) {
        jdbc.update("""
            INSERT INTO printer_settings(document_type, printer_name, paper_width_mm, updated_at, updated_by)
            VALUES (?, ?, ?, now(), ?)
            ON CONFLICT (document_type)
            DO UPDATE SET
                printer_name = EXCLUDED.printer_name,
                paper_width_mm = EXCLUDED.paper_width_mm,
                updated_at = now(),
                updated_by = EXCLUDED.updated_by
            """, documentType, profile.printerName(), profile.paperWidthMm(), CurrentActor.name());
    }


    public PrinterTestResult testPrinter(PrinterTestRequest request) {
        JavaxPrintTransport.validateWidth(request.paperWidthMm());
        try {
            transport.print(
                request.printerName(),
                request.paperWidthMm(),
                ReceiptFormatter.testPage(settings.get().businessName(), request.paperWidthMm())
            );
            return new PrinterTestResult(
                true, request.printerName(), request.paperWidthMm(), "DISPATCHED",
                "The operating-system print API accepted the test job. Confirm paper output at the printer."
            );
        } catch (Exception exception) {
            return new PrinterTestResult(
                false, request.printerName(), request.paperWidthMm(), "FAILED",
                safeMessage(exception)
            );
        }
    }

    public PrintJobView dispatch(UUID printJobId, DispatchPrintRequest request) {
        JavaxPrintTransport.validateWidth(request.paperWidthMm());
        JobRow job = transactions.execute(transactionStatus -> {
            JobRow locked = jdbc.query("""
                SELECT j.id, j.order_id, o.order_no, j.document_type, j.status,
                       j.is_reprint, j.attempts, j.created_at, j.last_error
                FROM print_jobs j
                JOIN orders o ON o.id = j.order_id
                WHERE j.id = ?
                FOR UPDATE OF j
                """,
                rs -> rs.next() ? new JobRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject("order_id", UUID.class),
                    rs.getLong("order_no"),
                    rs.getString("document_type"),
                    rs.getString("status"),
                    rs.getBoolean("is_reprint"),
                    rs.getInt("attempts"),
                    rs.getObject("created_at", java.time.OffsetDateTime.class),
                    rs.getString("last_error")
                ) : null,
                printJobId
            );
            if (locked == null) throw PosException.notFound("Print job was not found.");
            if (!"CUSTOMER_ORDER".equals(locked.documentType())
                && !"KITCHEN_TICKET".equals(locked.documentType())) {
                throw PosException.conflict("UNSUPPORTED_PRINT_DOCUMENT", "This print document type is not supported by the local printer adapter.");
            }
            if ("CANCELLED".equals(locked.status())) {
                throw PosException.conflict("PRINT_JOB_CANCELLED", "The order was cancelled before this ticket was sent to the printer.");
            }
            if ("KITCHEN_TICKET".equals(locked.documentType())) {
                Long customerReceiptDispatched = jdbc.queryForObject("""
                    SELECT COUNT(*)
                    FROM print_jobs
                    WHERE order_id = ?
                      AND document_type = 'CUSTOMER_ORDER'
                      AND status = 'DISPATCHED'
                    """, Long.class, locked.orderId());
                if (customerReceiptDispatched == null || customerReceiptDispatched == 0) {
                    throw PosException.conflict(
                        "CUSTOMER_RECEIPT_REQUIRED",
                        "Send the customer receipt to the operating-system spooler before dispatching the kitchen ticket."
                    );
                }
            }
            if (!"QUEUED".equals(locked.status()) && !"FAILED".equals(locked.status())) {
                throw PosException.conflict(
                    "PRINT_JOB_NOT_RETRYABLE",
                    "This job has already been handed to the operating-system spooler or is in an unknown physical-output state. Create an explicit reprint job instead."
                );
            }
            int claimed = jdbc.update("""
                UPDATE print_jobs
                SET status = 'DISPATCHED', attempts = attempts + 1,
                    dispatched_at = now(), last_error = NULL
                WHERE id = ? AND status IN ('QUEUED', 'FAILED')
                """, printJobId);
            if (claimed != 1) {
                throw PosException.conflict("PRINT_JOB_ALREADY_CLAIMED", "Another request already claimed this print job.");
            }
            return locked;
        });
        if (job == null) throw PosException.notFound("Print job was not found.");

        // The claim is committed before touching the document source or OS spooler.
        // Never hold a DB transaction or row lock while a printer driver is executing.
        try {
            var document = orders.customerDocument(job.orderId());
            var receiptLines = "KITCHEN_TICKET".equals(job.documentType())
                ? ReceiptFormatter.kitchenTicket(document)
                : ReceiptFormatter.customerReceipt(document, settings.get());
            transport.print(request.printerName(), request.paperWidthMm(), receiptLines);
        } catch (Exception exception) {
            // A preparation failure is retryable too; do not leave the job stuck DISPATCHED.
            transactions.executeWithoutResult(transactionStatus ->
                jdbc.update("""
                    UPDATE print_jobs
                    SET status = 'FAILED', last_error = ?
                    WHERE id = ? AND status = 'DISPATCHED'
                    """, safeMessage(exception), printJobId)
            );
        }
        return transactions.execute(transactionStatus -> findJob(printJobId));
    }

    private PrintJobView findJob(UUID id) {
        return jdbc.query("""
            SELECT j.id, j.order_id, o.order_no, j.document_type, j.status,
                   j.is_reprint, j.attempts, j.created_at, j.last_error
            FROM print_jobs j JOIN orders o ON o.id = j.order_id
            WHERE j.id = ?
            """,
            rs -> rs.next() ? new PrintJobView(
                rs.getObject("id", UUID.class),
                rs.getObject("order_id", UUID.class),
                rs.getLong("order_no"),
                rs.getString("document_type"),
                rs.getString("status"),
                rs.getBoolean("is_reprint"),
                rs.getInt("attempts"),
                rs.getObject("created_at", java.time.OffsetDateTime.class),
                rs.getString("last_error")
            ) : null,
            id
        );
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) return "The operating-system print spooler rejected the job.";
        return message.length() > 500 ? message.substring(0, 500) : message;
    }

    private record JobRow(
        UUID id, UUID orderId, long orderNumber, String documentType, String status,
        boolean reprint, int attempts, java.time.OffsetDateTime createdAt, String lastError
    ) {}
}
