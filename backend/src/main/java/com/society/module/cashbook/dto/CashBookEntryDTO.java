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
public class CashBookEntryDTO {
    private Long entryId;
    private String entryNumber;
    private LocalDate entryDate;
    private String entryType;
    private String entryTypeLabel;
    /** true = cash IN (receipt), false = cash OUT (payment). */
    private boolean inflow;
    private BigDecimal amount;
    private String category;
    private String categoryName;
    private String description;
    private String payeeName;
    private String billNumber;
    private String bankName;
    private String referenceNumber;
    private String status;
    private String cancellationReason;
    private String cancelledBy;
    private LocalDateTime cancelledOn;
    private String financialYear;
    private Long reconciliationId;
    private String createdBy;
    private LocalDateTime createdOn;
    private String modifiedBy;
    private LocalDateTime modifiedOn;
}
