package com.society.module.cashbook.entity;

import com.society.common.BaseEntity;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A physical cash count compared with the book balance on a given date (cash verification).
 * {@code difference = physicalCash - bookBalance}: negative = shortage, positive = excess.
 */
@Entity
@Table(name = "cash_book_reconciliations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CashBookReconciliation extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "reconciliation_id")
    private Long reconciliationId;

    @Column(name = "recon_date", nullable = false)
    private LocalDate reconDate;

    /** Closing cash balance per books at the end of {@code reconDate}, before any adjustment. */
    @Column(name = "book_balance", nullable = false, precision = 12, scale = 2)
    private BigDecimal bookBalance;

    /** Cash actually counted in hand. */
    @Column(name = "physical_cash", nullable = false, precision = 12, scale = 2)
    private BigDecimal physicalCash;

    /** physicalCash - bookBalance. */
    @Column(name = "difference", nullable = false, precision = 12, scale = 2)
    private BigDecimal difference;

    @Column(name = "remarks", length = 500)
    private String remarks;

    /** The shortage/excess adjustment entry posted for this reconciliation, if any. */
    @Column(name = "adjustment_entry_id")
    private Long adjustmentEntryId;
}
