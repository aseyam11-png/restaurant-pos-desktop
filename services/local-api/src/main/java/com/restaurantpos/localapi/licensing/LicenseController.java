package com.restaurantpos.localapi.licensing;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.auth.CurrentActor;
import com.restaurantpos.localapi.licensing.LicenseDtos.InstallLicenseRequest;
import com.restaurantpos.localapi.licensing.LicenseDtos.LicenseStatus;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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

    @PostMapping("/install")
    public LicenseStatus install(@Valid @RequestBody InstallLicenseRequest request) {
        if (!"OWNER".equals(CurrentActor.role())) {
            throw PosException.forbidden("Only the owner can install or renew the commercial license.");
        }
        return service.installSignedLicense(request.envelopeJson());
    }
}
