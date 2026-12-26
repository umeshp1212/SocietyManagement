package com.society.module.maintenance.service.importer;

import com.society.exception.BusinessException;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a CSV or Excel (.xlsx/.xls) upload into rows keyed by normalised header
 * ("Unit No." -> "unit_no"). Also holds the lenient number/date parsers shared by all imports.
 */
public final class ImportFileReader {

    /** Hard cap so a wrong file (e.g. a full ledger export) can't tie up the server. */
    public static final int MAX_ROWS = 5000;

    private ImportFileReader() {
    }

    /** One data row: its 1-based file row number (header = 1) and normalised column values. */
    public record ImportRow(int rowNumber, Map<String, String> values) {
        /** First non-blank value among the given header aliases, trimmed; null if none. */
        public String get(String... keys) {
            for (String k : keys) {
                String v = values.get(k);
                if (v != null && !v.isBlank()) return v.trim();
            }
            return null;
        }

        boolean isBlank() {
            return values.values().stream().allMatch(v -> v == null || v.isBlank());
        }
    }

    public static List<ImportRow> read(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("Please choose a file to upload");
        }
        String name = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase() : "";
        try (InputStream in = file.getInputStream()) {
            List<ImportRow> rows = (name.endsWith(".xlsx") || name.endsWith(".xls")) ? readExcel(in) : readCsv(in);
            if (rows.isEmpty()) {
                throw new BusinessException("The file has no data rows");
            }
            if (rows.size() > MAX_ROWS) {
                throw new BusinessException("Too many rows (" + rows.size() + "). Maximum is " + MAX_ROWS);
            }
            return rows;
        } catch (IOException e) {
            throw new BusinessException("Could not read the file: " + e.getMessage());
        }
    }

    private static List<ImportRow> readCsv(InputStream in) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader().setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true).setTrim(true).setAllowMissingColumnNames(true)
                .build();
        List<ImportRow> rows = new ArrayList<>();
        try (CSVParser parser = format.parse(reader)) {
            List<String> headers = parser.getHeaderNames();
            for (CSVRecord rec : parser) {
                Map<String, String> values = new LinkedHashMap<>();
                for (int i = 0; i < headers.size() && i < rec.size(); i++) {
                    String key = normaliseHeader(headers.get(i));
                    if (!key.isEmpty()) values.put(key, rec.get(i));
                }
                ImportRow row = new ImportRow((int) rec.getRecordNumber() + 1, values);
                if (!row.isBlank()) rows.add(row);
            }
        }
        return rows;
    }

    private static List<ImportRow> readExcel(InputStream in) throws IOException {
        List<ImportRow> rows = new ArrayList<>();
        DataFormatter fmt = new DataFormatter();
        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header == null) return rows;
            List<String> headers = new ArrayList<>();
            for (int c = 0; c < header.getLastCellNum(); c++) {
                Cell cell = header.getCell(c);
                headers.add(cell == null ? "" : normaliseHeader(fmt.formatCellValue(cell)));
            }
            for (int r = sheet.getFirstRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                Map<String, String> values = new LinkedHashMap<>();
                for (int c = 0; c < headers.size(); c++) {
                    if (headers.get(c).isEmpty()) continue;
                    values.put(headers.get(c), cellText(row.getCell(c), fmt));
                }
                ImportRow ir = new ImportRow(r + 1, values);
                if (!ir.isBlank()) rows.add(ir);
            }
        }
        return rows;
    }

    private static String cellText(Cell cell, DataFormatter fmt) {
        if (cell == null) return null;
        // Excel dates -> ISO so parseDate() handles them; plain numbers keep full precision.
        if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC) {
            if (DateUtil.isCellDateFormatted(cell)) {
                return cell.getLocalDateTimeCellValue().toLocalDate().toString();
            }
            return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
        }
        if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.FORMULA) {
            try {
                return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
            } catch (IllegalStateException notNumeric) {
                return cell.getStringCellValue();
            }
        }
        return fmt.formatCellValue(cell);
    }

    /** "Unit No." / " unit-number " / "\uFEFFUnit Number" -> "unit_no" / "unit_number". */
    static String normaliseHeader(String h) {
        if (h == null) return "";
        return h.replace("\uFEFF", "").trim().toLowerCase()
                .replaceAll("[^a-z0-9]+", "_")
                .replaceAll("^_+|_+$", "");
    }

    /** Lenient money parser: accepts "1,234.50", "₹ 1234", "Rs.1234". Blank -> null. */
    public static BigDecimal parseAmount(String raw, String column) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.replace(",", "").replace("₹", "").replaceAll("(?i)rs\\.?", "").trim();
        try {
            return new BigDecimal(s).setScale(2, java.math.RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            throw new BusinessException(column + " is not a number: '" + raw + "'");
        }
    }

    private static final DateTimeFormatter[] DATE_FORMATS = {
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("d/M/yyyy"),
            DateTimeFormatter.ofPattern("d-M-yyyy"),
            DateTimeFormatter.ofPattern("dd.MM.yyyy"),
    };

    /** Accepts yyyy-MM-dd, dd-MM-yyyy, dd/MM/yyyy, dd.MM.yyyy. Blank -> null. */
    public static LocalDate parseDate(String raw, String column) {
        if (raw == null || raw.isBlank()) return null;
        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                return LocalDate.parse(raw.trim(), f);
            } catch (DateTimeParseException ignored) {
                // try next format
            }
        }
        throw new BusinessException(column + " is not a valid date: '" + raw + "' (use dd-MM-yyyy)");
    }

    /** yes/no/true/false/1/0/y/n. Blank -> null. */
    public static Boolean parseBoolean(String raw, String column) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim().toLowerCase();
        if (s.equals("yes") || s.equals("y") || s.equals("true") || s.equals("1")) return true;
        if (s.equals("no") || s.equals("n") || s.equals("false") || s.equals("0")) return false;
        throw new BusinessException(column + " must be yes or no: '" + raw + "'");
    }
}
