import { useEffect, useMemo, useState } from "react";
import {
  posApi,
  type LocalPrinter,
  type OrderPaymentView,
  type OrderView,
  type PaymentLine,
  type PaymentMethod,
  type PreparationStatus,
  type PrintJobView,
  type ReturnDisposition,
  type SalesReturnLineRequest,
  type SalesReturnView,
} from "../lib/posApi";

type Props = {
  enabled: boolean;
  canManage: boolean;
  actorName: string;
};

function money(value: number, currency: string) {
  try {
    return new Intl.NumberFormat("ar-PS", {
      style: "currency",
      currency: currency || "ILS",
      maximumFractionDigits: 2,
    }).format(value || 0);
  } catch {
    return (value || 0).toFixed(2) + " " + currency;
  }
}

function orderTypeName(value: OrderView["orderType"]) {
  return value === "DINE_IN" ? "داخل المطعم" : value === "DELIVERY" ? "توصيل" : "سفري";
}

function preparationName(value: PreparationStatus) {
  const names: Record<PreparationStatus, string> = {
    NEW: "جديد",
    IN_PREPARATION: "قيد التحضير",
    READY: "جاهز",
    DELIVERED: "مسلّم",
    CANCELLED: "ملغى",
  };
  return names[value];
}

function paymentName(value: OrderPaymentView["status"]) {
  const names: Record<OrderPaymentView["status"], string> = {
    PENDING_CONFIRMATION: "بانتظار التأكيد",
    CONFIRMED: "مؤكد",
    REFUNDED: "مسترد",
    VOIDED: "ملغى",
  };
  return names[value];
}

function methodName(value: OrderPaymentView["method"]) {
  return value === "CASH" ? "نقدي" : value === "WALLET" ? "محفظة" : "بطاقة";
}

function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : String(error);
}

function nextPreparation(value: PreparationStatus): PreparationStatus | null {
  if (value === "NEW") return "IN_PREPARATION";
  if (value === "IN_PREPARATION") return "READY";
  if (value === "READY") return "DELIVERED";
  return null;
}

