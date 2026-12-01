package com.restaurantpos.localapi.licensing;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.auth.AuthDtos.CurrentUser;
import com.restaurantpos.localapi.auth.CurrentActor;
import com.restaurantpos.localapi.licensing.LicenseDtos.InstallLicenseRequest;
import com.restaurantpos.localapi.licensing.LicenseDtos.LicenseStatus;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LicenseControllerTest {
    @AfterEach
    void clearActor() {
        CurrentActor.clear();
    }

    @Test
    void onlyOwnerCanInstallOrRenewLicense() {
        LicenseService service = mock(LicenseService.class);
        LicenseController controller = new LicenseController(service);
        CurrentActor.set(new CurrentUser(
            UUID.randomUUID(), "manager", "Manager", "MANAGER",
            OffsetDateTime.now().plusHours(1), false
        ));

        assertThrows(PosException.class, () -> controller.install(
            new InstallLicenseRequest("{\"payloadBase64\":\"x\",\"signatureBase64\":\"y\"}")
        ));
        verifyNoInteractions(service);
    }

    @Test
    void ownerCanInstallSignedLicense() {
        LicenseService service = mock(LicenseService.class);
        LicenseController controller = new LicenseController(service);
        LicenseStatus valid = new LicenseStatus(
            "VALID", "license-1", "Customer", "SUBSCRIPTION",
            OffsetDateTime.now().plusDays(30), List.of("POS"), "valid", true
        );
        when(service.installSignedLicense("{\"signed\":true}")).thenReturn(valid);
        CurrentActor.set(new CurrentUser(
            UUID.randomUUID(), "owner", "Owner", "OWNER",
            OffsetDateTime.now().plusHours(1), false
        ));

        assertSame(valid, controller.install(new InstallLicenseRequest("{\"signed\":true}")));
        verify(service).installSignedLicense("{\"signed\":true}");
    }
}
