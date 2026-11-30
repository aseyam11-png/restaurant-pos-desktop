import { useEffect, useState } from "react";
import * as XLSX from "xlsx";
import { posApi, type CashShiftReportRow, type ExpenseView, type PaymentMethodSummary, type ProductSalesRow, type PurchaseReportRow, type SalesSummary, type Supplier } from "../lib/posApi";

type Props = { enabled: boolean; currency: string };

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
  const [products, setProducts] = useState<ProductSalesRow[]>([]); 
  const [paymentMethods, setPaymentMethods] = useState<PaymentMethodSummary[]>([]);
  const [purchases, setPurchases] = useState<PurchaseReportRow[]>([]);
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [expenses, setExpenses] = useState<ExpenseView[]>([]);
  const [shifts, setShifts] = useState<CashShiftReportRow[]>([]);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState("");

  const refresh = async () => {
    if (from > to) {
      setNotice("تاريخ البداية يجب ألا يتجاوز تاريخ النهاية.");
      return;
    }
    setBusy(true);
    setNotice("");
    try {
      const [summaryResult, productRows, methodRows, purchaseRows, supplierRows, expenseRows, shiftRows] = await Promise.all([
        posApi.salesSummary(from, to),
        posApi.productSales(from, to, 200),
        posApi.paymentMethods(from, to),
        posApi.purchaseReport(from, to, 5000),
        posApi.suppliers(),
        posApi.expensesByRange(
          localDateBoundary(from, false),
          localDateBoundary(to, true),
          5000,
        ),
        posApi.cashShiftHistory(from, to, 5000),
      ]);
      setSummary(summaryResult);
      setProducts(productRows);
      setPaymentMethods(methodRows);
      setPurchases(purchaseRows);
      setSuppliers(supplierRows);
      setExpenses(expenseRows);
      setShifts(shiftRows);
    } catch (error) {
      setNotice(error instanceof Error ? error.message : String(error));
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (enabled) void refresh();
  }, [enabled]);

  const exportExcel = () => {
    if (!summary) return;
    try {
      const workbook = XLSX.utils.book_new();
      const appendSheet = (name: string, rows: (string | number | null)[][], widths: number[]) => {
        const sheet = XLSX.utils.aoa_to_sheet(rows);
        sheet["!cols"] = widths.map((wch) => ({ wch }));
        XLSX.utils.book_append_sheet(workbook, sheet, name);
      };

      appendSheet("ملخص", [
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
      ], [34, 24, 16]);

      appendSheet("المدفوعات", [
        ["طريقة الدفع", "عدد الدفعات", "مؤكد", "بانتظار التأكيد", "مسترد", "العملة"],
        ...paymentMethods.map((row) => [
          row.method, row.paymentCount, row.confirmedAmount, row.pendingAmount, row.refundedAmount, currency,
        ]),
      ], [22, 18, 18, 22, 18, 12]);

      appendSheet("المنتجات", [
        ["رقم المنتج", "اسم المنتج", "الكمية المباعة", "قيمة السطور", "معرّف المنتج"],
        ...products.map((row) => [
          row.productNumber, row.productName, row.quantitySold, row.grossValue, row.productId,
        ]),
      ], [16, 36, 18, 18, 38]);

      const supplierNames = new Map(suppliers.map((supplier) => [supplier.id, supplier.name]));
      appendSheet("المشتريات", [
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

      appendSheet("المصروفات", [
        ["التصنيف", "الوصف", "التاريخ", "طريقة الدفع", "المبلغ", "العملة", "المسجل بواسطة"],
        ...expenses.map((row) => [
          row.category, row.description, row.incurredAt, row.paymentMethod, row.amount, row.currency, row.createdBy,
        ]),
      ], [22, 40, 24, 18, 16, 12, 22]);

      appendSheet("الورديات", [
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

      const fileName = "restaurant-pos-report_" + summary.from + "_to_" + summary.to + ".xlsx";
      XLSX.writeFile(workbook, fileName, { bookType: "xlsx", compression: true });
      setNotice("تم إنشاء ملف Excel من بيانات التقرير المحمّلة.");
    } catch (error) {
      setNotice("تعذر إنشاء ملف Excel: " + (error instanceof Error ? error.message : String(error)));
    }
  };

  return (
    <section className="page-panel operations-panel">
      <div className="panel-heading">
        <div><span className="workspace-kicker">FINANCIAL OVERVIEW</span><h2>تقارير المبيعات</h2></div>
        <div className="report-filters">
          <label>من <input type="date" value={from} onChange={(event) => setFrom(event.target.value)} /></label>
          <label>إلى <input type="date" value={to} onChange={(event) => setTo(event.target.value)} /></label>
          <button className="secondary-action" type="button" onClick={() => void refresh()} disabled={!enabled || busy}>{busy ? "جارٍ التحميل…" : "تطبيق الفترة"}</button>
          <button className="primary-action compact" type="button" onClick={exportExcel} disabled={!summary || busy}>تصدير Excel (.xlsx)</button>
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

          <div className="panel-subheading"><h3>المشتريات والموردون</h3><span>{purchases.length} عملية خلال الفترة</span></div>
          <div className="table-scroll">
            <table><thead><tr><th>رقم الشراء</th><th>المورد</th><th>التاريخ</th><th>الحالة</th><th>الإجمالي</th><th>المدفوع</th><th>المتبقي</th></tr></thead>
              <tbody>
                {purchases.map((purchase) => <tr key={purchase.id}>
                  <td>#{purchase.purchaseNumber}</td><td>{suppliers.find((supplier) => supplier.id === purchase.supplierId)?.name || "—"}</td><td>{new Date(purchase.purchasedAt).toLocaleDateString("ar-PS")}</td><td>{purchase.paymentStatus}</td><td>{money(purchase.total, purchase.currency)}</td><td>{money(purchase.paidAmount, purchase.currency)}</td><td>{money(purchase.dueAmount, purchase.currency)}</td>
                </tr>)}
                {!purchases.length && <tr><td colSpan={7} className="empty-table">لا توجد مشتريات ضمن النطاق المعروض.</td></tr>}
              </tbody></table>
          </div>

          <div className="panel-subheading"><h3>المصروفات</h3><span>{expenses.length} عملية</span></div>
          <div className="report-grid report-grid-compact">
            <article><small>إجمالي المصروفات المعروضة</small><strong>{money(expenses.reduce((sum, item) => sum + item.amount, 0), currency)}</strong><span>حسب سجل المصروفات خلال الفترة</span></article>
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

          <div className="panel-subheading"><h3>الورديات والصندوق</h3><span>{shifts.length} وردية</span></div>
          <div className="table-scroll">
            <table><thead><tr><th>الوردية</th><th>الحالة</th><th>وقت الفتح</th><th>الرصيد الافتتاحي</th><th>المتوقع</th><th>المعدود</th><th>العجز / الزيادة</th></tr></thead>
              <tbody>
                {shifts.map((shift) => <tr key={shift.id}>
                  <td>#{shift.shiftNumber}</td><td>{shift.status}</td><td>{new Date(shift.openedAt).toLocaleString("ar-PS")}</td><td>{money(shift.openingCash, shift.currency)}</td><td>{money(shift.expectedCash, shift.currency)}</td><td>{shift.countedCash === null ? "لم تغلق" : money(shift.countedCash, shift.currency)}</td><td>{shift.variance === null ? "—" : money(shift.variance, shift.currency)}</td>
                </tr>)}
                {!shifts.length && <tr><td colSpan={7} className="empty-table">لا توجد ورديات خلال الفترة.</td></tr>}
              </tbody></table>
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
        </>
      )}
      <div className="report-export-note">
        تم توفير تصدير Excel متعدد الأوراق (ملخص، مدفوعات، منتجات، مشتريات، مصروفات، وورديات). كل استعلام قائمة محدود حاليًا بـ5000 سجل، وقائمة المنتجات بأعلى 200 منتج. تصدير PDF المباشر لم يُنفّذ بعد. التقرير لا يحسب صافي الربح أو تكلفة البضاعة المباعة.
      </div>
    </section>
  );
}
