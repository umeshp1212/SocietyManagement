package com.society.module.maintenance.dto;

import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BillDTO {
    private Long billId;
    private Long unitId;
    private String unitNumber;
    private String ownerName;
    /** True when online payment is disabled for this bill's unit. */
    private Boolean onlinePaymentDisabled;
    private Integer billMonth;
    private Integer billYear;
    private String billPeriod;
    private LocalDate billDate;
    private LocalDate dueDate;

    // Current month charges (sum of line items)
    private BigDecimal amount;

    // Arrears tracking (legacy fields, retained for compatibility)
    private BigDecimal previousArrears;
    private BigDecimal interestOnArrears;

    // Itemized arrears breakdown shown to members
    private BigDecimal principalArrears;
    private BigDecimal interestArrears;

    // This month's new interest ("Interest Balance" / "Add: Interest")
    private BigDecimal newInterest;

    // "Less: Receipt" — amount received against the previous month's bill
    private BigDecimal lastReceiptAmount;

    // "Less: Advance Credit Applied" — prepaid credit auto-applied to this bill
    private BigDecimal creditApplied;

    // "Less: Adjustment" — manual credit/waiver applied to this bill
    private BigDecimal adjustment;

    private BigDecimal lateFee;

    // Grand total (Total Due) = amount + principalArrears + interestArrears + lateFee - adjustment
    private BigDecimal totalAmount;

    private BigDecimal paidAmount;
    private BigDecimal balanceAmount;
    private String status;
    private String paymentLink;
    private String cashfreeOrderId;

    // Unit area for display
    private BigDecimal unitAreaSqft;

    // Line items breakdown (loaded on bill detail)
    private List<BillLineItemDTO> lineItems;
}
