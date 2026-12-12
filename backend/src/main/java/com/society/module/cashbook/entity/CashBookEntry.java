package com.society.module.cashbook.entity;

import com.society.common.BaseEntity;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One line of the society's cash book (cash in hand). Entries are never deleted or have their
 * amount/date/type edited: a wrong entry is cancelled (with a reason) and re-entered, which keeps
 * the book auditable.
 */
@Entity
@Table(name = "cash_book_entries", indexes = {
        @Index(name = "idx_cash_book_entry_date", columnList = "entry_date"),
        @Index(name = "idx_cash_book_status", columnList = "status")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CashBookEntry extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "entry_id")
    private Long entryId;

    @Column(name = "entry_number", nullable = false, unique = true, length = 30)
    private String entryNumber;

    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false, length = 30)
    private CashBookEntryType entryType;

    @Column(name = "amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    /** Expense category code (voucher_categories.code) - only for EXPENSE entries. */
    @Column(name = "category", length = 50)
    private String category;

    @Column(name = "description", length = 500)
    private String description;

    /** Who was paid (EXPENSE) or who handled the cash (withdrawal/deposit). */
    @Column(name = "payee_name", length = 150)
    private String payeeName;

    @Column(name = "bill_number", length = 50)
    private String billNumber;

    /** Bank the cash was withdrawn from / deposited to. */
    @Column(name = "bank_name", length = 100)
    private String bankName;

    /** Cheque number / withdrawal slip / ATM or UPI reference for bank movements. */
    @Column(name = "reference_number", length = 100)
    private String referenceNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private Status status = Status.ACTIVE;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    @Column(name = "cancelled_by", length = 100)
    private String cancelledBy;

    @Column(name = "cancelled_on")
    private LocalDateTime cancelledOn;

    @Column(name = "financial_year", nullable = false, length = 10)
    private String financialYear;

    /** Set when this entry was auto-posted from a reconciliation (shortage/excess). */
    @Column(name = "reconciliation_id")
    private Long reconciliationId;

    public enum Status {
        ACTIVE, CANCELLED
    }
}
