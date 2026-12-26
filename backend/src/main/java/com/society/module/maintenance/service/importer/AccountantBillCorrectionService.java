package com.society.module.maintenance.service.importer;

import com.society.exception.BusinessException;
import com.society.module.maintenance.entity.MaintenanceBill;
import com.society.module.maintenance.entity.MaintenanceBill.BillStatus;
import com.society.module.maintenance.entity.MaintenanceLedger;
import com.society.module.maintenance.repository.MaintenanceBillRepository;
import com.society.module.maintenance.service.MaintenanceLedgerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Overwrites a generated month bill with the accountant's figures (Total Payable, and optionally
 * the Principal / Interest arrears split).
 *
 * <p>Charge line items, advance credit applied and payments are left as they are. The bill's
 * arrears are set to the accountant's values and any remaining gap between the bill's own
 * arithmetic and the accountant's Total Payable is recorded in {@code adjustment}
 * ("Less: Adjustment"), so the printed bill still adds up. The next month's bill then carries
 * this bill's corrected balance and principal/interest split forward automatically.</p>
 *
 * <p>Only the LATEST bill of a unit can be corrected: once a later bill exists, this bill's
 * balance has already been carried into it.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AccountantBillCorrectionService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private final MaintenanceBillRepository billRepository;
    private final MaintenanceLedgerService ledgerService;

    /** The figures a bill would get; computed identically for preview and apply. */
    public record Correction(BigDecimal oldTotal, BigDecimal newTotal,
                             BigDecimal oldPrincipal, BigDecimal newPrincipal,
                             BigDecimal oldInterest, BigDecimal newInterest,
                             BigDecimal oldAdjustment, BigDecimal newAdjustment,
                             BigDecimal paid, BigDecimal newBalance, BillStatus newStatus,
                             boolean adjustmentIsExtraCharge) {
        public boolean isNoChange() {
            return oldTotal.compareTo(newTotal) == 0
                    && oldPrincipal.compareTo(newPrincipal) == 0
                    && oldInterest.compareTo(newInterest) == 0
                    && oldAdjustment.compareTo(newAdjustment) == 0;
        }
    }

    /**
     * Validate and compute the correction without saving.
     *
     * @param totalPayable accountant's Total Payable for the month (after advance credit), required
     * @param principal    accountant's principal (previous balance) arrears, optional
     * @param interest     accountant's interest arrears incl. this month's interest, optional
     */
    public Correction compute(MaintenanceBill bill, BigDecimal totalPayable,
                              BigDecimal principal, BigDecimal interest) {
        if (totalPayable == null) {
            throw new BusinessException("total_payable is required");
        }
        if (totalPayable.signum() < 0 || (principal != null && principal.signum() < 0)
                || (interest != null && interest.signum() < 0)) {
            throw new BusinessException("Amounts cannot be negative");
        }
        if (bill.getStatus() == BillStatus.CARRIED_FORWARD || bill.getCarriedIntoBillId() != null) {
            throw new BusinessException("This bill was already carried into a later month's bill. "
                    + "Correct the latest month instead");
        }
        boolean laterBillExists = billRepository
                .findByUnit_UnitIdOrderByBillYearDescBillMonthDesc(bill.getUnit().getUnitId()).stream()
                .anyMatch(b -> b.getBillYear() > bill.getBillYear()
                        || (b.getBillYear().equals(bill.getBillYear()) && b.getBillMonth() > bill.getBillMonth()));
        if (laterBillExists) {
            throw new BusinessException("A later month's bill already exists for this unit. "
                    + "Correct the latest month instead");
        }

        BigDecimal charges = nz(bill.getAmount());
        BigDecimal lateFee = nz(bill.getLateFee());
        BigDecimal credit = nz(bill.getCreditApplied());
        BigDecimal oldTotal = nz(bill.getTotalAmount());
        BigDecimal oldP = nz(bill.getPrincipalArrears());
        BigDecimal oldI = nz(bill.getInterestArrears());
        BigDecimal oldAdj = nz(bill.getAdjustment());
        BigDecimal paid = nz(bill.getPaidAmount());
        BigDecimal total = money(totalPayable);

        BigDecimal newP;
        BigDecimal newI;
        BigDecimal newAdj;
        if (principal == null && interest == null) {
            // Only a total: the difference is a previous-balance (principal) difference, which is
            // what opening-balance / credit mismatches are. If principal would go negative, the
            // rest becomes an adjustment (waiver).
            BigDecimal shifted = oldP.add(total.subtract(oldTotal));
            newI = oldI;
            if (shifted.signum() >= 0) {
                newP = money(shifted);
                newAdj = oldAdj;
            } else {
                newP = ZERO;
                newAdj = money(oldAdj.add(shifted.negate()));
            }
        } else {
            newP = principal != null ? money(principal) : oldP;
            newI = interest != null ? money(interest) : oldI;
            // Whatever the accountant's total does not explain via charges + arrears is the
            // adjustment. Positive = waiver/credit; negative = an extra charge on their bill.
            newAdj = money(charges.add(newP).add(newI).add(lateFee).subtract(credit).subtract(total));
        }

        BigDecimal newBalance = money(total.subtract(paid));
        if (newBalance.signum() < 0) {
            throw new BusinessException("Accountant total " + total + " is less than the "
                    + paid + " already paid on this bill. Record the excess as an advance credit instead");
        }
        BillStatus newStatus;
        if (newBalance.signum() == 0) {
            newStatus = BillStatus.PAID;
        } else if (paid.signum() > 0) {
            newStatus = BillStatus.PARTIALLY_PAID;
        } else {
            newStatus = bill.getStatus() == BillStatus.OVERDUE ? BillStatus.OVERDUE : BillStatus.UNPAID;
        }
        return new Correction(oldTotal, total, oldP, newP, oldI, newI, oldAdj, newAdj,
                paid, newBalance, newStatus, newAdj.signum() < 0);
    }

    /** Re-validate against the current DB state and save. One transaction per bill. */
    @Transactional
    public Correction apply(Long billId, BigDecimal totalPayable, BigDecimal principal,
                            BigDecimal interest, String reason) {
        MaintenanceBill bill = billRepository.findById(billId)
                .orElseThrow(() -> new BusinessException("Bill not found"));
        Correction c = compute(bill, totalPayable, principal, interest);
        if (c.isNoChange()) {
            return c;
        }
        BigDecimal balanceBefore = nz(bill.getBalanceAmount());

        bill.setPrincipalArrears(c.newPrincipal());
        bill.setInterestArrears(c.newInterest());
        // This month's new interest is part of interest arrears; never let it exceed the total.
        if (bill.getNewInterest() != null && bill.getNewInterest().compareTo(c.newInterest()) > 0) {
            bill.setNewInterest(c.newInterest());
        }
        // Legacy mirrors kept in sync, as bill generation does.
        bill.setPreviousArrears(c.newPrincipal());
        bill.setInterestOnArrears(c.newInterest());
        bill.setAdjustment(c.newAdjustment());
        bill.setTotalAmount(c.newTotal());
        bill.setBalanceAmount(c.newBalance());
        bill.setStatus(c.newStatus());
        billRepository.save(bill);

        ledgerService.record(bill, null, MaintenanceLedger.EntryType.ACCOUNTANT_CORRECTION,
                c.newTotal().subtract(c.oldTotal()), balanceBefore, c.newBalance(),
                MaintenanceLedger.Source.ADMIN, "ACCOUNTANT_UPLOAD",
                reason + " | total " + c.oldTotal() + " -> " + c.newTotal()
                        + ", principal " + c.oldPrincipal() + " -> " + c.newPrincipal()
                        + ", interest " + c.oldInterest() + " -> " + c.newInterest()
                        + ", adjustment " + c.oldAdjustment() + " -> " + c.newAdjustment());
        log.info("Accountant correction on bill {} (unit {} {}/{}): total {} -> {}",
                bill.getBillId(), bill.getUnit().getUnitNumber(), bill.getBillMonth(), bill.getBillYear(),
                c.oldTotal(), c.newTotal());
        return c;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : money(v);
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
