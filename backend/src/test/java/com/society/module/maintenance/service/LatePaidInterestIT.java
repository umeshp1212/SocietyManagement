package com.society.module.maintenance.service;

import com.society.enums.OccupancyStatus;
import com.society.enums.PaymentMode;
import com.society.enums.UnitType;
import com.society.module.maintenance.dto.GenerateBillsRequest;
import com.society.module.maintenance.dto.RecordOfflinePaymentRequest;
import com.society.module.maintenance.dto.SuspenseEntryDTO;
import com.society.module.maintenance.entity.MaintenanceBill;
import com.society.module.maintenance.entity.MaintenanceBill.BillStatus;
import com.society.module.maintenance.entity.MaintenanceChargeConfig;
import com.society.module.maintenance.entity.MaintenancePayment;
import com.society.module.maintenance.entity.UnitAdvanceCredit;
import com.society.module.maintenance.repository.*;
import com.society.module.owner.entity.Unit;
import com.society.module.owner.repository.UnitRepository;
import com.society.module.settings.entity.SocietySettings;
import com.society.module.settings.repository.SocietySettingsRepository;
import com.society.module.settings.service.SocietySettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Interest must be charged on a previous bill paid AFTER its due date, even though it is fully
 * paid by the time the next bill is generated. Setup: flat 2000/month, interest 1%/month.
 */
@SpringBootTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:late_paid_interest_it;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.sql.init.mode=never",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class LatePaidInterestIT {

    private static final String ACTOR = "admin_it";

    @Autowired private SuspenseService suspenseService;
    @Autowired private MaintenanceBillService billService;
    @Autowired private OpeningBalanceService openingBalanceService;
    @Autowired private SocietySettingsService settingsService;
    @Autowired private SocietySettingsRepository settingsRepository;
    @Autowired private MaintenanceBillRepository billRepository;
    @Autowired private MaintenancePaymentRepository paymentRepository;
    @Autowired private MaintenanceChargeConfigRepository chargeConfigRepository;
    @Autowired private UnitAdvanceCreditRepository creditRepository;
    @Autowired private SuspenseEntryRepository suspenseEntryRepository;
    @Autowired private SuspenseAuditTrailRepository auditTrailRepository;
    @Autowired private OpeningBalanceRepository openingBalanceRepository;
    @Autowired private MaintenanceLedgerRepository ledgerRepository;
    @Autowired private PenaltyRepository penaltyRepository;
    @Autowired private UnitRepository unitRepository;

    private Unit unit;

    @BeforeEach
    void setUp() {
        ledgerRepository.deleteAll();
        creditRepository.deleteAll();
        auditTrailRepository.deleteAll();
        suspenseEntryRepository.deleteAll();
        paymentRepository.deleteAll();
        billRepository.deleteAll();
        penaltyRepository.deleteAll();
        openingBalanceRepository.deleteAll();
        chargeConfigRepository.deleteAll();
        settingsRepository.deleteAll();
        unitRepository.deleteAll();

        unit = unitRepository.save(Unit.builder()
                .unitNumber("A-101")
                .unitType(UnitType.FLAT)
                .occupancyStatus(OccupancyStatus.SELF_OCCUPIED)
                .monthlyMaintenanceAmount(new BigDecimal("2000.00"))
                .status("ACTIVE")
                .build());

        chargeConfigRepository.save(MaintenanceChargeConfig.builder()
                .chargeCode("MAINTENANCE")
                .chargeName("Maintenance")
                .calculationType(MaintenanceChargeConfig.CalculationType.FLAT)
                .flatAmount(new BigDecimal("2000.00"))
                .applicableTo(MaintenanceChargeConfig.ApplicableTo.ALL)
                .displayOrder(1)
                .isActive(true)
                .build());

        SocietySettings s = settingsService.getSettings();
        s.setInterestRatePercent(new BigDecimal("1.00"));
        settingsService.saveSettings(s);

    }

    @Test
    @DisplayName("November paid after its due date: December still charges 1% interest on it")
    void latePaidPreviousBillEarnsInterest() {
        generate(11);
        MaintenanceBill nov = bill(11);
        pay(nov, "2000.00", nov.getDueDate().plusDays(5));
        generate(12);
        MaintenanceBill dec = bill(12);
        assertThat(dec.getPrincipalArrears()).isEqualByComparingTo("0.00");
        assertThat(dec.getNewInterest()).isEqualByComparingTo("20.00");
        assertThat(dec.getTotalAmount()).isEqualByComparingTo("2020.00");
    }

    @Test
    @DisplayName("November paid on the due date: no interest on December")
    void onTimePaymentNoInterest() {
        generate(11);
        MaintenanceBill nov = bill(11);
        pay(nov, "2000.00", nov.getDueDate());
        generate(12);
        MaintenanceBill dec = bill(12);
        assertThat(dec.getNewInterest()).isEqualByComparingTo("0.00");
        assertThat(dec.getTotalAmount()).isEqualByComparingTo("2000.00");
    }

    @Test
    @DisplayName("Half paid on time, rest paid late: interest only on the late half")
    void partlyLate() {
        generate(11);
        MaintenanceBill nov = bill(11);
        pay(nov, "1000.00", nov.getDueDate().minusDays(3));
        pay(nov, "1000.00", nov.getDueDate().plusDays(5));
        generate(12);
        MaintenanceBill dec = bill(12);
        assertThat(dec.getNewInterest()).isEqualByComparingTo("10.00");
    }

    @Test
    @DisplayName("Regenerating December after a late November payment gives the same interest")
    void regenerateKeepsInterest() {
        generate(11);
        MaintenanceBill nov = bill(11);
        pay(nov, "2000.00", nov.getDueDate().plusDays(5));
        generate(12);
        generate(12);
        assertThat(bill(12).getNewInterest()).isEqualByComparingTo("20.00");
    }

    private void generate(int month) {
        billService.generateMonthlyBills(GenerateBillsRequest.builder()
                .month(month).year(2026).build());
    }

    private MaintenanceBill bill(int month) {
        return billRepository.findByUnit_UnitIdAndBillMonthAndBillYear(unit.getUnitId(), month, 2026).orElseThrow();
    }

    private void pay(MaintenanceBill bill, String amount, LocalDate date) {
        billService.recordOfflinePayment(RecordOfflinePaymentRequest.builder()
                .billId(bill.getBillId())
                .amount(new BigDecimal(amount))
                .paymentDate(date)
                .paymentMode("CASH")
                .payerName("Owner")
                .build());
    }
}
