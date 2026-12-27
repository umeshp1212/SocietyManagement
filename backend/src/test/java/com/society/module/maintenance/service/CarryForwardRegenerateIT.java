package com.society.module.maintenance.service;


import com.society.enums.OccupancyStatus;
import com.society.enums.UnitType;
import com.society.module.maintenance.dto.GenerateBillsRequest;
import com.society.module.maintenance.entity.MaintenanceBill;
import com.society.module.maintenance.entity.MaintenanceBill.BillStatus;
import com.society.module.maintenance.entity.MaintenanceChargeConfig;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regenerating a month must keep the earlier unpaid bill linked to the regenerated bill, so its
 * dues are never lost (prod Dec 2026: Nov closed "into bill #null", Dec regenerated without
 * arrears for 77 units). Flat 2000/month, interest 0 to keep the numbers plain.
 */
@SpringBootTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:carry_forward_regen_it;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.sql.init.mode=never",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class CarryForwardRegenerateIT {

    @Autowired private MaintenanceBillService billService;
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
        s.setInterestRatePercent(BigDecimal.ZERO);
        settingsService.saveSettings(s);
    }

    @Test
    @DisplayName("Generate and regenerate December twice: Nov stays linked, Dec keeps Nov's 2000")
    void regenerateKeepsArrears() {
        generate(11, false);
        generate(12, false);
        assertLinked();

        generate(12, true);
        assertLinked();
        generate(12, true);
        assertLinked();
    }

    @Test
    @DisplayName("Nov already closed into no bill (old bug): regenerating December repairs it")
    void regenerateRepairsOrphanedCarry() {
        generate(11, false);
        generate(12, false);
        MaintenanceBill nov = bill(11);
        nov.setCarriedIntoBillId(null);
        billRepository.save(nov);
        // The broken state seen on prod: Dec regenerated without Nov's dues.
        MaintenanceBill dec = bill(12);
        dec.setPrincipalArrears(BigDecimal.ZERO);
        dec.setPreviousArrears(BigDecimal.ZERO);
        dec.setTotalAmount(new BigDecimal("2000.00"));
        dec.setBalanceAmount(new BigDecimal("2000.00"));
        billRepository.save(dec);

        generate(12, true);
        assertLinked();
    }

    private void assertLinked() {
        MaintenanceBill nov = bill(11);
        MaintenanceBill dec = bill(12);
        assertThat(dec.getBillId()).isNotNull();
        assertThat(nov.getStatus()).isEqualTo(BillStatus.CARRIED_FORWARD);
        assertThat(nov.getCarriedIntoBillId()).isEqualTo(dec.getBillId());
        assertThat(nov.getCarriedForwardAmount()).isEqualByComparingTo("2000.00");
        assertThat(dec.getPrincipalArrears()).isEqualByComparingTo("2000.00");
        assertThat(dec.getTotalAmount()).isEqualByComparingTo("4000.00");
        assertThat(dec.getBalanceAmount()).isEqualByComparingTo("4000.00");
    }

    private void generate(int month, boolean regenerate) {
        billService.generateMonthlyBills(GenerateBillsRequest.builder()
                .month(month).year(2026).regenerate(regenerate).build());
    }

    private MaintenanceBill bill(int month) {
        return billRepository.findByUnit_UnitIdAndBillMonthAndBillYear(unit.getUnitId(), month, 2026).orElseThrow();
    }
}
