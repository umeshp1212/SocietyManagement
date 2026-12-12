package com.society.module.cashbook.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CashBookReconciliationRequest {

    @NotNull(message = "Date is required")
    private LocalDate reconDate;

    @NotNull(message = "Counted cash is required")
    @PositiveOrZero(message = "Counted cash cannot be negative")
    private BigDecimal physicalCash;

    /** Required when counted cash differs from the book balance. */
    @Size(max = 500)
    private String remarks;

    /** When true and there is a difference, a shortage/excess entry is posted so the book matches the count. */
    private boolean postAdjustment;
}
