package com.society.module.cashbook.dto;

import com.society.module.cashbook.entity.CashBookEntryType;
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
public class CashBookEntryRequest {

    @NotNull(message = "Entry type is required")
    private CashBookEntryType entryType;

    @NotNull(message = "Date is required")
    private LocalDate entryDate;

    @NotNull(message = "Amount is required")
    @PositiveOrZero(message = "Amount cannot be negative")
    private BigDecimal amount;

    @Size(max = 50)
    private String category;

    @Size(max = 500)
    private String description;

    @Size(max = 150)
    private String payeeName;

    @Size(max = 50)
    private String billNumber;

    @Size(max = 100)
    private String bankName;

    @Size(max = 100)
    private String referenceNumber;
}
