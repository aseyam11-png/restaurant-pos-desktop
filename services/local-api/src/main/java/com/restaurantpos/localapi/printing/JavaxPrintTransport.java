package com.restaurantpos.localapi.printing;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.print.PageFormat;
import java.awt.print.Paper;
import java.awt.print.PrinterException;
import java.awt.print.PrinterJob;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import javax.print.PrintService;
import javax.print.PrintServiceLookup;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.printing.PrinterDtos.PrinterView;

import org.springframework.stereotype.Component;

@Component
public class JavaxPrintTransport implements LocalPrintTransport {
    private static final double POINTS_PER_MM = 72.0 / 25.4;
    private static final double LINE_GAP = 2.0;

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

        int fontSize = paperWidthMm == 58 ? 8 : 9;
        Font plainFont = new Font(Font.SANS_SERIF, Font.PLAIN, fontSize);
        Font boldFont = new Font(Font.SANS_SERIF, Font.BOLD, fontSize + 1);
        double width = paperWidthMm * POINTS_PER_MM;
        double margin = 3.0 * POINTS_PER_MM;
        double printableWidth = width - (margin * 2);
        double contentHeight = measureContentHeight(lines, printableWidth, plainFont, boldFont);
        double height = Math.max(220, contentHeight + (margin * 2) + 20);

        PrinterJob job = PrinterJob.getPrinterJob();
        job.setPrintService(selected);
        job.setJobName("Restaurant POS receipt");
        PageFormat page = job.defaultPage();
        Paper paper = new Paper();
        paper.setSize(width, height);
        paper.setImageableArea(margin, margin, printableWidth, height - (margin * 2));
        page.setPaper(paper);
        page.setOrientation(PageFormat.PORTRAIT);
        job.setPrintable((graphics, format, pageIndex) -> {
            if (pageIndex > 0) return java.awt.print.Printable.NO_SUCH_PAGE;
            Graphics2D canvas = (Graphics2D) graphics.create();
            try {
                canvas.setColor(Color.BLACK);
                double x = format.getImageableX();
                double baseline = format.getImageableY() + 12;
                double maxWidth = format.getImageableWidth();
                for (int index = 0; index < lines.size(); index++) {
                    String line = lines.get(index) == null ? "" : lines.get(index);
                    canvas.setFont(isEmphasizedLine(index, line) ? boldFont : plainFont);
                    baseline = drawWrapped(canvas, line, x, baseline, maxWidth);
                }
            } finally {
                canvas.dispose();
            }
            return java.awt.print.Printable.PAGE_EXISTS;
        }, page);
        job.print();
    }

    private static double measureContentHeight(
        List<String> lines,
        double maxWidth,
        Font plainFont,
        Font boldFont
    ) {
        BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            double total = 0;
            for (int index = 0; index < lines.size(); index++) {
                String line = lines.get(index) == null ? "" : lines.get(index);
                graphics.setFont(isEmphasizedLine(index, line) ? boldFont : plainFont);
                FontMetrics metrics = graphics.getFontMetrics();
                total += wrapLines(line, maxWidth, metrics).size() * (metrics.getHeight() + LINE_GAP);
            }
            return total;
        } finally {
            graphics.dispose();
        }
    }

    private static boolean isEmphasizedLine(int index, String line) {
        return index == 0 || line.startsWith("الإجمالي");
    }

    private static double drawWrapped(
        Graphics2D graphics,
        String text,
        double x,
        double baseline,
        double maxWidth
    ) {
        FontMetrics metrics = graphics.getFontMetrics();
        List<String> wrapped = wrapLines(text, maxWidth, metrics);
        for (String row : wrapped) {
            if (!row.isEmpty()) graphics.drawString(row, (float) x, (float) baseline);
            baseline += metrics.getHeight() + LINE_GAP;
        }
        return baseline;
    }

    static List<String> wrapLines(String text, double maxWidth, FontMetrics metrics) {
        if (text == null || text.isEmpty()) return List.of("");
        if (maxWidth <= 0) throw new IllegalArgumentException("Printable width must be positive.");

        List<String> output = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : text.split("\\s+")) {
            if (word.isEmpty()) continue;
            String candidate = current.isEmpty() ? word : current + " " + word;
            if (metrics.stringWidth(candidate) <= maxWidth) {
                current.setLength(0);
                current.append(candidate);
                continue;
            }

            if (!current.isEmpty()) {
                output.add(current.toString());
                current.setLength(0);
            }

            if (metrics.stringWidth(word) <= maxWidth) {
                current.append(word);
                continue;
            }

            // Long unbroken tokens must not be clipped outside the thermal imageable area.
            // BreakIterator keeps Unicode grapheme clusters together where possible.
            BreakIterator iterator = BreakIterator.getCharacterInstance(Locale.ROOT);
            iterator.setText(word);
            StringBuilder fragment = new StringBuilder();
            int start = iterator.first();
            for (int end = iterator.next(); end != BreakIterator.DONE; start = end, end = iterator.next()) {
                String cluster = word.substring(start, end);
                String fragmentCandidate = fragment + cluster;
                if (!fragment.isEmpty() && metrics.stringWidth(fragmentCandidate) > maxWidth) {
                    output.add(fragment.toString());
                    fragment.setLength(0);
                }
                fragment.append(cluster);
            }
            if (!fragment.isEmpty()) current.append(fragment);
        }

        if (!current.isEmpty()) output.add(current.toString());
        return output.isEmpty() ? List.of("") : List.copyOf(output);
    }

    public static void validateWidth(int paperWidthMm) {
        if (paperWidthMm != 58 && paperWidthMm != 80) {
            throw PosException.badRequest("INVALID_PAPER_WIDTH", "Thermal paper width must be 58 mm or 80 mm.");
        }
    }
}
