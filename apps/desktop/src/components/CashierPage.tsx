import { useEffect, useMemo, useState } from "react";
import {
  posApi,
  type Category,
  type CashShift,
  type CreateOrderRequest,
  type OrderView,
  type PaymentMethod,
  type PaymentLine,
  type Product,
  type DiningTable,
  type PrintJobView,
  type LocalPrinter,
} from "../lib/posApi";

type Props = {
  enabled: boolean;
  currency: string;
  taxRatePercent: number;
  onOrderCreated?: (order: OrderView) => void;
};

type CartLine = {
  product: Product;
  quantity: number;
  salePrice: string;
};

type PendingOrder = {
  key: string;
  request: CreateOrderRequest;
};

type PaymentDraft = {
  id: string;
  method: PaymentMethod;
  amount: string;
  senderPhone: string;
};

function money(value: number, currency: string) {
  try {
    return new Intl.NumberFormat("ar-PS", {
      style: "currency",
      currency: currency || "ILS",
      maximumFractionDigits: 2,
    }).format(value || 0);
  } catch {
    return (value || 0).toFixed(2) + " " + (currency || "");
  }
}

function roundMoney(value: number) {
  return Math.round((value + Number.EPSILON) * 100) / 100;
}

function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : String(error);
}

function priceFor(line: CartLine) {
  return line.product.pricingMode === "FIXED"
    ? Number(line.product.price ?? 0)
    : Number(line.salePrice);
}

