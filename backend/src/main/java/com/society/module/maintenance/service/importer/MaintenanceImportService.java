package com.society.module.maintenance.service.importer;

import com.society.enums.PaymentMode;
import com.society.exception.BusinessException;
import com.society.module.maintenance.dto.ImportResultDTO;
import com.society.module.maintenance.dto.ImportResultDTO.ImportRowResultDTO;
import com.society.module.maintenance.dto.PenaltyDTO;
import com.society.module.maintenance.dto.SuspenseEntryDTO;
import com.society.module.maintenance.entity.MaintenanceBill;
import com.society.module.maintenance.entity.OpeningBalance;
import com.society.module.maintenance.entity.Penalty;
import com.society.module.maintenance.entity.SuspenseEntry;
import com.society.module.maintenance.entity.UnitAdvanceCredit;
import com.society.module.maintenance.repository.MaintenanceBillRepository;
import com.society.module.maintenance.repository.OpeningBalanceRepository;
import com.society.module.maintenance.repository.PenaltyRepository;
import com.society.module.maintenance.repository.SuspenseEntryRepository;
import com.society.module.maintenance.repository.UnitAdvanceCreditRepository;
import com.society.module.maintenance.service.MaintenanceBillService;
import com.society.module.maintenance.service.OpeningBalanceService;
import com.society.module.maintenance.service.PenaltyService;
import com.society.module.maintenance.service.SuspenseService;
import com.society.module.maintenance.service.importer.ImportFileReader.ImportRow;
import com.society.module.owner.entity.Unit;
import com.society.module.owner.repository.UnitRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Bulk upload (CSV / Excel) for maintenance data: penalties, opening balances, opening advance
 * credits, suspense entries and accountant bill corrections.
 *
 * <p>Every upload runs in two passes over the same validation code: {@code preview} (dry run,
 * nothing saved) and {@code apply}. In apply each row is saved through the existing service
 * method in its own transaction, so one bad row never rolls back the others, and every row is
 * re-validated against the database at that moment. Rows that already exist (same penalty,
 * same opening credit, same suspense reference) are SKIPPED so re-uploading a file is safe.</p>
 *
 * <p>This class is deliberately NOT transactional.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MaintenanceImportService {

    public enum ImportType {
        PENALTY(true),
        OPENING_BALANCE(false),
        OPENING_CREDIT(false),
        SUSPENSE(false),
        ACCOUNTANT_BILL(true);

        /** Whether the upload belongs to a selected bill month/year. */
        final boolean needsMonth;

        ImportType(boolean needsMonth) {
            this.needsMonth = needsMonth;
        }

        public static ImportType parse(String raw) {
            try {
                return ImportType.valueOf(raw.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
            } catch (Exception e) {
                throw new BusinessException("Unknown import type: " + raw);
            }
        }
    }

    // Header aliases (already normalised: lowercase, non-alphanumerics -> "_").
    private static final String[] UNIT = {"unit_number", "unit_no", "unit", "flat_no", "flat_number", "flat"};
    private static final String[] AMOUNT = {"amount"};
    private static final String[] PRINCIPAL = {"principal_arrears", "principal", "previous_balance", "previous_balance_principal"};
    private static final String[] INTEREST = {"interest_arrears", "interest", "interest_balance", "previous_balance_interest"};
    private static final String[] TOTAL = {"total_payable", "payable", "net_payable", "amount_payable", "total"};

    private final UnitRepository unitRepository;
    private final MaintenanceBillRepository billRepository;
    private final PenaltyRepository penaltyRepository;
    private final OpeningBalanceRepository openingBalanceRepository;
    private final UnitAdvanceCreditRepository advanceCreditRepository;
    private final SuspenseEntryRepository suspenseEntryRepository;
    private final PenaltyService penaltyService;
    private final OpeningBalanceService openingBalanceService;
    private final MaintenanceBillService billService;
    private final SuspenseService suspenseService;
    private final AccountantBillCorrectionService correctionService;

    // ======================== TEMPLATES ========================

    public String templateFileName(ImportType type, Integer month, Integer year) {
        String base = type.name().toLowerCase(Locale.ROOT) + "_template";
        if (type.needsMonth && month != null && year != null) {
            base += "_" + Month.of(month).name().substring(0, 3) + "_" + year;
        }
        return base + ".csv";
    }

    /**
     * CSV template with the right headers. The accountant-bill template is pre-filled with the
     * portal's current figures for every bill of the month, so the accountant only edits numbers.
     */
    public byte[] template(ImportType type, Integer month, Integer year) {
        StringBuilder sb = new StringBuilder();
        switch (type) {
            case PENALTY -> sb.append("unit_number,amount,category,reason\n");
            case OPENING_BALANCE -> sb.append("unit_number,principal_arrears,interest_arrears,as_of_date,remarks\n");
            case OPENING_CREDIT -> sb.append("unit_number,amount,received_date,remarks\n");
            case SUSPENSE -> sb.append("amount,received_date,payment_mode,reference_number,description,"
                    + "unit_number,apply_to_opening_balance,interest_outstanding_on_receipt\n");
            case ACCOUNTANT_BILL -> {
                sb.append("unit_number,total_payable,principal_arrears,interest_arrears\n");
                if (month != null && year != null) {
                    billRepository.findByBillMonthAndBillYear(month, year).stream()
                            .sorted(Comparator.comparing(b -> b.getUnit().getUnitNumber()))
                            .forEach(b -> sb.append(csv(b.getUnit().getUnitNumber())).append(',')
                                    .append(plain(b.getTotalAmount())).append(',')
                                    .append(plain(b.getPrincipalArrears())).append(',')
                                    .append(plain(b.getInterestArrears())).append('\n'));
                }
            }
        }
        // BOM so Excel opens the UTF-8 file correctly.
        return ("\uFEFF" + sb).getBytes(StandardCharsets.UTF_8);
    }

    // ======================== PREVIEW / APPLY ========================

    public ImportResultDTO process(ImportType type, MultipartFile file, Integer month, Integer year,
                                   boolean apply, String username) {
        if (type.needsMonth) {
            if (month == null || year == null || month < 1 || month > 12 || year < 2000 || year > 2100) {
                throw new BusinessException("Select a valid month and year for this upload");
            }
        }
        List<ImportRow> rows = ImportFileReader.read(file);
        Context ctx = new Context(type, month, year, apply, username, loadUnits());

        ImportResultDTO result = ImportResultDTO.builder()
                .type(type.name()).month(month).year(year).applied(apply)
                .totalRows(rows.size()).build();

        for (ImportRow row : rows) {
            ImportRowResultDTO r = ImportRowResultDTO.builder()
                    .rowNumber(row.rowNumber())
                    .unitNumber(row.get(UNIT))
                    .build();
            try {
                switch (type) {
                    case PENALTY -> penaltyRow(row, r, ctx);
                    case OPENING_BALANCE -> openingBalanceRow(row, r, ctx);
                    case OPENING_CREDIT -> openingCreditRow(row, r, ctx);
                    case SUSPENSE -> suspenseRow(row, r, ctx);
                    case ACCOUNTANT_BILL -> accountantBillRow(row, r, ctx);
                }
                if (r.getStatus() == null) {
                    r.setStatus(apply ? "APPLIED" : "OK");
                } else if (apply && "WARNING".equals(r.getStatus())) {
                    r.setStatus("APPLIED");
                }
            } catch (Exception e) {
                r.setStatus(apply ? "FAILED" : "ERROR");
                r.setMessage(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                if (!(e instanceof BusinessException)) {
                    log.warn("Import {} row {} failed", type, row.rowNumber(), e);
                }
            }
            result.getRows().add(r);
        }

        for (ImportRowResultDTO r : result.getRows()) {
            switch (r.getStatus()) {
                case "OK", "APPLIED" -> result.setOkRows(result.getOkRows() + 1);
                case "WARNING" -> {
                    result.setOkRows(result.getOkRows() + 1);
                    result.setWarningRows(result.getWarningRows() + 1);
                }
                case "SKIPPED" -> result.setSkippedRows(result.getSkippedRows() + 1);
                default -> result.setErrorRows(result.getErrorRows() + 1);
            }
        }
        if (apply) {
            log.info("Import {} applied by {}: {} saved, {} skipped, {} failed (month {}/{})",
                    type, username, result.getOkRows(), result.getSkippedRows(), result.getErrorRows(), month, year);
        }
        return result;
    }

    // ------------------------ PENALTY ------------------------

    private void penaltyRow(ImportRow row, ImportRowResultDTO r, Context ctx) {
        Unit unit = ctx.unit(row.get(UNIT));
        BigDecimal amount = requirePositive(ImportFileReader.parseAmount(row.get(AMOUNT), "amount"), "amount");
        String reason = row.get("reason", "description", "remarks");
        if (reason == null) throw new BusinessException("reason is required");
        Penalty.PenaltyCategory category = parseCategory(row.get("category", "type"));

        String key = unit.getUnitId() + "|" + amount + "|" + reason.toLowerCase(Locale.ROOT);
        boolean exists = penaltyRepository.findByUnit_UnitIdOrderByCreatedOnDesc(unit.getUnitId()).stream()
                .anyMatch(p -> p.getStatus() != Penalty.PenaltyStatus.CANCELLED
                        && ctx.month.equals(p.getBillMonth()) && ctx.year.equals(p.getBillYear())
                        && p.getAmount() != null && p.getAmount().compareTo(amount) == 0
                        && reason.equalsIgnoreCase(p.getReason()));
        if (exists || !ctx.seen.add(key)) {
            skip(r, "DUPLICATE", "Same penalty already exists for " + ctx.period());
            return;
        }

        r.setAction("CREATE");
        r.setAfter(amount + " " + category + " - " + reason);
        boolean billExists = billRepository.findByUnit_UnitIdAndBillMonthAndBillYear(
                unit.getUnitId(), ctx.month, ctx.year).isPresent();
        if (billExists) {
            warn(r, "The " + ctx.period() + " bill is already generated. Regenerate that bill to include this penalty");
        }
        if (ctx.apply) {
            PenaltyDTO dto = new PenaltyDTO();
            dto.setUnitId(unit.getUnitId());
            dto.setAmount(amount);
            dto.setReason(reason);
            dto.setCategory(category.name());
            dto.setBillMonth(ctx.month);
            dto.setBillYear(ctx.year);
            dto.setImposedBy(ctx.username);
            penaltyService.addPenalty(dto);
        }
    }

    private Penalty.PenaltyCategory parseCategory(String raw) {
        if (raw == null) return Penalty.PenaltyCategory.OTHER;
        String s = raw.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_");
        try {
            return Penalty.PenaltyCategory.valueOf(s);
        } catch (IllegalArgumentException e) {
            throw new BusinessException("Unknown category '" + raw + "'. Use one of: "
                    + Arrays.stream(Penalty.PenaltyCategory.values()).map(Enum::name).collect(Collectors.joining(", ")));
        }
    }

    // ------------------------ OPENING BALANCE ------------------------

    private void openingBalanceRow(ImportRow row, ImportRowResultDTO r, Context ctx) {
        Unit unit = ctx.unit(row.get(UNIT));
        BigDecimal principal = ImportFileReader.parseAmount(row.get(PRINCIPAL), "principal_arrears");
        BigDecimal interest = ImportFileReader.parseAmount(row.get(INTEREST), "interest_arrears");
        if (principal == null && interest == null) {
            // Allow a single "amount" column as all-principal, like the API does.
            principal = ImportFileReader.parseAmount(row.get(AMOUNT), "amount");
        }
        if (principal == null && interest == null) {
            throw new BusinessException("principal_arrears or interest_arrears is required");
        }
        BigDecimal p = principal != null ? principal : BigDecimal.ZERO.setScale(2);
        BigDecimal i = interest != null ? interest : BigDecimal.ZERO.setScale(2);
        if (p.signum() < 0 || i.signum() < 0) throw new BusinessException("Amounts cannot be negative");
        LocalDate asOf = ImportFileReader.parseDate(row.get("as_of_date", "date"), "as_of_date");
        String remarks = row.get("remarks");
        if (!ctx.seen.add(String.valueOf(unit.getUnitId()))) {
            throw new BusinessException("Unit appears more than once in this file");
        }

        OpeningBalance existing = openingBalanceRepository.findByUnit_UnitId(unit.getUnitId()).orElse(null);
        r.setAfter("principal " + p + ", interest " + i);
        if (existing == null) {
            r.setAction("CREATE");
        } else {
            BigDecimal ep = existing.getPrincipalArrears() != null ? existing.getPrincipalArrears() : BigDecimal.ZERO;
            BigDecimal ei = existing.getInterestArrears() != null ? existing.getInterestArrears() : BigDecimal.ZERO;
            r.setBefore("principal " + ep + ", interest " + ei);
            if (ep.compareTo(p) == 0 && ei.compareTo(i) == 0) {
                skip(r, "NO_CHANGE", "Opening balance already has these values");
                return;
            }
            r.setAction("UPDATE");
        }
        if (!billRepository.findByUnit_UnitIdOrderByBillYearDescBillMonthDesc(unit.getUnitId()).isEmpty()) {
            warn(r, "This unit already has bills. The opening balance only feeds the FIRST bill; "
                    + "regenerate that bill (if unpaid) for the change to show");
        }
        if (ctx.apply) {
            openingBalanceService.createOrUpdateOpeningBalance(unit.getUnitId(), p, i, asOf,
                    remarks != null ? remarks : "Bulk upload", ctx.username);
        }
    }

    // ------------------------ OPENING CREDIT ------------------------

    private void openingCreditRow(ImportRow row, ImportRowResultDTO r, Context ctx) {
        Unit unit = ctx.unit(row.get(UNIT));
        BigDecimal amount = requirePositive(ImportFileReader.parseAmount(row.get(AMOUNT), "amount"), "amount");
        LocalDate received = ImportFileReader.parseDate(row.get("received_date", "date"), "received_date");
        String remarks = row.get("remarks");

        boolean exists = advanceCreditRepository
                .findByUnit_UnitIdOrderByReceivedDateDescAdvanceCreditIdDesc(unit.getUnitId()).stream()
                .anyMatch(c -> "OPENING".equals(c.getPaymentMode())
                        && c.getStatus() != UnitAdvanceCredit.CreditStatus.REVERSED
                        && c.getAmount() != null && c.getAmount().compareTo(amount) == 0);
        if (exists || !ctx.seen.add(unit.getUnitId() + "|" + amount)) {
            skip(r, "DUPLICATE", "An opening credit of " + amount + " already exists for this unit");
            return;
        }
        r.setAction("CREATE");
        r.setAfter("credit " + amount);
        if (ctx.apply) {
            billService.createOpeningAdvanceCredit(unit.getUnitId(), amount, received,
                    remarks != null ? remarks : "Bulk upload", ctx.username);
        }
    }

    // ------------------------ SUSPENSE ------------------------

    private void suspenseRow(ImportRow row, ImportRowResultDTO r, Context ctx) {
        BigDecimal amount = requirePositive(ImportFileReader.parseAmount(row.get(AMOUNT), "amount"), "amount");
        LocalDate received = ImportFileReader.parseDate(row.get("received_date", "date"), "received_date");
        String modeRaw = row.get("payment_mode", "mode");
        PaymentMode mode = null;
        if (modeRaw != null) {
            try {
                mode = PaymentMode.valueOf(modeRaw.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z]+", "_"));
            } catch (IllegalArgumentException e) {
                throw new BusinessException("Unknown payment_mode '" + modeRaw + "'. Use one of: "
                        + Arrays.stream(PaymentMode.values()).map(Enum::name).collect(Collectors.joining(", ")));
            }
        }
        String reference = row.get("reference_number", "reference", "utr", "ref_no");
        String description = row.get("description", "remarks", "narration");
        String unitRaw = row.get(UNIT);
        Unit unit = unitRaw != null ? ctx.unit(unitRaw) : null;
        Boolean applyToOb = ImportFileReader.parseBoolean(row.get("apply_to_opening_balance"), "apply_to_opening_balance");
        BigDecimal interestOnReceipt = ImportFileReader.parseAmount(
                row.get("interest_outstanding_on_receipt"), "interest_outstanding_on_receipt");
        if (unit == null && (applyToOb != null || interestOnReceipt != null)) {
            throw new BusinessException("apply_to_opening_balance / interest_outstanding_on_receipt need a unit_number");
        }

        if (reference != null) {
            String key = reference.toLowerCase(Locale.ROOT) + "|" + amount;
            boolean exists = ctx.suspenseEntries().stream()
                    .anyMatch(s -> s.getStatus() != SuspenseEntry.SuspenseStatus.REVERSED
                            && reference.equalsIgnoreCase(s.getReferenceNumber())
                            && s.getAmount() != null && s.getAmount().compareTo(amount) == 0);
            if (exists || !ctx.seen.add(key)) {
                skip(r, "DUPLICATE", "A suspense entry with reference " + reference + " and amount " + amount + " already exists");
                return;
            }
        } else {
            warn(r, "No reference_number: re-uploading this file would create this entry again");
        }

        r.setAction(unit != null ? "ASSIGN" : "CREATE");
        r.setAfter(amount + (mode != null ? " " + mode : "") + (unit != null ? " -> " + unit.getUnitNumber() : " (unassigned)"));
        if (ctx.apply) {
            SuspenseEntryDTO created = suspenseService.createSuspenseEntry(amount, received,
                    mode != null ? mode.name() : null, reference, description, ctx.username);
            if (unit != null) {
                try {
                    suspenseService.assignToUnit(created.getSuspenseId(), unit.getUnitId(), "Bulk upload",
                            Boolean.TRUE.equals(applyToOb), interestOnReceipt, ctx.username);
                } catch (Exception e) {
                    warn(r, "Entry created (unassigned) but assignment failed: " + e.getMessage());
                    r.setAction("CREATE");
                }
            }
        }
    }

    // ------------------------ ACCOUNTANT BILL ------------------------

    private void accountantBillRow(ImportRow row, ImportRowResultDTO r, Context ctx) {
        Unit unit = ctx.unit(row.get(UNIT));
        BigDecimal total = ImportFileReader.parseAmount(row.get(TOTAL), "total_payable");
        BigDecimal principal = ImportFileReader.parseAmount(row.get(PRINCIPAL), "principal_arrears");
        BigDecimal interest = ImportFileReader.parseAmount(row.get(INTEREST), "interest_arrears");
        if (!ctx.seen.add(String.valueOf(unit.getUnitId()))) {
            throw new BusinessException("Unit appears more than once in this file");
        }
        MaintenanceBill bill = billRepository.findByUnit_UnitIdAndBillMonthAndBillYear(
                        unit.getUnitId(), ctx.month, ctx.year)
                .orElseThrow(() -> new BusinessException("No " + ctx.period() + " bill for this unit. Generate bills first"));

        AccountantBillCorrectionService.Correction c = correctionService.compute(bill, total, principal, interest);
        r.setBefore("total " + c.oldTotal() + " (P " + c.oldPrincipal() + ", I " + c.oldInterest()
                + ", adj " + c.oldAdjustment() + ")");
        r.setAfter("total " + c.newTotal() + " (P " + c.newPrincipal() + ", I " + c.newInterest()
                + ", adj " + c.newAdjustment() + ")");
        if (c.isNoChange()) {
            skip(r, "NO_CHANGE", "Portal bill already matches");
            return;
        }
        r.setAction("CORRECT");
        BigDecimal diff = c.newTotal().subtract(c.oldTotal());
        String msg = "Difference " + (diff.signum() > 0 ? "+" : "") + diff;
        if (c.paid().signum() > 0) {
            msg += "; " + c.paid() + " already paid, new balance " + c.newBalance();
        }
        r.setMessage(msg);
        if (c.adjustmentIsExtraCharge()) {
            warn(r, msg + ". Accountant's total is higher than charges + arrears; the extra "
                    + c.newAdjustment().negate() + " is recorded as a negative adjustment");
        }
        if (ctx.apply) {
            correctionService.apply(bill.getBillId(), total, principal, interest,
                    "Accountant upload " + ctx.period() + " by " + ctx.username);
        }
    }

    // ======================== HELPERS ========================

    private Map<String, Unit> loadUnits() {
        Map<String, Unit> map = new HashMap<>();
        for (Unit u : unitRepository.findAll()) {
            map.put(unitKey(u.getUnitNumber()), u);
        }
        return map;
    }

    /** "c-101", "C 101", "C101" all match unit C-101. */
    private static String unitKey(String raw) {
        return raw == null ? "" : raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static BigDecimal requirePositive(BigDecimal v, String column) {
        if (v == null) throw new BusinessException(column + " is required");
        if (v.signum() <= 0) throw new BusinessException(column + " must be greater than zero");
        return v;
    }

    private static void warn(ImportRowResultDTO r, String message) {
        r.setStatus("WARNING");
        r.setMessage(message);
    }

    private static void skip(ImportRowResultDTO r, String action, String message) {
        r.setStatus("SKIPPED");
        r.setAction(action);
        r.setMessage(message);
    }

    private static String plain(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }

    private static String csv(String v) {
        if (v == null) return "";
        return v.contains(",") || v.contains("\"") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }

    /** Per-upload state: unit lookup, in-file duplicate keys, lazily loaded suspense entries. */
    private final class Context {
        final ImportType type;
        final Integer month;
        final Integer year;
        final boolean apply;
        final String username;
        final Map<String, Unit> units;
        final Set<String> seen = new HashSet<>();
        private List<SuspenseEntry> suspense;

        Context(ImportType type, Integer month, Integer year, boolean apply, String username, Map<String, Unit> units) {
            this.type = type;
            this.month = month;
            this.year = year;
            this.apply = apply;
            this.username = username;
            this.units = units;
        }

        Unit unit(String raw) {
            if (raw == null) throw new BusinessException("unit_number is required");
            Unit u = units.get(unitKey(raw));
            if (u == null) throw new BusinessException("Unit '" + raw + "' not found");
            return u;
        }

        List<SuspenseEntry> suspenseEntries() {
            if (suspense == null) suspense = new ArrayList<>(suspenseEntryRepository.findAll());
            return suspense;
        }

        String period() {
            return month != null ? Month.of(month).name().charAt(0)
                    + Month.of(month).name().substring(1, 3).toLowerCase(Locale.ROOT) + " " + year : "";
        }
    }
}
