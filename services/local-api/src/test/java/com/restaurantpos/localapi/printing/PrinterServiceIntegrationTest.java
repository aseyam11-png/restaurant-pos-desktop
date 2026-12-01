package com.restaurantpos.localapi.printing;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.time.OffsetDateTime;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.auth.AuthDtos.CurrentUser;
import com.restaurantpos.localapi.auth.CurrentActor;
import com.restaurantpos.localapi.catalog.CatalogDtos.CreateCategoryRequest;
import com.restaurantpos.localapi.catalog.CatalogDtos.CreateProductRequest;
import com.restaurantpos.localapi.catalog.CatalogDtos.PricingMode;
import com.restaurantpos.localapi.catalog.CatalogService;
import com.restaurantpos.localapi.orders.OrderDtos.CreateOrderRequest;
import com.restaurantpos.localapi.orders.OrderDtos.OrderLineRequest;
import com.restaurantpos.localapi.orders.OrderDtos.OrderType;
import com.restaurantpos.localapi.orders.OrderService;
import com.restaurantpos.localapi.printing.PrinterDtos.DispatchPrintRequest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "pos.security.local-token=integration-test-token")
@Import(PrinterServiceIntegrationTest.PrintTransportConfiguration.class)
class PrinterServiceIntegrationTest {
    @Autowired private CatalogService catalog;
    @Autowired private OrderService orders;
    @Autowired private PrinterService printer;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private RecordingPrintTransport transport;

    @Test
    void kitchenTicketCannotDispatchUntilCustomerReceiptHasBeenHandedToSpooler() {
        var category = catalog.createCategory(new CreateCategoryRequest("Printer-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Kitchen dispatch item", "piece", PricingMode.FIXED,
            new BigDecimal("6.00"), false
        ));
        var order = orders.createOrder("printer-order-" + UUID.randomUUID(), new CreateOrderRequest(
            "Printer customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS", List.of()
        ));

        UUID customerJobId = jdbc.queryForObject(
            "SELECT id FROM print_jobs WHERE order_id = ? AND document_type = 'CUSTOMER_ORDER'",
            UUID.class, order.id()
        );
        UUID kitchenJobId = jdbc.queryForObject(
            "SELECT id FROM print_jobs WHERE order_id = ? AND document_type = 'KITCHEN_TICKET'",
            UUID.class, order.id()
        );

        try {
            assertThrows(PosException.class, () -> printer.dispatch(
                kitchenJobId, new DispatchPrintRequest("Test Printer", 80)
            ));
            assertEquals("QUEUED", printStatus(kitchenJobId));
            assertEquals(0, transport.printedDocuments().size());

            var customerResult = printer.dispatch(
                customerJobId, new DispatchPrintRequest("Test Printer", 80)
            );
            assertEquals("DISPATCHED", customerResult.status());
            assertTrue(transport.printedDocuments().get(0).contains("فاتورة بيع"));
            assertFalse(String.join("\n", transport.printedDocuments().get(0)).contains("1 piece"));

            var kitchenResult = printer.dispatch(
                kitchenJobId, new DispatchPrintRequest("Test Printer", 80)
            );
            assertEquals("DISPATCHED", kitchenResult.status());
            List<String> kitchenTicket = transport.printedDocuments().get(1);
            String renderedKitchenTicket = String.join("\n", kitchenTicket);
            assertTrue(renderedKitchenTicket.contains("تذكرة المطبخ"));
            assertTrue(renderedKitchenTicket.contains("1 piece"));
            assertFalse(renderedKitchenTicket.contains("6.00"));
            assertFalse(renderedKitchenTicket.contains("ILS"));
        } finally {
            jdbc.update("DELETE FROM print_jobs WHERE order_id = ?", order.id());
            jdbc.update("DELETE FROM order_lines WHERE order_id = ?", order.id());
            jdbc.update("DELETE FROM payment_refunds WHERE order_id = ?", order.id());
            jdbc.update("DELETE FROM payments WHERE order_id = ?", order.id());
            jdbc.update("DELETE FROM order_idempotency WHERE order_id = ?", order.id());
            jdbc.update("DELETE FROM audit_events WHERE aggregate_id = ?", order.id());
            jdbc.update("DELETE FROM outbox_events WHERE aggregate_id = ?", order.id());
            jdbc.update("DELETE FROM orders WHERE id = ?", order.id());
            jdbc.update("DELETE FROM products WHERE id = ?", product.id());
            jdbc.update("DELETE FROM categories WHERE id = ?", category.id());
        }
    }

    @Test
    void managerCanSaveSeparatePrinterProfilesButCashierCannotChangeThem() {
        var manager = new CurrentUser(
            UUID.randomUUID(), "manager", "Manager", "MANAGER",
            OffsetDateTime.now().plusHours(1), false
        );
        CurrentActor.set(manager);
        try {
            var saved = printer.updatePrinterSettings(new PrinterDtos.UpdatePrinterSettingsRequest(
                new PrinterDtos.PrinterProfile("Test Printer", 58),
                new PrinterDtos.PrinterProfile("Test Printer", 80)
            ));
            assertEquals(58, saved.customerReceipt().paperWidthMm());
            assertEquals(80, saved.kitchenTicket().paperWidthMm());
            assertEquals("Test Printer", saved.customerReceipt().printerName());
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM printer_settings", Integer.class));
        } finally {
            CurrentActor.clear();
        }

        CurrentActor.set(new CurrentUser(
            UUID.randomUUID(), "cashier", "Cashier", "CASHIER",
            OffsetDateTime.now().plusHours(1), false
        ));
        try {
            assertThrows(PosException.class, () -> printer.updatePrinterSettings(
                new PrinterDtos.UpdatePrinterSettingsRequest(
                    new PrinterDtos.PrinterProfile("Test Printer", 80),
                    new PrinterDtos.PrinterProfile("Test Printer", 58)
                )
            ));
        } finally {
            CurrentActor.clear();
        }
        assertEquals(58, printer.printerSettings().customerReceipt().paperWidthMm());
        assertEquals(80, printer.printerSettings().kitchenTicket().paperWidthMm());
    }

    private String printStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM print_jobs WHERE id = ?", String.class, id);
    }

    @TestConfiguration
    static class PrintTransportConfiguration {
        @Bean
        @Primary
        RecordingPrintTransport recordingPrintTransport() {
            return new RecordingPrintTransport();
        }
    }

    static class RecordingPrintTransport implements LocalPrintTransport {
        private final List<List<String>> printedDocuments = new ArrayList<>();

        @Override
        public List<PrinterDtos.PrinterView> listPrinters() {
            return List.of(new PrinterDtos.PrinterView("Test Printer", true));
        }

        @Override
        public synchronized void print(String printerName, int paperWidthMm, List<String> lines) {
            if (!"Test Printer".equals(printerName)) {
                throw new IllegalArgumentException("Unexpected test printer.");
            }
            if (paperWidthMm != 58 && paperWidthMm != 80) {
                throw new IllegalArgumentException("Unexpected paper width.");
            }
            printedDocuments.add(List.copyOf(lines));
        }

        synchronized List<List<String>> printedDocuments() {
            return List.copyOf(printedDocuments);
        }
    }
}
