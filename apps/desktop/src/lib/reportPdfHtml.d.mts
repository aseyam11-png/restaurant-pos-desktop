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

export interface ReportPdfInput {
  summary: SalesSummary;
  profit: ProfitSummary;
  currency: string;
  paymentMethods: PaymentMethodSummary[];
  products: ProductSalesRow[];
  purchases: PurchaseReportRow[];
  suppliers: Supplier[];
  expenses: ExpenseView[];
  shifts: CashShiftReportRow[];
}

export function buildReportPdfHtml(input: ReportPdfInput): string;
