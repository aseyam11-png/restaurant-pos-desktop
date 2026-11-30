import { useEffect, useState } from "react";
import { posApi, type LocalPrinter, type PrinterTestResult } from "../lib/posApi";

type Props = { enabled: boolean };

export function PrinterSettingsPage({ enabled }: Props) {
  const [printers, setPrinters] = useState<LocalPrinter[]>([]);
  const [selected, setSelected] = useState("");
  const [width, setWidth] = useState<58 | 80>(80);
  const [result, setResult] = useState<PrinterTestResult | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  const refresh = async () => {
    setBusy(true);
    setError("");
    try {
      const rows = await posApi.printers();
      setPrinters(rows);
      const defaultPrinter = rows.find((row) => row.defaultPrinter) || rows[0];
      setSelected((current) => rows.some((row) => row.name === current) ? current : defaultPrinter?.name || "");
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (enabled) void refresh();
  }, [enabled]);

  const sendTest = async () => {
    if (!selected) {
      setError("اختر طابعة مثبتة أولاً.");
      return;
    }
    setBusy(true);
    setError("");
    setResult(null);
    try {
      setResult(await posApi.testPrinter(selected, width));
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="page-panel operations-panel">
      <div className="panel-heading">
        <div><span className="workspace-kicker">PRINT MANAGEMENT</span><h2>إعدادات الطباعة</h2></div>
        <button className="secondary-action" type="button" onClick={() => void refresh()} disabled={!enabled || busy}>تحديث الطابعات</button>
      </div>
      {error && <div className="inline-notice error" role="alert">{error}</div>}
      <div className="operation-form-card printer-settings-card">
        <h3>اختيار طابعة الفواتير</h3>
        <label>الطابعة
          <select value={selected} onChange={(event) => setSelected(event.target.value)} disabled={!enabled || busy}>
            <option value="">اختر طابعة</option>
            {printers.map((printer) => <option key={printer.name} value={printer.name}>{printer.name}{printer.defaultPrinter ? " · افتراضية في النظام" : ""}</option>)}
          </select>
        </label>
        <label>عرض الورق
          <select value={width} onChange={(event) => setWidth(Number(event.target.value) as 58 | 80)} disabled={!enabled || busy}>
            <option value={58}>58 مم</option>
            <option value={80}>80 مم</option>
          </select>
        </label>
        <button className="primary-action" type="button" onClick={() => void sendTest()} disabled={!enabled || busy || !selected}>
          {busy ? "جارٍ الإرسال…" : "إرسال صفحة اختبار"}
        </button>
      </div>
      {result && (
        <div className={"inline-notice " + (result.acceptedByOperatingSystem ? "success" : "error")}>
          <strong>{result.acceptedByOperatingSystem ? "قبِل نظام التشغيل مهمة الاختبار" : "فشل إرسال مهمة الاختبار"}</strong>
          <p>{result.message}</p>
          <small>{result.printerName} · {result.paperWidthMm} مم · {result.status}</small>
        </div>
      )}
      <div className="report-note">
        نجاح هذه العملية يعني أن واجهة الطباعة في نظام التشغيل قبلت المهمة فقط، ولا يثبت خروج الورق. يجب تنفيذ اختبار مادي لطابعات 58/80 مم، وتشكيل العربية، والقص، ونفاد الورق، والانقطاع وإعادة الاتصال على أجهزة Windows وmacOS قبل الإطلاق.
      </div>
    </section>
  );
}
