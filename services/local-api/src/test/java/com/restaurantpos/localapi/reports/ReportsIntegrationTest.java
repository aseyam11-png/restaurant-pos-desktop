package com.restaurantpos.localapi.reports;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.restaurantpos.localapi.auth.AuthDtos.BootstrapRequest;
import com.restaurantpos.localapi.auth.AuthService;
import com.restaurantpos.localapi.catalog.CatalogDtos.CreateCategoryRequest;
import com.restaurantpos.localapi.catalog.CatalogDtos.CreateProductRequest;
import com.restaurantpos.localapi.catalog.CatalogDtos.PricingMode;
import com.restaurantpos.localapi.catalog.CatalogService;
import com.restaurantpos.localapi.cash.CashShiftDtos.OpenShiftRequest;
import com.restaurantpos.localapi.cash.CashShiftService;
import com.restaurantpos.localapi.expenses.ExpenseDtos.CreateExpenseRequest;
import com.restaurantpos.localapi.expenses.ExpenseService;
import com.restaurantpos.localapi.inventory.InventoryDtos.MovementType;
import com.restaurantpos.localapi.inventory.InventoryDtos.RecordMovementRequest;
import com.restaurantpos.localapi.inventory.InventoryService;
import com.restaurantpos.localapi.orders.OrderDtos;
import com.restaurantpos.localapi.orders.OrderService;
import com.restaurantpos.localapi.orders.SalesReturnService;
import com.restaurantpos.localapi.orders.SalesReturnDtos.CreateSalesReturnRequest;
import com.restaurantpos.localapi.orders.SalesReturnDtos.ReturnDisposition;
import com.restaurantpos.localapi.orders.SalesReturnDtos.SalesReturnLineRequest;
import com.restaurantpos.localapi.orders.OrderDtos.PaymentMethod;
import com.restaurantpos.localapi.purchases.PurchaseDtos.CreatePurchaseRequest;
import com.restaurantpos.localapi.purchases.PurchaseDtos.PurchaseLineRequest;
import com.restaurantpos.localapi.purchases.PurchaseService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.nullValue;

