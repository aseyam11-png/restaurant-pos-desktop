import { invoke } from "@tauri-apps/api/core";

export type OrderType = "DINE_IN" | "TAKEAWAY" | "DELIVERY";
export type PaymentMethod = "CASH" | "WALLET" | "BANK_CARD";
export type PreparationStatus = "NEW" | "IN_PREPARATION" | "READY" | "DELIVERED" | "CANCELLED";
export type PaymentStatus = "UNPAID" | "PENDING_CONFIRMATION" | "PARTIALLY_PAID" | "PAID" | "REFUNDED";
export type PricingMode = "FIXED" | "ASK_AT_SALE";

export interface ApiStatus {
  available: boolean;
  message: string;
}

export interface Category {
  id: string;
  name: string;
  sortOrder: number;
  active: boolean;
}

export interface Product {
  id: string;
  productNumber: number;
  categoryId: string;
  name: string;
  unit: string;
  pricingMode: PricingMode;
  price: number | null;
  stockTracked: boolean;
  active: boolean;
}

export interface OrderLine {
  productId: string;
  quantity: number;
  unitPrice?: number;
}

export interface PaymentLine {
  method: PaymentMethod;
  amount: number;
  senderPhone?: string;
}

export interface CreateOrderRequest {
  customerName: string;
  orderType: OrderType;
  lines: OrderLine[];
  discountAmount: number;
  taxAmount: number;
  currency: string;
  payments: PaymentLine[];
}

export interface OrderPaymentView {
  id: string;
  method: PaymentMethod;
  status: "PENDING_CONFIRMATION" | "CONFIRMED" | "REFUNDED" | "VOIDED";
  amount: number;
  currency: string;
  createdAt: string;
  confirmedAt?: string | null;
}

export type ReturnDisposition = "RESTOCK" | "WRITE_OFF" | "NOT_TRACKED";

export interface SalesReturnLineRequest {
  orderLineId: string;
  disposition: ReturnDisposition;
}

export interface SalesReturnLineView {
  orderLineId: string;
  productId: string;
  productName: string;
  unit: string;
  quantity: number;
  stockTracked: boolean;
  disposition: ReturnDisposition;
  inventoryCostValue: number | null;
}

export interface SalesReturnView {
  id: string;
  returnNumber: number;
  orderId: string;
  reason: string;
  salesReversedBeforeTax: number;
  taxReversed: number;
  externalRefundsConfirmed: boolean;
  externalRefundsConfirmedBy: string | null;
  externalRefundsConfirmedAt: string | null;
  createdBy: string;
  createdAt: string;
  lines: SalesReturnLineView[];
}

export interface SalesReturnResult {
  salesReturn: SalesReturnView;
  order: OrderView;
}

export interface OrderView {
  id: string;
  orderNumber: number;
  customerName: string;
  orderType: OrderType;
  preparationStatus: PreparationStatus;
  paymentStatus: PaymentStatus;
  subtotal: number;
  discountAmount: number;
  taxAmount: number;
  total: number;
  currency: string;
  createdAt: string;
  lines: Array<{
    id: string;
    productId: string;
    productNumber: number;
    productName: string;
    unit: string;
    quantity: number;
    unitPrice: number;
    lineTotal: number;
    stockTracked: boolean;
    stockTrackingSnapshotKnown: boolean;
  }>;
  payments: OrderPaymentView[];
}

export interface PrintJobView {
  id: string;
  orderId: string;
  orderNumber: number;
  documentType: string;
  status: "QUEUED" | "DISPATCHED" | "FAILED" | "CANCELLED";
  reprint: boolean;
  attempts: number;
  createdAt: string;
  lastError?: string | null;
}

export interface PaymentMethodSummary {
  method: PaymentMethod;
  paymentCount: number;
  confirmedAmount: number;
  pendingAmount: number;
  refundedAmount: number;
}

export interface ProfitSummary {
  from: string;
  to: string;
  asOf: string;
  soldLines: number;
  uncostedSalesLines: number;
  salesCostComplete: boolean;
  salesAfterDiscountBeforeTax: number;
  costOfGoodsSold: number | null;
  restockedReturnCost: number;
  netCostOfGoodsSold: number | null;
  grossProfitBeforeRefunds: number | null;
  grossMarginPercent: number | null;
  refundedSalesBeforeTax: number;
  refundedTax: number;
  netSalesAfterRefundsBeforeTax: number;
  grossProfitAfterRefundsBeforeTax: number | null;
  inventoryLossCostComplete: boolean;
  uncostedInventoryLosses: number;
  inventoryLossValue: number | null;
  profitAfterInventoryLossesBeforeTax: number | null;
  recordedOperatingExpenses: number;
  operatingResultBeforeTax: number | null;
  inventoryValuationComplete: boolean;
  unvaluedStockItems: number;
  inventoryValue: number | null;
}

