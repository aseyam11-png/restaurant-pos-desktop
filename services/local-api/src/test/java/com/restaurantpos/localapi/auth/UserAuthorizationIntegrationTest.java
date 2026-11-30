package com.restaurantpos.localapi.auth;

import java.math.BigDecimal;
import java.util.UUID;

import tools.jackson.databind.ObjectMapper;
import com.restaurantpos.localapi.auth.AuthDtos.*;
import com.restaurantpos.localapi.catalog.CatalogDtos.CreateCategoryRequest;
import com.restaurantpos.localapi.catalog.CatalogDtos.CreateProductRequest;
import com.restaurantpos.localapi.catalog.CatalogDtos.PricingMode;
import com.restaurantpos.localapi.catalog.CatalogService;
import com.restaurantpos.localapi.cash.CashShiftDtos.OpenShiftRequest;
import com.restaurantpos.localapi.orders.OrderDtos;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "pos.security.local-token=integration-test-token")
@AutoConfigureMockMvc
@Transactional
class UserAuthorizationIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private AuthService auth;
    @Autowired private CatalogService catalog;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void allBusinessRequestsRequireALocalUserSession() throws Exception {
        mvc.perform(get("/api/v1/catalog/products")
            .header("X-POS-Local-Token", "integration-test-token"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void cashierCanReadCatalogButCannotManagePurchasesOrUsers() throws Exception {
        String ownerName = "owner_" + UUID.randomUUID().toString().substring(0, 8);
        auth.bootstrap(new BootstrapRequest(ownerName, "Owner", "A-Strong-Password-2026"));
        String cashierName = "cashier_" + UUID.randomUUID().toString().substring(0, 8);
        auth.createStaff(new CreateStaffRequest(
            cashierName, "Front Cashier", "A-Temporary-Password-2026", StaffRole.CASHIER
        ));
        var firstLogin = auth.login(new LoginRequest(cashierName, "A-Temporary-Password-2026"));
        String token = auth.changePassword(firstLogin.accessToken(),
            new ChangePasswordRequest("A-Temporary-Password-2026", "A-New-Strong-Password-2026")).accessToken();

        mvc.perform(get("/api/v1/catalog/products")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());

        mvc.perform(get("/api/v1/users")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token))
            .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/catalog/categories")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(new CreateCategoryRequest("Forbidden Category", 0))))
            .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/purchases")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
            .andExpect(status().isForbidden());
    }

    @Test
    void businessActorComesFromTheAuthenticatedSessionNotTheRequestBody() throws Exception {
        String ownerName = "owner_" + UUID.randomUUID().toString().substring(0, 8);
        var ownerSession = auth.bootstrap(new BootstrapRequest(
            ownerName,
            "Trusted Owner",
            "A-Strong-Password-2026"
        ));
        String cashierName = "drawer_" + UUID.randomUUID().toString().substring(0, 8);
        auth.createStaff(new CreateStaffRequest(
            cashierName, "Authenticated Cashier", "A-Temporary-Password-2026", StaffRole.CASHIER
        ));
        var firstLogin = auth.login(new LoginRequest(cashierName, "A-Temporary-Password-2026"));
        String token = auth.changePassword(firstLogin.accessToken(),
            new ChangePasswordRequest("A-Temporary-Password-2026", "A-New-Strong-Password-2026")).accessToken();

        mvc.perform(post("/api/v1/cash-shifts/open")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(new OpenShiftRequest(new BigDecimal("25.00"), "Forged Owner"))))
            .andExpect(status().isOk());

        String openedBy = jdbc.queryForObject(
            "SELECT opened_by FROM cash_shifts ORDER BY opened_at DESC LIMIT 1",
            String.class
        );
        assertEquals("Authenticated Cashier", openedBy);
        assertNotEquals("Forged Owner", openedBy);

        var category = catalog.createCategory(new CreateCategoryRequest("Audit " + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Wallet audit item", "piece", PricingMode.FIXED,
            new BigDecimal("7.00"), false
        ));
        String customerName = "Audit Customer " + UUID.randomUUID();
        var orderRequest = new OrderDtos.CreateOrderRequest(
            customerName,
            OrderDtos.OrderType.TAKEAWAY,
            java.util.List.of(new OrderDtos.OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            "ILS",
            java.util.List.of(new OrderDtos.PaymentRequest(
                OrderDtos.PaymentMethod.WALLET, new BigDecimal("7.00"), "0590000000"
            ))
        );

        mvc.perform(post("/api/v1/orders")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(orderRequest)))
            .andExpect(status().isCreated());

        UUID orderId = jdbc.queryForObject(
            "SELECT id FROM orders WHERE customer_name = ?",
            UUID.class,
            customerName
        );
        UUID paymentId = jdbc.queryForObject(
            "SELECT id FROM payments WHERE order_id = ? AND status = 'PENDING_CONFIRMATION'",
            UUID.class,
            orderId
        );

        // The cashier may create orders and collect money, but cannot confirm an
        // external transfer, cancel a sale, or issue a refund through direct API calls.
        mvc.perform(post("/api/v1/orders/" + orderId + "/payments/" + paymentId + "/confirm")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(new OrderDtos.ConfirmPaymentRequest("Forged Owner"))))
            .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/orders/" + orderId + "/cancel")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(new OrderDtos.CancelOrderRequest("Cashier attempted cancellation"))))
            .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/orders/" + orderId + "/refund")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(new OrderDtos.RefundOrderRequest("Cashier attempted refund", "Forged Owner"))))
            .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/orders/" + orderId + "/payments/" + paymentId + "/confirm")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + ownerSession.accessToken())
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(new OrderDtos.ConfirmPaymentRequest("Forged Owner"))))
            .andExpect(status().isOk());

        String confirmedBy = jdbc.queryForObject(
            "SELECT confirmed_by FROM payments WHERE id = ?",
            String.class,
            paymentId
        );
        String paymentAuditActor = jdbc.queryForObject(
            "SELECT actor FROM audit_events WHERE aggregate_id = ? AND event_type = 'PAYMENT_CONFIRMED'",
            String.class,
            orderId
        );
        assertEquals("Trusted Owner", confirmedBy);
        assertEquals("Trusted Owner", paymentAuditActor);
        assertNotEquals("Forged Owner", confirmedBy);

        // Cashiers retain the ability to create orders and add later payments.
        String laterCustomer = "Later Payment Customer " + UUID.randomUUID();
        var unpaidOrderRequest = new OrderDtos.CreateOrderRequest(
            laterCustomer,
            OrderDtos.OrderType.DELIVERY,
            java.util.List.of(new OrderDtos.OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            "ILS",
            java.util.List.of()
        );
        mvc.perform(post("/api/v1/orders")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(unpaidOrderRequest)))
            .andExpect(status().isCreated());

        UUID unpaidOrderId = jdbc.queryForObject(
            "SELECT id FROM orders WHERE customer_name = ?",
            UUID.class,
            laterCustomer
        );
        mvc.perform(post("/api/v1/orders/" + unpaidOrderId + "/payments")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + token)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(new OrderDtos.PaymentRequest(
                OrderDtos.PaymentMethod.CASH, new BigDecimal("7.00"), null
            ))))
            .andExpect(status().isOk());

        assertEquals("PAID", jdbc.queryForObject(
            "SELECT payment_status FROM orders WHERE id = ?",
            String.class,
            unpaidOrderId
        ));
    }
    @Test
    void temporaryPasswordMustBeChangedBeforeProtectedEndpointsAreAvailable() throws Exception {
        auth.bootstrap(new BootstrapRequest(
            "owner_" + UUID.randomUUID().toString().substring(0, 8),
            "Owner", "A-Strong-Password-2026"
        ));
        String cashierName = "first_" + UUID.randomUUID().toString().substring(0, 8);
        auth.createStaff(new CreateStaffRequest(
            cashierName, "First Login Cashier", "A-Temporary-Password-2026", StaffRole.CASHIER
        ));
        String temporaryToken = auth.login(
            new LoginRequest(cashierName, "A-Temporary-Password-2026")
        ).accessToken();

        mvc.perform(get("/api/v1/catalog/products")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + temporaryToken))
            .andExpect(status().isForbidden());

        String body = mapper.writeValueAsString(new ChangePasswordRequest(
            "A-Temporary-Password-2026", "A-New-Strong-Password-2026"
        ));
        String response = mvc.perform(post("/api/v1/auth/change-password")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + temporaryToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        String newToken = mapper.readTree(response).get("accessToken").asText();
        assertFalse(newToken.isBlank());

        mvc.perform(get("/api/v1/catalog/products")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + newToken))
            .andExpect(status().isOk());
    }

}
