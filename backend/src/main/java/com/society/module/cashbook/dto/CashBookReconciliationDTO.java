package com.society.module.cashbook.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CashBookReconciliationDTO {
    private Long reconciliationId;
    private LocalDate reconDate;
    private BigDecimal bookBalance;
    private BigDecimal physicalCash;
    /** physicalCash - bookBalance (negative = shortage, positive = excess). */
    private BigDecimal difference;
    /** TALLIED, SHORT or EXCESS. */
    private String result;
    private String remarks;
    private Long adjustmentEntryId;
    private String createdBy;
    private LocalDateTime createdOn;
}
