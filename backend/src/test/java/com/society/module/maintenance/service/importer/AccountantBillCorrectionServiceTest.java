package com.society.module.maintenance.service.importer;

import com.society.exception.BusinessException;
import com.society.module.maintenance.entity.MaintenanceBill;
import com.society.module.maintenance.entity.MaintenanceBill.BillStatus;
import com.society.module.maintenance.entity.MaintenanceLedger;
import com.society.module.maintenance.repository.MaintenanceBillRepository;
import com.society.module.maintenance.service.MaintenanceLedgerService;
import com.society.module.owner.entity.Unit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AccountantBillCorrectionServiceTest {

    private MaintenanceBillRepository billRepository;
    private MaintenanceLedgerService ledgerService;
    private AccountantBillCorrectionService service;

    @BeforeEach
    void setUp() {
        billRepository = mock(MaintenanceBillRepository.class);
        ledgerService = mock(MaintenanceLedgerService.class);
        service = new AccountantBillCorrectionService(billRepository, ledgerService);
    }

    /** Charges 2000 + principal 5000 + interest 550 (50 new) = 7550 total, nothing paid. */
    private MaintenanceBill bill() {
        Unit unit = new Unit();
        unit.setUnitId(1L);
        unit.setUnitNumber("C-101");
        MaintenanceBill b = new MaintenanceBill();
        b.setBillId(10L);
        b.setUnit(unit);
        b.setBillMonth(12);
        b.setBillYear(2026);
        b.setAmount(new BigDecimal("2000"));
        b.setPrincipalArrears(new BigDecimal("5000"));
        b.setInterestArrears(new BigDecimal("550"));
        b.setNewInterest(new BigDecimal("50"));
        b.setAdjustment(BigDecimal.ZERO);
        b.setCreditApplied(BigDecimal.ZERO);
        b.setLateFee(BigDecimal.ZERO);
        b.setTotalAmount(new BigDecimal("7550"));
        b.setBalanceAmount(new BigDecimal("7550"));
        b.setPaidAmount(BigDecimal.ZERO);
        b.setStatus(BillStatus.UNPAID);
        when(billRepository.findByUnit_UnitIdOrderByBillYearDescBillMonthDesc(1L)).thenReturn(List.of(b));
        return b;
    }

    @Test
    void totalOnlyMovesDifferenceIntoPrincipal() {
        var c = service.compute(bill(), new BigDecimal("7300"), null, null);
        assertThat(c.newPrincipal()).isEqualByComparingTo("4750");
        assertThat(c.newInterest()).isEqualByComparingTo("550");
        assertThat(c.newAdjustment()).isEqualByComparingTo("0");
        assertThat(c.newBalance()).isEqualByComparingTo("7300");
    }

    @Test
    void totalOnlyBelowPrincipalSpillsIntoAdjustment() {
        // Needs -6000 but principal is only 5000: principal -> 0, remaining 1000 is a waiver.
        var c = service.compute(bill(), new BigDecimal("1550"), null, null);
        assertThat(c.newPrincipal()).isEqualByComparingTo("0");
        assertThat(c.newAdjustment()).isEqualByComparingTo("1000");
        assertThat(c.newBalance()).isEqualByComparingTo("1550");
    }

    @Test
    void splitGivenThatReconcilesHasNoAdjustment() {
        var c = service.compute(bill(), new BigDecimal("7100"), new BigDecimal("4700"), new BigDecimal("400"));
        assertThat(c.newAdjustment()).isEqualByComparingTo("0");
        assertThat(c.adjustmentIsExtraCharge()).isFalse();
    }

    @Test
    void splitGivenWithHigherTotalGivesNegativeAdjustmentFlagged() {
        var c = service.compute(bill(), new BigDecimal("7200"), new BigDecimal("4700"), new BigDecimal("400"));
        assertThat(c.newAdjustment()).isEqualByComparingTo("-100");
        assertThat(c.adjustmentIsExtraCharge()).isTrue();
    }

    @Test
    void partiallyPaidBillKeepsPaymentAndRecomputesBalance() {
        MaintenanceBill b = bill();
        b.setPaidAmount(new BigDecimal("3000"));
        b.setBalanceAmount(new BigDecimal("4550"));
        b.setStatus(BillStatus.PARTIALLY_PAID);
        var c = service.compute(b, new BigDecimal("3000"), null, null);
        assertThat(c.newBalance()).isEqualByComparingTo("0");
        assertThat(c.newStatus()).isEqualTo(BillStatus.PAID);
    }

    @Test
    void rejectsTotalBelowAmountPaid() {
        MaintenanceBill b = bill();
        b.setPaidAmount(new BigDecimal("3000"));
        assertThatThrownBy(() -> service.compute(b, new BigDecimal("2500"), null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("already paid");
    }

    @Test
    void rejectsWhenLaterBillExists() {
        MaintenanceBill b = bill();
        MaintenanceBill later = new MaintenanceBill();
        later.setBillMonth(1);
        later.setBillYear(2027);
        when(billRepository.findByUnit_UnitIdOrderByBillYearDescBillMonthDesc(1L)).thenReturn(List.of(later, b));
        assertThatThrownBy(() -> service.compute(b, new BigDecimal("7000"), null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("later month");
    }

    @Test
    void applySavesFiguresAndWritesLedger() {
        MaintenanceBill b = bill();
        when(billRepository.findById(10L)).thenReturn(Optional.of(b));
        service.apply(10L, new BigDecimal("7100"), new BigDecimal("4700"), new BigDecimal("30"), "test");

        assertThat(b.getTotalAmount()).isEqualByComparingTo("7100");
        assertThat(b.getBalanceAmount()).isEqualByComparingTo("7100");
        assertThat(b.getPrincipalArrears()).isEqualByComparingTo("4700");
        assertThat(b.getPreviousArrears()).isEqualByComparingTo("4700");
        assertThat(b.getInterestArrears()).isEqualByComparingTo("30");
        // new interest (50) capped at the corrected interest arrears (30)
        assertThat(b.getNewInterest()).isEqualByComparingTo("30");
        // 2000 + 4700 + 30 - 7100 = -370 extra charge
        assertThat(b.getAdjustment()).isEqualByComparingTo("-370");
        verify(billRepository).save(b);
        verify(ledgerService).record(eq(b), isNull(), eq(MaintenanceLedger.EntryType.ACCOUNTANT_CORRECTION),
                argThat(a -> a.compareTo(new BigDecimal("-450")) == 0), any(), any(),
                eq(MaintenanceLedger.Source.ADMIN), eq("ACCOUNTANT_UPLOAD"), anyString());
    }

    @Test
    void applyNoChangeDoesNotSave() {
        MaintenanceBill b = bill();
        when(billRepository.findById(10L)).thenReturn(Optional.of(b));
        service.apply(10L, new BigDecimal("7550"), null, null, "test");
        verify(billRepository, never()).save(any());
        verifyNoInteractions(ledgerService);
    }
}
