import { useEffect, useState } from "react";
import { exportReportWorkbook } from "../lib/reportWorkbook.mjs";
import { printReportPdf } from "../lib/reportPdf";
import { posApi, type CashShiftReportRow, type ExpenseView, type PaymentMethodSummary, type ProfitSummary, type ProductSalesRow, type PurchaseReportRow, type SalesSummary, type Supplier } from "../lib/posApi";

type Props = { enabled: boolean; currency: string };

const REPORT_PAGE_SIZE = 50;
const EXPORT_PAGE_SIZE = 5_000;
const MAX_EXPORT_ROWS = 50_000;
const MAX_PDF_ROWS = 10_000;
const PDF_PAGE_SIZE = 1_000;

type ReportOffsets = { products: number; purchases: number; expenses: number; shifts: number };

async function loadAllReportPages<T>(loadPage: (offset: number, limit: number) => Promise<T[]>, pageSize: number, maxRows = MAX_EXPORT_ROWS): Promise<T[]> {
  const rows: T[] = [];
  for (let offset = 0; offset < maxRows; offset += pageSize) {
    const page = await loadPage(offset, pageSize);
    rows.push(...page);
    if (page.length < pageSize) return rows;
  }
  const overflow = await loadPage(maxRows, 1);
  if (overflow.length > 0) {
    throw new Error("تجاوزت القائمة حد التصدير الآمن البالغ " + maxRows + " سجل. قلّص الفترة الزمنية ثم أعد التصدير.");
  }
  return rows;
}

function money(value: number, currency: string) {
  try {
    return new Intl.NumberFormat("ar-PS", { style: "currency", currency, maximumFractionDigits: 2 }).format(value || 0);
  } catch {
    return (value || 0).toFixed(2) + " " + currency;
  }
}

function localDateBoundary(value: string, endOfDay: boolean) {
  const time = endOfDay ? "T23:59:59.999" : "T00:00:00";
  return new Date(value + time).toISOString();
}

function today() {
  const date = new Date();
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, "0");
  const day = String(date.getDate()).padStart(2, "0");
  return year + "-" + month + "-" + day;
}

