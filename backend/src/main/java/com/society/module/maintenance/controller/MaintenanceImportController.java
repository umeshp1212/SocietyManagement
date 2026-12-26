package com.society.module.maintenance.controller;

import com.society.common.ApiResponse;
import com.society.module.maintenance.dto.ImportResultDTO;
import com.society.module.maintenance.service.importer.MaintenanceImportService;
import com.society.module.maintenance.service.importer.MaintenanceImportService.ImportType;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * Bulk upload (CSV / Excel) for maintenance data.
 *
 * <p>Types: penalty, opening_balance, opening_credit, suspense, accountant_bill. Each type is
 * guarded by the same permission as its single-record screen. Always call {@code /preview}
 * first; {@code /apply} saves the valid rows.</p>
 */
@RestController
@RequestMapping("/maintenance/import")
@RequiredArgsConstructor
public class MaintenanceImportController {

    private final MaintenanceImportService importService;

    @GetMapping("/{type}/template")
    public ResponseEntity<byte[]> template(@PathVariable String type,
                                           @RequestParam(required = false) Integer month,
                                           @RequestParam(required = false) Integer year,
                                           Authentication authentication) {
        ImportType t = ImportType.parse(type);
        checkPermission(t, authentication);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, "text/csv; charset=UTF-8")
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + importService.templateFileName(t, month, year) + "\"")
                .body(importService.template(t, month, year));
    }

    @PostMapping(value = "/{type}/preview", consumes = "multipart/form-data")
    public ResponseEntity<ApiResponse<ImportResultDTO>> preview(@PathVariable String type,
                                                                @RequestParam("file") MultipartFile file,
                                                                @RequestParam(required = false) Integer month,
                                                                @RequestParam(required = false) Integer year,
                                                                Authentication authentication) {
        ImportType t = ImportType.parse(type);
        checkPermission(t, authentication);
        ImportResultDTO result = importService.process(t, file, month, year, false, authentication.getName());
        return ResponseEntity.ok(ApiResponse.success("Preview ready", result));
    }

    @PostMapping(value = "/{type}/apply", consumes = "multipart/form-data")
    public ResponseEntity<ApiResponse<ImportResultDTO>> apply(@PathVariable String type,
                                                              @RequestParam("file") MultipartFile file,
                                                              @RequestParam(required = false) Integer month,
                                                              @RequestParam(required = false) Integer year,
                                                              Authentication authentication) {
        ImportType t = ImportType.parse(type);
        checkPermission(t, authentication);
        ImportResultDTO result = importService.process(t, file, month, year, true, authentication.getName());
        String msg = result.getOkRows() + " row(s) saved, " + result.getSkippedRows() + " skipped, "
                + result.getErrorRows() + " failed";
        return ResponseEntity.ok(ApiResponse.success(msg, result));
    }

    /** Same permission as the matching single-record endpoint. */
    private void checkPermission(ImportType type, Authentication auth) {
        String required = switch (type) {
            case PENALTY -> "MAINTENANCE_PENALTY";
            case OPENING_BALANCE, OPENING_CREDIT -> "MAINTENANCE_OPENING_BALANCE";
            case SUSPENSE -> "MAINTENANCE_SUSPENSE";
            case ACCOUNTANT_BILL -> "MAINTENANCE_CREATE";
        };
        boolean allowed = auth != null && auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(a -> a.equals("ROLE_SUPER_ADMIN") || a.equals(required));
        if (!allowed) {
            throw new AccessDeniedException("You need the " + required + " permission for this upload");
        }
    }
}