export function CashierPage({ enabled, currency, taxRatePercent, onOrderCreated }: Props) {
  const [categories, setCategories] = useState<Category[]>([]);
  const [products, setProducts] = useState<Product[]>([]);
  const [tables, setTables] = useState<DiningTable[]>([]);
  const [cart, setCart] = useState<CartLine[]>([]);
  const [selectedCategory, setSelectedCategory] = useState("all");
  const [search, setSearch] = useState("");
  const [customerName, setCustomerName] = useState("");
  const [orderType, setOrderType] = useState<"DINE_IN" | "TAKEAWAY" | "DELIVERY">("TAKEAWAY");
  const [deliveryAddress, setDeliveryAddress] = useState("");
  const [deliveryPhone, setDeliveryPhone] = useState("");
  const [tableId, setTableId] = useState("");
  const [payments, setPayments] = useState<PaymentDraft[]>([
    { id: "payment-1", method: "CASH", amount: "", senderPhone: "" },
  ]);
  const [shift, setShift] = useState<CashShift | null>(null);
  const [openingCash, setOpeningCash] = useState("0");
  const [printers, setPrinters] = useState<LocalPrinter[]>([]);
  const [printerName, setPrinterName] = useState("");
  const [kitchenPrinterName, setKitchenPrinterName] = useState("");
  const [paperWidth, setPaperWidth] = useState<58 | 80>(80);
  const [kitchenPaperWidth, setKitchenPaperWidth] = useState<58 | 80>(80);
  const [lastOrder, setLastOrder] = useState<OrderView | null>(null);
  const [pendingOrder, setPendingOrder] = useState<PendingOrder | null>(null);
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<{ kind: "success" | "error" | "warning"; message: string } | null>(null);

  const refresh = async () => {
    setLoading(true);
    try {
      const [categoryRows, productRows, activeShift, tableRows] = await Promise.all([
        posApi.categories(),
        posApi.products(),
        posApi.activeCashShift(),
        posApi.diningTables(),
      ]);
      setCategories(categoryRows.filter((row) => row.active));
      setProducts(productRows.filter((row) => row.active));
      setShift(activeShift);
      setTables(tableRows.filter((row) => row.status === "AVAILABLE"));
      setSelectedCategory((current) =>
        current !== "all" && !categoryRows.some((row) => row.id === current && row.active)
          ? "all"
          : current,
      );
    } catch (error) {
      setNotice({ kind: "error", message: errorMessage(error) });
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (enabled) void refresh();
  }, [enabled]);

  useEffect(() => {
    if (!enabled) return;
    let active = true;
    Promise.all([posApi.printers(), posApi.printerSettings()])
      .then(([rows, saved]) => {
        if (!active) return;
        setPrinters(rows);
        const defaultRow = rows.find((row) => row.defaultPrinter) || rows[0];
        setPrinterName(saved.customerReceipt?.printerName || defaultRow?.name || "");
        setPaperWidth(saved.customerReceipt?.paperWidthMm === 58 ? 58 : 80);
        setKitchenPrinterName(saved.kitchenTicket?.printerName || defaultRow?.name || "");
        setKitchenPaperWidth(saved.kitchenTicket?.paperWidthMm === 58 ? 58 : 80);
      })
      .catch(() => {
        if (active) setPrinters([]);
      });
    return () => { active = false; };
  }, [enabled]);

  const visibleProducts = useMemo(() => {
    const normalized = search.trim().toLocaleLowerCase();
    return products.filter((product) => {
      const categoryMatches = selectedCategory === "all" || product.categoryId === selectedCategory;
      const searchMatches = !normalized
        || product.name.toLocaleLowerCase().includes(normalized)
        || String(product.productNumber).includes(normalized);
      return categoryMatches && searchMatches;
    });
  }, [products, selectedCategory, search]);

  const subtotal = useMemo(
    () => roundMoney(cart.reduce((sum, line) => sum + priceFor(line) * line.quantity, 0)),
    [cart],
  );
  const tax = roundMoney(subtotal * Math.max(0, taxRatePercent) / 100);
  const total = roundMoney(subtotal + tax);
  const paymentTotal = roundMoney(payments.reduce((sum, line) => {
    const amount = Number(line.amount);
    return sum + (Number.isFinite(amount) && amount > 0 ? amount : 0);
  }, 0));
  const remaining = roundMoney(Math.max(0, total - paymentTotal));
  const hasCashPayment = payments.some((line) =>
    line.method === "CASH" && Number(line.amount) > 0,
  );
  const cartValid = cart.length > 0 && cart.every((line) => {
    if (!Number.isFinite(line.quantity) || line.quantity <= 0) return false;
    if (line.product.pricingMode === "FIXED") {
      return Number.isFinite(Number(line.product.price)) && Number(line.product.price) > 0;
    }
    return /^\d+(\.\d{1,2})?$/.test(line.salePrice.trim())
      && Number(line.salePrice) > 0;
  });
  const paymentsValid = payments.every((line) => {
    if (!line.amount.trim()) return true;
    return /^\d+(\.\d{1,2})?$/.test(line.amount.trim()) && Number(line.amount) > 0
      && (line.method !== "WALLET" || line.senderPhone.trim().length <= 24);
  });
  const canSubmit = enabled && !busy && !pendingOrder && cartValid
    && customerName.trim().length > 0 && customerName.trim().length <= 80
    && paymentsValid && paymentTotal <= total
    && (!hasCashPayment || Boolean(shift))
    && (orderType !== "DELIVERY" || (
      deliveryAddress.trim().length > 0 && deliveryAddress.trim().length <= 240
      && deliveryPhone.trim().length > 0 && deliveryPhone.trim().length <= 32
    ));

  const addProduct = (product: Product) => {
    if (pendingOrder) return;
    setLastOrder(null);
    setCart((current) => {
      const existing = current.find((line) => line.product.id === product.id);
      if (existing) {
        return current.map((line) => line.product.id === product.id
          ? { ...line, quantity: roundMoney(line.quantity + 1) }
          : line);
      }
      return [...current, { product, quantity: 1, salePrice: "" }];
    });
  };

  const updateQuantity = (productId: string, change: number) => {
    if (pendingOrder) return;
    setCart((current) => current
      .map((line) => line.product.id === productId
        ? { ...line, quantity: roundMoney(line.quantity + change) }
        : line)
      .filter((line) => line.quantity > 0));
  };

  const updateSalePrice = (productId: string, value: string) => {
    if (pendingOrder) return;
    setCart((current) => current.map((line) =>
      line.product.id === productId ? { ...line, salePrice: value } : line,
    ));
  };

  const addPayment = () => {
    if (pendingOrder) return;
    setPayments((current) => [...current, {
      id: "payment-" + (current.length + 1) + "-" + Date.now(),
      method: "WALLET",
      amount: "",
      senderPhone: "",
    }]);
  };

  const updatePayment = (id: string, patch: Partial<PaymentDraft>) => {
    if (pendingOrder) return;
    setPayments((current) => current.map((line) => line.id === id ? { ...line, ...patch } : line));
  };

  const fillRemaining = (id: string) => {
    setPayments((current) => current.map((line) =>
      line.id === id ? { ...line, amount: remaining.toFixed(2) } : line,
    ));
  };

  const openShift = async () => {
    const value = Number(openingCash);
    if (!Number.isFinite(value) || value < 0 || !/^\d+(\.\d{1,2})?$/.test(openingCash.trim())) {
      setNotice({ kind: "error", message: "أدخل رصيدًا افتتاحيًا صحيحًا." });
      return;
    }
    setBusy(true);
    try {
      const opened = await posApi.openCashShift(value);
      setShift(opened);
      setNotice({ kind: "success", message: "تم فتح وردية الصندوق. يمكنك إتمام البيع النقدي." });
    } catch (error) {
      setNotice({ kind: "error", message: errorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  const buildRequest = (): CreateOrderRequest => {
    const paymentRows: PaymentLine[] = payments
      .filter((line) => Number(line.amount) > 0)
      .map((line) => ({
        method: line.method,
        amount: roundMoney(Number(line.amount)),
        ...(line.method === "WALLET" && line.senderPhone.trim()
          ? { senderPhone: line.senderPhone.trim() }
          : {}),
      }));
    return {
      customerName: customerName.trim(),
      orderType,
      lines: cart.map((line) => ({
        productId: line.product.id,
        quantity: line.quantity,
        ...(line.product.pricingMode === "ASK_AT_SALE"
          ? { unitPrice: roundMoney(Number(line.salePrice)) }
          : {}),
      })),
      discountAmount: 0,
      // Tax is server-authoritative; the UI preview must not submit a client-calculated amount.
      taxAmount: 0,
      currency,
      payments: paymentRows,
    };
  };

  const saveOrder = async () => {
    if (pendingOrder) {
      await submitPendingOrder(pendingOrder);
      return;
    }
    if (!canSubmit) {
      setNotice({ kind: "error", message: "تحقق من بيانات العميل والمنتجات والأسعار والمدفوعات والوردية." });
      return;
    }
    const command = { key: crypto.randomUUID(), request: buildRequest() };
    setPendingOrder(command);
    await submitPendingOrder(command);
  };

  const submitPendingOrder = async (command: PendingOrder) => {
    setBusy(true);
    setNotice(null);
    try {
      const created = await posApi.createOrder(command.request, command.key);
      setPendingOrder(null);
      setLastOrder(created);
      setCart([]);
      setPayments([{ id: "payment-1", method: "CASH", amount: "", senderPhone: "" }]);
      setCustomerName("");
      setDeliveryAddress("");
      setDeliveryPhone("");
      setTableId("");
      let followUpMessage = "";
      if (created.orderType === "DELIVERY") {
        try {
          await posApi.assignDeliveryRider(created.id, {
            riderId: null,
            address: deliveryAddress.trim(),
            phone: deliveryPhone.trim(),
          });
        } catch (error) {
          followUpMessage = " تم حفظ الطلب، لكن تعذر حفظ بيانات التوصيل: " + errorMessage(error)
            + ". أكملها من صفحة التوصيل دون إعادة إنشاء الطلب.";
        }
      } else if (created.orderType === "DINE_IN" && tableId) {
        try {
          await posApi.assignOrderToTable(tableId, created.id);
        } catch (error) {
          followUpMessage = " تم حفظ الطلب، لكن تعذر إسناده للطاولة: " + errorMessage(error)
            + ". أكمل الإسناد من صفحة الطاولات دون إعادة إنشاء الطلب.";
        }
      }
      setNotice({
        kind: followUpMessage ? "warning" : "success",
        message: "تم حفظ الطلب رقم #" + created.orderNumber
          + " في قاعدة البيانات. لم تتم الطباعة بعد." + followUpMessage,
      });
      onOrderCreated?.(created);
      await refresh();
    } catch (error) {
      setNotice({
        kind: "error",
        message: "نتيجة الحفظ قد تكون غير مؤكدة. لا تنشئ طلبًا جديدًا ولا تعدّل السلة؛ أعد المحاولة بنفس المفتاح الآمن. التفاصيل: "
          + errorMessage(error),
      });
    } finally {
      setBusy(false);
    }
  };

  const printInitialReceipt = async () => {
    if (!lastOrder || !printerName) {
      setNotice({ kind: "error", message: "اختر طابعة فاتورة العميل أولاً." });
      return;
    }
    setBusy(true);
    try {
      const jobs = await posApi.printJobs(100);
      const job: PrintJobView | undefined = jobs.find((item) =>
        item.orderId === lastOrder.id
        && item.documentType === "CUSTOMER_ORDER"
        && !item.reprint
        && (item.status === "QUEUED" || item.status === "FAILED"),
      );
      if (!job) {
        setNotice({
          kind: "warning",
          message: "لا توجد مهمة فاتورة العميل الأصلية قابلة للإرسال. استخدم إعادة الطباعة الصريحة من صفحة الطلبات.",
        });
        return;
      }
      const dispatched = await posApi.dispatchPrintJob(job.id, printerName, paperWidth);
      setNotice({
        kind: dispatched.status === "DISPATCHED" ? "success" : "error",
        message: dispatched.status === "DISPATCHED"
          ? "قبل نظام تشغيل الطابعة مهمة فاتورة العميل. تحقق من خروج الورقة فعليًا؛ قبول المهمة لا يثبت الطباعة المادية."
          : "تعذر إرسال فاتورة العميل إلى الطابعة: " + (dispatched.lastError || dispatched.status),
      });
    } catch (error) {
      setNotice({ kind: "error", message: "تم حفظ الطلب، لكن تعذر إرسال فاتورة العميل: " + errorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  const printKitchenTicket = async () => {
    if (!lastOrder || !kitchenPrinterName) {
      setNotice({ kind: "error", message: "اختر طابعة تذكرة المطبخ أولاً." });
      return;
    }
    setBusy(true);
    try {
      const jobs = await posApi.printJobs(100);
      const job: PrintJobView | undefined = jobs.find((item) =>
        item.orderId === lastOrder.id
        && item.documentType === "KITCHEN_TICKET"
        && !item.reprint
        && (item.status === "QUEUED" || item.status === "FAILED"),
      );
      if (!job) {
        setNotice({
          kind: "warning",
          message: "لا توجد تذكرة مطبخ أصلية قابلة للإرسال. قد يكون الطلب أُلغي قبل الطباعة أو أُرسلت التذكرة سابقاً.",
        });
        return;
      }
      const dispatched = await posApi.dispatchPrintJob(job.id, kitchenPrinterName, kitchenPaperWidth);
      setNotice({
        kind: dispatched.status === "DISPATCHED" ? "success" : "error",
        message: dispatched.status === "DISPATCHED"
          ? "قبل نظام تشغيل الطابعة تذكرة المطبخ. بدأ فريق المطبخ من نسخة الطلب الداخلية؛ قبول المهمة لا يثبت خروج الورقة."
          : "تعذر إرسال تذكرة المطبخ: " + (dispatched.lastError || dispatched.status),
      });
    } catch (error) {
      setNotice({ kind: "error", message: "الطلب محفوظ، لكن تعذر إرسال تذكرة المطبخ: " + errorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  const discardPending = () => {
    setNotice({
      kind: "warning",
      message: "لم يتم حذف الطلب من الخادم. استخدم إعادة المحاولة بالمفتاح نفسه لحسم النتيجة قبل بدء عملية جديدة.",
    });
  };

  return (
    <div className="cashier-layout">
      <section className="catalog-panel">
        <div className="catalog-toolbar">
          <label className="search-field">
            <span aria-hidden="true">⌕</span>
            <input
              value={search}
              onChange={(event) => setSearch(event.target.value)}
              placeholder="ابحث باسم المنتج أو رقمه الداخلي…"
              aria-label="البحث في المنتجات"
              disabled={Boolean(pendingOrder)}
            />
          </label>
          <span className="catalog-count">{loading ? "جارٍ التحميل…" : visibleProducts.length + " منتج"}</span>
          <button className="secondary-action" type="button" onClick={() => void refresh()} disabled={!enabled || loading || busy}>تحديث</button>
        </div>
        <div className="category-strip" role="group" aria-label="تصنيفات المنتجات">
          <button type="button" className={selectedCategory === "all" ? "selected" : ""} onClick={() => setSelectedCategory("all")}>الكل</button>
          {categories.map((category) => (
            <button
              type="button"
              key={category.id}
              className={selectedCategory === category.id ? "selected" : ""}
              onClick={() => setSelectedCategory(category.id)}
            >
              {category.name}
            </button>
          ))}
        </div>
        <div className="product-grid">
          {visibleProducts.map((product) => (
            <button
              type="button"
              key={product.id}
              className="product-tile"
              onClick={() => addProduct(product)}
              disabled={!enabled || busy || Boolean(pendingOrder)}
            >
              <span className="product-tile-top">
                <span className="product-placeholder" aria-hidden="true">＋</span>
                <small>{product.pricingMode === "ASK_AT_SALE" ? "سعر عند البيع" : "منتج ثابت السعر"}</small>
              </span>
              <strong>{product.name}</strong>
              <span className="product-tile-bottom">
                <b>{product.pricingMode === "FIXED" ? money(Number(product.price || 0), currency) : "أدخل السعر"}</b>
                <i aria-hidden="true">+</i>
              </span>
            </button>
          ))}
          {!visibleProducts.length && (
            <div className="empty-catalog">
              {loading ? "جارٍ تحميل الكتالوج…" : "لا توجد منتجات مطابقة. أضف المنتجات من إدارة الكتالوج."}
            </div>
          )}
        </div>
      </section>

      <section className="checkout-panel">
        <div className="checkout-heading">
          <div><span className="workspace-kicker">NEW TRANSACTION</span><h2>سلة البيع</h2></div>
          <span className="cart-count">{cart.length}</span>
        </div>
        <div className="checkout-scroll">
          {!cart.length ? (
            <div className="cart-empty"><span>＋</span><strong>السلة فارغة</strong><small>اختر المنتجات من القائمة لإضافتها إلى الطلب.</small></div>
          ) : (
            <div className="cart-lines">
              {cart.map((line) => (
                <div className="cart-line" key={line.product.id}>
                  <div className="cart-line-main">
                    <strong>{line.product.name}</strong>
                    <small>{line.product.pricingMode === "FIXED"
                      ? money(Number(line.product.price || 0), currency) + " · " + line.product.unit
                      : "سعر البيع للوحدة (" + currency + ") · " + line.product.unit}</small>
                    {line.product.pricingMode === "ASK_AT_SALE" && (
                      <input
                        aria-label={"سعر الوحدة " + line.product.name}
                        className="sale-price-input"
                        inputMode="decimal"
                        placeholder="أدخل سعر الوحدة"
                        value={line.salePrice}
                        onChange={(event) => updateSalePrice(line.product.id, event.target.value)}
                        disabled={Boolean(pendingOrder)}
                      />
                    )}
                  </div>
                  <div className="quantity-control">
                    <button type="button" onClick={() => updateQuantity(line.product.id, -1)} disabled={Boolean(pendingOrder)} aria-label="تقليل الكمية">−</button>
                    <span>{line.quantity}</span>
                    <button type="button" onClick={() => updateQuantity(line.product.id, 1)} disabled={Boolean(pendingOrder)} aria-label="زيادة الكمية">+</button>
                  </div>
                  <strong className="line-total">{money(priceFor(line) * line.quantity, currency)}</strong>
                </div>
              ))}
            </div>
          )}

          <div className="checkout-fields">
            <label>اسم العميل
              <input value={customerName} onChange={(event) => setCustomerName(event.target.value)} maxLength={80} placeholder="اسم العميل أو الزبون" disabled={Boolean(pendingOrder)} />
            </label>
            <label>نوع الطلب
              <select value={orderType} onChange={(event) => setOrderType(event.target.value as typeof orderType)} disabled={Boolean(pendingOrder)}>
                <option value="TAKEAWAY">سفري</option>
                <option value="DINE_IN">داخل المطعم</option>
                <option value="DELIVERY">توصيل</option>
              </select>
            </label>
            {orderType === "DINE_IN" && (
              <label>الطاولة (اختياري)
                <select value={tableId} onChange={(event) => setTableId(event.target.value)} disabled={Boolean(pendingOrder)}>
                  <option value="">دون إسناد طاولة الآن</option>
                  {tables.map((table) => <option key={table.id} value={table.id}>{table.zoneName} · {table.label}</option>)}
                </select>
              </label>
            )}
            {orderType === "DELIVERY" && (
              <div className="delivery-checkout-fields">
                <label>عنوان التوصيل
                  <input value={deliveryAddress} onChange={(event) => setDeliveryAddress(event.target.value)} maxLength={240} placeholder="المنطقة والشارع والعلامة الدالة" disabled={Boolean(pendingOrder)} />
                </label>
                <label>هاتف العميل
                  <input value={deliveryPhone} onChange={(event) => setDeliveryPhone(event.target.value)} maxLength={32} inputMode="tel" placeholder="رقم التواصل للتوصيل" disabled={Boolean(pendingOrder)} />
                </label>
              </div>
            )}

            <div className="payment-heading">
              <strong>المدفوعات</strong>
              <button type="button" className="text-action" onClick={addPayment} disabled={Boolean(pendingOrder)}>＋ إضافة دفعة مجزأة</button>
            </div>
            {payments.map((payment) => (
              <div className="payment-draft" key={payment.id}>
                <div className="form-row">
                  <label>الطريقة
                    <select value={payment.method} onChange={(event) => updatePayment(payment.id, { method: event.target.value as PaymentMethod })} disabled={Boolean(pendingOrder)}>
                      <option value="CASH">نقدي</option>
                      <option value="WALLET">محفظة إلكترونية</option>
                      <option value="BANK_CARD">بطاقة خارجية</option>
                    </select>
                  </label>
                  <label>المبلغ ({currency})
                    <input value={payment.amount} onChange={(event) => updatePayment(payment.id, { amount: event.target.value })} inputMode="decimal" placeholder={remaining.toFixed(2)} disabled={Boolean(pendingOrder)} />
                  </label>
                </div>
                {payment.method === "WALLET" && (
                  <label>هاتف مرسل المحفظة (داخلي فقط)
                    <input value={payment.senderPhone} onChange={(event) => updatePayment(payment.id, { senderPhone: event.target.value })} maxLength={24} inputMode="tel" placeholder="لا يظهر على فاتورة العميل" disabled={Boolean(pendingOrder)} />
                  </label>
                )}
                <div className="payment-row-actions">
                  <button type="button" className="text-action" onClick={() => fillRemaining(payment.id)} disabled={Boolean(pendingOrder) || remaining <= 0}>تعبئة المبلغ المتبقي</button>
                  {payments.length > 1 && <button type="button" className="text-action danger-text" onClick={() => setPayments((rows) => rows.filter((row) => row.id !== payment.id))} disabled={Boolean(pendingOrder)}>حذف الدفعة</button>}
                </div>
              </div>
            ))}
            <p className="payment-notice">النقد يُثبت داخل الوردية المفتوحة. المحفظة والبطاقة تسجلان كدفعات معلّقة حتى تأكيد الاستلام؛ لا يوجد ربط ببوابة دفع أو جهاز بطاقة في هذا الإصدار.</p>
          </div>
        </div>

        <div className="checkout-footer">
          <div className="cash-shift-summary">
            <span className={"cash-dot " + (shift ? "open" : "")} />
            {shift ? "وردية مفتوحة · #" + shift.shiftNumber : "لا توجد وردية مفتوحة"}
            <button type="button" onClick={() => void refresh()} disabled={loading || busy}>تحديث</button>
          </div>
          {!shift && hasCashPayment && (
            <div className="inline-notice warning">
              <strong>يلزم فتح وردية قبل قبض النقد.</strong>
              <div className="shift-open-inline">
                <input aria-label="الرصيد الافتتاحي" value={openingCash} onChange={(event) => setOpeningCash(event.target.value)} inputMode="decimal" disabled={busy} />
                <button type="button" onClick={() => void openShift()} disabled={busy}>فتح الوردية</button>
              </div>
            </div>
          )}
          <div className="total-row"><span>المجموع قبل الضريبة</span><strong>{money(subtotal, currency)}</strong></div>
          <div className="total-row"><span>الضريبة ({taxRatePercent}%)</span><strong>{money(tax, currency)}</strong></div>
          <div className="total-row"><span>المدفوع المسجل</span><strong>{money(paymentTotal, currency)}</strong></div>
          <div className="total-row"><span>المتبقي</span><strong>{money(remaining, currency)}</strong></div>
          <div className="total-row grand-total"><strong>الإجمالي</strong><strong>{money(total, currency)}</strong></div>
          {pendingOrder ? (
            <>
              <div className="inline-notice warning">الطلب قيد إعادة المحاولة بالمفتاح نفسه. لا تغيّر السلة ولا تنشئ بيعًا آخر حتى تُحسم النتيجة.</div>
              <button className="primary-action" type="button" onClick={() => void saveOrder()} disabled={busy}>
                {busy ? "جارٍ التحقق من الطلب…" : "إعادة محاولة حفظ الطلب نفسه"}
              </button>
              <button className="clear-action" type="button" onClick={discardPending} disabled={busy}>لم يتم حذف الطلب؛ راجع الحالة قبل المتابعة</button>
            </>
          ) : (
            <>
              <button className="primary-action" type="button" onClick={() => void saveOrder()} disabled={!canSubmit}>
                {busy ? "جارٍ حفظ الطلب…" : "حفظ الطلب وتثبيته"}
              </button>
              <button className="clear-action" type="button" onClick={() => { setCart([]); setLastOrder(null); }} disabled={!cart.length || busy}>إفراغ السلة</button>
            </>
          )}
        </div>
      </section>

      {lastOrder && (
        <section className="saved-order-panel">
          <div>
            <span className="workspace-kicker">ORDER COMMITTED</span>
            <h3>تم حفظ الطلب رقم #{lastOrder.orderNumber}</h3>
            <p>{lastOrder.customerName} · {money(lastOrder.total, lastOrder.currency)} · {lastOrder.paymentStatus}</p>
          </div>
          <div className="saved-order-actions">
            <label>طابعة فاتورة العميل
              <select value={printerName} onChange={(event) => setPrinterName(event.target.value)} disabled={busy}>
                <option value="">اختر الطابعة</option>
                {printers.map((printer) => <option key={printer.name} value={printer.name}>{printer.name}{printer.defaultPrinter ? " · افتراضية" : ""}</option>)}
              </select>
            </label>
            <button className="primary-action compact" type="button" onClick={() => void printInitialReceipt()} disabled={busy || !printerName}>إرسال فاتورة العميل للطباعة</button>
            <label>طابعة تذكرة المطبخ
              <select value={kitchenPrinterName} onChange={(event) => setKitchenPrinterName(event.target.value)} disabled={busy}>
                <option value="">اختر الطابعة</option>
                {printers.map((printer) => <option key={printer.name} value={printer.name}>{printer.name}{printer.defaultPrinter ? " · افتراضية" : ""}</option>)}
              </select>
            </label>
            <button className="secondary-action" type="button" onClick={() => void printKitchenTicket()} disabled={busy || !kitchenPrinterName}>إرسال تذكرة المطبخ للطباعة</button>
            <label>عرض الورق
              <select value={paperWidth} onChange={(event) => setPaperWidth(Number(event.target.value) as 58 | 80)} disabled={busy}>
                <option value={58}>58 مم</option>
                <option value={80}>80 مم</option>
              </select>
            </label>
            <button className="secondary-action" type="button" onClick={() => { setLastOrder(null); setNotice(null); }}>طلب جديد</button>
          </div>
        </section>
      )}
      {notice && <div className={"toast " + (notice.kind === "error" ? "error" : notice.kind === "warning" ? "warning" : "")} role="status">{notice.message}</div>}
    </div>
  );
}
