package com.society.module.cashbook.service;

import com.society.common.PagedResponse;
import com.society.exception.BusinessException;
import com.society.exception.ResourceNotFoundException;
import com.society.module.cashbook.dto.*;
import com.society.module.cashbook.entity.*;
import com.society.module.cashbook.entity.CashBookEntry.Status;
import com.society.module.cashbook.repository.CashBookEntryRepository;
import com.society.module.cashbook.repository.CashBookReconciliationRepository;
import com.society.module.cashbook.repository.CashBookSequenceRepository;
import com.society.module.vouchercategory.entity.VoucherCategory;
import com.society.module.vouchercategory.repository.VoucherCategoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Cash book (cash in hand) following the standard imprest / petty cash flow:
 * <pre>
 *   Opening cash + Withdrawn from bank - Expenses - Deposited back to bank = Closing cash
 * </pre>
 * and a periodic physical count that must tally with the book balance.
 *
 * <p>Rules that keep the book honest:
 * <ul>
 *   <li>Cash can never go negative on any day (checked against the whole timeline, so back-dated
 *       entries and cancellations are validated too).</li>
 *   <li>Entries are never deleted. Amount, date and type are immutable; a wrong entry is
 *       cancelled with a reason and re-entered.</li>
 *   <li>Entries cannot be future-dated or pre-date the opening balance.</li>
 *   <li>Shortage/excess adjustments are only created through a reconciliation.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CashBookService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    private final CashBookEntryRepository entryRepository;
    private final CashBookReconciliationRepository reconciliationRepository;
    private final CashBookSequenceRepository sequenceRepository;
    private final VoucherCategoryRepository categoryRepository;

    // ==================== CREATE / UPDATE / CANCEL ====================

    @Transactional
    public CashBookEntryDTO createEntry(CashBookEntryRequest request) {
        if (request.getEntryType().isAdjustment()) {
            throw new BusinessException(
                    "Shortage/excess adjustments are posted through Cash Verification, not entered directly");
        }
        CashBookEntry saved = postEntry(request, null);
        return toDTO(saved, categoryNames());
    }

    @Transactional
    public CashBookEntryDTO updateEntry(Long entryId, CashBookEntryUpdateRequest request) {
        CashBookEntry entry = findEntry(entryId);
        if (entry.getStatus() != Status.ACTIVE) {
            throw new BusinessException("A cancelled entry cannot be edited");
        }
        if (entry.getEntryType() == CashBookEntryType.EXPENSE) {
            requireText(request.getCategory(), "Expense category is required");
            requireText(request.getDescription(), "Expense description is required");
        }
        if (entry.getEntryType() == CashBookEntryType.BANK_WITHDRAWAL
                || entry.getEntryType() == CashBookEntryType.BANK_DEPOSIT) {
            requireText(request.getBankName(), "Bank name is required");
        }
        entry.setCategory(trimToNull(request.getCategory()));
        entry.setDescription(trimToNull(request.getDescription()));
        entry.setPayeeName(trimToNull(request.getPayeeName()));
        entry.setBillNumber(trimToNull(request.getBillNumber()));
        entry.setBankName(trimToNull(request.getBankName()));
        entry.setReferenceNumber(trimToNull(request.getReferenceNumber()));
        return toDTO(entryRepository.save(entry), categoryNames());
    }

    @Transactional
    public CashBookEntryDTO cancelEntry(Long entryId, String reason, String cancelledBy) {
        CashBookEntry entry = findEntry(entryId);
        lockSequence(entry.getFinancialYear());
        if (entry.getStatus() != Status.ACTIVE) {
            throw new BusinessException("Entry is already cancelled");
        }

        List<CashBookEntry> remaining = entryRepository.findByStatusOrderByEntryDateAscEntryIdAsc(Status.ACTIVE)
                .stream().filter(e -> !e.getEntryId().equals(entryId)).collect(Collectors.toList());

        if (entry.getEntryType() == CashBookEntryType.OPENING_BALANCE && !remaining.isEmpty()) {
            throw new BusinessException(
                    "The opening balance cannot be cancelled while other cash book entries exist");
        }
        assertNeverNegative(remaining);

        entry.setStatus(Status.CANCELLED);
        entry.setCancellationReason(reason.trim());
        entry.setCancelledBy(cancelledBy);
        entry.setCancelledOn(LocalDateTime.now());
        log.info("Cash book entry {} cancelled by {}: {}", entry.getEntryNumber(), cancelledBy, reason);
        return toDTO(entryRepository.save(entry), categoryNames());
    }

    /**
     * Validates and persists an entry. Takes the financial-year sequence lock first so concurrent
     * writers are serialised and the balance check below is race-free.
     */
    private CashBookEntry postEntry(CashBookEntryRequest req, Long reconciliationId) {
        LocalDate date = req.getEntryDate();
        CashBookEntryType type = req.getEntryType();
        BigDecimal amount = req.getAmount().setScale(2, RoundingMode.HALF_UP);

        if (date.isAfter(LocalDate.now())) {
            throw new BusinessException("Cash book entries cannot be future-dated");
        }
        if (type == CashBookEntryType.OPENING_BALANCE) {
            if (amount.signum() < 0) {
                throw new BusinessException("Opening balance cannot be negative");
            }
        } else if (amount.signum() <= 0) {
            throw new BusinessException("Amount must be greater than zero");
        }

        String fy = financialYear(date);
        CashBookSequence sequence = lockSequence(fy);

        List<CashBookEntry> active = entryRepository.findByStatusOrderByEntryDateAscEntryIdAsc(Status.ACTIVE);
        Optional<CashBookEntry> opening = active.stream()
                .filter(e -> e.getEntryType() == CashBookEntryType.OPENING_BALANCE).findFirst();

        if (type == CashBookEntryType.OPENING_BALANCE) {
            if (opening.isPresent()) {
                throw new BusinessException("An opening balance already exists (" + opening.get().getEntryNumber()
                        + "). Cancel it first if it was entered wrongly");
            }
            if (!active.isEmpty() && date.isAfter(active.get(0).getEntryDate())) {
                throw new BusinessException("Opening balance date cannot be after the first cash book entry ("
                        + active.get(0).getEntryDate().format(DATE_FMT) + ")");
            }
        } else {
            if (opening.isEmpty()) {
                throw new BusinessException("Set the opening cash balance first (enter 0 if there was no cash)");
            }
            if (date.isBefore(opening.get().getEntryDate())) {
                throw new BusinessException("Entry date cannot be before the opening balance date ("
                        + opening.get().getEntryDate().format(DATE_FMT) + ")");
            }
        }

        switch (type) {
            case EXPENSE -> {
                requireText(req.getCategory(), "Expense category is required");
                requireText(req.getDescription(), "Expense description is required");
            }
            case BANK_WITHDRAWAL, BANK_DEPOSIT -> requireText(req.getBankName(), "Bank name is required");
            default -> { }
        }

        CashBookEntry entry = CashBookEntry.builder()
                .entryNumber(nextEntryNumber(sequence, fy))
                .entryDate(date)
                .entryType(type)
                .amount(amount)
                .category(type == CashBookEntryType.EXPENSE ? trimToNull(req.getCategory()) : null)
                .description(trimToNull(req.getDescription()))
                .payeeName(trimToNull(req.getPayeeName()))
                .billNumber(trimToNull(req.getBillNumber()))
                .bankName(trimToNull(req.getBankName()))
                .referenceNumber(trimToNull(req.getReferenceNumber()))
                .status(Status.ACTIVE)
                .financialYear(fy)
                .reconciliationId(reconciliationId)
                .build();

        List<CashBookEntry> proposed = new ArrayList<>(active);
        proposed.add(entry);
        assertNeverNegative(proposed);

        return entryRepository.save(entry);
    }

    // ==================== READ ====================

    @Transactional(readOnly = true)
    public PagedResponse<CashBookEntryDTO> getEntries(int page, int size, String type, String status,
                                                       LocalDate startDate, LocalDate endDate, String search) {
        CashBookEntryType entryType = isBlank(type) ? null : parseEnum(CashBookEntryType.class, type, "entry type");
        Status entryStatus = isBlank(status) ? null : parseEnum(Status.class, status, "status");
        String like = isBlank(search) ? null : "%" + search.trim().toLowerCase() + "%";

        Page<CashBookEntry> result = entryRepository.findWithFilters(
                entryType, entryStatus, startDate, endDate, like, PageRequest.of(page, size));

        Map<String, String> names = categoryNames();
        return PagedResponse.<CashBookEntryDTO>builder()
                .content(result.getContent().stream().map(e -> toDTO(e, names)).collect(Collectors.toList()))
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .last(result.isLast())
                .build();
    }

    @Transactional(readOnly = true)
    public CashBookEntryDTO getEntry(Long entryId) {
        return toDTO(findEntry(entryId), categoryNames());
    }

    @Transactional(readOnly = true)
    public CashBookSummaryDTO getSummary(LocalDate startDate, LocalDate endDate) {
        LocalDate end = endDate != null ? endDate : LocalDate.now();
        LocalDate start = startDate != null ? startDate : financialYearStart(end);
        validateRange(start, end);

        List<CashBookEntry> active = entryRepository.findByStatusOrderByEntryDateAscEntryIdAsc(Status.ACTIVE);
        Optional<CashBookEntry> opening = active.stream()
                .filter(e -> e.getEntryType() == CashBookEntryType.OPENING_BALANCE).findFirst();

        BigDecimal periodOpening = periodOpening(active, start, end);
        Map<CashBookEntryType, BigDecimal> totals = new EnumMap<>(CashBookEntryType.class);
        Map<String, BigDecimal> byCategory = new LinkedHashMap<>();
        for (CashBookEntry e : active) {
            if (e.getEntryType() == CashBookEntryType.OPENING_BALANCE || outside(e.getEntryDate(), start, end)) {
                continue;
            }
            totals.merge(e.getEntryType(), e.getAmount(), BigDecimal::add);
            if (e.getEntryType() == CashBookEntryType.EXPENSE) {
                byCategory.merge(e.getCategory() != null ? e.getCategory() : "UNCATEGORISED",
                        e.getAmount(), BigDecimal::add);
            }
        }

        BigDecimal withdrawn = totals.getOrDefault(CashBookEntryType.BANK_WITHDRAWAL, BigDecimal.ZERO);
        BigDecimal expenses = totals.getOrDefault(CashBookEntryType.EXPENSE, BigDecimal.ZERO);
        BigDecimal deposited = totals.getOrDefault(CashBookEntryType.BANK_DEPOSIT, BigDecimal.ZERO);
        BigDecimal adjIn = totals.getOrDefault(CashBookEntryType.EXCESS_ADJUSTMENT, BigDecimal.ZERO);
        BigDecimal adjOut = totals.getOrDefault(CashBookEntryType.SHORTAGE_ADJUSTMENT, BigDecimal.ZERO);
        BigDecimal closing = periodOpening.add(withdrawn).add(adjIn).subtract(expenses).subtract(deposited)
                .subtract(adjOut);

        Map<String, String> names = categoryNames();
        List<CashBookSummaryDTO.CategoryTotal> categoryTotals = byCategory.entrySet().stream()
                .sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed())
                .map(en -> CashBookSummaryDTO.CategoryTotal.builder()
                        .category(en.getKey())
                        .categoryName(names.getOrDefault(en.getKey(), prettify(en.getKey())))
                        .amount(en.getValue())
                        .build())
                .collect(Collectors.toList());

        Optional<CashBookReconciliation> lastRecon = reconciliationRepository
                .findFirstByOrderByReconDateDescReconciliationIdDesc();

        return CashBookSummaryDTO.builder()
                .startDate(start)
                .endDate(end)
                .openingBalanceSet(opening.isPresent())
                .openingBalanceDate(opening.map(CashBookEntry::getEntryDate).orElse(null))
                .openingBalance(periodOpening)
                .totalWithdrawn(withdrawn)
                .totalExpenses(expenses)
                .totalDeposited(deposited)
                .totalAdjustmentsIn(adjIn)
                .totalAdjustmentsOut(adjOut)
                .closingBalance(closing)
                .currentBalance(balanceAsOf(active, LocalDate.now()))
                .netMovement(withdrawn.subtract(expenses).subtract(deposited))
                .lastReconciledOn(lastRecon.map(CashBookReconciliation::getReconDate).orElse(null))
                .lastReconciliationDifference(lastRecon.map(CashBookReconciliation::getDifference).orElse(null))
                .expenseByCategory(categoryTotals)
                .build();
    }

    /** Running-balance cash book for a period. Opening + receipts - payments = closing, always. */
    @Transactional(readOnly = true)
    public CashBookLedgerDTO getLedger(LocalDate startDate, LocalDate endDate) {
        LocalDate end = endDate != null ? endDate : LocalDate.now();
        LocalDate start = startDate != null ? startDate : financialYearStart(end);
        validateRange(start, end);

        List<CashBookEntry> active = entryRepository.findByStatusOrderByEntryDateAscEntryIdAsc(Status.ACTIVE);
        BigDecimal opening = periodOpening(active, start, end);
        Map<String, String> names = categoryNames();

        BigDecimal running = opening;
        BigDecimal receipts = BigDecimal.ZERO;
        BigDecimal payments = BigDecimal.ZERO;
        List<CashBookLedgerRowDTO> rows = new ArrayList<>();

        for (CashBookEntry e : active) {
            if (e.getEntryType() == CashBookEntryType.OPENING_BALANCE || outside(e.getEntryDate(), start, end)) {
                continue;
            }
            BigDecimal in = e.getEntryType().isInflow() ? e.getAmount() : BigDecimal.ZERO;
            BigDecimal out = e.getEntryType().isInflow() ? BigDecimal.ZERO : e.getAmount();
            running = running.add(in).subtract(out);
            receipts = receipts.add(in);
            payments = payments.add(out);
            rows.add(CashBookLedgerRowDTO.builder()
                    .entryId(e.getEntryId())
                    .entryNumber(e.getEntryNumber())
                    .entryDate(e.getEntryDate())
                    .entryType(e.getEntryType().name())
                    .entryTypeLabel(e.getEntryType().getLabel())
                    .particulars(particulars(e, names))
                    .referenceNumber(e.getReferenceNumber())
                    .receipt(in)
                    .payment(out)
                    .balance(running)
                    .build());
        }

        return CashBookLedgerDTO.builder()
                .startDate(start)
                .endDate(end)
                .openingBalance(opening)
                .totalReceipts(receipts)
                .totalPayments(payments)
                .closingBalance(running)
                .rows(rows)
                .build();
    }

    // ==================== RECONCILIATION (PHYSICAL CASH COUNT) ====================

    @Transactional
    public CashBookReconciliationDTO reconcile(CashBookReconciliationRequest req) {
        LocalDate date = req.getReconDate();
        if (date.isAfter(LocalDate.now())) {
            throw new BusinessException("Cash verification date cannot be in the future");
        }

        lockSequence(financialYear(date));
        List<CashBookEntry> active = entryRepository.findByStatusOrderByEntryDateAscEntryIdAsc(Status.ACTIVE);
        Optional<CashBookEntry> opening = active.stream()
                .filter(e -> e.getEntryType() == CashBookEntryType.OPENING_BALANCE).findFirst();
        if (opening.isEmpty()) {
            throw new BusinessException("Set the opening cash balance before verifying cash");
        }
        if (date.isBefore(opening.get().getEntryDate())) {
            throw new BusinessException("Verification date cannot be before the opening balance date");
        }

        BigDecimal book = balanceAsOf(active, date);
        BigDecimal physical = req.getPhysicalCash().setScale(2, RoundingMode.HALF_UP);
        BigDecimal diff = physical.subtract(book);

        if (diff.signum() != 0 && isBlank(req.getRemarks())) {
            throw new BusinessException("Remarks are required when counted cash differs from the book balance");
        }

        CashBookReconciliation recon = reconciliationRepository.save(CashBookReconciliation.builder()
                .reconDate(date)
                .bookBalance(book)
                .physicalCash(physical)
                .difference(diff)
                .remarks(trimToNull(req.getRemarks()))
                .build());

        if (diff.signum() != 0 && req.isPostAdjustment()) {
            boolean excess = diff.signum() > 0;
            String text = (excess ? "Cash excess" : "Cash shortage") + " found on physical count of "
                    + date.format(DATE_FMT) + ": " + req.getRemarks().trim();
            CashBookEntry adjustment = postEntry(CashBookEntryRequest.builder()
                    .entryType(excess ? CashBookEntryType.EXCESS_ADJUSTMENT : CashBookEntryType.SHORTAGE_ADJUSTMENT)
                    .entryDate(date)
                    .amount(diff.abs())
                    .description(text.length() > 500 ? text.substring(0, 500) : text)
                    .build(), recon.getReconciliationId());
            recon.setAdjustmentEntryId(adjustment.getEntryId());
            recon = reconciliationRepository.save(recon);
        }
        return toReconDTO(recon);
    }

    @Transactional(readOnly = true)
    public List<CashBookReconciliationDTO> getReconciliations() {
        return reconciliationRepository.findAllByOrderByReconDateDescReconciliationIdDesc().stream()
                .map(this::toReconDTO).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<CashBookReconciliationDTO> getReconciliations(LocalDate start, LocalDate end) {
        return reconciliationRepository.findByReconDateBetweenOrderByReconDateAscReconciliationIdAsc(start, end)
                .stream().map(this::toReconDTO).collect(Collectors.toList());
    }

    // ==================== BALANCE HELPERS ====================

    /**
     * Fails if cash in hand would be negative at the end of ANY day for the given set of active
     * entries. This single check guards new entries (incl. back-dated), and cancellations.
     */
    private void assertNeverNegative(List<CashBookEntry> entries) {
        List<CashBookEntry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparing(CashBookEntry::getEntryDate)
                .thenComparing(e -> e.getEntryId() == null ? Long.MAX_VALUE : e.getEntryId()));

        BigDecimal running = BigDecimal.ZERO;
        for (int i = 0; i < sorted.size(); i++) {
            CashBookEntry e = sorted.get(i);
            running = e.getEntryType().isInflow() ? running.add(e.getAmount()) : running.subtract(e.getAmount());
            boolean endOfDay = i == sorted.size() - 1
                    || !sorted.get(i + 1).getEntryDate().equals(e.getEntryDate());
            if (endOfDay && running.signum() < 0) {
                throw new BusinessException("Cash in hand would be negative on " + e.getEntryDate().format(DATE_FMT)
                        + " (short by Rs " + running.abs().toPlainString()
                        + "). Withdraw cash from the bank first or check the amount and date");
            }
        }
    }

    private BigDecimal balanceAsOf(List<CashBookEntry> active, LocalDate asOf) {
        BigDecimal balance = BigDecimal.ZERO;
        for (CashBookEntry e : active) {
            if (e.getEntryDate().isAfter(asOf)) {
                continue;
            }
            balance = e.getEntryType().isInflow() ? balance.add(e.getAmount()) : balance.subtract(e.getAmount());
        }
        return balance;
    }

    /**
     * Cash in hand at the start of a period: everything before the start date plus any opening-balance
     * entry that falls inside the period (so a first-ever period still shows its opening figure).
     */
    private BigDecimal periodOpening(List<CashBookEntry> active, LocalDate start, LocalDate end) {
        BigDecimal balance = BigDecimal.ZERO;
        for (CashBookEntry e : active) {
            boolean before = e.getEntryDate().isBefore(start);
            boolean openingInPeriod = e.getEntryType() == CashBookEntryType.OPENING_BALANCE
                    && !e.getEntryDate().isAfter(end);
            if (before || openingInPeriod) {
                balance = e.getEntryType().isInflow() ? balance.add(e.getAmount()) : balance.subtract(e.getAmount());
            }
        }
        return balance;
    }

    private static boolean outside(LocalDate d, LocalDate start, LocalDate end) {
        return d.isBefore(start) || d.isAfter(end);
    }

    private static void validateRange(LocalDate start, LocalDate end) {
        if (start.isAfter(end)) {
            throw new BusinessException("Start date cannot be after end date");
        }
    }

    // ==================== NUMBERING ====================

    private CashBookSequence lockSequence(String fy) {
        return sequenceRepository.findByFinancialYearForUpdate(fy)
                .orElseGet(() -> sequenceRepository.saveAndFlush(CashBookSequence.builder()
                        .financialYear(fy).lastNumber(0).build()));
    }

    private String nextEntryNumber(CashBookSequence sequence, String fy) {
        int maxUsed = entryRepository.findMaxSequenceNumberByFinancialYear(fy);
        int next = Math.max(sequence.getLastNumber(), maxUsed) + 1;
        sequence.setLastNumber(next);
        sequenceRepository.save(sequence);
        return String.format("CB/%s/%03d", fy, next);
    }

    static String financialYear(LocalDate date) {
        int year = date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
        return year + "-" + String.valueOf(year + 1).substring(2);
    }

    static LocalDate financialYearStart(LocalDate date) {
        int year = date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
        return LocalDate.of(year, 4, 1);
    }

    // ==================== MAPPERS / UTIL ====================

    private CashBookEntry findEntry(Long id) {
        return entryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("CashBookEntry", "entryId", id));
    }

    private Map<String, String> categoryNames() {
        Map<String, String> names = new HashMap<>();
        for (VoucherCategory c : categoryRepository.findAllByOrderByDisplayOrderAsc()) {
            names.put(c.getCode(), c.getName());
        }
        return names;
    }

    private CashBookEntryDTO toDTO(CashBookEntry e, Map<String, String> names) {
        return CashBookEntryDTO.builder()
                .entryId(e.getEntryId())
                .entryNumber(e.getEntryNumber())
                .entryDate(e.getEntryDate())
                .entryType(e.getEntryType().name())
                .entryTypeLabel(e.getEntryType().getLabel())
                .inflow(e.getEntryType().isInflow())
                .amount(e.getAmount())
                .category(e.getCategory())
                .categoryName(e.getCategory() == null ? null
                        : names.getOrDefault(e.getCategory(), prettify(e.getCategory())))
                .description(e.getDescription())
                .payeeName(e.getPayeeName())
                .billNumber(e.getBillNumber())
                .bankName(e.getBankName())
                .referenceNumber(e.getReferenceNumber())
                .status(e.getStatus().name())
                .cancellationReason(e.getCancellationReason())
                .cancelledBy(e.getCancelledBy())
                .cancelledOn(e.getCancelledOn())
                .financialYear(e.getFinancialYear())
                .reconciliationId(e.getReconciliationId())
                .createdBy(e.getCreatedBy())
                .createdOn(e.getCreatedOn())
                .modifiedBy(e.getModifiedBy())
                .modifiedOn(e.getModifiedOn())
                .build();
    }

    private CashBookReconciliationDTO toReconDTO(CashBookReconciliation r) {
        int sign = r.getDifference().signum();
        return CashBookReconciliationDTO.builder()
                .reconciliationId(r.getReconciliationId())
                .reconDate(r.getReconDate())
                .bookBalance(r.getBookBalance())
                .physicalCash(r.getPhysicalCash())
                .difference(r.getDifference())
                .result(sign == 0 ? "TALLIED" : sign < 0 ? "SHORT" : "EXCESS")
                .remarks(r.getRemarks())
                .adjustmentEntryId(r.getAdjustmentEntryId())
                .createdBy(r.getCreatedBy())
                .createdOn(r.getCreatedOn())
                .build();
    }

    private String particulars(CashBookEntry e, Map<String, String> names) {
        List<String> parts = new ArrayList<>();
        parts.add(e.getEntryType().getLabel());
        if (e.getCategory() != null) {
            parts.add(names.getOrDefault(e.getCategory(), prettify(e.getCategory())));
        }
        if (e.getBankName() != null) {
            parts.add(e.getBankName());
        }
        if (e.getPayeeName() != null) {
            parts.add(e.getPayeeName());
        }
        if (e.getDescription() != null) {
            parts.add(e.getDescription());
        }
        return String.join(" - ", parts);
    }

    private static String prettify(String code) {
        return code == null ? "" : code.replace('_', ' ');
    }

    private static void requireText(String value, String message) {
        if (isBlank(value)) {
            throw new BusinessException(message);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String trimToNull(String s) {
        return isBlank(s) ? null : s.trim();
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, String label) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("Invalid " + label + ": " + value);
        }
    }
}
