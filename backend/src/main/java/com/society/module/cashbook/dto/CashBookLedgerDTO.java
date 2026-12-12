package com.society.module.cashbook.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Cash book for a period: opening + receipts - payments = closing (always tallies). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CashBookLedgerDTO {
    private LocalDate startDate;
    private LocalDate endDate;
    private BigDecimal openingBalance;
    private BigDecimal totalReceipts;
    private BigDecimal totalPayments;
    private BigDecimal closingBalance;
    private List<CashBookLedgerRowDTO> rows;
}
