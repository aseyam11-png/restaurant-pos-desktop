package com.restaurantpos.localapi.licensing;

import com.restaurantpos.localapi.licensing.LicenseDtos.LicenseStatus;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/license")
public class LicenseController {
    private final LicenseService service;

    public LicenseController(LicenseService service) {
        this.service = service;
    }

    @GetMapping("/status")
    public LicenseStatus status() {
        return service.status();
    }
}
