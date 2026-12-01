package com.restaurantpos.localapi.printing;

import java.util.List;

import com.restaurantpos.localapi.printing.PrinterDtos.PrinterView;

public interface LocalPrintTransport {
    List<PrinterView> listPrinters();
    void print(String printerName, int paperWidthMm, List<String> lines) throws Exception;
}
