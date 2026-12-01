package com.restaurantpos.localapi.security;

import java.util.List;

import com.restaurantpos.localapi.auth.AuthService;
import com.restaurantpos.localapi.licensing.LicenseDtos.LicenseStatus;
import com.restaurantpos.localapi.licensing.LicenseService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LocalTokenFilterTest {
    private static final String LOCAL_TOKEN = "test-local-api-token";

    @AfterEach
    void clearActor() {
        com.restaurantpos.localapi.auth.CurrentActor.clear();
    }

    @Test
    void renewalEndpointBypassesOnlyLicenseGateAndStillRequiresUserAuthentication() throws Exception {
        AuthService auth = mock(AuthService.class);
        LicenseService license = mock(LicenseService.class);
        when(license.enforcementRequired()).thenReturn(true);
        when(auth.authenticate("expired-session")).thenReturn(null);

        LocalTokenFilter filter = new LocalTokenFilter(LOCAL_TOKEN, auth, license);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/license/install");
        request.addHeader("X-POS-Local-Token", LOCAL_TOKEN);
        request.addHeader("Authorization", "Bearer expired-session");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(401, response.getStatus());
        verify(license, never()).status();
        verify(auth).authenticate("expired-session");
    }

    @Test
    void expiredLicenseBlocksNormalBusinessApiBeforeSessionAuthentication() throws Exception {
        AuthService auth = mock(AuthService.class);
        LicenseService license = mock(LicenseService.class);
        when(license.enforcementRequired()).thenReturn(true);
        when(license.status()).thenReturn(new LicenseStatus(
            "EXPIRED", "license-1", "Test Shop", "SUBSCRIPTION",
            null, List.of(), "The signed license has expired.", true
        ));

        LocalTokenFilter filter = new LocalTokenFilter(LOCAL_TOKEN, auth, license);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/settings/store");
        request.addHeader("X-POS-Local-Token", LOCAL_TOKEN);
        request.addHeader("Authorization", "Bearer owner-session");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(403, response.getStatus());
        verify(license).status();
        verifyNoInteractions(auth);
    }
}
