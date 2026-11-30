import { useEffect, useState } from "react";
import { posApi, type InventoryBalance } from "../lib/posApi";

type Props = { enabled: boolean };

export function InventoryPage({ enabled }: Props) {
  const [rows, setRows] = useState<InventoryBalance[]>([]);
  const [lowOnly, setLowOnly] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  const refresh = async () => {
    setBusy(true);
    setError("");
    try {
      setRows(await posApi.inventory(lowOnly));
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (enabled) void refresh();
  }, [enabled, lowOnly]);

  return (
    <section className="page-panel operations-panel">
      <div className="panel-heading">
        <div><span className="workspace-kicker">STOCK CONTROL</span><h2>المخزون</h2></div>
        <div className="orders-toolbar">
          <label className="filter-checkbox"><input type="checkbox" checked={lowOnly} onChange={(event) => setLowOnly(event.target.checked)} /> الكميات المنخفضة فقط</label>
          <button className="secondary-action" type="button" onClick={() => void refresh()} disabled={!enabled || busy}>تحديث</button>
        </div>
      </div>
      {error && <div className="inline-notice error" role="alert">{error}</div>}
      <div className="table-scroll">
        <table>
          <thead><tr><th>المنتج</th><th>الرقم الداخلي</th><th>الوحدة</th><th>المتاح</th><th>حد التنبيه</th><th>الحالة</th></tr></thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row.productId}>
                <td>{row.productName}</td>
                <td>#{row.productNumber}</td>
                <td>{row.unit}</td>
                <td>{row.quantityOnHand}</td>
                <td>{row.minimumQuantity}</td>
                <td><span className={"state-chip " + (row.lowStock ? "warning" : "")}>{row.lowStock ? "منخفض" : "طبيعي"}</span></td>
              </tr>
            ))}
            {!rows.length && <tr><td colSpan={6} className="empty-table">{busy ? "جارٍ التحميل…" : "لا توجد أرصدة مخزنية."}</td></tr>}
          </tbody>
        </table>
      </div>
      <p className="report-note">هذه شاشة عرض الأرصدة والحالة. تعديل حدود التنبيه وتسويات الجرد والتالف وإدارة حركات المخزون تحتاج واجهات وعمليات إضافية قبل اعتماد المحاسبة المخزنية بالكامل.</p>
    </section>
  );
}
