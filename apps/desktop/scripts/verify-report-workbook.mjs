import assert from "node:assert/strict";
import * as XLSX from "xlsx";
import { buildReportWorkbook } from "../src/lib/reportWorkbook.mjs";

const sample = {
  summary: {
    from: "2026-11-01",
    to: "2026-11-30",
    reportingTimeZone: "Asia/Gaza",
    orders: 12,
    cancelledOrders: 1,
    orderValue: 420.5,
    confirmedCollections: 300,
    pendingConfirmations: 100,
    refundedAmount: 20,
  },
  currency: "ILS",
  profit: {
    from: "2026-11-01",
    to: "2026-11-30",
    asOf: "2026-11-30T23:59:59+02:00",
    soldLines: 12,
    uncostedSalesLines: 0,
    salesCostComplete: true,
    salesAfterDiscountBeforeTax: 400,
    costOfGoodsSold: 180,
    restockedReturnCost: 10,
    netCostOfGoodsSold: 170,
    grossProfitBeforeRefunds: 220,
    grossMarginPercent: 55,
    refundedSalesBeforeTax: 20,
    refundedTax: 5,
    netSalesAfterRefundsBeforeTax: 380,
    grossProfitAfterRefundsBeforeTax: 210,
    inventoryLossCostComplete: true,
    uncostedInventoryLosses: 0,
    inventoryLossValue: 10,
    profitAfterInventoryLossesBeforeTax: 200,
    recordedOperatingExpenses: 30,
    operatingResultBeforeTax: 170,
    inventoryValuationComplete: false,
    unvaluedStockItems: 1,
    inventoryValue: null,
  },
  paymentMethods: [{
    method: "CASH",
    paymentCount: 8,
    confirmedAmount: 220,
    pendingAmount: 0,
    refundedAmount: 0,
  }],
  products: [{
    productId: "product-1",
    productNumber: 1001,
    productName: "=HYPERLINK(\"https://example.invalid\",\"unsafe\")",
    quantitySold: 12,
    grossValue: 420.5,
  }],
  purchases: [{
    id: "purchase-1",
    purchaseNumber: 5001,
    supplierId: "supplier-1",
    status: "POSTED",
    paymentStatus: "PAID",
    total: 150,
    paidAmount: 150,
    dueAmount: 0,
    currency: "ILS",
    purchasedAt: "2026-11-12T10:00:00+02:00",
    createdBy: "Owner",
  }],
  suppliers: [{ id: "supplier-1", name: "Test Supplier", phone: "", email: "", active: true }],
  expenses: [{
    id: "expense-1",
    category: "Utilities",
    description: "Electricity",
    amount: 30,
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
    expectedCash: 320,
    countedCash: 320,
    variance: 0,
    openedAt: "2026-11-14T08:00:00+02:00",
    closedAt: "2026-11-14T16:00:00+02:00",
  }],
};

const workbook = buildReportWorkbook(sample);
assert.deepEqual(workbook.SheetNames, [
  "ملخص",
  "الربحية",
  "المدفوعات",
  "المنتجات",
  "المشتريات",
  "المصروفات",
  "الورديات",
]);

const bytes = XLSX.write(workbook, { type: "buffer", bookType: "xlsx", compression: true });
assert.ok(Buffer.isBuffer(bytes) && bytes.length > 0);
const reopened = XLSX.read(bytes, { type: "buffer" });
assert.deepEqual(reopened.SheetNames, workbook.SheetNames);

const summaryRows = XLSX.utils.sheet_to_json(reopened.Sheets["ملخص"], { header: 1 });
assert.ok(summaryRows.some((row) => row[0] === "عدد الطلبات غير الملغاة" && row[1] === 12));

const profitRows = XLSX.utils.sheet_to_json(reopened.Sheets["الربحية"], { header: 1 });
assert.ok(profitRows.some((row) => row[0] === "أساس الفترة" && String(row[1]).includes("تاريخ الحدث")));
assert.ok(profitRows.some((row) => row[0] === "الربح الإجمالي قبل الاستردادات" && row[1] === 220));
assert.ok(profitRows.some((row) => row[0] === "صافي المبيعات بعد الاسترداد وقبل الضريبة" && row[1] === 380));
assert.ok(profitRows.some((row) => row[0] === "الضريبة المعكوسة" && row[1] === 5));
assert.ok(profitRows.some((row) => row[0] === "تكلفة الأصناف المعادة للمخزون" && row[1] === 10));
assert.ok(profitRows.some((row) => row[0] === "صافي تكلفة البضاعة بعد المرتجعات" && row[1] === 170));
assert.ok(profitRows.some((row) => row[0] === "تكلفة الهالك والاستهلاك والتسويات السالبة" && row[1] === 10));
assert.ok(profitRows.some((row) => row[0] === "النتيجة التشغيلية قبل الضريبة" && row[1] === 170));
assert.ok(profitRows.some((row) => row[0] === "قيمة المخزون" && row[1] === "غير مكتملة"));

const productSheet = reopened.Sheets["المنتجات"];
assert.equal(productSheet.B2.t, "s", "User-controlled product names must remain text cells, not formulas.");
assert.equal(productSheet.B2.f, undefined);
assert.equal(productSheet.B2.v, sample.products[0].productName);

const purchaseRows = XLSX.utils.sheet_to_json(reopened.Sheets["المشتريات"], { header: 1 });
assert.ok(purchaseRows.some((row) => row[1] === "Test Supplier" && row[4] === 150));

console.log("XLSX report workbook round-trip and text-cell safety checks passed.");
