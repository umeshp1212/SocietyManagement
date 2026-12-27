package com.society.module.maintenance.service.importer;

import com.society.enums.OccupancyStatus;
import com.society.enums.UnitType;
import com.society.module.maintenance.dto.ImportResultDTO;
import com.society.module.maintenance.entity.MaintenanceBill;
import com.society.module.maintenance.entity.MaintenanceBill.BillStatus;
import com.society.module.maintenance.entity.MaintenanceLedger;
import com.society.module.maintenance.repository.MaintenanceBillRepository;
import com.society.module.maintenance.repository.MaintenanceLedgerRepository;
import com.society.module.maintenance.repository.OpeningBalanceRepository;
import com.society.module.maintenance.repository.PenaltyRepository;
import com.society.module.maintenance.repository.SuspenseEntryRepository;
import com.society.module.maintenance.repository.UnitAdvanceCreditRepository;
import com.society.module.maintenance.service.importer.MaintenanceImportService.ImportType;
import com.society.module.owner.entity.Unit;
import com.society.module.owner.repository.UnitRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end check of the maintenance bulk import against an in-memory H2 (MySQL mode):
 * preview saves nothing, apply saves valid rows, bad rows are reported, and re-uploading the
 * same file is skipped as duplicates / no change.
 */
@SpringBootTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:import_it;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.sql.init.mode=never",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MaintenanceImportIntegrationTest {

    private static final String ACTOR = "admin_it";

    @Autowired private MaintenanceImportService importService;
    @Autowired private UnitRepository unitRepository;
    @Autowired private MaintenanceBillRepository billRepository;
    @Autowired private MaintenanceLedgerRepository ledgerRepository;
    @Autowired private OpeningBalanceRepository openingBalanceRepository;
    @Autowired private UnitAdvanceCreditRepository creditRepository;
    @Autowired private PenaltyRepository penaltyRepository;
    @Autowired private SuspenseEntryRepository suspenseRepository;

    private Unit unitA;
    private Unit unitB;

    @BeforeEach
    void setUp() {
        unitA = unitRepository.findByUnitNumber("IMP-101").orElseGet(() -> unit("IMP-101"));
        unitB = unitRepository.findByUnitNumber("IMP-102").orElseGet(() -> unit("IMP-102"));
    }

    private Unit unit(String number) {
        return unitRepository.save(Unit.builder()
                .unitNumber(number).wing("IMP").floor("1").unitType(UnitType.FLAT)
                .monthlyMaintenanceAmount(new BigDecimal("2000"))
                .occupancyStatus(OccupancyStatus.SELF_OCCUPIED).status("ACTIVE").build());
    }

    private static MockMultipartFile csv(String content) {
        return new MockMultipartFile("file", "upload.csv", "text/csv", content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void openingBalancePreviewApplyAndReupload() {
        String file = "Unit No,Principal Arrears,Interest Arrears,As Of Date\n"
                + "imp 101,\"5,000\",250,31-10-2026\n"
                + "NOPE-1,100,0,\n";

        ImportResultDTO preview = importService.process(ImportType.OPENING_BALANCE, csv(file), null, null, false, ACTOR);
        assertThat(preview.getOkRows()).isEqualTo(1);
        assertThat(preview.getErrorRows()).isEqualTo(1);
        assertThat(preview.getRows().get(1).getMessage()).contains("not found");
        assertThat(openingBalanceRepository.findByUnit_UnitId(unitA.getUnitId())).isEmpty();

        ImportResultDTO applied = importService.process(ImportType.OPENING_BALANCE, csv(file), null, null, true, ACTOR);
        assertThat(applied.getOkRows()).isEqualTo(1);
        var ob = openingBalanceRepository.findByUnit_UnitId(unitA.getUnitId()).orElseThrow();
        assertThat(ob.getPrincipalArrears()).isEqualByComparingTo("5000");
        assertThat(ob.getInterestArrears()).isEqualByComparingTo("250");
        assertThat(ob.getAsOfDate()).isEqualTo(LocalDate.of(2026, 10, 31));

        ImportResultDTO again = importService.process(ImportType.OPENING_BALANCE, csv(file), null, null, true, ACTOR);
        assertThat(again.getSkippedRows()).isEqualTo(1);
        assertThat(again.getRows().get(0).getAction()).isEqualTo("NO_CHANGE");
    }

    @Test
    void openingCreditAndPenaltyAndSuspenseSkipDuplicatesOnReupload() {
        String credits = "unit_number,amount,received_date,remarks\nIMP-102,1500,01-11-2026,prepaid\n";
        assertThat(importService.process(ImportType.OPENING_CREDIT, csv(credits), null, null, true, ACTOR).getOkRows()).isEqualTo(1);
        assertThat(importService.process(ImportType.OPENING_CREDIT, csv(credits), null, null, true, ACTOR).getSkippedRows()).isEqualTo(1);
        assertThat(creditRepository.findByUnit_UnitIdOrderByReceivedDateDescAdvanceCreditIdDesc(unitB.getUnitId())).hasSize(1);

        String penalties = "unit_number,amount,category,reason\nIMP-101,500,wrong parking,Car in visitor slot\n"
                + "IMP-101,100,BAD_CATEGORY,x\n";
        ImportResultDTO p = importService.process(ImportType.PENALTY, csv(penalties), 11, 2026, true, ACTOR);
        assertThat(p.getOkRows()).isEqualTo(1);
        assertThat(p.getErrorRows()).isEqualTo(1);
        assertThat(importService.process(ImportType.PENALTY, csv(penalties), 11, 2026, true, ACTOR).getSkippedRows()).isEqualTo(1);
        assertThat(penaltyRepository.findByUnit_UnitIdOrderByCreatedOnDesc(unitA.getUnitId())).hasSize(1);

        String suspense = "amount,received_date,payment_mode,reference_number,description\n"
                + "999,05-11-2026,neft,UTR-IMP-1,unknown payer\n";
        assertThat(importService.process(ImportType.SUSPENSE, csv(suspense), null, null, true, ACTOR).getOkRows()).isEqualTo(1);
        assertThat(importService.process(ImportType.SUSPENSE, csv(suspense), null, null, true, ACTOR).getSkippedRows()).isEqualTo(1);
        assertThat(suspenseRepository.findAll().stream().filter(s -> "UTR-IMP-1".equals(s.getReferenceNumber()))).hasSize(1);
    }

    @Test
    void accountantBillCorrectsOnlyListedUnitsAndWritesLedger() {
        MaintenanceBill a = billRepository.save(bill(unitA, "7550"));
        MaintenanceBill b = billRepository.save(bill(unitB, "7550"));

        byte[] template = importService.template(ImportType.ACCOUNTANT_BILL, 12, 2026);
        assertThat(new String(template, StandardCharsets.UTF_8)).contains("IMP-101,7550,5000,550");

        String file = "unit_number,total_payable\nIMP-101,7300\n";
        ImportResultDTO preview = importService.process(ImportType.ACCOUNTANT_BILL, csv(file), 12, 2026, false, ACTOR);
        assertThat(preview.getRows().get(0).getStatus()).isEqualTo("OK");
        assertThat(billRepository.findById(a.getBillId()).orElseThrow().getTotalAmount()).isEqualByComparingTo("7550");

        importService.process(ImportType.ACCOUNTANT_BILL, csv(file), 12, 2026, true, ACTOR);
        MaintenanceBill savedA = billRepository.findById(a.getBillId()).orElseThrow();
        assertThat(savedA.getTotalAmount()).isEqualByComparingTo("7300");
        assertThat(savedA.getBalanceAmount()).isEqualByComparingTo("7300");
        assertThat(savedA.getPrincipalArrears()).isEqualByComparingTo("4750");
        assertThat(billRepository.findById(b.getBillId()).orElseThrow().getTotalAmount()).isEqualByComparingTo("7550");
        assertThat(ledgerRepository.findByBillIdOrderByPerformedOnAscLedgerIdAsc(a.getBillId()))
                .anyMatch(l -> l.getEntryType() == MaintenanceLedger.EntryType.ACCOUNTANT_CORRECTION
                        && l.getAmount().compareTo(new BigDecimal("-250")) == 0);

        // Month with no bill -> row error, nothing changes.
        ImportResultDTO wrongMonth = importService.process(ImportType.ACCOUNTANT_BILL, csv(file), 1, 2027, false, ACTOR);
        assertThat(wrongMonth.getErrorRows()).isEqualTo(1);
    }

    private MaintenanceBill bill(Unit unit, String total) {
        MaintenanceBill b = new MaintenanceBill();
        b.setUnit(unit);
        b.setBillMonth(12);
        b.setBillYear(2026);
        b.setBillDate(LocalDate.of(2026, 12, 1));
        b.setDueDate(LocalDate.of(2026, 12, 15));
        b.setAmount(new BigDecimal("2000"));
        b.setPrincipalArrears(new BigDecimal("5000"));
        b.setInterestArrears(new BigDecimal("550"));
        b.setNewInterest(new BigDecimal("50"));
        b.setTotalAmount(new BigDecimal(total));
        b.setBalanceAmount(new BigDecimal(total));
        b.setPaidAmount(BigDecimal.ZERO);
        b.setStatus(BillStatus.UNPAID);
        return b;
    }
}
