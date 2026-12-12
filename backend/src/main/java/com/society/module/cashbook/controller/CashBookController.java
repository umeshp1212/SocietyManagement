package com.society.module.cashbook.controller;

import com.society.common.ApiResponse;
import com.society.common.PagedResponse;
import com.society.module.cashbook.dto.*;
import com.society.module.cashbook.service.CashBookExcelService;
import com.society.module.cashbook.service.CashBookService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/cash-book")
@RequiredArgsConstructor
public class CashBookController {

    private static final String VIEW = "hasRole('SUPER_ADMIN') or hasAuthority('CASH_BOOK_VIEW')";
    private static final String CREATE = "hasRole('SUPER_ADMIN') or hasAuthority('CASH_BOOK_CREATE')";
    private static final String CANCEL = "hasRole('SUPER_ADMIN') or hasAuthority('CASH_BOOK_CANCEL')";
    private static final String RECONCILE = "hasRole('SUPER_ADMIN') or hasAuthority('CASH_BOOK_RECONCILE')";
    private static final String EXPORT = "hasRole('SUPER_ADMIN') or hasAuthority('CASH_BOOK_EXPORT')";

    private final CashBookService cashBookService;
    private final CashBookExcelService excelService;

    // ==================== ENTRIES ====================

    @GetMapping
    @PreAuthorize(VIEW)
    public ResponseEntity<ApiResponse<PagedResponse<CashBookEntryDTO>>> getEntries(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(required = false) String search) {
        return ResponseEntity.ok(ApiResponse.success(
                cashBookService.getEntries(page, size, type, status, startDate, endDate, search)));
    }

    @GetMapping("/summary")
    @PreAuthorize(VIEW)
    public ResponseEntity<ApiResponse<CashBookSummaryDTO>> getSummary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return ResponseEntity.ok(ApiResponse.success(cashBookService.getSummary(startDate, endDate)));
    }

    @GetMapping("/ledger")
    @PreAuthorize(VIEW)
    public ResponseEntity<ApiResponse<CashBookLedgerDTO>> getLedger(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return ResponseEntity.ok(ApiResponse.success(cashBookService.getLedger(startDate, endDate)));
    }

    @GetMapping("/{entryId}")
    @PreAuthorize(VIEW)
    public ResponseEntity<ApiResponse<CashBookEntryDTO>> getEntry(@PathVariable Long entryId) {
        return ResponseEntity.ok(ApiResponse.success(cashBookService.getEntry(entryId)));
    }

    @PostMapping
    @PreAuthorize(CREATE)
    public ResponseEntity<ApiResponse<CashBookEntryDTO>> createEntry(
            @Valid @RequestBody CashBookEntryRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Cash book entry recorded", cashBookService.createEntry(request)));
    }

    @PutMapping("/{entryId}")
    @PreAuthorize(CREATE)
    public ResponseEntity<ApiResponse<CashBookEntryDTO>> updateEntry(
            @PathVariable Long entryId, @Valid @RequestBody CashBookEntryUpdateRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Cash book entry updated",
                cashBookService.updateEntry(entryId, request)));
    }

    @PatchMapping("/{entryId}/cancel")
    @PreAuthorize(CANCEL)
    public ResponseEntity<ApiResponse<CashBookEntryDTO>> cancelEntry(
            @PathVariable Long entryId, @Valid @RequestBody CashBookCancelRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.success("Cash book entry cancelled",
                cashBookService.cancelEntry(entryId, request.getReason(), authentication.getName())));
    }

    // ==================== CASH VERIFICATION ====================

    @GetMapping("/reconciliations")
    @PreAuthorize(VIEW)
    public ResponseEntity<ApiResponse<List<CashBookReconciliationDTO>>> getReconciliations() {
        return ResponseEntity.ok(ApiResponse.success(cashBookService.getReconciliations()));
    }

    @PostMapping("/reconciliations")
    @PreAuthorize(RECONCILE)
    public ResponseEntity<ApiResponse<CashBookReconciliationDTO>> reconcile(
            @Valid @RequestBody CashBookReconciliationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Cash verification recorded", cashBookService.reconcile(request)));
    }

    // ==================== EXPORT ====================

    @GetMapping("/export")
    @PreAuthorize(EXPORT)
    public ResponseEntity<byte[]> export(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) throws IOException {
        byte[] bytes = excelService.generate(startDate, endDate);
        String filename = "Cash_Book_" + startDate + "_to_" + endDate + ".xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE,
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .body(bytes);
    }
}
