import { useEffect, useState } from "react";
import {
  apiStatus,
  authApi,
  posApi,
  databaseConfigStatus,
  setSessionToken,
  type ApiStatus,
  type AuthSession,
  type DatabaseConfigStatus,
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
  return new Set<PageId>(["cashier", "orders", "cash", "printers"]);
}

function roleName(role: AuthSession["role"]) {
  return role === "OWNER" ? "مالك المنشأة" : role === "MANAGER" ? "مدير" : "كاشير";
}

function errorText(reason: unknown) {
  return reason instanceof Error ? reason.message : String(reason);
}

function LicensePage({ enabled }: { enabled: boolean }) {
  const [license, setLicense] = useState<{
    state: "UNCONFIGURED" | "VALID" | "EXPIRED" | "INVALID";
    licenseId: string | null;
    customerName: string | null;
    plan: string | null;
    expiresAt: string | null;
    features: string[];
    message: string;
  } | null>(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  const refresh = async () => {
    setBusy(true);
    setError("");
    try {
      setLicense(await posApi.licenseStatus());
    } catch (reason) {
      setError(errorText(reason));
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (enabled) void refresh();
  }, [enabled]);

  const stateName = license?.state === "VALID"
    ? "صالح" : license?.state === "EXPIRED" ? "منتهٍ"
      : license?.state === "INVALID" ? "غير صالح" : "غير مفعّل";

  return (
    <section className="page-panel operations-panel">
      <div className="panel-heading">
        <div><span className="workspace-kicker">LICENSE STATUS</span><h2>الترخيص التجاري</h2></div>
        <button className="secondary-action" type="button" onClick={() => void refresh()} disabled={!enabled || busy}>تحديث الحالة</button>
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
          </dl>
        </div>
      )}
      <div className="report-note">
        هذه الشاشة تعرض نتيجة التحقق فقط. إصدار الترخيص والتجديد وعدد الأجهزة والنقل وفترة السماح والتحقق من ساعة النظام وتوقيع التحديثات ليست دورة تجارية مكتملة بعد؛ لا تستخدم حالة التحقق الحالية كاشتراك تجاري جاهز.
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
    window.addEventListener("pos:unauthorized", onUnauthorized);
    return () => window.removeEventListener("pos:unauthorized", onUnauthorized);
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
      return () => { active = false; };
    }
    setSettingsLoading(true);
    setSettingsError("");
    (async () => {
      try {
        const settings = await posApi.storeSettings();
        if (active) setStoreSettings(settings);
      } catch (reason) {
        if (active) setSettingsError(errorText(reason));
      } finally {
        if (active) setSettingsLoading(false);
      }
    })();
    return () => { active = false; };
  }, [session?.userId, session?.mustChangePassword]);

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
        return <LicensePage enabled={enabled} />;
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
