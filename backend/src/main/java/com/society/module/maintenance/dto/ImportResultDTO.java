package com.society.module.maintenance.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * Result of a maintenance bulk import (preview or apply). In preview nothing is saved; each row
 * says what WOULD happen. In apply, each row reports what actually happened.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ImportResultDTO {

    private String type;
    private Integer month;
    private Integer year;
    /** False for preview (dry run), true once rows were saved. */
    private boolean applied;

    private int totalRows;
    /** Rows that are valid (OK + WARNING) in preview, or saved in apply. */
    private int okRows;
    private int warningRows;
    private int errorRows;
    /** Rows skipped as duplicates / no change. */
    private int skippedRows;

    @Builder.Default
    private List<ImportRowResultDTO> rows = new ArrayList<>();

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ImportRowResultDTO {
        /** 1-based row number in the file, counting the header as row 1. */
        private int rowNumber;
        private String unitNumber;
        /** OK, WARNING, ERROR, SKIPPED (preview) / APPLIED, FAILED, SKIPPED (apply). */
        private String status;
        /** CREATE, UPDATE, ASSIGN, CORRECT, DUPLICATE, NO_CHANGE. */
        private String action;
        private String message;
        /** Short human-readable summary of the current value (e.g. old bill total). */
        private String before;
        /** Short human-readable summary of the new value. */
        private String after;
    }
}