export interface CashShiftReportRow {
  id: string;
  shiftNumber: number;
  status: "OPEN" | "CLOSED";
  currency: string;
  openingCash: number;
  expectedCash: number;
  countedCash: number | null;
  variance: number | null;
  openedAt: string;
  closedAt: string | null;
}

export interface ProductSalesRow {
  productId: string;
  productNumber: number;
  productName: string;
  quantitySold: number;
  grossValue: number;
}

export interface CashShift {
  id: string;
  shiftNumber: number;
  status: "OPEN" | "CLOSED";
  currency: string;
  openingCash: number;
  expectedCash: number;
  countedCash?: number | null;
  variance?: number | null;
  openedAt: string;
  closedAt?: string | null;
}

export interface CustomerOrderDocument {
  orderId: string;
  orderNumber: number;
  customerName: string;
  orderType: OrderType;
  createdAt: string;
  subtotal: number;
  discountAmount: number;
  taxAmount: number;
  total: number;
  currency: string;
  lines: Array<{
    productName: string;
    unit: string;
    quantity: number;
    unitPrice: number;
    lineTotal: number;
  }>;
}

export interface InventoryBalance {
  productId: string;
  productNumber: number;
  productName: string;
  unit: string;
  quantityOnHand: number;
  minimumQuantity: number;
  lowStock: boolean;
  averageUnitCost: number | null;
  inventoryValue: number | null;
  costValued: boolean;
}

export interface DiningTable {
  id: string;
  zoneId: string;
  zoneName: string;
  tableNumber: number;
  label: string;
  seats: number;
  status: "AVAILABLE" | "RESERVED" | "OCCUPIED" | "OUT_OF_SERVICE";
  activeOrderId?: string | null;
  activeOrderNumber: number;
}


export interface DeliveryRider {
  id: string;
  name: string;
  phone: string;
  notes?: string | null;
  active: boolean;
  createdAt: string;
}

export interface DeliveryAssignment {
  orderId: string;
  orderNumber: number;
  riderId?: string | null;
  riderName?: string | null;
  riderPhone?: string | null;
  address?: string | null;
  customerPhone?: string | null;
}

export interface UnassignedDineInOrder {
  id: string;
  orderNumber: number;
  customerName: string;
  total: number;
  currency: string;
  preparationStatus: PreparationStatus;
  createdAt: string;
}

export interface StoreSettings {
  currency: string;
  taxRatePercent: number;
  businessName: string;
  receiptFooter: string;
}

export interface LocalPrinter {
  name: string;
  defaultPrinter: boolean;
}

export interface PrinterTestResult {
  acceptedByOperatingSystem: boolean;
  printerName: string;
  paperWidthMm: number;
  status: "DISPATCHED" | "FAILED";
  message: string;
}

export interface PrinterProfile {
  printerName: string;
  paperWidthMm: 58 | 80;
}

export interface PrinterSettings {
  customerReceipt: PrinterProfile | null;
  kitchenTicket: PrinterProfile | null;
}

export interface LicenseStatus {
  state: "UNCONFIGURED" | "VALID" | "EXPIRED" | "INVALID";
  licenseId: string | null;
  customerName: string | null;
  plan: string | null;
  expiresAt: string | null;
  features: string[];
  message: string;
  enforcementRequired: boolean;
}

export interface UpdateStoreSettings {
  currency: string;
  taxRatePercent: number;
  businessName: string;
  receiptFooter: string;
}

export interface SalesSummary {
  from: string;
  to: string;
  orders: number;
  cancelledOrders: number;
  orderValue: number;
  confirmedCollections: number;
  pendingConfirmations: number;
  refundedAmount: number;
  netSalesAfterRefunds: number;
  reportingTimeZone: string;
}


export interface Supplier {
  id: string;
  name: string;
  phone?: string | null;
  email?: string | null;
  notes?: string | null;
  active: boolean;
  mustChangePassword: boolean;
  createdAt: string;
}

