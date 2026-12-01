import { useEffect, useState, type FormEvent } from "react";
import {
  configureDatabase,
  type ApiStatus,
  type DatabaseConfigStatus,
} from "../lib/posApi";

type Props = {
  current: DatabaseConfigStatus | null;
  api: ApiStatus;
  onConfigured: (status: DatabaseConfigStatus) => void;
};

export function DatabaseSetupGate({ current, api, onConfigured }: Props) {
  const [host, setHost] = useState(current?.host || "127.0.0.1");
  const [port, setPort] = useState(String(current?.port || 5432));
  const [database, setDatabase] = useState(current?.database || "restaurant_pos");
  const [runtimeUsername, setRuntimeUsername] = useState(current?.runtimeUsername || "restaurant_pos_runtime");
  const [migratorUsername, setMigratorUsername] = useState(current?.migratorUsername || "restaurant_pos_migrator");
  const [runtimePassword, setRuntimePassword] = useState("");
  const [migratorPassword, setMigratorPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    if (!current) return;
    setHost(current.host || "127.0.0.1");
    setPort(String(current.port || 5432));
    setDatabase(current.database || "restaurant_pos");
    setRuntimeUsername(current.runtimeUsername || "restaurant_pos_runtime");
    setMigratorUsername(current.migratorUsername || "restaurant_pos_migrator");
  }, [current]);

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setError("");
    const numericPort = Number(port);
    if (!["localhost", "127.0.0.1"].includes(host.trim())) {
      setError("في هذا الإصدار يجب أن تكون قاعدة البيانات على نفس الجهاز (localhost).");
      return;
    }
    if (!Number.isInteger(numericPort) || numericPort < 1 || numericPort > 65535) {
      setError("رقم منفذ PostgreSQL غير صالح.");
      return;
    }
    if (!/^[A-Za-z][A-Za-z0-9_]{0,62}$/.test(database.trim())
      || !/^[A-Za-z][A-Za-z0-9_]{0,62}$/.test(runtimeUsername.trim())
      || !/^[A-Za-z][A-Za-z0-9_]{0,62}$/.test(migratorUsername.trim())) {
      setError("أسماء قاعدة البيانات والأدوار يجب أن تكون معرفات PostgreSQL صالحة.");
      return;
    }
    if (runtimeUsername.trim() === migratorUsername.trim()) {
      setError("يجب استخدام حسابين منفصلين للتشغيل وترحيل قاعدة البيانات.");
      return;
    }
    if (!runtimePassword || runtimePassword.length > 256 || !migratorPassword || migratorPassword.length > 256) {
      setError("أدخل كلمة مرور مستقلة لكل من حساب التشغيل وحساب الترحيل.");
      return;
    }
    if (runtimePassword === migratorPassword) {
      setError("استخدم كلمتي مرور مختلفتين للحسابين.");
      return;
    }

    setBusy(true);
    try {
      const saved = await configureDatabase({
        host: host.trim(),
        port: numericPort,
        database: database.trim(),
        runtimeUsername: runtimeUsername.trim(),
        runtimePassword,
        migratorUsername: migratorUsername.trim(),
        migratorPassword,
      });
      setRuntimePassword("");
      setMigratorPassword("");
      onConfigured(saved);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  return <main className="database-setup-screen" dir="rtl">
    <section className="database-setup-card">
      <div className="auth-brand">
        <span className="auth-mark">R</span>
        <div><strong>RESTAURANT POS</strong><small>إعداد قاعدة البيانات المحلية</small></div>
      </div>
      <span className="workspace-kicker">FIRST-RUN DATABASE SETUP</span>
      <h1>{current?.configured ? "تعذر الاتصال بقاعدة البيانات" : "إعداد قاعدة بيانات المطعم"}</h1>
      <p className="auth-description">
        يعتمد البرنامج على PostgreSQL محلي لحفظ المبيعات والمخزون والحسابات. شغّل مساعد التثبيت المناسب لنظام التشغيل من دليل الإعداد؛ سيتحقق من الخدمة ويُعد حساب تشغيل محدود الصلاحيات وحساب ترحيل منفصلاً.
      </p>
      <div className="database-prerequisite">
        <strong>المتطلبات قبل الحفظ</strong>
        <ol>
          <li>تشغيل مساعد تثبيت PostgreSQL 18 لنظام التشغيل؛ يعيد استخدام الخدمة الموجودة ويحافظ على مجلد البيانات.</li>
          <li>إدخال كلمة مرور مدير PostgreSQL وكلمتي مرور منفصلتين للتشغيل والترحيل عند مطالبة المساعد.</li>
          <li>إدخال بيانات الحسابين أدناه. لا يُستخدم حساب الترحيل في استعلامات البيع اليومية.</li>
        </ol>
        <a href="https://github.com/aseyam11-png/restaurant-pos-desktop/blob/phase-0/engineering-baseline/docs/operations/local-database-setup.md" target="_blank" rel="noreferrer">فتح دليل إعداد PostgreSQL</a>
      </div>
      {current?.configured && <div className="auth-error">بيانات اتصال محفوظة: {current.host}:{current.port}/{current.database}. حالة الخدمة: {api.message}</div>}
      {error && <div className="auth-error" role="alert">{error}</div>}
      <form onSubmit={(event) => void submit(event)}>
        <div className="form-row">
          <label>عنوان الخادم
            <input value={host} onChange={(event) => setHost(event.target.value)} required disabled={busy} />
          </label>
          <label>المنفذ
            <input value={port} onChange={(event) => setPort(event.target.value)} inputMode="numeric" required disabled={busy} />
          </label>
        </div>
        <label>اسم قاعدة البيانات
          <input value={database} onChange={(event) => setDatabase(event.target.value)} required disabled={busy} />
        </label>
        <div className="form-row">
          <label>حساب التشغيل (DML فقط)
            <input value={runtimeUsername} onChange={(event) => setRuntimeUsername(event.target.value)} autoComplete="username" required disabled={busy} />
          </label>
          <label>كلمة مرور التشغيل
            <input type="password" value={runtimePassword} onChange={(event) => setRuntimePassword(event.target.value)} autoComplete="new-password" required disabled={busy} />
          </label>
        </div>
        <div className="form-row">
          <label>حساب الترحيل (DDL / Flyway)
            <input value={migratorUsername} onChange={(event) => setMigratorUsername(event.target.value)} autoComplete="off" required disabled={busy} />
          </label>
          <label>كلمة مرور الترحيل
            <input type="password" value={migratorPassword} onChange={(event) => setMigratorPassword(event.target.value)} autoComplete="new-password" required disabled={busy} />
          </label>
        </div>
        <button className="primary-action auth-submit" type="submit" disabled={busy}>
          {busy ? "جارٍ حفظ الاتصال وتشغيل الخدمة…" : "حفظ الاتصال وبدء النظام"}
        </button>
      </form>
      <footer>Both passwords are stored in Windows Credential Manager or macOS Keychain under separate entries; only role names are saved in the application configuration file.</footer>
    </section>
  </main>;
}
