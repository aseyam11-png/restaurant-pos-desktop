package com.restaurantpos.localapi.printing;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.restaurantpos.localapi.printing.CustomerDocumentDtos.CustomerOrderDocument;
import com.restaurantpos.localapi.printing.CustomerDocumentDtos.CustomerOrderLine;
import com.restaurantpos.localapi.settings.StoreSettingsDtos.StoreSettingsView;

public final class ReceiptFormatter {
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private ReceiptFormatter() {}

    public static List<String> customerReceipt(
        CustomerOrderDocument document,
        StoreSettingsView settings
    ) {
        List<String> lines = new ArrayList<>();
        lines.add(settings.businessName());
        lines.add("فاتورة بيع");
        lines.add("رقم الطلب: #" + document.orderNumber());
        lines.add("التاريخ: " + document.createdAt().format(DATE_FORMAT));
        lines.add("العميل: " + document.customerName());
        lines.add("النوع: " + orderTypeArabic(document.orderType()));
        lines.add("--------------------------------");
        for (CustomerOrderLine item : document.lines()) {
            // Customer copy intentionally shows the item name and line amount only.
            // Quantity/unit-price details are kept for the internal kitchen ticket.
            lines.add(item.productName());
            lines.add(amount(item.lineTotal()));
        }
        lines.add("--------------------------------");
        lines.add("المجموع: " + amount(document.subtotal()));
        if (document.discountAmount().signum() > 0) {
            lines.add("الخصم: -" + amount(document.discountAmount()));
        }
        if (document.taxAmount().signum() > 0) {
            lines.add("الضريبة: " + amount(document.taxAmount()));
        }
        lines.add("الإجمالي: " + amount(document.total()) + " " + document.currency());
        if (settings.receiptFooter() != null && !settings.receiptFooter().isBlank()) {
            lines.add(settings.receiptFooter());
        }
        return List.copyOf(lines);
    }

    public static List<String> kitchenTicket(CustomerOrderDocument document) {
        List<String> lines = new ArrayList<>();
        lines.add("تذكرة المطبخ");
        lines.add("رقم الطلب: #" + document.orderNumber());
        lines.add("التاريخ: " + document.createdAt().format(DATE_FORMAT));
        lines.add("العميل: " + document.customerName());
        lines.add("النوع: " + orderTypeArabic(document.orderType()));
        lines.add("--------------------------------");
        for (CustomerOrderLine item : document.lines()) {
            lines.add(item.productName());
            lines.add(item.quantity().stripTrailingZeros().toPlainString() + " " + item.unit());
        }
        lines.add("--------------------------------");
        lines.add("إجمالي الأصناف: " + document.lines().size());
        return List.copyOf(lines);
    }

    public static List<String> testPage(String businessName, int paperWidthMm) {
        return List.of(
            businessName == null || businessName.isBlank() ? "Restaurant POS" : businessName,
            "اختبار الطابعة / PRINTER TEST",
            "--------------------------------",
            "58/80 mm width: " + paperWidthMm,
            "Arabic: اختبار الطباعة العربية",
            "English: Printer output is readable",
            "--------------------------------",
            "Print spooler handoff test",
            "This does not confirm physical paper output."
        );
    }

    private static String amount(BigDecimal value) {
        return value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static String orderTypeArabic(String type) {
        return switch (type) {
            case "DINE_IN" -> "داخل المطعم";
            case "DELIVERY" -> "توصيل";
            default -> "سفري";
        };
    }
}
