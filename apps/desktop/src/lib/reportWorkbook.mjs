import * as XLSX from "xlsx";

function appendSheet(workbook, name, rows, widths) {
  const sheet = XLSX.utils.aoa_to_sheet(rows);
  sheet["!cols"] = widths.map((wch) => ({ wch }));
  XLSX.utils.book_append_sheet(workbook, sheet, name);
}

export function buildReportWorkbook({
  summary,
  currency,
  paymentMethods,
  profit,
  products,
  purchases,
  suppliers,
  expenses,
  shifts,
}) {
  const workbook = XLSX.utils.book_new();

  appendSheet(workbook, "ملخص", [
    ["تقرير Restaurant POS"],
    ["من", summary.from],
    ["إلى", summary.to],
    ["المنطقة الزمنية", summary.reportingTimeZone],
    [],
    ["المؤشر", "القيمة", "الوحدة"],
    ["عدد الطلبات غير الملغاة", summary.orders, "طلب"],
    ["الطلبات الملغاة", summary.cancelledOrders, "طلب"],
    ["قيمة الطلبات غير الملغاة", summary.orderValue, currency],
    ["التحصيلات المؤكدة", summary.confirmedCollections, currency],
    ["دفعات بانتظار التأكيد", summary.pendingConfirmations, currency],
    ["المبالغ المستردة", summary.refundedAmount, currency],
    ["إجمالي المصروفات المدرجة", expenses.reduce((sum, row) => sum + row.amount, 0), currency],
    ["عدد المشتريات المدرجة", purchases.length, "عملية"],
    ["عدد المصروفات المدرجة", expenses.length, "عملية"],
    ["عدد الورديات المدرجة", shifts.length, "وردية"],
    ["المبيعات بعد الخصم وقبل الضريبة", profit.salesAfterDiscountBeforeTax, currency],
    ["تكلفة البضاعة المباعة", profit.salesCostComplete ? profit.costOfGoodsSold : "غير مكتملة", currency],
    ["الربح الإجمالي قبل الاستردادات", profit.grossProfitBeforeRefunds ?? "غير متاح", currency],
    ["أسطر بيع بلا تكلفة", profit.uncostedSalesLines, "سطر"],
    ["قيمة المخزون", profit.inventoryValuationComplete ? profit.inventoryValue : "غير مكتملة", currency],
    ["أصناف مخزون غير مُقيّمة", profit.unvaluedStockItems, "صنف"],
    ["تنبيه", "الربح الإجمالي لا يخصم الهالك/الاستهلاك اليدوي؛ ولا يمثل صافي الربح", ""],
  ], [34, 24, 16]);

  appendSheet(workbook, "الربحية", [
    ["المؤشر", "القيمة", "الوحدة"],
    ["المبيعات بعد الخصم وقبل الضريبة", profit.salesAfterDiscountBeforeTax, currency],
    ["تكلفة البضاعة المباعة", profit.salesCostComplete ? profit.costOfGoodsSold : "غير مكتملة", currency],
    ["الربح الإجمالي قبل الاستردادات", profit.grossProfitBeforeRefunds ?? "غير متاح", currency],
    ["هامش الربح الإجمالي", profit.grossMarginPercent ?? "غير متاح", "%"],
    ["اكتمال تكلفة المبيعات", profit.salesCostComplete ? "مكتملة" : "غير مكتملة", ""],
    ["أسطر بيع بلا تكلفة", profit.uncostedSalesLines, "سطر"],
    ["قيمة المخزون", profit.inventoryValuationComplete ? profit.inventoryValue : "غير مكتملة", currency],
    ["أصناف مخزون غير مُقيّمة", profit.unvaluedStockItems, "صنف"],
    ["وقت اللقطة", profit.asOf, ""],
    ["تنبيه", "الربح الإجمالي لا يخصم الهالك/الاستهلاك اليدوي؛ ولا يمثل صافي الربح", ""],
  ], [36, 24, 16]);

  appendSheet(workbook, "المدفوعات", [
    ["طريقة الدفع", "عدد الدفعات", "مؤكد", "بانتظار التأكيد", "مسترد", "العملة"],
    ...paymentMethods.map((row) => [
      row.method, row.paymentCount, row.confirmedAmount, row.pendingAmount, row.refundedAmount, currency,
    ]),
  ], [22, 18, 18, 22, 18, 12]);

  appendSheet(workbook, "المنتجات", [
    ["رقم المنتج", "اسم المنتج", "الكمية المباعة", "قيمة السطور", "معرّف المنتج"],
    ...products.map((row) => [
      row.productNumber, row.productName, row.quantitySold, row.grossValue, row.productId,
    ]),
  ], [16, 36, 18, 18, 38]);

  const supplierNames = new Map(suppliers.map((supplier) => [supplier.id, supplier.name]));
  appendSheet(workbook, "المشتريات", [
    ["رقم الشراء", "المورد", "الحالة", "حالة الدفع", "الإجمالي", "المدفوع", "المتبقي", "العملة", "تاريخ الشراء", "المسجل بواسطة"],
    ...purchases.map((row) => [
      row.purchaseNumber,
      row.supplierId ? supplierNames.get(row.supplierId) || "غير معروف" : "بدون مورد",
      row.status,
      row.paymentStatus,
      row.total,
      row.paidAmount,
      row.dueAmount,
      row.currency,
      row.purchasedAt,
      row.createdBy,
    ]),
  ], [16, 28, 14, 18, 16, 16, 16, 12, 24, 22]);

  appendSheet(workbook, "المصروفات", [
    ["التصنيف", "الوصف", "التاريخ", "طريقة الدفع", "المبلغ", "العملة", "المسجل بواسطة"],
    ...expenses.map((row) => [
      row.category, row.description, row.incurredAt, row.paymentMethod, row.amount, row.currency, row.createdBy,
    ]),
  ], [22, 40, 24, 18, 16, 12, 22]);

  appendSheet(workbook, "الورديات", [
    ["رقم الوردية", "الحالة", "العملة", "وقت الفتح", "وقت الإغلاق", "الرصيد الافتتاحي", "المتوقع", "المعدود", "الفرق"],
    ...shifts.map((row) => [
      row.shiftNumber,
      row.status,
      row.currency,
      row.openedAt,
      row.closedAt || "",
      row.openingCash,
      row.expectedCash,
      row.countedCash,
      row.variance,
    ]),
  ], [16, 14, 12, 24, 24, 20, 18, 18, 16]);

  return workbook;
}

export function exportReportWorkbook(input) {
  const workbook = buildReportWorkbook(input);
  const fileName = "restaurant-pos-report_" + input.summary.from + "_to_" + input.summary.to + ".xlsx";
  XLSX.writeFile(workbook, fileName, { bookType: "xlsx", compression: true });
}
