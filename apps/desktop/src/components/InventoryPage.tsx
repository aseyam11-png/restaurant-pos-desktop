import { useEffect, useState, type FormEvent } from "react";
import { posApi, type InventoryBalance } from "../lib/posApi";

type Props = { enabled: boolean };

export function InventoryPage({ enabled }: Props) {
  const [rows, setRows] = useState<InventoryBalance[]>([]);
  const [lowOnly, setLowOnly] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [valuationTarget, setValuationTarget] = useState<InventoryBalance | null>(null);
  const [totalInventoryValue, setTotalInventoryValue] = useState("");
  const [valuationReason, setValuationReason] = useState("تقييم افتتاحي");
  const [savingValuation, setSavingValuation] = useState(false);
  const [notice, setNotice] = useState("");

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

  const saveValuation = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!valuationTarget || savingValuation) return;
    const value = Number(totalInventoryValue);
    if (!Number.isFinite(value) || value < 0 || !valuationReason.trim()) {
      setError("أدخل قيمة مخزون صحيحة وسبباً واضحاً للتقييم.");
      return;
    }
    setSavingValuation(true);
    setError("");
    setNotice("");
    try {
      await posApi.revalueInventory({
        productId: valuationTarget.productId,
        expectedQuantity: valuationTarget.quantityOnHand,
        totalInventoryValue: value,
        reason: valuationReason.trim(),
      });
      setNotice("تم حفظ تقييم المخزون وتسجيله في سجل التدقيق.");
      setValuationTarget(null);
      setTotalInventoryValue("");
      await refresh();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setSavingValuation(false);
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
      {notice && <div className="inline-notice success" role="status">{notice}</div>}
      {valuationTarget && <form className="inventory-valuation-panel" onSubmit={(event) => void saveValuation(event)}>
        <div><strong>تقييم مخزون: {valuationTarget.productName}</strong><p>الكمية الحالية: {valuationTarget.quantityOnHand} {valuationTarget.unit}. أدخل القيمة الإجمالية لهذه الكمية، لا تكلفة الوحدة.</p></div>
        <label>القيمة الإجمالية للمخزون <input type="number" min="0" step="0.01" required value={totalInventoryValue} onChange={(event) => setTotalInventoryValue(event.target.value)} disabled={savingValuation} /></label>
        <label>سبب التقييم <input type="text" maxLength={240} required value={valuationReason} onChange={(event) => setValuationReason(event.target.value)} disabled={savingValuation} /></label>
        <div className="inventory-valuation-actions"><button className="primary-action compact" type="submit" disabled={savingValuation}>{savingValuation ? "جارٍ الحفظ…" : "حفظ التقييم"}</button><button className="secondary-action" type="button" onClick={() => setValuationTarget(null)} disabled={savingValuation}>إلغاء</button></div>
      </form>}
      <div className="table-scroll">
        <table>
          <thead><tr><th>المنتج</th><th>الرقم الداخلي</th><th>الوحدة</th><th>المتاح</th><th>متوسط التكلفة</th><th>قيمة المخزون</th><th>حد التنبيه</th><th>الحالة</th><th>التقييم</th></tr></thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row.productId}>
                <td>{row.productName}</td>
                <td>#{row.productNumber}</td>
                <td>{row.unit}</td>
                <td>{row.quantityOnHand}</td>
                <td>{row.costValued && row.averageUnitCost !== null ? row.averageUnitCost.toFixed(4) : "غير مُقيّم"}</td>
                <td>{row.inventoryValue !== null ? row.inventoryValue.toFixed(2) : "غير مُقيّم"}</td>
                <td>{row.minimumQuantity}</td>
                <td><span className={"state-chip " + (row.lowStock ? "warning" : "")}>{row.lowStock ? "منخفض" : "طبيعي"}</span></td>
                <td><button className="secondary-action" type="button" onClick={() => { setValuationTarget(row); setTotalInventoryValue(row.inventoryValue === null ? "" : row.inventoryValue.toFixed(2)); setValuationReason("تقييم افتتاحي"); }} disabled={busy || savingValuation}>{row.costValued ? "تعديل التقييم" : "تقييم الرصيد"}</button></td>
              </tr>
            ))}
            {!rows.length && <tr><td colSpan={9} className="empty-table">{busy ? "جارٍ التحميل…" : "لا توجد أرصدة مخزنية."}</td></tr>}
          </tbody>
        </table>
      </div>
      <p className="report-note">يعرض متوسط التكلفة المرجّح وقيمة المخزون المسعّرة. يمكن للمالك أو المدير تسجيل قيمة إجمالية للرصيد الافتتاحي. يتأكد النظام من ثبات الكمية وقت الحفظ ويسجل كل تعديل في سجل التدقيق.</p>
    </section>
  );
}