export interface PurchaseLineView {
  id: string;
  productId: string;
  productNumber: number;
  productName: string;
  unit: string;
  quantity: number;
  unitCost: number;
  lineTotal: number;
}

export interface PurchaseView {
  id: string;
  purchaseNumber: number;
  supplierId?: string | null;
  status: string;
  paymentStatus: string;
  subtotal: number;
  discountAmount: number;
  total: number;
  paidAmount: number;
  dueAmount: number;
  currency: string;
  paymentMethod?: PaymentMethod | null;
  purchasedAt: string;
  createdBy: string;
  lines: PurchaseLineView[];
}

export interface PurchaseReportRow {
  id: string;
  purchaseNumber: number;
  supplierId: string | null;
  status: string;
  paymentStatus: string;
  total: number;
  paidAmount: number;
  dueAmount: number;
  currency: string;
  purchasedAt: string;
  createdBy: string;
}

export interface ExpenseView {
  id: string;
  category: string;
  description: string;
  amount: number;
  currency: string;
  paymentMethod: PaymentMethod;
  cashShiftId?: string | null;
  incurredAt: string;
  createdBy: string;
}

export interface CashMovement {
  id: string;
  movementType: string;
  direction: "IN" | "OUT";
  amount: number;
  description?: string | null;
  actor: string;
  createdAt: string;
}


export interface DatabaseConfigStatus {
  configured: boolean;
  host: string | null;
  port: number | null;
  database: string | null;
  runtimeUsername: string | null;
  migratorUsername: string | null;
}

export interface DatabaseConfigInput {
  host: string;
  port: number;
  database: string;
  runtimeUsername: string;
  runtimePassword: string;
  migratorUsername: string;
  migratorPassword: string;
}

export interface SetupStatus {
  initialized: boolean;
}

export interface AuthSession {
  accessToken: string;
  tokenType: "Bearer";
  expiresAt: string;
  userId: string;
  username: string;
  displayName: string;
  role: "OWNER" | "MANAGER" | "CASHIER";
  mustChangePassword: boolean;
}

export interface CurrentUser {
  userId: string;
  username: string;
  displayName: string;
  role: "OWNER" | "MANAGER" | "CASHIER";
  sessionExpiresAt: string;
  mustChangePassword: boolean;
}

export interface StaffUser {
  userId: string;
  username: string;
  displayName: string;
  role: "MANAGER" | "CASHIER";
  active: boolean;
  mustChangePassword: boolean;
  createdAt: string;
}

let activeSessionToken: string | null = null;

export function setSessionToken(token: string | null) {
  activeSessionToken = token;
}

export type ApiMethod = "GET" | "POST" | "PUT" | "PATCH" | "DELETE";

export async function databaseConfigStatus(): Promise<DatabaseConfigStatus> {
  return invoke<DatabaseConfigStatus>("database_config_status");
}

export async function configureDatabase(input: DatabaseConfigInput): Promise<DatabaseConfigStatus> {
  return invoke<DatabaseConfigStatus>("configure_database", {
    host: input.host,
    port: input.port,
    database: input.database,
    runtimeUsername: input.runtimeUsername,
    runtimePassword: input.runtimePassword,
    migratorUsername: input.migratorUsername,
    migratorPassword: input.migratorPassword,
  });
}

export async function apiStatus(): Promise<ApiStatus> {
  return invoke<ApiStatus>("api_status");
}

export async function apiRequest<T>(
  method: ApiMethod,
  path: string,
  body?: unknown,
  idempotencyKey?: string,
): Promise<T> {
  try {
    return await invoke<T>("pos_api_request", {
      method,
      path,
      body: body ?? null,
      idempotencyKey: idempotencyKey ?? null,
      sessionToken: activeSessionToken,
    });
  } catch (error) {
    const message = String(error);
    if (activeSessionToken && message.includes("HTTP 401")) {
      activeSessionToken = null;
      if (typeof window !== "undefined") window.dispatchEvent(new Event("pos:unauthorized"));
    }
    if (activeSessionToken && message.includes("LICENSE_REQUIRED")) {
      if (typeof window !== "undefined") window.dispatchEvent(new Event("pos:license-required"));
    }
    throw error;
  }
}

