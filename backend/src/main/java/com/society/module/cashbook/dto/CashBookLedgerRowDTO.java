package com.society.module.cashbook.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One row of the running-balance cash book: receipt or payment plus balance after it. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CashBookLedgerRowDTO {
    private Long entryId;
    private String entryNumber;
    private LocalDate entryDate;
    private String entryType;
    private String entryTypeLabel;
    private String particulars;
    private String referenceNumber;
    /** Cash received (Dr side); zero for payments. */
    private BigDecimal receipt;
    /** Cash paid (Cr side); zero for receipts. */
    private BigDecimal payment;
    private BigDecimal balance;
}
