import { buildReportPdfHtml, type ReportPdfInput } from "./reportPdfHtml.mjs";

export { buildReportPdfHtml };
export type { ReportPdfInput };

export async function printReportPdf(frame: HTMLIFrameElement, input: ReportPdfInput): Promise<void> {
  const target = frame.contentDocument;
  const childWindow = frame.contentWindow;
  if (!target || !childWindow) throw new Error("تعذر إنشاء مستند الطباعة.");

  target.open();
  target.write(buildReportPdfHtml(input));
  target.close();

  if (target.fonts?.ready) await target.fonts.ready;
  await new Promise<void>((resolve) => requestAnimationFrame(() => resolve()));

  childWindow.addEventListener("afterprint", () => frame.remove(), { once: true });
  childWindow.focus();
  childWindow.print();
}
