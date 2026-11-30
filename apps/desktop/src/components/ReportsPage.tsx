import { useEffect, useState } from "react";
import { posApi, type ProductSalesRow, type SalesSummary } from "../lib/posApi";

type Props = { enabled: boolean; currency: string };

function money(value: number, currency: string) {
  try {
    return new Intl.NumberFormat("ar-PS", { style: "currency", currency, maximumFractionDigits: 2 }).format(value || 0);
  } catch {
    return (value || 0).toFixed(2) + " " + currency;
  }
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
      const [summaryResult, productRows] = await Promise.all([
        posApi.salesSummary(from, to),
        posApi.productSales(from, to, 20),
      ]);
      setSummary(summaryResult);
      setProducts(productRows);
    } catch (error) {
      setNotice(error instanceof Error ? error.message : String(error));
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (enabled) void refresh();
  }, [enabled]);

  return (
    <section className="page-panel operations-panel">
      <div className="panel-heading">
        <div><span className="workspace-kicker">FINANCIAL OVERVIEW</span><h2>تقارير المبيعات</h2></div>
        <div className="report-filters">
          <label>من <input type="date" value={from} onChange={(event) => setFrom(event.target.value)} /></label>
          <label>إلى <input type="date" value={to} onChange={(event) => setTo(event.target.value)} /></label>
          <button className="secondary-action" type="button" onClick={() => void refresh()} disabled={!enabled || busy}>{busy ? "جارٍ التحميل…" : "تطبيق الفترة"}</button>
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
        تصدير PDF وExcel غير متاح بعد؛ لم أضع أزرارًا شكلية لا تنتج ملفات. يلزم تنفيذ تصدير موثوق في الخادم والاختبار قبل اعتماد هذه الوظيفة.
      </div>
    </section>
  );
}
