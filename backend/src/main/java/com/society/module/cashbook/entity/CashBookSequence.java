package com.society.module.cashbook.entity;

import jakarta.persistence.*;
import lombok.*;

/**
 * Per-financial-year counter for cash book entry numbers. The row is locked
 * (pessimistic write) while a cash book write happens, so it also serialises all
 * balance-affecting writes and keeps the running balance consistent.
 */
@Entity
@Table(name = "cash_book_sequences", uniqueConstraints = {
        @UniqueConstraint(name = "uk_cash_book_seq_fy", columnNames = "financial_year")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CashBookSequence {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "sequence_id")
    private Long sequenceId;

    @Column(name = "financial_year", nullable = false, length = 10)
    private String financialYear;

    @Column(name = "last_number", nullable = false)
    private Integer lastNumber;
}
