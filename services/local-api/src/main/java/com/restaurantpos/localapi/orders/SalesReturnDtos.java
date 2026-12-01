package com.restaurantpos.localapi.orders;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class SalesReturnDtos {
    private SalesReturnDtos() {}

    public enum ReturnDisposition {
        RESTOCK,
        WRITE_OFF,
        NOT_TRACKED
    }

    public record SalesReturnLineRequest(
        @NotNull UUID orderLineId,
        @NotNull ReturnDisposition disposition
    ) {}

    public record CreateSalesReturnRequest(
        @NotBlank @Size(max = 240) String reason,
        boolean externalRefundsConfirmed,
        @NotNull @Size(max = 100) List<@Valid SalesReturnLineRequest> lines
    ) {}

    public record SalesReturnLineView(
        UUID orderLineId,
        UUID productId,
        String productName,
        String unit,
        BigDecimal quantity,
        boolean stockTracked,
        ReturnDisposition disposition,
        BigDecimal inventoryCostValue
    ) {}

    public record SalesReturnView(
        UUID id,
        long returnNumber,
        UUID orderId,
        String reason,
        BigDecimal salesReversedBeforeTax,
        BigDecimal taxReversed,
        boolean externalRefundsConfirmed,
        String externalRefundsConfirmedBy,
        OffsetDateTime externalRefundsConfirmedAt,
        String createdBy,
        OffsetDateTime createdAt,
        List<SalesReturnLineView> lines
    ) {}

    public record SalesReturnResult(
        SalesReturnView salesReturn,
        OrderDtos.OrderView order
    ) {}
}
