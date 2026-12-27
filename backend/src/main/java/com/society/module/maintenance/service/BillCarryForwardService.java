package com.society.module.maintenance.service;

import com.society.module.maintenance.entity.MaintenanceBill;
import com.society.module.maintenance.entity.MaintenanceBill.BillStatus;
import com.society.module.maintenance.entity.MaintenanceLedger;
import com.society.module.maintenance.repository.MaintenanceBillRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Month;
import java.util.List;

/**
 * Bills form a running statement: each new bill carries every earlier unpaid balance forward as
 * arrears (see MaintenanceBillService.calculateArrearsSplit). Once that happens the earlier bill
 * must stop being payable, otherwise the same dues sit on two open bills and are counted twice
 * (total outstanding, oldest-first payment allocation, and the next month's arrears).
 *
 * <p>Rule: when bill N is generated, every earlier open bill of the unit is closed as
 * CARRIED_FORWARD with balance 0, remembering how much it handed over and to which bill. Money
 * aimed at a closed bill (a payment, a reversal, restored interest) goes to the open bill at the
 * end of the chain instead.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillCarryForwardService {

    /** Safety stop for a corrupt chain (a unit never has this many months linked). */
    private static final int MAX_CHAIN = 600;

    private final MaintenanceBillRepository billRepository;
    private final MaintenanceLedgerService ledgerService;

    /**
     * Close the unit's earlier open bills into {@code newBill}. Call right after {@code newBill}
     * is saved (it needs an id). Its arrears were computed from exactly these balances.
     */
    public void carryForwardInto(MaintenanceBill newBill) {
        if (newBill.getBillId() == null) {
            // Closing bills into an unsaved bill loses their dues (carried_into_bill_id NULL).
            throw new IllegalStateException("carryForwardInto needs a saved bill (id is null)");
        }
        Long unitId = newBill.getUnit().getUnitId();
        List<MaintenanceBill> open = billRepository.findOutstandingByUnit(unitId);
        for (MaintenanceBill b : open) {
            if (b.getBillId().equals(newBill.getBillId()) || !isBefore(b, newBill)) {
                continue;
            }
            BigDecimal balance = nz(b.getBalanceAmount());
            b.setCarriedForwardAmount(balance);
            b.setCarriedIntoBillId(newBill.getBillId());
            b.setBalanceAmount(BigDecimal.ZERO);
            b.setStatus(BillStatus.CARRIED_FORWARD);
            billRepository.save(b);
            ledgerService.record(b, null, MaintenanceLedger.EntryType.CARRIED_FORWARD, balance.negate(),
                    balance, BigDecimal.ZERO, MaintenanceLedger.Source.SYSTEM, null,
                    "Balance carried forward to " + label(newBill) + " bill #" + newBill.getBillId());
        }
    }

    /**
     * Give back the balances that earlier bills handed to {@code bill}. Call before {@code bill}
     * is deleted for regeneration, so the regenerated bill carries them forward again.
     */
    public void reopenCarriedInto(MaintenanceBill bill) {
        List<MaintenanceBill> carried = billRepository.findByCarriedIntoBillId(bill.getBillId());
        for (MaintenanceBill b : carried) {
            BigDecimal before = nz(b.getBalanceAmount());
            BigDecimal giveBack = nz(b.getCarriedForwardAmount());
            BigDecimal balance = before.add(giveBack);
            b.setBalanceAmount(balance);
            b.setCarriedForwardAmount(BigDecimal.ZERO);
            b.setCarriedIntoBillId(null);
            b.setStatus(openStatus(b));
            billRepository.save(b);
            ledgerService.record(b, null, MaintenanceLedger.EntryType.CARRIED_FORWARD, giveBack,
                    before, balance, MaintenanceLedger.Source.SYSTEM, null,
                    "Reopened: " + label(bill) + " bill #" + bill.getBillId() + " is being regenerated");
        }
        if (!carried.isEmpty()) {
            billRepository.flush();
        }
    }

    /**
     * Repair bills of the unit, earlier than month/year, that were closed as CARRIED_FORWARD into
     * no bill (carried_into_bill_id NULL). A bug (Dec 2026) saved the new bill but carried into
     * its unsaved copy, so those dues were in no open bill and later (re)generated bills lost
     * them. Reopening gives the balance back so the bill being generated carries it again.
     * Call before calculating the new bill's arrears.
     */
    public void reopenOrphanedCarried(Long unitId, int month, int year) {
        List<MaintenanceBill> orphans = billRepository.findByUnit_UnitIdOrderByBillYearDescBillMonthDesc(unitId)
                .stream()
                .filter(b -> b.getStatus() == BillStatus.CARRIED_FORWARD && b.getCarriedIntoBillId() == null)
                .filter(b -> b.getBillYear() < year || (b.getBillYear() == year && b.getBillMonth() < month))
                .toList();
        for (MaintenanceBill b : orphans) {
            BigDecimal before = nz(b.getBalanceAmount());
            BigDecimal giveBack = nz(b.getCarriedForwardAmount());
            BigDecimal balance = before.add(giveBack);
            b.setBalanceAmount(balance);
            b.setCarriedForwardAmount(BigDecimal.ZERO);
            b.setStatus(openStatus(b));
            billRepository.save(b);
            ledgerService.record(b, null, MaintenanceLedger.EntryType.CARRIED_FORWARD, giveBack,
                    before, balance, MaintenanceLedger.Source.SYSTEM, null,
                    "Reopened: was carried forward into no bill (repair before generating "
                            + Month.of(month).name() + " " + year + ")");
            log.warn("Reopened orphaned carried-forward bill {} (unit {}, {}/{}): balance {} -> {}",
                    b.getBillId(), unitId, b.getBillMonth(), b.getBillYear(), before, balance);
        }
        if (!orphans.isEmpty()) {
            billRepository.flush();
        }
    }

    /** The bill that money for {@code bill} should go to: itself if open, else the end of its chain. */
    public MaintenanceBill openBillFor(MaintenanceBill bill) {
        MaintenanceBill current = bill;
        for (int i = 0; i < MAX_CHAIN && current.getStatus() == BillStatus.CARRIED_FORWARD
                && current.getCarriedIntoBillId() != null; i++) {
            MaintenanceBill next = billRepository.findById(current.getCarriedIntoBillId()).orElse(null);
            if (next == null) {
                break;
            }
            current = next;
        }
        return current;
    }

    public boolean isCarried(MaintenanceBill bill) {
        return bill != null && bill.getStatus() == BillStatus.CARRIED_FORWARD;
    }

    /**
     * {@code amount} more is owed on a CARRIED_FORWARD bill (a reversed payment, restored
     * interest). The closed bill stays closed; every bill in its chain records that it handed
     * over {@code amount} more, and the open bill at the end owes it (added to principal arrears).
     * Keeps balance = total - paid on the open bill, which all payment code relies on.
     *
     * @return the open bill that now owes the amount
     */
    public MaintenanceBill addOwedViaChain(MaintenanceBill carriedBill, BigDecimal amount, String reason) {
        MaintenanceBill current = carriedBill;
        for (int i = 0; i < MAX_CHAIN && current.getStatus() == BillStatus.CARRIED_FORWARD
                && current.getCarriedIntoBillId() != null; i++) {
            current.setCarriedForwardAmount(nz(current.getCarriedForwardAmount()).add(amount));
            billRepository.save(current);
            MaintenanceBill next = billRepository.findById(current.getCarriedIntoBillId()).orElse(null);
            if (next == null) {
                break;
            }
            current = next;
        }
        MaintenanceBill open = current;
        BigDecimal before = nz(open.getBalanceAmount());
        open.setPrincipalArrears(nz(open.getPrincipalArrears()).add(amount));
        open.setPreviousArrears(nz(open.getPreviousArrears()).add(amount));
        open.setTotalAmount(nz(open.getTotalAmount()).add(amount));
        open.setBalanceAmount(nz(open.getTotalAmount()).subtract(nz(open.getPaidAmount())).max(BigDecimal.ZERO));
        open.setStatus(openStatus(open));
        billRepository.save(open);
        ledgerService.record(open, null, MaintenanceLedger.EntryType.CARRIED_FORWARD, amount,
                before, open.getBalanceAmount(), MaintenanceLedger.Source.ADMIN, null,
                reason + " (from " + label(carriedBill) + " bill #" + carriedBill.getBillId() + ")");
        log.info("Carried-forward bill {}: {} more owed, added to open bill {} (balance {} -> {})",
                carriedBill.getBillId(), amount, open.getBillId(), before, open.getBalanceAmount());
        return open;
    }

    private static BillStatus openStatus(MaintenanceBill b) {
        if (nz(b.getBalanceAmount()).signum() <= 0) {
            return BillStatus.PAID;
        }
        return nz(b.getPaidAmount()).signum() > 0 ? BillStatus.PARTIALLY_PAID : BillStatus.UNPAID;
    }

    private static boolean isBefore(MaintenanceBill a, MaintenanceBill b) {
        return a.getBillYear() < b.getBillYear()
                || (a.getBillYear().equals(b.getBillYear()) && a.getBillMonth() < b.getBillMonth());
    }

    private static String label(MaintenanceBill b) {
        return Month.of(b.getBillMonth()).name() + " " + b.getBillYear();
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