@SpringBootTest(properties = "pos.security.local-token=integration-test-token")
@AutoConfigureMockMvc
@Transactional
class ReportsIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private AuthService auth;
    @Autowired private CatalogService catalog;
    @Autowired private CashShiftService cashShifts;
    @Autowired private OrderService orders;
    @Autowired private SalesReturnService salesReturns;
    @Autowired private PurchaseService purchases;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private InventoryService inventory;
    @Autowired private ExpenseService expenses;

    @Test
    void paymentMethodReportSeparatesConfirmedPendingAndRefundedAmounts() throws Exception {
        var owner = auth.bootstrap(new BootstrapRequest(
            "report_owner_" + UUID.randomUUID().toString().substring(0, 8),
            "Report Owner",
            "A-Strong-Password-2026"
        ));
        var category = catalog.createCategory(new CreateCategoryRequest("Report " + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Report product", "piece", PricingMode.FIXED,
            new BigDecimal("12.50"), false
        ));
        cashShifts.open(new OpenShiftRequest(BigDecimal.ZERO, "Ignored request actor"));
        orders.createOrder("report-order-" + UUID.randomUUID(), new OrderDtos.CreateOrderRequest(
            "Report customer",
            OrderDtos.OrderType.TAKEAWAY,
            List.of(new OrderDtos.OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            "ILS",
            List.of(new OrderDtos.PaymentRequest(OrderDtos.PaymentMethod.CASH, new BigDecimal("12.50"), null))
        ));

        String date = LocalDate.now(ZoneId.systemDefault()).toString();
        mvc.perform(get("/api/v1/reports/sales/payment-methods")
            .param("from", date)
            .param("to", date)
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + owner.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].method").value("CASH"))
            .andExpect(jsonPath("$[0].paymentCount").value(1))
            .andExpect(jsonPath("$[0].confirmedAmount").value(12.5))
            .andExpect(jsonPath("$[0].pendingAmount").value(0));

        mvc.perform(get("/api/v1/reports/sales/profit")
            .param("from", date)
            .param("to", date)
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + owner.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.salesCostComplete").value(false))
            .andExpect(jsonPath("$.uncostedSalesLines").value(1))
            .andExpect(jsonPath("$.grossProfitBeforeRefunds").value(nullValue()))
            .andExpect(jsonPath("$.grossProfitAfterRefundsBeforeTax").value(nullValue()))
            .andExpect(jsonPath("$.profitAfterInventoryLossesBeforeTax").value(nullValue()))
            .andExpect(jsonPath("$.operatingResultBeforeTax").value(nullValue()));

        String beforeOrder = java.time.OffsetDateTime.now().minusSeconds(5).toString();
        mvc.perform(get("/api/v1/reports/sales/summary")
            .param("from", date)
            .param("to", date)
            .param("asOf", beforeOrder)
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + owner.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.orders").value(0))
            .andExpect(jsonPath("$.orderValue").value(0.0));

        mvc.perform(get("/api/v1/reports/sales/payment-methods")
            .param("from", date)
            .param("to", date)
            .param("asOf", beforeOrder)
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + owner.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void operatingResultIncludesRefundedSalesCostedInventoryLossAndRecordedExpenses() throws Exception {
        var owner = auth.bootstrap(new BootstrapRequest(
            "profit_owner_" + UUID.randomUUID().toString().substring(0, 8),
            "Profit Owner",
            "A-Strong-Password-2026"
        ));
        var category = catalog.createCategory(new CreateCategoryRequest("Profit " + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Profit tracked item", "piece", PricingMode.FIXED,
            new BigDecimal("20.00"), true
        ));

        cashShifts.open(new OpenShiftRequest(BigDecimal.ZERO, "Profit test"));
        purchases.create("profit-purchase-" + UUID.randomUUID(), new CreatePurchaseRequest(
            null,
            List.of(new PurchaseLineRequest(product.id(), new BigDecimal("2.000"), new BigDecimal("10.00"))),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            null,
            "ILS",
            "Profit test",
            java.time.OffsetDateTime.now(ZoneId.systemDefault())
        ));

        var order = orders.createOrder("profit-order-" + UUID.randomUUID(), new OrderDtos.CreateOrderRequest(
            "Profit customer",
            OrderDtos.OrderType.TAKEAWAY,
            List.of(new OrderDtos.OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            "ILS",
            List.of(new OrderDtos.PaymentRequest(PaymentMethod.CASH, new BigDecimal("20.00"), null))
        ));
        orders.changePreparationStatus(order.id(), OrderDtos.PreparationStatus.IN_PREPARATION);
        orders.changePreparationStatus(order.id(), OrderDtos.PreparationStatus.READY);
        orders.changePreparationStatus(order.id(), OrderDtos.PreparationStatus.DELIVERED);
        salesReturns.returnAndRefund(
            order.id(),
            "profit-sales-return-" + UUID.randomUUID(),
            new CreateSalesReturnRequest(
                "Integration report customer return",
                List.of(new SalesReturnLineRequest(order.lines().get(0).id(), ReturnDisposition.RESTOCK))
            )
        );

        inventory.recordMovement(new RecordMovementRequest(
            product.id(),
            MovementType.WASTE,
            new BigDecimal("-0.500"),
            "Costed waste",
            "Profit test",
            null
        ));
        expenses.create("profit-expense-" + UUID.randomUUID(), new CreateExpenseRequest(
            "Utilities",
            "Recorded operating cost",
            new BigDecimal("2.00"),
            PaymentMethod.WALLET,
            java.time.OffsetDateTime.now(ZoneId.systemDefault()),
            "Profit test"
        ));

        String date = LocalDate.now(ZoneId.systemDefault()).toString();
        mvc.perform(get("/api/v1/reports/sales/profit")
            .param("from", date)
            .param("to", date)
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + owner.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.salesCostComplete").value(true))
            .andExpect(jsonPath("$.salesAfterDiscountBeforeTax").value(20.0))
            .andExpect(jsonPath("$.costOfGoodsSold").value(10.0))
            .andExpect(jsonPath("$.restockedReturnCost").value(10.0))
            .andExpect(jsonPath("$.netCostOfGoodsSold").value(0.0))
            .andExpect(jsonPath("$.refundedSalesBeforeTax").value(20.0))
            .andExpect(jsonPath("$.refundedTax").value(0.0))
            .andExpect(jsonPath("$.netSalesAfterRefundsBeforeTax").value(0.0))
            .andExpect(jsonPath("$.grossProfitAfterRefundsBeforeTax").value(0.0))
            .andExpect(jsonPath("$.inventoryLossCostComplete").value(true))
            .andExpect(jsonPath("$.inventoryLossValue").value(5.0))
            .andExpect(jsonPath("$.profitAfterInventoryLossesBeforeTax").value(-5.0))
            .andExpect(jsonPath("$.recordedOperatingExpenses").value(2.0))
            .andExpect(jsonPath("$.operatingResultBeforeTax").value(-7.0));

        jdbc.update(
            "UPDATE sales_returns SET created_at = now() + INTERVAL '1 day' WHERE order_id = ?",
            order.id()
        );
        jdbc.update(
            "UPDATE payment_refunds SET created_at = now() + INTERVAL '1 day' WHERE order_id = ?",
            order.id()
        );

        String tomorrow = LocalDate.now(ZoneId.systemDefault()).plusDays(1).toString();
        String currentSnapshot = java.time.OffsetDateTime.now(ZoneId.systemDefault()).minusSeconds(1).toString();
        String futureSnapshot = java.time.OffsetDateTime.now(ZoneId.systemDefault()).plusDays(2).toString();

        mvc.perform(get("/api/v1/reports/sales/profit")
            .param("from", date)
            .param("to", date)
            .param("asOf", currentSnapshot)
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + owner.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.salesAfterDiscountBeforeTax").value(20.0))
            .andExpect(jsonPath("$.refundedSalesBeforeTax").value(0.0))
            .andExpect(jsonPath("$.restockedReturnCost").value(0.0))
            .andExpect(jsonPath("$.netCostOfGoodsSold").value(10.0))
            .andExpect(jsonPath("$.operatingResultBeforeTax").value(3.0));

        mvc.perform(get("/api/v1/reports/sales/profit")
            .param("from", tomorrow)
            .param("to", tomorrow)
            .param("asOf", futureSnapshot)
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + owner.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.salesAfterDiscountBeforeTax").value(0.0))
            .andExpect(jsonPath("$.refundedSalesBeforeTax").value(20.0))
            .andExpect(jsonPath("$.refundedTax").value(0.0))
            .andExpect(jsonPath("$.restockedReturnCost").value(10.0))
            .andExpect(jsonPath("$.netCostOfGoodsSold").value(-10.0))
            .andExpect(jsonPath("$.netSalesAfterRefundsBeforeTax").value(-20.0))
            .andExpect(jsonPath("$.grossProfitAfterRefundsBeforeTax").value(-10.0))
            .andExpect(jsonPath("$.recordedOperatingExpenses").value(0.0))
            .andExpect(jsonPath("$.operatingResultBeforeTax").value(-10.0));
    }

    @Test
    void purchaseReportFiltersOnTheSelectedLocalBusinessDateRange() throws Exception {
        var owner = auth.bootstrap(new BootstrapRequest(
            "purchase_report_owner_" + UUID.randomUUID().toString().substring(0, 8),
            "Purchase Report Owner",
            "A-Strong-Password-2026"
        ));
        var category = catalog.createCategory(new CreateCategoryRequest("Purchase report " + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Purchase report item", "piece", PricingMode.FIXED,
            new BigDecimal("3.00"), true
        ));

        var now = java.time.OffsetDateTime.now(ZoneId.systemDefault());
        var included = purchases.create("purchase-report-in-" + UUID.randomUUID(), new CreatePurchaseRequest(
            null,
            List.of(new PurchaseLineRequest(product.id(), BigDecimal.ONE, new BigDecimal("2.00"))),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            null,
            "ILS",
            "Purchase report test",
            now
        ));
        var second = purchases.create("purchase-report-second-" + UUID.randomUUID(), new CreatePurchaseRequest(
            null,
            List.of(new PurchaseLineRequest(product.id(), BigDecimal.ONE, new BigDecimal("2.00"))),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            null,
            "ILS",
            "Purchase report test",
            now.minusMinutes(1)
        ));
        purchases.create("purchase-report-out-" + UUID.randomUUID(), new CreatePurchaseRequest(
            null,
            List.of(new PurchaseLineRequest(product.id(), BigDecimal.ONE, new BigDecimal("2.00"))),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            null,
            "ILS",
            "Purchase report test",
            now.minusDays(2)
        ));

        String date = LocalDate.now(ZoneId.systemDefault()).toString();
        mvc.perform(get("/api/v1/reports/purchases")
            .param("from", date)
            .param("to", date)
            .param("limit", "1")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + owner.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(included.id().toString()))
            .andExpect(jsonPath("$[0].purchaseNumber").value(included.purchaseNumber()))
            .andExpect(jsonPath("$[0].total").value(2.0));

        mvc.perform(get("/api/v1/reports/purchases")
            .param("from", date)
            .param("to", date)
            .param("limit", "1")
            .param("offset", "1")
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + owner.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(second.id().toString()));
    }

    @Test
    void cashShiftReportReturnsOpeningExpectedAndClosedCashFigures() throws Exception {
        var owner = auth.bootstrap(new BootstrapRequest(
            "shift_owner_" + UUID.randomUUID().toString().substring(0, 8),
            "Shift Owner",
            "A-Strong-Password-2026"
        ));
        cashShifts.open(new OpenShiftRequest(new BigDecimal("50.00"), "Ignored request actor"));
        String date = LocalDate.now(ZoneId.systemDefault()).toString();

        mvc.perform(get("/api/v1/reports/cash-shifts")
            .param("from", date)
            .param("to", date)
            .header("X-POS-Local-Token", "integration-test-token")
            .header("Authorization", "Bearer " + owner.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].status").value("OPEN"))
            .andExpect(jsonPath("$[0].openingCash").value(50.0))
            .andExpect(jsonPath("$[0].expectedCash").value(50.0))
            .andExpect(jsonPath("$[0].countedCash").value((Object) null));
    }
}