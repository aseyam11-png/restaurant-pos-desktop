import { useEffect, useState } from "react";
import {
  posApi,
  type LocalPrinter,
  type PrinterProfile,
  type PrinterSettings,
  type PrinterTestResult,
} from "../lib/posApi";

type Props = { enabled: boolean };

export function PrinterSettingsPage({ enabled }: Props) {
  const [printers, setPrinters] = useState<LocalPrinter[]>([]);
  const [customerReceipt, setCustomerReceipt] = useState<PrinterProfile | null>(null);
  const [kitchenTicket, setKitchenTicket] = useState<PrinterProfile | null>(null);
  const [result, setResult] = useState<{ label: string; value: PrinterTestResult } | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const refresh = async () => {
    setBusy(true);
    setError("");
    setNotice("");
    try {
      const [rows, saved] = await Promise.all([posApi.printers(), posApi.printerSettings()]);
      setPrinters(rows);
      const defaultPrinter = rows.find((row) => row.defaultPrinter) || rows[0];
      const fallback = defaultPrinter ? { printerName: defaultPrinter.name, paperWidthMm: 80 as const } : null;
      setCustomerReceipt(saved.customerReceipt || fallback);
      setKitchenTicket(saved.kitchenTicket || fallback);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (enabled) void refresh();
  }, [enabled]);

  const changeProfile = (
    current: PrinterProfile | null,
    update: (value: PrinterProfile | null) => void,
    patch: Partial<PrinterProfile>,
  ) => {
    if (!current) return;
    update({ ...current, ...patch });
    setNotice("");
    setResult(null);
  };

  const save = async () => {
    if (!customerReceipt?.printerName || !kitchenTicket?.printerName) {
      setError("اختر طابعة مستقلة لكل من فاتورة العميل وتذكرة المطبخ.");
      return;
    }
    setBusy(true);
    setError("");
    setNotice("");
    try {
      const saved = await posApi.updatePrinterSettings({ customerReceipt, kitchenTicket });
      setCustomerReceipt(saved.customerReceipt);
      setKitchenTicket(saved.kitchenTicket);
      setNotice("تم حفظ إعدادات طابعة فاتورة العميل وطابعة تذكرة المطبخ.");
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  const sendTest = async (label: string, profile: PrinterProfile | null) => {
    if (!profile?.printerName) {
      setError("اختر طابعة قبل إرسال صفحة الاختبار.");
      return;
    }
    setBusy(true);
    setError("");
    setNotice("");
    setResult(null);
    try {
      setResult({ label, value: await posApi.testPrinter(profile.printerName, profile.paperWidthMm) });
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  const profileFields = (
    title: string,
    profile: PrinterProfile | null,
    update: (value: PrinterProfile | null) => void,
    test: () => void,
  ) => (
    <div className="operation-form-card printer-profile-card">
      <h3>{title}</h3>
      <label>الطابعة
        <select
          value={profile?.printerName || ""}
          onChange={(event) => changeProfile(profile, update, { printerName: event.target.value })}
          disabled={!enabled || busy}
          required
        >
          <option value="">اختر طابعة مثبتة</option>
          {printers.map((printer) => (
            <option key={printer.name} value={printer.name}>
              {printer.name}{printer.defaultPrinter ? " · افتراضية في النظام" : ""}
            </option>
          ))}
        </select>
      </label>
      <label>عرض الورق
        <select
          value={profile?.paperWidthMm || 80}
          onChange={(event) => changeProfile(profile, update, { paperWidthMm: Number(event.target.value) as 58 | 80 })}
          disabled={!enabled || busy}
        >
          <option value={58}>58 مم</option>
          <option value={80}>80 مم</option>
        </select>
      </label>
      <button className="secondary-action" type="button" onClick={test} disabled={!enabled || busy || !profile?.printerName}>
        إرسال صفحة اختبار
      </button>
    </div>
  );

  return (
    <section className="page-panel operations-panel">
      <div className="panel-heading">
        <div><span className="workspace-kicker">PRINT MANAGEMENT</span><h2>إعدادات الطباعة</h2></div>
        <button className="secondary-action" type="button" onClick={() => void refresh()} disabled={!enabled || busy}>تحديث الطابعات</button>
      </div>
      {error && <div className="inline-notice error" role="alert">{error}</div>}
      {notice && <div className="inline-notice success" role="status">{notice}</div>}
      <div className="report-grid printer-profile-grid">
        {profileFields(
          "فاتورة العميل",
          customerReceipt,
          setCustomerReceipt,
          () => void sendTest("فاتورة العميل", customerReceipt),
        )}
        {profileFields(
          "تذكرة المطبخ",
          kitchenTicket,
          setKitchenTicket,
          () => void sendTest("تذكرة المطبخ", kitchenTicket),
        )}
      </div>
      <div className="settings-submit-row">
        <button className="primary-action" type="button" onClick={() => void save()} disabled={!enabled || busy || !customerReceipt?.printerName || !kitchenTicket?.printerName}>
          {busy ? "جارٍ الحفظ…" : "حفظ إعدادات الطابعات"}
        </button>
      </div>
      {result && (
        <div className={"inline-notice " + (result.value.acceptedByOperatingSystem ? "success" : "error")} role="status">
          <strong>{result.value.acceptedByOperatingSystem ? "قبِل نظام التشغيل مهمة الاختبار" : "فشل إرسال مهمة الاختبار"} · {result.label}</strong>
          <p>{result.value.message}</p>
          <small>{result.value.printerName} · {result.value.paperWidthMm} مم · {result.value.status}</small>
        </div>
      )}
      <div className="report-note">
        يمكن استخدام طابعة واحدة للوظيفتين أو طابعتين منفصلتين. تُحفظ الاختيارات على قاعدة البيانات وتُحمّل تلقائيًا عند فتح شاشة الكاشير. قبول مهمة الاختبار يعني أن نظام التشغيل استلمها فقط، ولا يثبت خروج الورق. يلزم اختبار مادي لطابعات 58/80 مم، وتشكيل العربية، والقص، ونفاد الورق والانقطاع على Windows وmacOS.
      </div>
    </section>
  );
}
