package com.society.module.cashbook.dto;

import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Only descriptive fields can be corrected after posting. Amount, date and type are
 * immutable so the book can never silently stop tallying - cancel and re-enter instead.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CashBookEntryUpdateRequest {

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
