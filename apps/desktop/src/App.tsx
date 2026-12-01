import { useEffect, useState, type ChangeEvent } from "react";
import {
  apiStatus,
  authApi,
  posApi,
  databaseConfigStatus,
  setSessionToken,
  type ApiStatus,
  type AuthSession,
  type DatabaseConfigStatus,
  type LicenseStatus,
  type StoreSettings,
} from "./lib/posApi";
import { AuthGate } from "./components/AuthGate";
import { ChangePasswordGate } from "./components/ChangePasswordGate";
import { DatabaseSetupGate } from "./components/DatabaseSetupGate";
import { CashierPage } from "./components/CashierPage";
import { OrdersPage } from "./components/OrdersPage";
import { ReportsPage } from "./components/ReportsPage";
import { PrinterSettingsPage } from "./components/PrinterSettingsPage";
import { InventoryPage } from "./components/InventoryPage";
import { CatalogAdminPage } from "./components/CatalogAdminPage";
import { DeliveryPage } from "./components/DeliveryPage";
import { DiningPage } from "./components/DiningPage";
import { StaffPage } from "./components/StaffPage";
import { StoreSettingsPage } from "./components/StoreSettingsPage";
import { PurchasesPage, ExpensesPage, CashPage } from "./components/OperationsPages";
import "./styles.css";

type RuntimeMode = "CHECKING" | "DATABASE" | "OFFLINE" | "AUTH" | "ERROR";
type PageId =
  | "cashier" | "orders" | "cash" | "catalog" | "dining" | "delivery"
  | "purchases" | "expenses" | "inventory" | "reports" | "printers"
  | "staff" | "settings" | "license";

type NavItem = {
  id: PageId;
  label: string;
  icon: string;
  group: string;
};

const navigation: NavItem[] = [
  { id: "cashier", label: "الكاشير", icon: "＋", group: "المبيعات" },
  { id: "orders", label: "الطلبات", icon: "▤", group: "المبيعات" },
  { id: "cash", label: "الصندوق والورديات", icon: "◫", group: "المبيعات" },
  { id: "catalog", label: "المنتجات والتصنيفات", icon: "▦", group: "التشغيل" },
  { id: "dining", label: "الطاولات", icon: "▣", group: "التشغيل" },
  { id: "delivery", label: "التوصيل", icon: "↗", group: "التشغيل" },
  { id: "purchases", label: "المشتريات والموردون", icon: "⇩", group: "التشغيل" },
  { id: "expenses", label: "المصروفات", icon: "−", group: "التشغيل" },
  { id: "inventory", label: "المخزون", icon: "▥", group: "التشغيل" },
  { id: "reports", label: "التقارير", icon: "▧", group: "الإدارة" },
  { id: "printers", label: "الطابعات", icon: "▤", group: "الإدارة" },
  { id: "staff", label: "الموظفون", icon: "♙", group: "الإدارة" },
  { id: "settings", label: "إعدادات المنشأة", icon: "⚙", group: "الإدارة" },
  { id: "license", label: "الترخيص", icon: "◇", group: "الإدارة" },
];

const titles: Record<PageId, string> = {
  cashier: "نقطة البيع",
  orders: "إدارة الطلبات",
  cash: "الصندوق والورديات",
  catalog: "المنتجات والتصنيفات",
  dining: "إدارة الطاولات",
  delivery: "إدارة التوصيل",
  purchases: "المشتريات والموردون",
  expenses: "المصروفات",
  inventory: "المخزون",
  reports: "تقارير المبيعات",
  printers: "إعدادات الطباعة",
  staff: "حسابات الموظفين",
  settings: "إعدادات المنشأة",
  license: "حالة الترخيص",
};

function allowedPages(role: AuthSession["role"]): Set<PageId> {
  if (role === "OWNER") return new Set(navigation.map((item) => item.id));
  if (role === "MANAGER") {
    return new Set<PageId>([
      "cashier", "orders", "cash", "catalog", "dining", "delivery",
      "purchases", "expenses", "inventory", "reports", "printers", "staff",
    ]);
  }
  return new Set<PageId>(["cashier", "orders", "cash"]);
}

function roleName(role: AuthSession["role"]) {
  return role === "OWNER" ? "مالك المنشأة" : role === "MANAGER" ? "مدير" : "كاشير";
}

