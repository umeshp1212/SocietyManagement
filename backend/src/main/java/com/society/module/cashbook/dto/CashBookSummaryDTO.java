package com.society.module.cashbook.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CashBookSummaryDTO {
    private LocalDate startDate;
    private LocalDate endDate;
    /** False until an opening balance entry has been posted. */
    private boolean openingBalanceSet;
    private LocalDate openingBalanceDate;
    /** Cash in hand at the start of the period. */
    private BigDecimal openingBalance;
    private BigDecimal totalWithdrawn;
    private BigDecimal totalExpenses;
    private BigDecimal totalDeposited;
    private BigDecimal totalAdjustmentsIn;
    private BigDecimal totalAdjustmentsOut;
    /** Cash in hand at the end of the period. */
    private BigDecimal closingBalance;
    /** Cash in hand right now (as of today). */
    private BigDecimal currentBalance;
    /** Withdrawn - Expenses - Deposited over the period, i.e. what remains of the money drawn. */
    private BigDecimal netMovement;
    private LocalDate lastReconciledOn;
    private BigDecimal lastReconciliationDifference;
    private List<CategoryTotal> expenseByCategory;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CategoryTotal {
        private String category;
        private String categoryName;
        private BigDecimal amount;
    }
}
