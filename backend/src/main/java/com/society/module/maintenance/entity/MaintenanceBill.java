package com.society.module.maintenance.entity;

import com.society.common.BaseEntity;
import com.society.module.owner.entity.Unit;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "maintenance_bills", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"unit_id", "bill_month", "bill_year"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MaintenanceBill extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "bill_id")
    private Long billId;

    /**
     * Optimistic-locking version. Every update to a bill (applying a payment, changing
     * status/balance) bumps this. Two concurrent payment transactions on the same bill
     * will collide here — the second commit fails with an optimistic-lock exception and
     * is retried on a fresh read, preventing lost updates / double credits.
     */
    @Version
    @Column(name = "version", nullable = false)
    @Builder.Default
    private Long version = 0L;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "unit_id", nullable = false)
    private Unit unit;

    @Column(name = "bill_month", nullable = false)
    private Integer billMonth;

    @Column(name = "bill_year", nullable = false)
    private Integer billYear;

    @Column(name = "bill_date", nullable = false)
    private LocalDate billDate;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    /**
     * Sum of all line items (current month charges only)
     */
    @Column(name = "amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    /**
     * Arrears principal carried from previous months (unpaid balance).
     * Retained for backward compatibility; equals {@link #principalArrears} going forward.
     */
    @Column(name = "previous_arrears", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal previousArrears = BigDecimal.ZERO;

    /**
     * 1% monthly interest on previous arrears.
     * Retained for backward compatibility; equals {@link #interestArrears} going forward.
     */
    @Column(name = "interest_on_arrears", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal interestOnArrears = BigDecimal.ZERO;

    /**
     * Principal Arrears shown on the bill: unpaid principal from prior bills + the
     * principal portion of the unit's opening balance (legacy pre-go-live arrears).
     */
    @Column(name = "principal_arrears", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal principalArrears = BigDecimal.ZERO;

    /**
     * Interest Arrears shown on the bill: carried-forward interest from prior bills +
     * the interest portion of the opening balance + this month's interest on the
     * outstanding principal. This is the TOTAL interest (carried + new).
     */
    @Column(name = "interest_arrears", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal interestArrears = BigDecimal.ZERO;

    /**
     * This month's NEW interest on the outstanding principal — the accountant's
     * "Interest Balance" / "Add: Interest" line. It is the portion of
     * {@link #interestArrears} generated this month; carried interest = interestArrears - newInterest.
     */
    @Column(name = "new_interest", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal newInterest = BigDecimal.ZERO;

    /**
     * "Less: Advance Credit Applied" — prepaid/overpaid money (from {@code unit_advance_credits})
     * automatically applied to this bill at generation, reducing the payable. The remaining
     * credit carries forward to the next bill. Subtracted from the total like an adjustment.
     */
    @Column(name = "credit_applied", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal creditApplied = BigDecimal.ZERO;

    /**
     * "Less: Receipt" — the amount received against the PREVIOUS month's bill, shown on this
     * bill so the member sees their last payment deducted. Used to present "Previous Balance"
     * gross (before the receipt) and then subtract it, matching the accountant's layout.
     */
    @Column(name = "last_receipt_amount", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal lastReceiptAmount = BigDecimal.ZERO;

    /**
     * "Less: Adjustment" — a manual credit/waiver the committee applies to THIS bill at
     * generation time. Subtracted from the total. Defaults to 0.
     */
    @Column(name = "adjustment", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal adjustment = BigDecimal.ZERO;

    @Column(name = "late_fee", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal lateFee = BigDecimal.ZERO;

    /**
     * Grand total (Total Due) = amount (current charges) + interestArrears (incl. new
     * interest) + principalArrears + lateFee - adjustment.
     */
    @Column(name = "total_amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "paid_amount", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal paidAmount = BigDecimal.ZERO;

    @Column(name = "balance_amount", precision = 10, scale = 2)
    private BigDecimal balanceAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private BillStatus status = BillStatus.UNPAID;

    @Column(name = "payment_link", length = 500)
    private String paymentLink;

    @Column(name = "cashfree_order_id", length = 100)
    private String cashfreeOrderId;

    @Column(name = "razorpay_order_id", length = 100)
    private String razorpayOrderId;

    /**
     * Area of unit at time of bill generation (for record keeping)
     */
    @Column(name = "unit_area_sqft", precision = 10, scale = 2)
    private BigDecimal unitAreaSqft;

    /**
     * Running-statement link. When a later bill is generated, it carries this bill's unpaid
     * balance forward as arrears. This bill is then closed (status CARRIED_FORWARD, balance 0)
     * and points at the bill that now holds the money, so the same dues are never counted on
     * two open bills. Null while the bill is open.
     */
    @Column(name = "carried_into_bill_id")
    private Long carriedIntoBillId;

    /**
     * The balance this bill handed to {@link #carriedIntoBillId}. Given back (added to the
     * balance) if that later bill is regenerated, so the regenerated bill picks it up again.
     */
    @Column(name = "carried_forward_amount", precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal carriedForwardAmount = BigDecimal.ZERO;

    @OneToMany(mappedBy = "bill", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    @OrderBy("displayOrder ASC")
    private List<BillLineItem> lineItems = new ArrayList<>();

    public enum BillStatus {
        UNPAID, PARTIALLY_PAID, PAID, OVERDUE,
        /** Unpaid balance moved into a later bill's arrears; nothing is payable on this bill. */
        CARRIED_FORWARD
    }
}
