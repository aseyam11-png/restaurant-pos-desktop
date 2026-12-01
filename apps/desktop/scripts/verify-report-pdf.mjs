import assert from "node:assert/strict";
import { buildReportPdfHtml } from "../src/lib/reportPdfHtml.mjs";

const malicious = '<script>alert("x")</script> & <img src=x onerror=alert(1)>';
const html = buildReportPdfHtml({
  summary: {
    from: "2026-11-01",
    to: "2026-11-30",
    reportingTimeZone: "Asia/Gaza",
    orders: 2,
    cancelledOrders: 0,
    orderValue: 45,
    confirmedCollections: 45,
    pendingConfirmations: 0,
    refundedAmount: 0,
  },
  profit: {
    from: "2026-11-01",
    to: "2026-11-30",
    asOf: "2026-11-30T23:59:59+02:00",
    soldLines: 2,
    uncostedSalesLines: 0,
    salesCostComplete: true,
    salesAfterDiscountBeforeTax: 45,
    costOfGoodsSold: 20,
    restockedReturnCost: 0,
    netCostOfGoodsSold: 20,
    grossProfitBeforeRefunds: 25,
    grossMarginPercent: 55.56,
    refundedSalesBeforeTax: 0,
    refundedTax: 0,
    netSalesAfterRefundsBeforeTax: 45,
    grossProfitAfterRefundsBeforeTax: 25,
    inventoryLossCostComplete: true,
    uncostedInventoryLosses: 0,
    inventoryLossValue: 0,
    profitAfterInventoryLossesBeforeTax: 25,
    recordedOperatingExpenses: 5,
    operatingResultBeforeTax: 20,
    inventoryValuationComplete: true,
    unvaluedStockItems: 0,
    inventoryValue: 80,
  },
  currency: "ILS",
  paymentMethods: [{
    method: "CASH",
    paymentCount: 2,
    confirmedAmount: 45,
    pendingAmount: 0,
    refundedAmount: 0,
  }],
  products: [{
    productId: "product-1",
    productNumber: 1001,
    productName: "طبق فلافل",
    quantitySold: 2,
    grossValue: 45,
  }, {
    productId: "product-2",
    productNumber: 1002,
    productName: malicious,
    quantitySold: 1,
    grossValue: 12,
  }],
  purchases: [{
    id: "purchase-1",
    purchaseNumber: 5001,
    supplierId: "supplier-1",
    status: "POSTED",
    paymentStatus: "PAID",
    total: 10,
    paidAmount: 10,
    dueAmount: 0,
    currency: "ILS",
    purchasedAt: "2026-11-12T10:00:00+02:00",
    createdBy: "Owner",
  }],
  suppliers: [{
    id: "supplier-1",
    name: malicious,
    phone: "",
    email: "",
    active: true,
  }],
  expenses: [{
    id: "expense-1",
    category: "Utilities",
    description: malicious,
    amount: 5,
    currency: "ILS",
    paymentMethod: "CASH",
    incurredAt: "2026-11-13T10:00:00+02:00",
    createdBy: "Owner",
  }],
  shifts: [{
    id: "shift-1",
    shiftNumber: 10,
    status: "CLOSED",
    currency: "ILS",
    openingCash: 100,
    expectedCash: 145,
    countedCash: 145,
    variance: 0,
    openedAt: "2026-11-14T08:00:00+02:00",
    closedAt: "2026-11-14T16:00:00+02:00",
  }],
});

assert.ok(html.startsWith("<!doctype html>"));
assert.ok(html.includes('<html lang="ar" dir="rtl">'));
assert.ok(html.includes("direction: rtl"));
assert.ok(html.includes("تقرير المبيعات والمخزون"));
assert.ok(html.includes("النتيجة التشغيلية قبل الضريبة"));
assert.ok(html.includes("@page { size:A4 landscape; margin:12mm; }"));
assert.ok(html.includes("print-color-adjust:exact"));
assert.ok(html.includes("طبق فلافل"));
assert.ok(html.includes("&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt; &amp; &lt;img src=x onerror=alert(1)&gt;"));
assert.ok(!html.includes("<script>"));
assert.ok(!html.includes("<img src="));
assert.ok(!html.includes("<img src=x onerror=alert(1)>"));
assert.ok(html.includes("<table>") && html.includes("<td>"));
assert.ok(!html.includes("data:image/"));
console.log("Arabic PDF HTML: RTL, report sections, printable layout, and HTML escaping passed.");