function errorText(reason: unknown) {
  return reason instanceof Error ? reason.message : String(reason);
}

function LicensePage({ enabled, onValid }: { enabled: boolean; onValid?: () => void }) {
  const [license, setLicense] = useState<LicenseStatus | null>(null);
  const [envelopeJson, setEnvelopeJson] = useState("");
  const [fileName, setFileName] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [installing, setInstalling] = useState(false);

  const refresh = async () => {
    setBusy(true);
    setError("");
    try {
      const current = await posApi.licenseStatus();
      setLicense(current);
      if (current.enforcementRequired && current.state === "VALID") onValid?.();
    } catch (reason) {
      setError(errorText(reason));
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (enabled) void refresh();
  }, [enabled]);

  const selectLicenseFile = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    if (!file) return;
    setError("");
    if (file.size < 1 || file.size > 65_536) {
      setError("حجم ملف الترخيص يجب ألا يتجاوز 64 كيلوبايت.");
      event.target.value = "";
      return;
    }
    try {
      setEnvelopeJson(await file.text());
      setFileName(file.name);
    } catch {
      setError("تعذر قراءة ملف الترخيص المحدد.");
      event.target.value = "";
    }
  };

  const install = async () => {
    if (!envelopeJson.trim()) {
      setError("اختر ملف الترخيص الموقّع أولاً.");
      return;
    }
    setInstalling(true);
    setError("");
    try {
      const installed = await posApi.installLicense(envelopeJson);
      setLicense(installed);
      if (installed.state !== "VALID") {
        setError("لم يصبح الترخيص صالحاً بعد التثبيت. تحقق من الملف وتواصل مع مزوّد الترخيص.");
        return;
      }
      setEnvelopeJson("");
      setFileName("");
      onValid?.();
    } catch (reason) {
      setError("لم يُستبدل الترخيص الحالي: " + errorText(reason));
    } finally {
      setInstalling(false);
    }
  };

  const stateName = license?.state === "VALID"
    ? "صالح" : license?.state === "EXPIRED" ? "منتهٍ"
      : license?.state === "INVALID" ? "غير صالح" : "غير مفعّل";

  return (
    <section className="page-panel operations-panel">
      <div className="panel-heading">
        <div><span className="workspace-kicker">LICENSE STATUS</span><h2>الترخيص التجاري</h2></div>
        <button className="secondary-action" type="button" onClick={() => void refresh()} disabled={!enabled || busy || installing}>تحديث الحالة</button>
      </div>
      {error && <div className="inline-notice error" role="alert">{error}</div>}
      {license && (
        <div className="license-status-card">
          <span className={"state-chip " + (license.state === "VALID" ? "" : "warning")}>{stateName}</span>
          <h3>{license.customerName || "لم يربط الترخيص بعميل"}</h3>
          <p>{license.message}</p>
          <dl>
            <div><dt>رقم الترخيص</dt><dd>{license.licenseId || "—"}</dd></div>
            <div><dt>الخطة</dt><dd>{license.plan || "—"}</dd></div>
            <div><dt>تاريخ الانتهاء</dt><dd>{license.expiresAt ? new Date(license.expiresAt).toLocaleString("ar-PS") : "—"}</dd></div>
            <div><dt>الميزات</dt><dd>{license.features.length ? license.features.join("، ") : "—"}</dd></div>
            <div><dt>فرض التفعيل التجاري</dt><dd>{license.enforcementRequired ? "مفعّل" : "غير مفعّل في هذا البناء"}</dd></div>
          </dl>
        </div>
      )}
      <form className="operation-form-card license-install-form" onSubmit={(event) => { event.preventDefault(); void install(); }}>
        <h3>تثبيت أو تجديد ملف الترخيص</h3>
        <p className="form-hint">اختر ملف JSON الصادر من مزوّد Restaurant POS. يتحقق الخادم من توقيع Ed25519 وتاريخ الصلاحية قبل استبدال الملف الحالي.</p>
        <label>ملف الترخيص الموقّع
          <input type="file" accept=".json,application/json" onChange={(event) => void selectLicenseFile(event)} disabled={!enabled || busy || installing} />
        </label>
        {fileName && <p className="form-hint">الملف المحدد: {fileName}</p>}
        <button className="primary-action" type="submit" disabled={!enabled || busy || installing || !envelopeJson.trim()}>
          {installing ? "جارٍ التحقق والتثبيت…" : "التحقق من الترخيص وتثبيته"}
        </button>
      </form>
      <div className="report-note">
        لا يخرج مفتاح التوقيع الخاص من بيئة مزوّد الترخيص. يظل إصدار الفواتير والتجديد المالي وفترة السماح ونقل الترخيص بين الأجهزة ومقاومة التلاعب بساعة النظام وإلغاء التراخيص عن بُعد خارج هذه المرحلة.
      </div>
    </section>
  );
}

