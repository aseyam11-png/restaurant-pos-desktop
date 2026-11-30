package com.restaurantpos.localapi.printing;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.print.PageFormat;
import java.awt.print.Paper;
import java.awt.print.PrinterException;
import java.awt.print.PrinterJob;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import javax.print.PrintService;
import javax.print.PrintServiceLookup;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.printing.PrinterDtos.PrinterView;

import org.springframework.stereotype.Component;

@Component
public class JavaxPrintTransport implements LocalPrintTransport {
    private static final double POINTS_PER_MM = 72.0 / 25.4;

    @Override
    public List<PrinterView> listPrinters() {
        PrintService defaultService = PrintServiceLookup.lookupDefaultPrintService();
        return java.util.Arrays.stream(PrintServiceLookup.lookupPrintServices(null, null))
            .map(service -> new PrinterView(
                service.getName(),
                defaultService != null && defaultService.getName().equals(service.getName())
            ))
            .sorted(Comparator.comparing(PrinterView::name, String.CASE_INSENSITIVE_ORDER))
            .toList();
    }

    @Override
    public void print(String printerName, int paperWidthMm, List<String> lines) throws PrinterException {
        validateWidth(paperWidthMm);
        PrintService selected = java.util.Arrays.stream(PrintServiceLookup.lookupPrintServices(null, null))
            .filter(service -> service.getName().equals(printerName))
            .findFirst()
            .orElseThrow(() -> PosException.notFound("The selected operating-system printer is not installed."));

        PrinterJob job = PrinterJob.getPrinterJob();
        job.setPrintService(selected);
        job.setJobName("Restaurant POS receipt");
        PageFormat page = job.defaultPage();
        Paper paper = new Paper();
        double width = paperWidthMm * POINTS_PER_MM;
        double height = Math.max(220, (lines.size() * 18.0) + 48.0);
        double margin = 3.0 * POINTS_PER_MM;
        paper.setSize(width, height);
        paper.setImageableArea(margin, margin, width - (margin * 2), height - (margin * 2));
        page.setPaper(paper);
        page.setOrientation(PageFormat.PORTRAIT);
        job.setPrintable((graphics, format, pageIndex) -> {
            if (pageIndex > 0) return java.awt.print.Printable.NO_SUCH_PAGE;
            Graphics2D canvas = (Graphics2D) graphics.create();
            try {
                canvas.setColor(Color.BLACK);
                canvas.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, paperWidthMm == 58 ? 8 : 9));
                Font bold = new Font(Font.SANS_SERIF, Font.BOLD, paperWidthMm == 58 ? 9 : 10);
                double x = format.getImageableX();
                double y = format.getImageableY();
                double maxWidth = format.getImageableWidth();
                double baseline = y + 12;
                for (int index = 0; index < lines.size(); index++) {
                    String line = lines.get(index) == null ? "" : lines.get(index);
                    if (index == 0 || line.startsWith("الإجمالي")) canvas.setFont(bold);
                    else canvas.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, paperWidthMm == 58 ? 8 : 9));
                    drawWrapped(canvas, line, x, baseline, maxWidth);
                    baseline += line.startsWith("--------------------------------") ? 9 : 15;
                }
            } finally {
                canvas.dispose();
            }
            return java.awt.print.Printable.PAGE_EXISTS;
        }, page);
        job.print();
    }

    private static void drawWrapped(Graphics2D graphics, String text, double x, double baseline, double maxWidth) {
        if (text.isEmpty()) return;
        StringBuilder current = new StringBuilder();
        for (String word : text.split("\\s+")) {
            String candidate = current.isEmpty() ? word : current + " " + word;
            if (graphics.getFontMetrics().stringWidth(candidate) <= maxWidth || current.isEmpty()) {
                current.setLength(0);
                current.append(candidate);
            } else {
                graphics.drawString(current.toString(), (float) x, (float) baseline);
                baseline += graphics.getFontMetrics().getHeight();
                current.setLength(0);
                current.append(word);
            }
        }
        if (!current.isEmpty()) graphics.drawString(current.toString(), (float) x, (float) baseline);
    }

    public static void validateWidth(int paperWidthMm) {
        if (paperWidthMm != 58 && paperWidthMm != 80) {
            throw PosException.badRequest("INVALID_PAPER_WIDTH", "Thermal paper width must be 58 mm or 80 mm.");
        }
    }
}
