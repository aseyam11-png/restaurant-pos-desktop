package com.restaurantpos.localapi.printing;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import com.restaurantpos.localapi.printing.CustomerDocumentDtos.CustomerOrderDocument;
import com.restaurantpos.localapi.printing.CustomerDocumentDtos.CustomerOrderLine;
import com.restaurantpos.localapi.settings.StoreSettingsDtos.StoreSettingsView;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReceiptFormatterTest {
    @Test
    void customerReceiptContainsRequiredFieldsAndDoesNotInventInternalPaymentData() {
        var document = new CustomerOrderDocument(
            java.util.UUID.randomUUID(),
            1042L,
            "Receipt Customer",
            "TAKEAWAY",
            OffsetDateTime.parse("2026-11-30T12:30:00Z"),
            new BigDecimal("20.00"),
            new BigDecimal("2.00"),
            new BigDecimal("1.35"),
            new BigDecimal("19.35"),
            "SAR",
            List.of(new CustomerOrderLine(
                "Falafel plate", "piece",
                new BigDecimal("2"), new BigDecimal("10.00"), new BigDecimal("20.00")
            ))
        );
        var settings = new StoreSettingsView("SAR", new BigDecimal("7.50"), "Test Restaurant", "Thank you");

        List<String> lines = ReceiptFormatter.customerReceipt(document, settings);
        String receipt = String.join("\n", lines);

        assertTrue(receipt.contains("Test Restaurant"));
        assertTrue(receipt.contains("فاتورة بيع"));
        assertTrue(receipt.contains("#1042"));
        assertTrue(receipt.contains("Receipt Customer"));
        assertTrue(receipt.contains("Falafel plate"));
        assertTrue(receipt.contains("20.00"));
        assertTrue(receipt.contains("19.35 SAR"));
        assertFalse(receipt.contains("2 piece"));
        assertFalse(receipt.contains("10.00"));
        assertFalse(receipt.contains("0591234567"));
        assertFalse(receipt.contains("productNumber"));
    }

    @Test
    void kitchenTicketContainsPreparationQuantitiesButNeverFinancialAmounts() {
        var document = new CustomerOrderDocument(
            java.util.UUID.randomUUID(),
            1042L,
            "Kitchen Customer",
            "DINE_IN",
            OffsetDateTime.parse("2026-11-30T12:30:00Z"),
            new BigDecimal("20.00"),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            new BigDecimal("20.00"),
            "SAR",
            List.of(new CustomerOrderLine(
                "Falafel plate", "piece",
                new BigDecimal("2"), new BigDecimal("10.00"), new BigDecimal("20.00")
            ))
        );

        List<String> lines = ReceiptFormatter.kitchenTicket(document);
        String ticket = String.join("\n", lines);

        assertTrue(ticket.contains("تذكرة المطبخ"));
        assertTrue(ticket.contains("#1042"));
        assertTrue(ticket.contains("Falafel plate"));
        assertTrue(ticket.contains("2 piece"));
        assertFalse(ticket.contains("10.00"));
        assertFalse(ticket.contains("20.00"));
        assertFalse(ticket.contains("SAR"));
    }

    @Test
    void supportsOnlyTheTwoDocumentedThermalPaperWidths() {
        assertDoesNotThrow(() -> JavaxPrintTransport.validateWidth(58));
        assertDoesNotThrow(() -> JavaxPrintTransport.validateWidth(80));
        assertThrows(RuntimeException.class, () -> JavaxPrintTransport.validateWidth(57));
    }

    @Test
    void narrowThermalReceiptWrapsLongArabicTextWithoutClippingOrDroppingCharacters() {
        BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 8));
            FontMetrics metrics = graphics.getFontMetrics();

            String longArabicToken = "مطبخ".repeat(70);
            List<String> wrapped = JavaxPrintTransport.wrapLines(longArabicToken, 110, metrics);

            assertTrue(wrapped.size() > 1);
            assertEquals(longArabicToken, String.join("", wrapped));
            assertTrue(wrapped.stream().allMatch(row -> metrics.stringWidth(row) <= 110));
        } finally {
            graphics.dispose();
        }
    }

    @Test
    void receiptWrapperPreservesWordsAndUsesMoreThanOneLineWhenRequired() {
        BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 8));
            FontMetrics metrics = graphics.getFontMetrics();
            String text = "Customer receipt long product name with Arabic فاتورة بيع";
            List<String> wrapped = JavaxPrintTransport.wrapLines(text, 100, metrics);

            assertTrue(wrapped.size() > 1);
            assertEquals(text, String.join(" ", wrapped));
            assertTrue(wrapped.stream().allMatch(row -> metrics.stringWidth(row) <= 100));
        } finally {
            graphics.dispose();
        }
    }

    @Test
    void printerTestPageExplicitlyRequiresPhysicalOutputConfirmation() {
        List<String> page = ReceiptFormatter.testPage("Test Restaurant", 80);
        assertTrue(String.join("\n", page).contains("does not confirm physical paper output"));
    }
}