export function ReportsPage({ enabled, currency }: Props) {
  const [from, setFrom] = useState(today());
  const [to, setTo] = useState(today());
  const [summary, setSummary] = useState<SalesSummary | null>(null);
  const [profit, setProfit] = useState<ProfitSummary | null>(null);
  const [products, setProducts] = useState<ProductSalesRow[]>([]); 
  const [paymentMethods, setPaymentMethods] = useState<PaymentMethodSummary[]>([]);
  const [purchases, setPurchases] = useState<PurchaseReportRow[]>([]);
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [expenses, setExpenses] = useState<ExpenseView[]>([]);
  const [shifts, setShifts] = useState<CashShiftReportRow[]>([]);
  const [busy, setBusy] = useState(false);
  const [exporting, setExporting] = useState(false);
  const [offsets, setOffsets] = useState<ReportOffsets>({ products: 0, purchases: 0, expenses: 0, shifts: 0 });
  const [snapshotAt, setSnapshotAt] = useState(() => new Date().toISOString());
  const [notice, setNotice] = useState("");
  const filtersDirty = summary !== null && (summary.from !== from || summary.to !== to);

  const refresh = async (nextOffsets: ReportOffsets = offsets, nextSnapshotAt = snapshotAt) => {
    if (from > to) {
      setNotice("تاريخ البداية يجب ألا يتجاوز تاريخ النهاية.");
      return;
    }
    setBusy(true);
    setNotice("");
    try {
      const [summaryResult, productRows, methodRows, profitResult, purchaseRows, supplierRows, expenseRows, shiftRows] = await Promise.all([
        posApi.salesSummary(from, to, nextSnapshotAt),
        posApi.productSales(from, to, REPORT_PAGE_SIZE, nextOffsets.products, nextSnapshotAt),
        posApi.paymentMethods(from, to, nextSnapshotAt),
        posApi.profitSummary(from, to, nextSnapshotAt),
        posApi.purchaseReport(from, to, REPORT_PAGE_SIZE, nextOffsets.purchases, nextSnapshotAt),
        posApi.suppliers(),
        posApi.expensesByRange(
          localDateBoundary(from, false),
          localDateBoundary(to, true),
          REPORT_PAGE_SIZE,
          nextOffsets.expenses,
          nextSnapshotAt,
        ),
        posApi.cashShiftHistory(from, to, REPORT_PAGE_SIZE, nextOffsets.shifts, nextSnapshotAt),
      ]);
      setSummary(summaryResult);
      setProfit(profitResult);
      setProducts(productRows);
      setPaymentMethods(methodRows);
      setPurchases(purchaseRows);
      setSuppliers(supplierRows);
      setExpenses(expenseRows);
      setShifts(shiftRows);
      setOffsets(nextOffsets);
      setSnapshotAt(nextSnapshotAt);
    } catch (error) {
      setNotice(error instanceof Error ? error.message : String(error));
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (enabled) void refresh();
  }, [enabled]);

  const exportExcel = async () => {
    if (!summary || !profit || filtersDirty || exporting) return;
    setExporting(true);
    setNotice("");
    try {
      const [allProducts, allPurchases, allExpenses, allShifts] = await Promise.all([
        loadAllReportPages(
          (offset, limit) => posApi.productSales(from, to, Math.min(limit, 500), offset, snapshotAt),
          500,
        ),
        loadAllReportPages(
          (offset, limit) => posApi.purchaseReport(from, to, limit, offset, snapshotAt),
          EXPORT_PAGE_SIZE,
        ),
        loadAllReportPages(
          (offset, limit) => posApi.expensesByRange(
            localDateBoundary(from, false),
            localDateBoundary(to, true),
            limit,
            offset,
            snapshotAt,
          ),
          EXPORT_PAGE_SIZE,
        ),
        loadAllReportPages(
          (offset, limit) => posApi.cashShiftHistory(from, to, limit, offset, snapshotAt),
          EXPORT_PAGE_SIZE,
        ),
      ]);

      exportReportWorkbook({
        summary,
        currency,
        paymentMethods,
        profit,
        products: allProducts,
        purchases: allPurchases,
        suppliers,
        expenses: allExpenses,
        shifts: allShifts,
      });
      setNotice(
        "تم تصدير التقرير الكامل: " + allPurchases.length + " مشتريات، " +
        allExpenses.length + " مصروفات، " + allShifts.length + " ورديات، و" +
        allProducts.length + " منتجات.",
      );
    } catch (error) {
      setNotice("تعذر إنشاء ملف Excel: " + (error instanceof Error ? error.message : String(error)));
    } finally {
      setExporting(false);
    }
  };

  const exportPdf = async () => {
    if (!summary || !profit || filtersDirty || exporting) return;
    const frame = document.createElement("iframe");
    frame.title = "تقرير Restaurant POS للطباعة وحفظ PDF";
    frame.style.position = "fixed";
    frame.style.left = "-10000px";
    frame.style.top = "0";
    frame.style.width = "1px";
    frame.style.height = "1px";
    frame.style.border = "0";
    document.body.appendChild(frame);
    setExporting(true);
    setNotice("");
    try {
      const [allProducts, allPurchases, allExpenses, allShifts] = await Promise.all([
        loadAllReportPages(
          (offset, limit) => posApi.productSales(from, to, Math.min(limit, 500), offset, snapshotAt),
          500,
          MAX_PDF_ROWS,
        ),
        loadAllReportPages(
          (offset, limit) => posApi.purchaseReport(from, to, limit, offset, snapshotAt),
          PDF_PAGE_SIZE,
          MAX_PDF_ROWS,
        ),
        loadAllReportPages(
          (offset, limit) => posApi.expensesByRange(
            localDateBoundary(from, false),
            localDateBoundary(to, true),
            limit,
            offset,
            snapshotAt,
          ),
          PDF_PAGE_SIZE,
          MAX_PDF_ROWS,
        ),
        loadAllReportPages(
          (offset, limit) => posApi.cashShiftHistory(from, to, limit, offset, snapshotAt),
          PDF_PAGE_SIZE,
          MAX_PDF_ROWS,
        ),
      ]);
      await printReportPdf(frame, {
        summary,
        profit,
        currency,
        paymentMethods,
        products: allProducts,
        purchases: allPurchases,
        suppliers,
        expenses: allExpenses,
        shifts: allShifts,
      });
      setNotice("تم تجهيز التقرير. في نافذة الطباعة اختر «حفظ كملف PDF». حد كل قائمة 10,000 سجل لحماية الذاكرة.");
    } catch (error) {
      frame.remove();
      setNotice("تعذر تجهيز PDF: " + (error instanceof Error ? error.message : String(error)));
    } finally {
      setExporting(false);
    }
  };

  return (
    <section className="page-panel operations-panel">
      <div className="panel-heading">
        <div><span className="workspace-kicker">FINANCIAL OVERVIEW</span><h2>تقارير المبيعات</h2></div>
        <div className="report-filters">
          <label>من <input type="date" value={from} onChange={(event) => setFrom(event.target.value)} disabled={busy || exporting} /></label>
          <label>إلى <input type="date" value={to} onChange={(event) => setTo(event.target.value)} disabled={busy || exporting} /></label>
          <button className="secondary-action" type="button" onClick={() => void refresh({ products: 0, purchases: 0, expenses: 0, shifts: 0 }, new Date().toISOString())} disabled={!enabled || busy || exporting}>{busy ? "جارٍ التحميل…" : "تطبيق الفترة"}</button>
          <button className="secondary-action" type="button" onClick={() => void exportPdf()} disabled={!summary || !profit || filtersDirty || busy || exporting}>{exporting ? "جارٍ تجهيز التقرير…" : "طباعة / حفظ PDF"}</button>
          <button className="primary-action compact" type="button" onClick={() => void exportExcel()} disabled={!summary || !profit || filtersDirty || busy || exporting}>{exporting ? "جارٍ تجهيز Excel…" : "تصدير Excel (.xlsx)"}</button>
        </div>
      </div>
      {notice && <div className="inline-notice error" role="alert">{notice}</div>}
      {summary && (
        <>
          <div className="report-grid">
            <article><small>عدد الطلبات غير الملغاة</small><strong>{summary.orders}</strong><span>{summary.from} — {summary.to}</span></article>
            <article><small>الطلبات الملغاة</small><strong>{summary.cancelledOrders}</strong><span>محفوظة في سجل الطلبات</span></article>
            <article><small>قيمة الطلبات غير الملغاة</small><strong>{money(summary.orderValue, currency)}</strong><span>ليست صافي تحصيل نقدي</span></article>
            <article><small>التحصيلات المؤكدة</small><strong>{money(summary.confirmedCollections, currency)}</strong><span>دفعات مؤكدة فقط</span></article>
            <article><small>دفعات بانتظار التأكيد</small><strong>{money(summary.pendingConfirmations, currency)}</strong><span>محفظة أو بطاقة خارجية</span></article>
            <article><small>المبالغ المستردة</small><strong>{money(summary.refundedAmount, currency)}</strong><span>الاستردادات المسجلة</span></article>
          </div>
          <div className="report-grid report-grid-compact">
            <article>
              <small>تكلفة البضاعة المباعة (COGS)</small>
              <strong>{profit?.salesCostComplete && profit.costOfGoodsSold !== null ? money(profit.costOfGoodsSold, currency) : "غير مكتملة"}</strong>
              <span>{profit?.uncostedSalesLines ? profit.uncostedSalesLines + " سطر بيع بلا تكلفة" : "تكلفة كل أسطر البيع معروفة"}</span>
            </article>
            <article>
              <small>تكلفة الأصناف المعادة للمخزون</small>
              <strong>{profit ? money(profit.restockedReturnCost, currency) : "—"}</strong>
              <span>قيمة تكلفة الأصناف التي أعيدت صالحة للبيع</span>
            </article>
            <article>
              <small>صافي COGS بعد المرتجعات</small>
              <strong>{profit?.netCostOfGoodsSold !== null && profit?.netCostOfGoodsSold !== undefined ? money(profit.netCostOfGoodsSold, currency) : "غير مكتمل"}</strong>
              <span>تكلفة البيع بعد عكس تكلفة الأصناف المعادة للمخزون</span>
            </article>
            <article>
              <small>الربح الإجمالي قبل الاستردادات</small>
              <strong>{profit?.grossProfitBeforeRefunds !== null && profit?.grossProfitBeforeRefunds !== undefined ? money(profit.grossProfitBeforeRefunds, currency) : "غير متاح"}</strong>
              <span>{profit?.grossMarginPercent === null || profit?.grossMarginPercent === undefined ? "هامش الربح غير مكتمل" : profit.grossMarginPercent.toFixed(2) + "% هامش إجمالي"}</span>
            </article>
            <article>
              <small>المبيعات المستردة قبل الضريبة</small>
              <strong>{profit ? money(profit.refundedSalesBeforeTax, currency) : "—"}</strong>
              <span>قيمة المبيعات المرتجعة حسب سجل المرتجع الكامل أو عكس الدفعات قبل التسليم</span>
            </article>
            <article>
              <small>الضريبة المعكوسة</small>
              <strong>{profit ? money(profit.refundedTax, currency) : "—"}</strong>
              <span>ضريبة الفواتير المرتجعة أو الدفعات المعكوسة</span>
            </article>
            <article>
              <small>الهالك والاستهلاك المخزني</small>
              <strong>{profit?.inventoryLossCostComplete && profit.inventoryLossValue !== null ? money(profit.inventoryLossValue, currency) : "غير مكتمل"}</strong>
              <span>{profit?.uncostedInventoryLosses ? profit.uncostedInventoryLosses + " حركة قديمة بلا تكلفة" : "تكلفة حركات الهالك معروفة"}</span>
            </article>
            <article>
              <small>المصروفات التشغيلية المسجلة</small>
              <strong>{profit ? money(profit.recordedOperatingExpenses, currency) : "—"}</strong>
              <span>حسب تاريخ المصروف المسجل</span>
            </article>
            <article>
              <small>النتيجة بعد الهالك وقبل المصروفات</small>
              <strong>{profit?.profitAfterInventoryLossesBeforeTax !== null && profit?.profitAfterInventoryLossesBeforeTax !== undefined ? money(profit.profitAfterInventoryLossesBeforeTax, currency) : "غير مكتملة"}</strong>
              <span>بعد الاستردادات وCOGS والهالك المسعّر</span>
            </article>
            <article>
              <small>النتيجة التشغيلية قبل الضريبة</small>
              <strong>{profit?.operatingResultBeforeTax !== null && profit?.operatingResultBeforeTax !== undefined ? money(profit.operatingResultBeforeTax, currency) : "غير متاحة"}</strong>
              <span>تُحسب فقط عند اكتمال تكاليف البيع والهالك المسجل</span>
            </article>
            <article>
              <small>قيمة المخزون الحالي</small>
              <strong>{profit?.inventoryValuationComplete && profit.inventoryValue !== null ? money(profit.inventoryValue, currency) : "غير مكتملة"}</strong>
              <span>{profit?.unvaluedStockItems ? profit.unvaluedStockItems + " صنف مخزون غير مُقيّم" : "جميع الأرصدة الحالية مُقيّمة"}</span>
            </article>
          </div>
          <div className="panel-subheading"><h3>التحصيل حسب طريقة الدفع</h3><span>الدفعات المؤكدة والمعلّقة والمستردة</span></div>
          <div className="payment-method-report">
            {paymentMethods.map((row) => {
              const confirmed = Number(row.confirmedAmount || 0);
              const pending = Number(row.pendingAmount || 0);
              const refunded = Number(row.refundedAmount || 0);
              const max = Math.max(1, ...paymentMethods.map((item) => Number(item.confirmedAmount || 0) + Number(item.pendingAmount || 0)));
              const label = row.method === "CASH" ? "نقدي" : row.method === "WALLET" ? "محفظة" : "بطاقة";
              return (
                <article key={row.method} className="payment-method-report-row">
                  <div className="payment-method-report-heading"><strong>{label}</strong><small>{row.paymentCount} دفعة</small></div>
                  <div className="payment-bar-track"><i style={{ width: ((confirmed + pending) / max * 100) + "%" }} /></div>
                  <div className="payment-method-report-values"><span>مؤكد: <b>{money(confirmed, currency)}</b></span><span>معلّق: <b>{money(pending, currency)}</b></span><span>مسترد: <b>{money(refunded, currency)}</b></span></div>
                </article>
              );
            })}
            {!paymentMethods.length && <p className="empty-table">لا توجد دفعات خلال الفترة.</p>}
          </div>

          <div className="panel-subheading"><h3>المشتريات والموردون</h3><span>السجلات {offsets.purchases + 1}–{offsets.purchases + purchases.length} في الصفحة</span></div>
          <div className="table-scroll">
            <table><thead><tr><th>رقم الشراء</th><th>المورد</th><th>التاريخ</th><th>الحالة</th><th>الإجمالي</th><th>المدفوع</th><th>المتبقي</th></tr></thead>
              <tbody>
                {purchases.map((purchase) => <tr key={purchase.id}>
                  <td>#{purchase.purchaseNumber}</td><td>{suppliers.find((supplier) => supplier.id === purchase.supplierId)?.name || "—"}</td><td>{new Date(purchase.purchasedAt).toLocaleDateString("ar-PS")}</td><td>{purchase.paymentStatus}</td><td>{money(purchase.total, purchase.currency)}</td><td>{money(purchase.paidAmount, purchase.currency)}</td><td>{money(purchase.dueAmount, purchase.currency)}</td>
                </tr>)}
                {!purchases.length && <tr><td colSpan={7} className="empty-table">لا توجد مشتريات ضمن النطاق المعروض.</td></tr>}
              </tbody></table>
          </div>
          <div className="report-pagination">
            <button type="button" className="secondary-action" disabled={!enabled || busy || exporting || filtersDirty || offsets.purchases === 0} onClick={() => void refresh({ ...offsets, purchases: Math.max(0, offsets.purchases - REPORT_PAGE_SIZE) })}>السابق</button>
            <span>صفحة السجلات {offsets.purchases + 1}–{offsets.purchases + purchases.length}</span>
            <button type="button" className="secondary-action" disabled={!enabled || busy || exporting || filtersDirty || purchases.length < REPORT_PAGE_SIZE} onClick={() => void refresh({ ...offsets, purchases: offsets.purchases + REPORT_PAGE_SIZE })}>التالي</button>
          </div>

          <div className="panel-subheading"><h3>المصروفات</h3><span>السجلات {offsets.expenses + 1}–{offsets.expenses + expenses.length} في الصفحة</span></div>
          <div className="report-grid report-grid-compact">
            <article><small>إجمالي مصروفات الصفحة الحالية</small><strong>{money(expenses.reduce((sum, item) => sum + item.amount, 0), currency)}</strong><span>إجمالي الفترة يظهر في ملف Excel</span></article>
          </div>
          <div className="table-scroll">
            <table><thead><tr><th>التصنيف</th><th>الوصف</th><th>التاريخ</th><th>طريقة الدفع</th><th>المبلغ</th><th>المسجل بواسطة</th></tr></thead>
              <tbody>
                {expenses.map((expense) => <tr key={expense.id}>
                  <td>{expense.category}</td><td>{expense.description}</td><td>{new Date(expense.incurredAt).toLocaleString("ar-PS")}</td><td>{expense.paymentMethod}</td><td>{money(expense.amount, expense.currency)}</td><td>{expense.createdBy}</td>
                </tr>)}
                {!expenses.length && <tr><td colSpan={6} className="empty-table">لا توجد مصروفات خلال الفترة.</td></tr>}
              </tbody></table>
          </div>
          <div className="report-pagination">
            <button type="button" className="secondary-action" disabled={!enabled || busy || exporting || filtersDirty || offsets.expenses === 0} onClick={() => void refresh({ ...offsets, expenses: Math.max(0, offsets.expenses - REPORT_PAGE_SIZE) })}>السابق</button>
            <span>صفحة السجلات {offsets.expenses + 1}–{offsets.expenses + expenses.length}</span>
            <button type="button" className="secondary-action" disabled={!enabled || busy || exporting || filtersDirty || expenses.length < REPORT_PAGE_SIZE} onClick={() => void refresh({ ...offsets, expenses: offsets.expenses + REPORT_PAGE_SIZE })}>التالي</button>
          </div>

          <div className="panel-subheading"><h3>الورديات والصندوق</h3><span>السجلات {offsets.shifts + 1}–{offsets.shifts + shifts.length} في الصفحة</span></div>
          <div className="table-scroll">
            <table><thead><tr><th>الوردية</th><th>الحالة</th><th>وقت الفتح</th><th>الرصيد الافتتاحي</th><th>المتوقع</th><th>المعدود</th><th>العجز / الزيادة</th></tr></thead>
              <tbody>
                {shifts.map((shift) => <tr key={shift.id}>
                  <td>#{shift.shiftNumber}</td><td>{shift.status}</td><td>{new Date(shift.openedAt).toLocaleString("ar-PS")}</td><td>{money(shift.openingCash, shift.currency)}</td><td>{money(shift.expectedCash, shift.currency)}</td><td>{shift.countedCash === null ? "لم تغلق" : money(shift.countedCash, shift.currency)}</td><td>{shift.variance === null ? "—" : money(shift.variance, shift.currency)}</td>
                </tr>)}
                {!shifts.length && <tr><td colSpan={7} className="empty-table">لا توجد ورديات خلال الفترة.</td></tr>}
              </tbody></table>
          </div>
          <div className="report-pagination">
            <button type="button" className="secondary-action" disabled={!enabled || busy || exporting || filtersDirty || offsets.shifts === 0} onClick={() => void refresh({ ...offsets, shifts: Math.max(0, offsets.shifts - REPORT_PAGE_SIZE) })}>السابق</button>
            <span>صفحة السجلات {offsets.shifts + 1}–{offsets.shifts + shifts.length}</span>
            <button type="button" className="secondary-action" disabled={!enabled || busy || exporting || filtersDirty || shifts.length < REPORT_PAGE_SIZE} onClick={() => void refresh({ ...offsets, shifts: offsets.shifts + REPORT_PAGE_SIZE })}>التالي</button>
          </div>
          <div className="report-note">
            المنطقة الزمنية التي يستخدمها endpoint الحالي: {summary.reportingTimeZone}. لا يعرض هذا التقرير صافي الربح؛ لا توجد بعد تسوية محاسبية كاملة لتكاليف البضاعة والمصروفات والمخزون. كذلك لا تساوِ بين قيمة الطلبات والتحصيل الفعلي.
          </div>
          <div className="panel-subheading"><h3>المنتجات الأعلى مبيعًا</h3><span>حسب الكمية وقيمة السطور</span></div>
          <div className="table-scroll">
            <table>
              <thead><tr><th>المنتج</th><th>الرقم الداخلي</th><th>الكمية المباعة</th><th>القيمة الإجمالية</th></tr></thead>
              <tbody>
                {products.map((product) => (
                  <tr key={product.productId}>
                    <td>{product.productName}</td>
                    <td>#{product.productNumber}</td>
                    <td>{product.quantitySold}</td>
                    <td>{money(product.grossValue, currency)}</td>
                  </tr>
                ))}
                {!products.length && <tr><td colSpan={4} className="empty-table">لا توجد مبيعات ضمن الفترة المختارة.</td></tr>}
              </tbody>
            </table>
          </div>
          <div className="report-pagination">
            <button type="button" className="secondary-action" disabled={!enabled || busy || exporting || filtersDirty || offsets.products === 0} onClick={() => void refresh({ ...offsets, products: Math.max(0, offsets.products - REPORT_PAGE_SIZE) })}>السابق</button>
            <span>صفحة السجلات {offsets.products + 1}–{offsets.products + products.length}</span>
            <button type="button" className="secondary-action" disabled={!enabled || busy || exporting || filtersDirty || products.length < REPORT_PAGE_SIZE} onClick={() => void refresh({ ...offsets, products: offsets.products + REPORT_PAGE_SIZE })}>التالي</button>
          </div>
        </>
      )}
      <div className="report-export-note">
        أساس الفترة: المبيعات حسب تاريخ الطلب، والمرتجعات وعكس الدفعات حسب تاريخ تنفيذ الحدث. النتيجة التشغيلية قبل الضريبة تخصم الاستردادات وCOGS بعد عكس تكلفة الأصناف التي أُعيدت للمخزون، والهالك/الاستهلاك المسعّر والمصروفات المسجلة. تُحجب إذا كانت التكاليف غير مكتملة. لا تشمل مصروفات لم تُسجل ولا تمثل صافي ربح محاسبي أو ضريبي. الاسترداد النقدي لا يثبت عودة البضاعة للمخزون. PDF يفتح نافذة الطباعة بخطوط النظام واتجاه عربي RTL؛ اختر «حفظ كملف PDF». حد PDF هو 10,000 سجل لكل قائمة، وExcel حتى 50,000.
      </div>
    </section>
  );
}
