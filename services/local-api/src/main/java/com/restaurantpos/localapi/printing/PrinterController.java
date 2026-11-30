package com.restaurantpos.localapi.printing;

import java.util.List;
import java.util.UUID;

import com.restaurantpos.localapi.orders.OrderDtos.PrintJobView;
import com.restaurantpos.localapi.printing.PrinterDtos.*;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/printing")
public class PrinterController {
    private final PrinterService service;

    public PrinterController(PrinterService service) {
        this.service = service;
    }

    @GetMapping("/printers")
    public List<PrinterView> printers() {
        return service.listPrinters();
    }

    @PostMapping("/test")
    public PrinterTestResult test(@Valid @RequestBody PrinterTestRequest request) {
        return service.testPrinter(request);
    }

    @PostMapping("/jobs/{id}/dispatch")
    public PrintJobView dispatch(
        @PathVariable UUID id,
        @Valid @RequestBody DispatchPrintRequest request
    ) {
        return service.dispatch(id, request);
    }
}