export default function App() {
  const [runtime, setRuntime] = useState<RuntimeMode>("CHECKING");
  const [database, setDatabase] = useState<DatabaseConfigStatus | null>(null);
  const [api, setApi] = useState<ApiStatus>({ available: false, message: "جارٍ فحص الخدمة المحلية…" });
  const [startupError, setStartupError] = useState("");
  const [session, setSession] = useState<AuthSession | null>(null);
  const [page, setPage] = useState<PageId>("cashier");
  const [storeSettings, setStoreSettings] = useState<StoreSettings | null>(null);
  const [settingsLoading, setSettingsLoading] = useState(false);
  const [settingsError, setSettingsError] = useState("");
  const [licenseBlocked, setLicenseBlocked] = useState(false);
  const [licenseRevision, setLicenseRevision] = useState(0);
  const [toast, setToast] = useState("");

  const inspectRuntime = async () => {
    setRuntime("CHECKING");
    setStartupError("");
    try {
      const config = await databaseConfigStatus();
      setDatabase(config);
      if (!config.configured) {
        setRuntime("DATABASE");
        return;
      }
      const status = await apiStatus();
      setApi(status);
      setRuntime(status.available ? "AUTH" : "OFFLINE");
    } catch (reason) {
      setStartupError(errorText(reason));
      setRuntime("ERROR");
    }
  };

  useEffect(() => {
    void inspectRuntime();
  }, []);

  useEffect(() => {
    const onUnauthorized = () => {
      setSessionToken(null);
      setSession(null);
      setPage("cashier");
      setToast("انتهت الجلسة أو لم تعد صالحة. سجّل الدخول مرة أخرى.");
    };
    const onLicenseRequired = () => {
      setLicenseBlocked(true);
      setStoreSettings(null);
      setSettingsError("");
      setSettingsLoading(false);
    };
    window.addEventListener("pos:unauthorized", onUnauthorized);
    window.addEventListener("pos:license-required", onLicenseRequired);
    return () => {
      window.removeEventListener("pos:unauthorized", onUnauthorized);
      window.removeEventListener("pos:license-required", onLicenseRequired);
    };
  }, []);

  const refreshStoreSettings = async () => {
    setSettingsLoading(true);
    setSettingsError("");
    try {
      const settings = await posApi.storeSettings();
      setStoreSettings(settings);
    } catch (reason) {
      setSettingsError(errorText(reason));
    } finally {
      setSettingsLoading(false);
    }
  };

  useEffect(() => {
    let active = true;
    if (!session || session.mustChangePassword) {
      setStoreSettings(null);
      setLicenseBlocked(false);
      setSettingsLoading(false);
      return () => { active = false; };
    }
    setSettingsLoading(true);
    setSettingsError("");
    (async () => {
      try {
        const license = await posApi.licenseStatus();
        if (!active) return;
        const blocked = license.enforcementRequired && license.state !== "VALID";
        setLicenseBlocked(blocked);
        if (blocked) {
          setStoreSettings(null);
          return;
        }
        const settings = await posApi.storeSettings();
        if (active) setStoreSettings(settings);
      } catch (reason) {
        if (active) setSettingsError(errorText(reason));
      } finally {
        if (active) setSettingsLoading(false);
      }
    })();
    return () => { active = false; };
  }, [session?.userId, session?.mustChangePassword, licenseRevision]);

  const logout = async () => {
    try {
      await authApi.logout();
    } catch {
      // Local session state must still be cleared if the API is temporarily unavailable.
    }
    setSessionToken(null);
    setSession(null);
    setStoreSettings(null);
    setPage("cashier");
  };

  if (runtime === "CHECKING") {
    return <main className="system-gate" dir="rtl"><section><span className="workspace-kicker">LOCAL POS SERVICE</span><h1>جارٍ تشغيل النظام المحلي</h1><p>يتم فحص اتصال قاعدة البيانات وخدمة المبيعات.</p></section></main>;
  }

  if (runtime === "DATABASE") {
    return (
      <DatabaseSetupGate
        current={database}
        api={api}
        onConfigured={() => { void inspectRuntime(); }}
      />
    );
  }

  if (runtime === "OFFLINE") {
    return (
      <main className="system-gate" dir="rtl">
        <section>
          <span className="workspace-kicker">LOCAL SERVICE UNAVAILABLE</span>
          <h1>الخدمة المحلية غير متاحة</h1>
          <p>{api.message || "تعذر الاتصال بخدمة نقاط البيع. تحقق من تشغيل PostgreSQL والخدمة المحلية."}</p>
          <div className="system-gate-actions">
            <button className="primary-action compact" type="button" onClick={() => void inspectRuntime()}>إعادة المحاولة</button>
            <button className="secondary-action" type="button" onClick={() => setRuntime("DATABASE")}>مراجعة اتصال قاعدة البيانات</button>
          </div>
        </section>
      </main>
    );
  }

  if (runtime === "ERROR") {
    return (
      <main className="system-gate" dir="rtl">
        <section>
          <span className="workspace-kicker">STARTUP CHECK FAILED</span>
          <h1>تعذر فحص بيئة التشغيل</h1>
          <p>{startupError}</p>
          <button className="primary-action compact" type="button" onClick={() => void inspectRuntime()}>إعادة الفحص</button>
        </section>
      </main>
    );
  }

  if (!session) {
    return <AuthGate enabled={runtime === "AUTH"} onAuthenticated={setSession} />;
  }

  if (session.mustChangePassword) {
    return <ChangePasswordGate session={session} onChanged={setSession} />;
  }

  if (licenseBlocked) {
    if (session.role !== "OWNER") {
      return (
        <main className="system-gate" dir="rtl">
          <section>
            <span className="workspace-kicker">COMMERCIAL LICENSE REQUIRED</span>
            <h1>الترخيص التجاري يحتاج إلى تجديد</h1>
            <p>أوقف النظام العمليات لأن الترخيص غير صالح أو منتهٍ. اطلب من مالك المنشأة تثبيت ملف الترخيص الجديد قبل متابعة البيع.</p>
            <button className="secondary-action" type="button" onClick={() => void logout()}>تسجيل الخروج</button>
          </section>
        </main>
      );
    }
    return (
      <main className="system-gate license-renewal-gate" dir="rtl">
        <LicensePage
          enabled
          onValid={() => {
            setSettingsLoading(true);
            setSettingsError("");
            setLicenseBlocked(false);
            setLicenseRevision((value) => value + 1);
            setPage("cashier");
          }}
        />
      </main>
    );
  }

  const visiblePages = allowedPages(session.role);
  const activePage = visiblePages.has(page) ? page : "cashier";
  const canManage = session.role !== "CASHIER";
  const enabled = Boolean(storeSettings) && !settingsLoading;
  const currentItems = navigation.filter((item) => visiblePages.has(item.id));
  const groupedItems = currentItems.reduce<Record<string, NavItem[]>>((groups, item) => {
    (groups[item.group] ||= []).push(item);
    return groups;
  }, {});

  const renderPage = () => {
    if (settingsLoading) return <section className="page-panel loading-panel">جارٍ تحميل إعدادات المنشأة…</section>;
    if (settingsError || !storeSettings) {
      return (
        <section className="page-panel operations-panel">
          <div className="inline-notice error">تعذر تحميل إعدادات المنشأة. تم إيقاف شاشة البيع حتى لا تُنشأ معاملات بعملة أو ضريبة غير مؤكدة. {settingsError}</div>
          <button className="secondary-action" type="button" onClick={() => void refreshStoreSettings()}>إعادة تحميل الإعدادات</button>
        </section>
      );
    }
    switch (activePage) {
      case "cashier":
        return <CashierPage enabled={enabled} currency={storeSettings.currency} taxRatePercent={storeSettings.taxRatePercent} onOrderCreated={(order) => setToast("تم حفظ الطلب #" + order.orderNumber)} />;
      case "orders":
        return <OrdersPage enabled={enabled} canManage={canManage} actorName={session.displayName} />;
      case "cash":
        return <CashPage enabled={enabled} currency={storeSettings.currency} canManage={canManage} onChanged={() => void refreshStoreSettings()} />;
      case "catalog":
        return <CatalogAdminPage enabled={enabled} currency={storeSettings.currency} onChanged={() => void refreshStoreSettings()} />;
      case "dining":
        return <DiningPage enabled={enabled} canManage={canManage} />;
      case "delivery":
        return <DeliveryPage enabled={enabled} />;
      case "purchases":
        return <PurchasesPage enabled={enabled} currency={storeSettings.currency} onChanged={() => void refreshStoreSettings()} />;
      case "expenses":
        return <ExpensesPage enabled={enabled} currency={storeSettings.currency} onChanged={() => void refreshStoreSettings()} />;
      case "inventory":
        return <InventoryPage enabled={enabled} />;
      case "reports":
        return <ReportsPage enabled={enabled} currency={storeSettings.currency} />;
      case "printers":
        return <PrinterSettingsPage enabled={enabled} />;
      case "staff":
        return <StaffPage enabled={enabled} />;
      case "settings":
        return <StoreSettingsPage enabled={enabled} settings={storeSettings} onSaved={setStoreSettings} />;
      case "license":
        return <LicensePage enabled={enabled} onValid={() => { setSettingsLoading(true); setSettingsError(""); setLicenseBlocked(false); setLicenseRevision((value) => value + 1); }} />;
      default:
        return <CashierPage enabled={enabled} currency={storeSettings.currency} taxRatePercent={storeSettings.taxRatePercent} />;
    }
  };

  return (
    <div className="pos-app" dir="rtl">
      <aside className="sidebar">
        <div className="sidebar-brand">
          <span className="brand-emblem">R</span>
          <span><strong>RESTAURANT</strong><b>POS</b><small>إدارة المطعم المحلية</small></span>
        </div>
        {Object.entries(groupedItems).map(([group, items]) => (
          <div key={group}>
            <p className="sidebar-section-label">{group}</p>
            <nav className="side-nav" aria-label={group}>
              {items.map((item) => (
                <button
                  key={item.id}
                  type="button"
                  className={activePage === item.id ? "active" : ""}
                  onClick={() => { setPage(item.id); setToast(""); }}
                  aria-current={activePage === item.id ? "page" : undefined}
                >
                  <span className="nav-icon" aria-hidden="true">{item.icon}</span>
                  <span>{item.label}</span>
                </button>
              ))}
            </nav>
          </div>
        ))}
        <div className="sidebar-bottom">
          <div className="connection-card">
            <span className={"connection-dot " + (api.available ? "online" : "")} />
            <div><strong>LOCAL DATABASE</strong><small>{database?.database || api.message}</small></div>
          </div>
          <div className="operator-card">
            <span className="operator-avatar">{session.displayName.slice(0, 1)}</span>
            <span><strong>{session.displayName}</strong><small>{roleName(session.role)}</small></span>
          </div>
        </div>
      </aside>

      <main className="workspace">
        <header className="workspace-topbar">
          <div><span className="workspace-kicker">RESTAURANT OPERATIONS</span><h1>{titles[activePage]}</h1></div>
          <div className="topbar-actions">
            <span className="status-indicator connected"><i /> LOCAL ONLINE</span>
            <span className="signed-in-user">{session.displayName}</span>
            <button className="secondary-action logout-button" type="button" onClick={() => void logout()}>تسجيل الخروج</button>
          </div>
        </header>
        {settingsError && <div className="offline-banner"><span className="offline-symbol">!</span><div><strong>تعذر تحميل إعدادات المنشأة</strong><p>{settingsError}</p></div></div>}
        {renderPage()}
        {toast && <div className="toast" role="status"><span>{toast}</span><button type="button" onClick={() => setToast("")} aria-label="إغلاق التنبيه">×</button></div>}
        <footer className="workspace-footer">Local-first POS · {storeSettings?.businessName || "Restaurant"} · {storeSettings?.currency || ""}</footer>
      </main>
    </div>
  );
}
