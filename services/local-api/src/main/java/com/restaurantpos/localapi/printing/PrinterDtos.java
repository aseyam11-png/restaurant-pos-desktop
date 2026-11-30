package com.restaurantpos.localapi.printing;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public final class PrinterDtos {
    private PrinterDtos() {}

    public record PrinterView(String name, boolean defaultPrinter) {}

    public record PrinterTestRequest(
        @NotBlank @Pattern(regexp = ".{1,240}") String printerName,
        @NotNull Integer paperWidthMm
    ) {}

    public record DispatchPrintRequest(
        @NotBlank @Pattern(regexp = ".{1,240}") String printerName,
        @NotNull Integer paperWidthMm
    ) {}

    public record PrinterTestResult(
        boolean acceptedByOperatingSystem,
        String printerName,
        int paperWidthMm,
        String status,
        String message
    ) {}
}
