import type {
  CashShiftReportRow,
  ExpenseView,
  PaymentMethodSummary,
  ProfitSummary,
  ProductSalesRow,
  PurchaseReportRow,
  SalesSummary,
  Supplier,
} from "./posApi";

export interface ReportPdfInput {
  summary: SalesSummary;
  profit: ProfitSummary;
  currency: string;
  paymentMethods: PaymentMethodSummary[];
  products: ProductSalesRow[];
  purchases: PurchaseReportRow[];
  suppliers: Supplier[];
  expenses: ExpenseView[];
  shifts: CashShiftReportRow[];
}

function escapeHtml(value: unknown): string {
  return String(value ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function money(value: number | null, currency: string): string {
  if (value === null || !Number.isFinite(value)) return "غير مكتمل";
  try {
    return new Intl.NumberFormat("ar-PS", {
      style: "currency",
      currency,
      minimumFractionDigits: 2,
      maximumFractionDigits: 2,
    }).format(value);
  } catch {
    return value.toFixed(2) + " " + currency;
  }
}

function dateTime(value: string | null): string {
  if (!value) return "—";
  const parsed = new Date(value);
  return Number.isNaN(parsed.getTime()) ? value : parsed.toLocaleString("ar-PS");
}

function table(headers: string[], rows: Array<Array<unknown>>): string {
  const head = headers.map((item) => "<th>" + escapeHtml(item) + "</th>").join("");
  const body = rows.length
    ? rows.map((row) => "<tr>" + row.map((cell) => "<td>" + escapeHtml(cell) + "</td>").join("") + "</tr>").join("")
    : '<tr><td class="empty" colspan="' + headers.length + '">لا توجد سجلات ضمن الفترة المحددة</td></tr>';
  return '<table><thead><tr>' + head + "</tr></thead><tbody>" + body + "</tbody></table>";
}

export function buildReportPdfHtml(input: ReportPdfInput): string {
  const { summary, profit, currency } = input;
  const supplierNames = new Map(input.suppliers.map((supplier) => [supplier.id, supplier.name]));
  const totals = [
    ["قيمة الطلبات غير الملغاة", money(summary.orderValue, currency)],
    ["التحصيلات المؤكدة", money(summary.confirmedCollections, currency)],
    ["الدفعات المعلّقة", money(summary.pendingConfirmations, currency)],
    ["المبالغ المستردة المسجلة", money(summary.refundedAmount, currency)],
    ["المبيعات بعد الخصم وقبل الضريبة", money(profit.salesAfterDiscountBeforeTax, currency)],
    ["المبالغ المستردة قبل الضريبة", money(profit.refundedSalesBeforeTax, currency)],
    ["الضريبة المعكوسة", money(profit.refundedTax, currency)],
    ["صافي المبيعات بعد الاسترداد وقبل الضريبة", money(profit.netSalesAfterRefundsBeforeTax, currency)],
    ["تكلفة البضاعة المباعة قبل المرتجعات المخزنية", profit.salesCostComplete ? money(profit.costOfGoodsSold, currency) : "غير مكتملة"],
    ["تكلفة الأصناف المعادة للمخزون", money(profit.restockedReturnCost, currency)],
    ["صافي تكلفة البضاعة بعد المرتجعات", profit.salesCostComplete ? money(profit.netCostOfGoodsSold, currency) : "غير مكتملة"],
    ["الربح الإجمالي بعد الاستردادات", money(profit.grossProfitAfterRefundsBeforeTax, currency)],
    ["الهالك والاستهلاك وتسويات المخزون", profit.inventoryLossCostComplete ? money(profit.inventoryLossValue, currency) : "غير مكتملة"],
    ["النتيجة بعد خسائر المخزون", money(profit.profitAfterInventoryLossesBeforeTax, currency)],
    ["المصروفات التشغيلية المسجلة", money(profit.recordedOperatingExpenses, currency)],
    ["النتيجة التشغيلية قبل الضريبة", money(profit.operatingResultBeforeTax, currency)],
    ["قيمة المخزون الحالي", profit.inventoryValuationComplete ? money(profit.inventoryValue, currency) : "غير مكتملة"],
  ];
  const paymentRows = input.paymentMethods.map((row) => [
    row.method === "CASH" ? "نقدي" : row.method === "WALLET" ? "محفظة" : "بطاقة",
    row.paymentCount,
    money(row.confirmedAmount, currency),
    money(row.pendingAmount, currency),
    money(row.refundedAmount, currency),
  ]);
  const productRows = input.products.map((row) => [
    row.productNumber,
    row.productName,
    row.quantitySold,
    money(row.grossValue, currency),
  ]);
  const purchaseRows = input.purchases.map((row) => [
    row.purchaseNumber,
    row.supplierId ? supplierNames.get(row.supplierId) ?? "غير معروف" : "بدون مورد",
    row.status,
    row.paymentStatus,
    money(row.total, row.currency),
    money(row.paidAmount, row.currency),
    money(row.dueAmount, row.currency),
    dateTime(row.purchasedAt),
  ]);
  const expenseRows = input.expenses.map((row) => [
    row.category,
    row.description,
    row.paymentMethod,
    money(row.amount, row.currency),
    dateTime(row.incurredAt),
    row.createdBy,
  ]);
  const shiftRows = input.shifts.map((row) => [
    row.shiftNumber,
    row.status,
    dateTime(row.openedAt),
    dateTime(row.closedAt),
    money(row.openingCash, row.currency),
    money(row.expectedCash, row.currency),
    row.countedCash === null ? "لم تغلق" : money(row.countedCash, row.currency),
    row.variance === null ? "—" : money(row.variance, row.currency),
  ]);

  const generatedAt = new Date().toLocaleString("ar-PS");
  const costWarning = profit.salesCostComplete
    ? "تكلفة أسطر المبيعات مكتملة ضمن البيانات المسجلة."
    : "النتيجة التشغيلية غير مكتملة: يوجد " + profit.uncostedSalesLines + " سطر بيع بلا تكلفة موثوقة.";
  const inventoryWarning = profit.inventoryLossCostComplete
    ? "تكلفة خسائر المخزون المسجلة مكتملة."
    : "توجد " + profit.uncostedInventoryLosses + " حركات هالك/استهلاك/تسوية سالبة بلا تكلفة موثوقة.";
  const valuationWarning = profit.inventoryValuationComplete
    ? "قيمة المخزون الحالي مكتملة للأرصدة المعروضة."
    : "توجد " + profit.unvaluedStockItems + " أصناف ذات رصيد مخزني غير مُقيّم.";

  return `<!doctype html>
<html lang="ar" dir="rtl">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>تقرير Restaurant POS - ${escapeHtml(summary.from)} - ${escapeHtml(summary.to)}</title>
<style>
  :root { color-scheme: light; font-family: Tahoma, "Segoe UI", Arial, sans-serif; }
  * { box-sizing: border-box; }
  body { margin: 0; padding: 18px; color: #1d2528; background: #fff; font-size: 10pt; line-height: 1.55; direction: rtl; }
  header { display:flex; justify-content:space-between; align-items:flex-start; gap:20px; padding:0 0 14px; border-bottom:2px solid #303b40; }
  h1 { margin:0; font-size:20pt; font-weight:700; }
  .subtitle { margin:4px 0 0; color:#5b666b; }
  .meta { color:#687277; font-size:8pt; text-align:left; }
  h2 { margin:20px 0 9px; font-size:13pt; border-bottom:1px solid #d5dcdf; padding-bottom:5px; break-after:avoid; }
  .totals { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:8px; }
  .metric { border:1px solid #d9dfe1; border-radius:5px; padding:8px 10px; break-inside:avoid; }
  .metric span { display:block; color:#5d686d; font-size:8pt; }
  .metric strong { display:block; margin-top:3px; font-size:11pt; font-variant-numeric:tabular-nums; }
  .notes { margin-top:10px; padding:8px 10px; border-right:3px solid #a66b39; background:#f6f4f1; color:#4d5559; font-size:8pt; }
  table { width:100%; border-collapse:collapse; table-layout:auto; font-size:8pt; }
  thead { display:table-header-group; }
  tr { break-inside:avoid; }
  th,td { padding:6px 7px; border:1px solid #dce1e3; text-align:right; vertical-align:top; overflow-wrap:anywhere; }
  th { background:#edf0f1; color:#243035; font-weight:700; }
  td.empty { padding:14px; text-align:center; color:#7b8589; }
  .foot { margin-top:18px; padding-top:7px; border-top:1px solid #dce1e3; color:#788287; font-size:7pt; }
  @page { size:A4 landscape; margin:12mm; }
  @media print {
    body { padding:0; print-color-adjust:exact; -webkit-print-color-adjust:exact; }
    h2 { break-after:avoid; }
  }
</style>
</head>
<body>
<header>
  <div><h1>تقرير المبيعات والمخزون</h1><p class="subtitle">Restaurant POS · من ${escapeHtml(summary.from)} إلى ${escapeHtml(summary.to)}</p></div>
  <div class="meta">وقت إعداد التقرير: ${escapeHtml(generatedAt)}<br>المنطقة الزمنية: ${escapeHtml(summary.reportingTimeZone)}</div>
</header>
<h2>الملخص المالي</h2>
<div class="totals">${totals.map(([label, value]) => '<div class="metric"><span>' + escapeHtml(label) + '</span><strong>' + escapeHtml(value) + '</strong></div>').join("")}</div>
<div class="notes">${escapeHtml(costWarning)}<br>${escapeHtml(inventoryWarning)}<br>${escapeHtml(valuationWarning)}<br>أساس الفترة: المبيعات حسب تاريخ الطلب، والمرتجعات وعكس الدفعات حسب تاريخ تنفيذ الحدث.<br>النتيجة التشغيلية قبل الضريبة تخصم الاستردادات وCOGS بعد عكس تكلفة الأصناف المعادة للمخزون والهالك/الاستهلاك المسعّر والمصروفات التشغيلية المسجلة فقط. تُحجب عند نقص تكلفة المبيعات أو خسائر المخزون. لا تشمل مصروفات غير مسجلة ولا تمثل صافي الربح المحاسبي أو الضريبي.</div>
<h2>التحصيل حسب طريقة الدفع</h2>
${table(["طريقة الدفع","عدد الدفعات","المؤكد","المعلّق","المسترد"], paymentRows)}
<h2>مبيعات المنتجات</h2>
${table(["رقم المنتج","المنتج","الكمية المباعة","قيمة السطور"], productRows)}
<h2>المشتريات والموردون</h2>
${table(["رقم الشراء","المورد","الحالة","حالة الدفع","الإجمالي","المدفوع","المتبقي","التاريخ"], purchaseRows)}
<h2>المصروفات</h2>
${table(["التصنيف","الوصف","طريقة الدفع","المبلغ","التاريخ","المسجل بواسطة"], expenseRows)}
<h2>الورديات والصندوق</h2>
${table(["رقم الوردية","الحالة","الفتح","الإغلاق","الرصيد الافتتاحي","المتوقع","المعدود","الفرق"], shiftRows)}
<div class="foot">تم إنشاء هذا التقرير محلياً بواسطة Restaurant POS. القيم المالية بالعملة الموضحة بجانب كل مبلغ. لا يحتوي التقرير على أرقام هواتف التحويلات أو بيانات اعتماد.</div>
</body>
</html>`;
}

export async function printReportPdf(frame: HTMLIFrameElement, input: ReportPdfInput): Promise<void> {
  const target = frame.contentDocument;
  const childWindow = frame.contentWindow;
  if (!target || !childWindow) throw new Error("تعذر إنشاء مستند الطباعة.");

  target.open();
  target.write(buildReportPdfHtml(input));
  target.close();

  if (target.fonts?.ready) await target.fonts.ready;
  await new Promise<void>((resolve) => requestAnimationFrame(() => resolve()));

  childWindow.addEventListener("afterprint", () => frame.remove(), { once: true });
  childWindow.focus();
  childWindow.print();
}