export const authApi = {
  setupStatus: () => apiRequest<SetupStatus>("GET", "/api/v1/auth/setup-status"),
  bootstrap: (body: { username: string; displayName: string; password: string }) =>
    apiRequest<AuthSession>("POST", "/api/v1/auth/bootstrap", body),
  login: (body: { username: string; password: string }) =>
    apiRequest<AuthSession>("POST", "/api/v1/auth/login", body),
  me: () => apiRequest<CurrentUser>("GET", "/api/v1/auth/me"),
  changePassword: (body: { currentPassword: string; newPassword: string }) =>
    apiRequest<AuthSession>("POST", "/api/v1/auth/change-password", body),
  logout: () => apiRequest<null>("POST", "/api/v1/auth/logout"),
};

export const posApi = {
  licenseStatus: () => apiRequest<LicenseStatus>("GET", "/api/v1/license/status"),
  installLicense: (envelopeJson: string) =>
    apiRequest<LicenseStatus>("POST", "/api/v1/license/install", { envelopeJson }),
  printers: () => apiRequest<LocalPrinter[]>("GET", "/api/v1/printing/printers"),
  printerSettings: () => apiRequest<PrinterSettings>("GET", "/api/v1/printing/settings"),
  updatePrinterSettings: (body: PrinterSettings) =>
    apiRequest<PrinterSettings>("PUT", "/api/v1/printing/settings", body),
  testPrinter: (printerName: string, paperWidthMm: 58 | 80) =>
    apiRequest<PrinterTestResult>("POST", "/api/v1/printing/test", { printerName, paperWidthMm }),
  dispatchPrintJob: (id: string, printerName: string, paperWidthMm: 58 | 80) =>
    apiRequest<PrintJobView>("POST", `/api/v1/printing/jobs/${encodeURIComponent(id)}/dispatch`, { printerName, paperWidthMm }),
  storeSettings: () => apiRequest<StoreSettings>("GET", "/api/v1/settings/store"),
  updateStoreSettings: (body: UpdateStoreSettings) =>
    apiRequest<StoreSettings>("PUT", "/api/v1/settings/store", body),

  categories: () => apiRequest<Category[]>("GET", "/api/v1/catalog/categories"),
  createCategory: (body: { name: string; sortOrder?: number }) =>
    apiRequest<Category>("POST", "/api/v1/catalog/categories", body),
  createProduct: (body: {
    categoryId: string;
    name: string;
    unit: string;
    pricingMode: PricingMode;
    price: number | null;
    stockTracked: boolean;
  }) => apiRequest<Product>("POST", "/api/v1/catalog/products", body),
  deactivateProduct: (id: string) =>
    apiRequest<null>("PATCH", `/api/v1/catalog/products/${encodeURIComponent(id)}/deactivate`),
  products: (query = "") => apiRequest<Product[]>(
    "GET",
    `/api/v1/catalog/products${query ? `?query=${encodeURIComponent(query)}` : ""}`,
  ),
  orders: (limit = 100) => apiRequest<OrderView[]>("GET", `/api/v1/orders?limit=${limit}`),
  order: (id: string) => apiRequest<OrderView>("GET", `/api/v1/orders/${encodeURIComponent(id)}`),
  createOrder: (request: CreateOrderRequest, key: string) =>
    apiRequest<OrderView>("POST", "/api/v1/orders", request, key),
  cancelOrder: (id: string, reason: string) =>
    apiRequest<OrderView>("POST", `/api/v1/orders/${encodeURIComponent(id)}/cancel`, { reason }),
  changePreparationStatus: (id: string, status: PreparationStatus) =>
    apiRequest<OrderView>("PATCH", `/api/v1/orders/${encodeURIComponent(id)}/preparation`, status),
  refundOrder: (id: string, reason: string, refundedBy: string) =>
    apiRequest<OrderView>("POST", `/api/v1/orders/${encodeURIComponent(id)}/refund`, { reason, refundedBy }),
  salesReturn: (id: string) =>
    apiRequest<SalesReturnView | null>("GET", `/api/v1/orders/${encodeURIComponent(id)}/return`),
  returnAndRefund: (id: string, reason: string, lines: SalesReturnLineRequest[], externalRefundsConfirmed: boolean, key: string) =>
    apiRequest<SalesReturnResult>("POST", `/api/v1/orders/${encodeURIComponent(id)}/return`, { reason, lines, externalRefundsConfirmed }, key),
  addPayment: (orderId: string, request: PaymentLine, key: string) =>
    apiRequest<OrderView>("POST", `/api/v1/orders/${encodeURIComponent(orderId)}/payments`, request, key),
  confirmPayment: (orderId: string, paymentId: string, confirmedBy: string) =>
    apiRequest<OrderView>("POST", `/api/v1/orders/${encodeURIComponent(orderId)}/payments/${encodeURIComponent(paymentId)}/confirm`, { confirmedBy }),
  enqueueReprint: (id: string) =>
    apiRequest<PrintJobView>("POST", `/api/v1/orders/${encodeURIComponent(id)}/reprints`),
  printJobs: (limit = 100, status?: string) => {
    const params = new URLSearchParams({ limit: String(limit) });
    if (status) params.set("status", status);
    return apiRequest<PrintJobView[]>("GET", `/api/v1/print-jobs?${params.toString()}`);
  },
  customerDocument: (id: string) =>
    apiRequest<CustomerOrderDocument>("GET", `/api/v1/orders/${encodeURIComponent(id)}/customer-document`),
  activeCashShift: () => apiRequest<CashShift | null>("GET", "/api/v1/cash-shifts/active"),
  openCashShift: (openingCash: number) =>
    apiRequest<CashShift>("POST", "/api/v1/cash-shifts/open", {
      openingCash,
      openedBy: "Local operator",
    }),
  inventory: (lowStockOnly = false) =>
    apiRequest<InventoryBalance[]>("GET", `/api/v1/inventory/balances?lowStockOnly=${lowStockOnly}`),
  revalueInventory: (body: { productId: string; expectedQuantity: number; totalInventoryValue: number; reason: string }) =>
    apiRequest<InventoryBalance>("POST", "/api/v1/inventory/valuation", body),
  diningZones: () => apiRequest<Array<{ id: string; name: string; sortOrder: number; active: boolean }>>("GET", "/api/v1/dining/zones"),
  createDiningZone: (name: string) => apiRequest<unknown>("POST", "/api/v1/dining/zones", { name, sortOrder: 0 }),
  createDiningTable: (body: { zoneId: string; tableNumber: number; label: string; seats: number }) =>
    apiRequest<DiningTable>("POST", "/api/v1/dining/tables", body),
  updateDiningTableStatus: (id: string, status: DiningTable["status"]) =>
    apiRequest<DiningTable>("PATCH", `/api/v1/dining/tables/${encodeURIComponent(id)}/status`, { status }),
  assignOrderToTable: (tableId: string, orderId: string) =>
    apiRequest<DiningTable>("POST", `/api/v1/dining/tables/${encodeURIComponent(tableId)}/orders`, { orderId }),
  transferTableOrder: (tableId: string, targetTableId: string) =>
    apiRequest<DiningTable>("POST", `/api/v1/dining/tables/${encodeURIComponent(tableId)}/transfer`, { targetTableId }),
  unassignedDineInOrders: () =>
    apiRequest<UnassignedDineInOrder[]>("GET", "/api/v1/dining/unassigned-orders"),
  diningTables: () => apiRequest<DiningTable[]>("GET", "/api/v1/dining/tables"),
  salesSummary: (from?: string, to?: string, asOf?: string) => {
    const params = new URLSearchParams();
    if (from) params.set("from", from);
    if (to) params.set("to", to);
    if (asOf) params.set("asOf", asOf);
    return apiRequest<SalesSummary>("GET", `/api/v1/reports/sales/summary?${params.toString()}`);
  },
  profitSummary: (from?: string, to?: string, asOf?: string) => {
    const params = new URLSearchParams();
    if (from) params.set("from", from);
    if (to) params.set("to", to);
    if (asOf) params.set("asOf", asOf);
    return apiRequest<ProfitSummary>("GET", `/api/v1/reports/sales/profit?${params.toString()}`);
  },
  paymentMethods: (from?: string, to?: string, asOf?: string) => {
    const params = new URLSearchParams();
    if (from) params.set("from", from);
    if (to) params.set("to", to);
    if (asOf) params.set("asOf", asOf);
    return apiRequest<PaymentMethodSummary[]>("GET", `/api/v1/reports/sales/payment-methods?${params.toString()}`);
  },
  cashShiftHistory: (from?: string, to?: string, limit = 5000, offset = 0, asOf?: string) => {
    const params = new URLSearchParams({ limit: String(limit), offset: String(offset) });
    if (from) params.set("from", from);
    if (to) params.set("to", to);
    if (asOf) params.set("asOf", asOf);
    return apiRequest<CashShiftReportRow[]>("GET", `/api/v1/reports/cash-shifts?${params.toString()}`);
  },

  productSales: (from?: string, to?: string, limit = 200, offset = 0, asOf?: string) => {
    const params = new URLSearchParams({ limit: String(limit), offset: String(offset) });
    if (from) params.set("from", from);
    if (to) params.set("to", to);
    if (asOf) params.set("asOf", asOf);
    return apiRequest<ProductSalesRow[]>("GET", `/api/v1/reports/sales/products?${params.toString()}`);
  },
  deliveryRiders: (query = "") => apiRequest<DeliveryRider[]>("GET", `/api/v1/delivery/riders${query ? `?query=${encodeURIComponent(query)}` : ""}`),
  createDeliveryRider: (body: { name: string; phone: string; notes?: string }) =>
    apiRequest<DeliveryRider>("POST", "/api/v1/delivery/riders", body),
  deactivateDeliveryRider: (id: string) =>
    apiRequest<null>("PATCH", `/api/v1/delivery/riders/${encodeURIComponent(id)}/deactivate`),
  deliveryAssignment: (orderId: string) =>
    apiRequest<DeliveryAssignment>("GET", `/api/v1/orders/${encodeURIComponent(orderId)}/delivery`),
  assignDeliveryRider: (orderId: string, body: { riderId: string | null; address: string; phone: string }) =>
    apiRequest<DeliveryAssignment>("PUT", `/api/v1/orders/${encodeURIComponent(orderId)}/delivery`, body),
  staff: () => apiRequest<StaffUser[]>("GET", "/api/v1/users"),
  createStaff: (body: { username: string; displayName: string; temporaryPassword: string; role: "MANAGER" | "CASHIER" }) =>
    apiRequest<StaffUser>("POST", "/api/v1/users", body),
  deactivateStaff: (id: string) =>
    apiRequest<null>("PATCH", `/api/v1/users/${encodeURIComponent(id)}/deactivate`),
  suppliers: () => apiRequest<Supplier[]>("GET", "/api/v1/suppliers"),
  createSupplier: (body: { name: string; phone?: string; email?: string; notes?: string }) =>
    apiRequest<Supplier>("POST", "/api/v1/suppliers", body),
  purchases: (limit = 100) => apiRequest<PurchaseView[]>("GET", `/api/v1/purchases?limit=${limit}`),
  purchaseReport: (from: string, to: string, limit = 5000, offset = 0, asOf?: string) => {
    const params = new URLSearchParams({ from, to, limit: String(limit), offset: String(offset) });
    if (asOf) params.set("asOf", asOf);
    return apiRequest<PurchaseReportRow[]>("GET", `/api/v1/reports/purchases?${params.toString()}`);
  },
  createPurchase: (body: unknown, key: string) =>
    apiRequest<PurchaseView>("POST", "/api/v1/purchases", body, key),
  supplierPayment: (purchaseId: string, body: { amount: number; method: PaymentMethod; recordedBy: string }, key: string) =>
    apiRequest<unknown>("POST", `/api/v1/purchases/${encodeURIComponent(purchaseId)}/payments`, body, key),
  expenses: (limit = 100) => apiRequest<ExpenseView[]>("GET", `/api/v1/expenses?limit=${limit}`),
  expensesByRange: (from?: string, to?: string, limit = 5000, offset = 0, asOf?: string) => {
    const params = new URLSearchParams({ limit: String(limit), offset: String(offset) });
    if (from) params.set("from", from);
    if (to) params.set("to", to);
    if (asOf) params.set("asOf", asOf);
    return apiRequest<ExpenseView[]>("GET", `/api/v1/expenses?${params.toString()}`);
  },
  createExpense: (body: unknown, key: string) =>
    apiRequest<ExpenseView>("POST", "/api/v1/expenses", body, key),
  cashMovements: (shiftId: string) =>
    apiRequest<CashMovement[]>("GET", `/api/v1/cash-shifts/${encodeURIComponent(shiftId)}/movements?limit=200`),
  addCashMovement: (body: { type: "CASH_IN" | "CASH_OUT"; amount: number; description: string; createdBy: string }) =>
    apiRequest<CashMovement>("POST", "/api/v1/cash-shifts/movements", body),
  closeCashShift: (shiftId: string, countedCash: number) =>
    apiRequest<CashShift>("POST", `/api/v1/cash-shifts/${encodeURIComponent(shiftId)}/close`, {
      countedCash,
      closedBy: "Local operator",
    }),
};
