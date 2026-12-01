import type {
  CashShiftReportRow,
  ExpenseView,
  PaymentMethodSummary,
  ProfitSummary,
  ProductSalesRow,
  PurchaseReportRow,
  SalesSummary,
  Supplier,
} from "./posApi";

export interface ReportWorkbookInput {
  summary: SalesSummary;
  currency: string;
  paymentMethods: PaymentMethodSummary[];
  profit: ProfitSummary;
  products: ProductSalesRow[];
  purchases: PurchaseReportRow[];
  suppliers: Supplier[];
  expenses: ExpenseView[];
  shifts: CashShiftReportRow[];
}

export function buildReportWorkbook(input: ReportWorkbookInput): unknown;
export function exportReportWorkbook(input: ReportWorkbookInput): void;