export function OrdersPage({ enabled, canManage, actorName }: Props) {
  const [orders, setOrders] = useState<OrderView[]>([]);
  const [selectedId, setSelectedId] = useState("");
  const [filter, setFilter] = useState("ALL");
  const [search, setSearch] = useState("");
  const [cancelReason, setCancelReason] = useState("");
  const [refundReason, setRefundReason] = useState("");
  const [returnReason, setReturnReason] = useState("");
  const [returnDispositions, setReturnDispositions] = useState<Record<string, ReturnDisposition>>({});
  const [externalRefundConfirmed, setExternalRefundConfirmed] = useState(false);
  const [salesReturn, setSalesReturn] = useState<SalesReturnView | null>(null);
  const [pendingReturn, setPendingReturn] = useState<{
    key: string;
    orderId: string;
    reason: string;
    lines: SalesReturnLineRequest[];
    externalRefundsConfirmed: boolean;
  } | null>(null);
  const [newPaymentMethod, setNewPaymentMethod] = useState<PaymentMethod>("CASH");
  const [newPaymentAmount, setNewPaymentAmount] = useState("");
  const [newPaymentSenderPhone, setNewPaymentSenderPhone] = useState("");
  const [pendingPayment, setPendingPayment] = useState<{ key: string; request: PaymentLine } | null>(null);
  const [printerName, setPrinterName] = useState("");
  const [paperWidth, setPaperWidth] = useState<58 | 80>(80);
  const [printers, setPrinters] = useState<LocalPrinter[]>([]);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<{ kind: "success" | "error" | "warning"; message: string } | null>(null);

  const selectedOrder = useMemo(
    () => orders.find((order) => order.id === selectedId) || null,
    [orders, selectedId],
  );

  const visibleOrders = useMemo(() => orders.filter((order) => {
    const query = search.trim().toLocaleLowerCase();
    const matchesSearch = !query
      || order.customerName.toLocaleLowerCase().includes(query)
      || String(order.orderNumber).includes(query)
      || order.id.toLocaleLowerCase().includes(query);
    if (!matchesSearch) return false;
    if (filter === "ALL") return true;
    if (filter === "ACTIVE") return !["DELIVERED", "CANCELLED"].includes(order.preparationStatus);
    if (filter === "CANCELLED") return order.preparationStatus === "CANCELLED";
    if (filter === "DELIVERED") return order.preparationStatus === "DELIVERED";
    if (filter === "UNPAID") return ["UNPAID", "PARTIALLY_PAID", "PENDING_CONFIRMATION"].includes(order.paymentStatus);
    return true;
  }), [orders, filter, search]);

  const refresh = async () => {
    setBusy(true);
    try {
      const rows = await posApi.orders(200);
      setOrders(rows);
      setSelectedId((current) =>
        current && rows.some((order) => order.id === current)
          ? current
          : rows[0]?.id || "",
      );
    } catch (error) {
      setNotice({ kind: "error", message: errorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (enabled) void refresh();
  }, [enabled]);

  useEffect(() => {
    if (!enabled) return;
    let active = true;
    posApi.printers()
      .then((rows) => {
        if (!active) return;
        setPrinters(rows);
        const defaultPrinter = rows.find((row) => row.defaultPrinter) || rows[0];
        if (defaultPrinter) setPrinterName(defaultPrinter.name);
      })
      .catch(() => {
        if (active) setPrinters([]);
      });
    return () => { active = false; };
  }, [enabled]);

  useEffect(() => {
    setExternalRefundConfirmed(false);
    if (!enabled || !selectedId) {
      setSalesReturn(null);
      return;
    }
    let active = true;
    setSalesReturn(null);
    posApi.salesReturn(selectedId)
      .then((value) => {
        if (active) setSalesReturn(value);
      })
      .catch((error) => {
        if (active) setNotice({ kind: "error", message: "تعذر قراءة سجل المرتجع: " + errorMessage(error) });
      });
    return () => { active = false; };
  }, [enabled, selectedId]);

  const updateSelected = (updated: OrderView) => {
    setOrders((current) => current.map((order) => order.id === updated.id ? updated : order));
    setSelectedId(updated.id);
  };

  const changeStatus = async () => {
    if (!selectedOrder) return;
    const next = nextPreparation(selectedOrder.preparationStatus);
    if (!next) return;
    setBusy(true);
    setNotice(null);
    try {
      const updated = await posApi.changePreparationStatus(selectedOrder.id, next);
      updateSelected(updated);
      setNotice({ kind: "success", message: "تم تحديث حالة الطلب إلى: " + preparationName(next) });
    } catch (error) {
      setNotice({ kind: "error", message: errorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  const cancel = async () => {
    if (!selectedOrder || !cancelReason.trim()) {
      setNotice({ kind: "error", message: "أدخل سبب الإلغاء أولاً." });
      return;
    }
    if (!window.confirm("سيُحفظ إلغاء الطلب في سجل التدقيق. هل تريد المتابعة؟")) return;
    setBusy(true);
    setNotice(null);
    try {
      const updated = await posApi.cancelOrder(selectedOrder.id, cancelReason.trim());
      updateSelected(updated);
      setCancelReason("");
      setNotice({ kind: "success", message: "تم إلغاء الطلب وحفظ السبب وسجل التدقيق." });
    } catch (error) {
      setNotice({ kind: "error", message: "تعذر الإلغاء: " + errorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  const refund = async () => {
    if (!selectedOrder || !refundReason.trim()) {
      setNotice({ kind: "error", message: "أدخل سبب الاسترداد أولاً." });
      return;
    }
    if (!window.confirm("سيسجل النظام عكس جميع الدفعات المؤكدة لهذا الطلب، وليس جزءًا منها. سيتم تسجيل حركة صرف للنقد إن وُجدت، لكن لن ينفّذ النظام حوالة محفظة أو استرداد بطاقة خارجياً. هل تأكدت من تنفيذ/ترتيب الاسترداد الفعلي؟")) return;
    setBusy(true);
    setNotice(null);
    try {
      const updated = await posApi.refundOrder(selectedOrder.id, refundReason.trim(), actorName);
      updateSelected(updated);
      setRefundReason("");
      setNotice({
        kind: "warning",
        message: "سُجل عكس الدفعات المؤكدة وحركة النقد عند انطباقها. أي رد لمحفظة أو بطاقة يجب تنفيذه والتحقق منه خارج النظام.",
      });
    } catch (error) {
      setNotice({ kind: "error", message: "تعذر الاسترداد: " + errorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  const submitReturn = async () => {
    if (!selectedOrder) return;
    let command = pendingReturn;
    if (!command) {
      if (!returnReason.trim()) {
        setNotice({ kind: "error", message: "أدخل سبب المرتجع أولاً." });
        return;
      }
      const hasExternalRefunds = selectedOrder.payments.some(
        (payment) =>
          (payment.method === "WALLET" || payment.method === "BANK_CARD") &&
          payment.status === "CONFIRMED"
      );
      if (hasExternalRefunds && !externalRefundConfirmed) {
        setNotice({
          kind: "error",
          message: "نفّذ رد المحفظة/البطاقة خارج النظام وتحقق من نجاحه، ثم فعّل إقرار التأكيد قبل تسجيل المرتجع.",
        });
        return;
      }
      const lines: SalesReturnLineRequest[] = selectedOrder.lines
        .map((line) => ({
          orderLineId: line.id,
          disposition: line.stockTracked
            ? (returnDispositions[line.id] || "RESTOCK")
            : "NOT_TRACKED",
        }));
      command = {
        key: crypto.randomUUID(),
        orderId: selectedOrder.id,
        reason: returnReason.trim(),
        lines,
        externalRefundsConfirmed: hasExternalRefunds && externalRefundConfirmed,
      };
    }
    if (command.orderId !== selectedOrder.id) {
      setNotice({ kind: "error", message: "هناك مرتجع سابق لم تُحسم نتيجته. أعد المحاولة على الطلب نفسه أولاً." });
      return;
    }
    if (!window.confirm(
      "هذا مرتجع كامل للطلب: سيُعاد تسجيل كل الأصناف المخزنية، ويُعكس التحصيل النقدي في الوردية. إذا كان هناك دفع بمحفظة أو بطاقة، يجب أن تكون قد نفذت الرد الخارجي وتحققت منه قبل تأكيد الإقرار. الأصناف غير الصالحة للبيع ستبقى تكلفة على المنشأة. هل تريد المتابعة؟"
    )) return;

    setPendingReturn(command);
    setBusy(true);
    setNotice(null);
    try {
      const result = await posApi.returnAndRefund(
        command.orderId,
        command.reason,
        command.lines,
        command.externalRefundsConfirmed,
        command.key,
      );
      updateSelected(result.order);
      setSalesReturn(result.salesReturn);
      setPendingReturn(null);
      setReturnReason("");
      setNotice({
        kind: "warning",
        message: "سُجل المرتجع رقم #" + result.salesReturn.returnNumber +
          " وأُعيدت الأصناف المحددة إلى المخزون. عكس النقد سُجل في الوردية." +
          (result.salesReturn.externalRefundsConfirmed ? " تم حفظ إقرار تنفيذ رد الدفعات الإلكترونية باسم " + result.salesReturn.externalRefundsConfirmedBy + "." : ""),
      });
    } catch (error) {
      const message = errorMessage(error);
      if (message.includes("HTTP 400") || message.includes("HTTP 403") || message.includes("HTTP 404") || message.includes("HTTP 409") || message.includes("HTTP 422")) {
        setPendingReturn(null);
        try {
          const persisted = await posApi.salesReturn(selectedOrder.id);
          if (persisted) setSalesReturn(persisted);
        } catch {
          // Keep the original server response as the actionable error.
        }
        setNotice({
          kind: "error",
          message: "رفض الخادم الطلب قبل تسجيله. يمكنك مراجعة سبب الرفض وتصحيح خيارات المرتجع. احتفظ بإثبات أي رد خارجي نفذته قبل إعادة المحاولة. " + message,
        });
      } else {
        setNotice({
          kind: "error",
          message: "تعذر حسم نتيجة المرتجع. أعد المحاولة بالمفتاح نفسه؛ لا تبدأ مرتجعاً جديداً. " + message,
        });
      }
    } finally {
      setBusy(false);
    }
  };

  const submitPendingPayment = async (command: { key: string; request: PaymentLine }) => {
    if (!selectedOrder) return;
    setBusy(true);
    setNotice(null);
    try {
      const updated = await posApi.addPayment(selectedOrder.id, command.request, command.key);
      updateSelected(updated);
      setPendingPayment(null);
      setNewPaymentAmount("");
      setNewPaymentSenderPhone("");
      setNotice({
        kind: "success",
        message: command.request.method === "CASH"
          ? "تم تسجيل الدفعة النقدية وربطها بالوردية."
          : "تم تسجيل الدفعة بانتظار تأكيد الاستلام الفعلي.",
      });
    } catch (error) {
      setNotice({
        kind: "error",
        message: "تعذر حسم نتيجة الدفعة. أعد المحاولة بالمفتاح نفسه؛ لا تنشئ دفعة جديدة. " + errorMessage(error),
      });
    } finally {
      setBusy(false);
    }
  };

  const addPayment = async () => {
    if (!selectedOrder) return;
    if (pendingPayment) {
      await submitPendingPayment(pendingPayment);
      return;
    }
    const amount = Number(newPaymentAmount);
    const activeAmount = selectedOrder.payments
      .filter((payment) => payment.status === "CONFIRMED" || payment.status === "PENDING_CONFIRMATION")
      .reduce((sum, payment) => sum + payment.amount, 0);
    const balance = Math.max(0, Math.round((selectedOrder.total - activeAmount) * 100) / 100);
    if (!Number.isFinite(amount) || !/^\d+(\.\d{1,2})?$/.test(newPaymentAmount.trim()) || amount <= 0 || amount > balance) {
      setNotice({ kind: "error", message: "أدخل مبلغًا موجبًا لا يتجاوز الرصيد المتبقي " + money(balance, selectedOrder.currency) + "." });
      return;
    }
    if (newPaymentMethod === "WALLET" && newPaymentSenderPhone.trim().length > 24) {
      setNotice({ kind: "error", message: "رقم هاتف مرسل المحفظة يجب ألا يتجاوز 24 حرفًا." });
      return;
    }
    const request: PaymentLine = {
      method: newPaymentMethod,
      amount: Math.round(amount * 100) / 100,
      ...(newPaymentMethod === "WALLET" && newPaymentSenderPhone.trim()
        ? { senderPhone: newPaymentSenderPhone.trim() }
        : {}),
    };
    const command = { key: crypto.randomUUID(), request };
    setPendingPayment(command);
    await submitPendingPayment(command);
  };
  const confirmPayment = async (paymentId: string) => {
    if (!selectedOrder) return;
    if (!window.confirm("هل تأكدت فعليًا من استلام هذا المبلغ خارج النظام؟")) return;
    setBusy(true);
    setNotice(null);
    try {
      const updated = await posApi.confirmPayment(selectedOrder.id, paymentId, actorName);
      updateSelected(updated);
      setNotice({ kind: "success", message: "تم تأكيد الدفعة وحفظ العملية." });
    } catch (error) {
      setNotice({ kind: "error", message: errorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  const printAgain = async (order: OrderView) => {
    if (!printerName) {
      setNotice({ kind: "error", message: "لا توجد طابعة محددة. اختر طابعة مثبتة أولاً." });
      return;
    }
    setBusy(true);
    setNotice(null);
    try {
      const job: PrintJobView = await posApi.enqueueReprint(order.id);
      const dispatched = await posApi.dispatchPrintJob(job.id, printerName, paperWidth);
      setNotice({
        kind: dispatched.status === "DISPATCHED" ? "success" : "error",
        message: dispatched.status === "DISPATCHED"
          ? "تم تسليم مهمة إعادة الطباعة إلى نظام التشغيل. تحقق من خروج الورقة فعليًا."
          : "فشلت إعادة الطباعة: " + (dispatched.lastError || dispatched.status),
      });
    } catch (error) {
      setNotice({ kind: "error", message: "تعذرت إعادة الطباعة: " + errorMessage(error) });
    } finally {
      setBusy(false);
    }
  };

  const confirmedPayments = selectedOrder?.payments.filter((payment) => payment.status === "CONFIRMED") || [];
  const pendingPayments = selectedOrder?.payments.filter((payment) => payment.status === "PENDING_CONFIRMATION") || [];
  const activePaymentTotal = selectedOrder?.payments
    .filter((payment) => payment.status === "CONFIRMED" || payment.status === "PENDING_CONFIRMATION")
    .reduce((sum, payment) => sum + payment.amount, 0) || 0;
  const remainingBalance = selectedOrder
    ? Math.max(0, Math.round((selectedOrder.total - activePaymentTotal) * 100) / 100)
    : 0;
  const canReturn = Boolean(selectedOrder)
    && selectedOrder!.preparationStatus === "DELIVERED"
    && selectedOrder!.paymentStatus !== "REFUNDED"
    && selectedOrder!.lines.every((line) => line.stockTrackingSnapshotKnown)
    && !salesReturn;
  const canCancel = Boolean(selectedOrder)
    && selectedOrder!.preparationStatus !== "CANCELLED"
    && selectedOrder!.preparationStatus !== "DELIVERED"
    && confirmedPayments.length === 0;

  return (
    <section className="page-panel orders-page">
      <div className="panel-heading">
        <div><span className="workspace-kicker">ORDER CONTROL</span><h2>إدارة الطلبات</h2></div>
        <div className="orders-toolbar">
          <input value={search} onChange={(event) => setSearch(event.target.value)} placeholder="ابحث بالاسم أو رقم الطلب…" aria-label="بحث الطلبات" />
          <select value={filter} onChange={(event) => setFilter(event.target.value)} aria-label="تصفية الطلبات">
            <option value="ALL">كل الطلبات</option>
            <option value="ACTIVE">الطلبات النشطة</option>
            <option value="UNPAID">غير مكتملة الدفع</option>
            <option value="DELIVERED">المسلّمة</option>
            <option value="CANCELLED">الملغاة</option>
          </select>
          <button className="secondary-action" type="button" onClick={() => void refresh()} disabled={!enabled || busy}>تحديث</button>
        </div>
      </div>
      {notice && <div className={"inline-notice " + notice.kind} role="status">{notice.message}</div>}
      <div className="orders-workspace">
        <div className="orders-list-pane">
          <div className="orders-list-heading"><strong>{visibleOrders.length} طلب</strong><span>آخر 200 عملية</span></div>
          <div className="orders-list">
            {visibleOrders.map((order) => (
              <button
                key={order.id}
                type="button"
                className={"order-list-item " + (selectedId === order.id ? "selected" : "")}
                onClick={() => setSelectedId(order.id)}
                disabled={busy || Boolean(pendingPayment) || Boolean(pendingReturn)}
              >
                <span className="order-list-top">
                  <strong>#{order.orderNumber} · {order.customerName}</strong>
                  <small>{new Date(order.createdAt).toLocaleString("ar-PS")}</small>
                </span>
                <span className="order-list-bottom">
                  <span>{orderTypeName(order.orderType)} · {preparationName(order.preparationStatus)}</span>
                  <b>{money(order.total, order.currency)}</b>
                </span>
                <span className="order-payment-chip">{order.paymentStatus}</span>
              </button>
            ))}
            {!visibleOrders.length && <div className="empty-table">لا توجد طلبات ضمن هذا المرشح.</div>}
          </div>
        </div>

        <div className="order-detail-pane">
          {!selectedOrder ? (
            <div className="empty-table">اختر طلبًا لعرض التفاصيل والإجراءات.</div>
          ) : (
            <>
              <div className="order-detail-heading">
                <div>
                  <span className="workspace-kicker">ORDER #{selectedOrder.orderNumber}</span>
                  <h3>{selectedOrder.customerName}</h3>
                  <p>{orderTypeName(selectedOrder.orderType)} · {new Date(selectedOrder.createdAt).toLocaleString("ar-PS")}</p>
                </div>
                <span className={"state-chip " + (selectedOrder.preparationStatus === "CANCELLED" ? "warning" : "")}>
                  {preparationName(selectedOrder.preparationStatus)}
                </span>
              </div>
              <div className="table-scroll">
                <table>
                  <thead><tr><th>المنتج</th><th>الكمية</th><th>سعر الوحدة</th><th>الإجمالي</th></tr></thead>
                  <tbody>
                    {selectedOrder.lines.map((line) => (
                      <tr key={line.id}>
                        <td>{line.productName}</td>
                        <td>{line.quantity} {line.unit}</td>
                        <td>{money(line.unitPrice, selectedOrder.currency)}</td>
                        <td>{money(line.lineTotal, selectedOrder.currency)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <div className="order-totals">
                <span>المجموع الفرعي <b>{money(selectedOrder.subtotal, selectedOrder.currency)}</b></span>
                <span>الخصم <b>{money(selectedOrder.discountAmount, selectedOrder.currency)}</b></span>
                <span>الضريبة <b>{money(selectedOrder.taxAmount, selectedOrder.currency)}</b></span>
                <strong>الإجمالي <b>{money(selectedOrder.total, selectedOrder.currency)}</b></strong>
              </div>
              <div className="panel-subheading"><h3>سجل المدفوعات</h3><span>{selectedOrder.paymentStatus}</span></div>
              <div className="payment-history">
                {selectedOrder.payments.map((payment) => (
                  <div className="payment-history-row" key={payment.id}>
                    <div><strong>{methodName(payment.method)}</strong><small>{paymentName(payment.status)}</small></div>
                    <b>{money(payment.amount, payment.currency)}</b>
                    {payment.status === "PENDING_CONFIRMATION" && canManage && (
                      <button className="secondary-action" type="button" onClick={() => void confirmPayment(payment.id)} disabled={busy}>تأكيد الاستلام</button>
                    )}
                  </div>
                ))}
                {!selectedOrder.payments.length && <p className="form-hint">لم تُسجل دفعات لهذا الطلب.</p>}
              </div>
              {remainingBalance > 0 && selectedOrder.preparationStatus !== "CANCELLED" && selectedOrder.paymentStatus !== "REFUNDED" && (
                <div className="operation-form-card additional-payment-card">
                  <h3>تحصيل رصيد متبقٍ</h3>
                  <p className="form-hint">الرصيد المتبقي: {money(remainingBalance, selectedOrder.currency)}. النقد يتطلب وردية مفتوحة. المحفظة والبطاقة تظلان معلّقتين حتى تأكيد الاستلام خارج النظام.</p>
                  <div className="form-row">
                    <label>طريقة الدفع
                      <select value={newPaymentMethod} onChange={(event) => setNewPaymentMethod(event.target.value as PaymentMethod)} disabled={busy || Boolean(pendingPayment)}>
                        <option value="CASH">نقدي</option>
                        <option value="WALLET">محفظة</option>
                        <option value="BANK_CARD">بطاقة خارجية</option>
                      </select>
                    </label>
                    <label>المبلغ ({selectedOrder.currency})
                      <input value={newPaymentAmount} onChange={(event) => setNewPaymentAmount(event.target.value)} inputMode="decimal" placeholder={remainingBalance.toFixed(2)} disabled={busy || Boolean(pendingPayment)} />
                    </label>
                  </div>
                  {newPaymentMethod === "WALLET" && (
                    <label>رقم هاتف المرسل (سجل داخلي فقط)
                      <input value={newPaymentSenderPhone} onChange={(event) => setNewPaymentSenderPhone(event.target.value)} maxLength={24} inputMode="tel" disabled={busy || Boolean(pendingPayment)} />
                    </label>
                  )}
                  <button className="primary-action" type="button" onClick={() => void addPayment()} disabled={busy}>
                    {busy ? "جارٍ تسجيل الدفعة…" : pendingPayment ? "إعادة محاولة الدفعة نفسها" : "تسجيل الدفعة"}
                  </button>
                  {pendingPayment && <p className="form-hint">يُعاد الطلب بالمفتاح نفسه لمنع تكرار التحصيل. لا تعدّل بيانات الدفعة حتى تُحسم النتيجة.</p>}
                </div>
              )}
              <div className="order-operations">
                {nextPreparation(selectedOrder.preparationStatus) && (
                  <button className="secondary-action" type="button" onClick={() => void changeStatus()} disabled={busy}>
                    نقل الحالة إلى {preparationName(nextPreparation(selectedOrder.preparationStatus)!)}
                  </button>
                )}
                <div className="order-reprint-row">
                  <label>الطابعة
                    <select value={printerName} onChange={(event) => setPrinterName(event.target.value)}>
                      <option value="">اختر الطابعة</option>
                      {printers.map((printer) => <option key={printer.name} value={printer.name}>{printer.name}</option>)}
                    </select>
                  </label>
                  <label>العرض
                    <select value={paperWidth} onChange={(event) => setPaperWidth(Number(event.target.value) as 58 | 80)}>
                      <option value={58}>58 مم</option>
                      <option value={80}>80 مم</option>
                    </select>
                  </label>
                  <button className="secondary-action" type="button" onClick={() => void printAgain(selectedOrder)} disabled={busy || !printerName}>إعادة طباعة الفاتورة</button>
                </div>
                {canManage && pendingPayments.length > 0 && (
                  <p className="form-hint">تأكيد المحفظة أو البطاقة يعني التحقق من الاستلام الفعلي خارج النظام. لا تضغط التأكيد اعتمادًا على إدخال العميل فقط.</p>
                )}
                {canManage && canReturn && (
                  <div className="order-reason-action sales-return-panel">
                    <h3>مرتجع كامل بعد التسليم</h3>
                    <p className="form-hint">
                      هذا مرتجع كامل للفواتير الجاهزة أو المسلّمة. يعكس النظام قيمة المبيعات والضريبة كاملة، ويرد المبالغ التي تم تحصيلها فقط. اختر حالة كل صنف مخزني؛ لا يوجد مرتجع جزئي في هذا المسار.
                    </p>
                    {selectedOrder.lines.map((line) => (
                      <div key={line.id} className="return-line-choice">
                        <span>{line.productName} · {line.quantity} {line.unit}</span>
                        {line.stockTracked ? (
                          <select
                            value={returnDispositions[line.id] || "RESTOCK"}
                            onChange={(event) => setReturnDispositions((current) => ({
                              ...current,
                              [line.id]: event.target.value as ReturnDisposition,
                            }))}
                            disabled={busy || Boolean(pendingReturn)}
                          >
                            <option value="RESTOCK">صالح للبيع — إعادة للمخزون</option>
                            <option value="WRITE_OFF">تالف — لا يعاد للمخزون</option>
                          </select>
                        ) : (
                          <span className="form-hint">غير متابع مخزونياً</span>
                        )}
                      </div>
                    ))}
                    {selectedOrder.payments.some(
                      (payment) =>
                        (payment.method === "WALLET" || payment.method === "BANK_CARD") &&
                        payment.status === "CONFIRMED"
                    ) && (
                      <label className="return-external-confirmation">
                        <input
                          type="checkbox"
                          checked={pendingReturn?.orderId === selectedOrder.id
                            ? pendingReturn.externalRefundsConfirmed
                            : externalRefundConfirmed}
                          onChange={(event) => setExternalRefundConfirmed(event.target.checked)}
                          disabled={busy || Boolean(pendingReturn)}
                        />
                        <span>
                          أؤكد أنني نفذت رد جميع مبالغ المحفظة/البطاقة خارج البرنامج وتحققت من نجاحها. سيُحفظ اسم المستخدم ووقت التأكيد في سجل المرتجع.
                        </span>
                      </label>
                    )}
                    <label>سبب المرتجع
                      <input
                        value={pendingReturn?.orderId === selectedOrder.id ? pendingReturn.reason : returnReason}
                        onChange={(event) => setReturnReason(event.target.value)}
                        maxLength={240}
                        placeholder="سبب واضح يُحفظ في سجل التدقيق"
                        disabled={busy || Boolean(pendingReturn)}
                      />
                    </label>
                    <button className="danger-action" type="button" onClick={() => void submitReturn()} disabled={busy}>
                      {busy ? "جارٍ تسجيل المرتجع…" : pendingReturn?.orderId === selectedOrder.id ? "إعادة محاولة المرتجع نفسه" : "تسجيل المرتجع وعكس الدفعات"}
                    </button>
                    {pendingReturn?.orderId === selectedOrder.id && (
                      <p className="form-hint">تُستخدم هوية العملية نفسها عند إعادة المحاولة لمنع تكرار إعادة المخزون أو عكس الدفعات.</p>
                    )}
                  </div>
                )}
                {salesReturn?.orderId === selectedOrder.id && (
                  <div className="inline-notice warning">
                    <strong>مرتجع مسجل #{salesReturn.returnNumber}</strong>
                    <span> · {new Date(salesReturn.createdAt).toLocaleString("ar-PS")}</span>
                    <p>قيمة المبيعات المعكوسة قبل الضريبة: {money(salesReturn.salesReversedBeforeTax, selectedOrder.currency)}</p>
                    <p>الضريبة المعكوسة: {money(salesReturn.taxReversed, selectedOrder.currency)}</p>
                    {salesReturn.externalRefundsConfirmed && (
                      <p>
                        إقرار رد الدفعات الإلكترونية: {salesReturn.externalRefundsConfirmedBy}
                        {" · "}{salesReturn.externalRefundsConfirmedAt
                          ? new Date(salesReturn.externalRefundsConfirmedAt).toLocaleString("ar-PS")
                          : "وقت غير متاح"}
                      </p>
                    )}
                    {salesReturn.lines.map((line) => (
                      <p key={line.orderLineId}>
                        {line.productName}: {line.disposition === "RESTOCK" ? "أُعيد للمخزون" : line.disposition === "WRITE_OFF" ? "تالف/غير صالح" : "غير متابع مخزونياً"} — {line.quantity} {line.unit}
                      </p>
                    ))}
                  </div>
                )}
                {canManage && confirmedPayments.length > 0 && selectedOrder.paymentStatus !== "REFUNDED"
                  && selectedOrder.preparationStatus !== "DELIVERED" && (
                  <div className="order-reason-action">
                    <label>سبب عكس الدفعات
                      <input value={refundReason} onChange={(event) => setRefundReason(event.target.value)} maxLength={240} placeholder="سبب واضح يُحفظ في سجل التدقيق" disabled={busy} />
                    </label>
                    <p className="form-hint">هذا الإجراء يسجل عكس الدفعات داخل النظام فقط. رد المحفظة أو البطاقة يتم خارج البرنامج، ويجب التحقق منه قبل التأكيد.</p>
                    <button className="danger-action" type="button" onClick={() => void refund()} disabled={busy || !refundReason.trim()}>تسجيل عكس جميع الدفعات</button>
                  </div>
                )}
                {canManage && canCancel && (
                  <div className="order-reason-action">
                    <label>سبب الإلغاء
                      <input value={cancelReason} onChange={(event) => setCancelReason(event.target.value)} maxLength={240} placeholder="سبب واضح يُحفظ في سجل التدقيق" disabled={busy} />
                    </label>
                    <button className="danger-action" type="button" onClick={() => void cancel()} disabled={busy || !cancelReason.trim()}>إلغاء الطلب</button>
                  </div>
                )}
                {selectedOrder.preparationStatus === "DELIVERED" && !salesReturn && (
                  <p className="form-hint">الطلب المسلّم لا يمكن إلغاؤه أو عكس دفعاته منفردة. استخدم مسار المرتجع الكامل لتسجيل حالة الأصناف وعكس قيمة الفاتورة.</p>
                )}
                {selectedOrder.preparationStatus === "READY" && confirmedPayments.length > 0 && (
                  <p className="form-hint">الطلب جاهز ولم يُسلّم بعد: سجّل عكس الدفعات المؤكدة أولاً، ثم ألغِ الطلب لإرجاع الأصناف المخزنية إلى الرصيد.</p>
                )}
                {["READY", "DELIVERED"].includes(selectedOrder.preparationStatus)
                  && selectedOrder.lines.some((line) => !line.stockTrackingSnapshotKnown)
                  && !salesReturn && (
                    <p className="form-hint">
                      لا يمكن تسجيل المرتجع تلقائياً لأن سجل هذه الفاتورة لا يحتوي لقطة موثوقة لحالة متابعة المخزون وقت البيع. يلزم إجراء مطابقة مخزون تاريخية قبل إعادة أي صنف.
                    </p>
                  )}
                {selectedOrder.paymentStatus === "REFUNDED" && selectedOrder.preparationStatus !== "CANCELLED" && (
                  <p className="form-hint">تم عكس الدفعات قبل التسليم. يجب إلغاء الطلب الآن لإرجاع أصنافه المخزنية إلى الرصيد؛ لا يمكن استكمال تحضيره.</p>
                )}
                {!canManage && <p className="form-hint">إجراءات تأكيد الدفعات والاسترداد والإلغاء متاحة للمدير أو المالك فقط.</p>}
              </div>
            </>
          )}
        </div>
      </div>
    </section>
  );
}
