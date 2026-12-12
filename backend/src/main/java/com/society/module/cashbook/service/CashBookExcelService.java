package com.society.module.cashbook.service;

import com.society.exception.BusinessException;
import com.society.module.cashbook.dto.*;
import com.society.module.settings.entity.SocietySettings;
import com.society.module.settings.service.SocietySettingsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/** Excel export of the cash book: a standard two-column (receipts / payments) cash book with running balance. */
@Service
@RequiredArgsConstructor
@Slf4j
public class CashBookExcelService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    private final CashBookService cashBookService;
    private final SocietySettingsService settingsService;

    @Transactional(readOnly = true)
    public byte[] generate(LocalDate start, LocalDate end) throws IOException {
        if (start == null || end == null) {
            throw new BusinessException("Both start date and end date are required");
        }
        if (start.isAfter(end)) {
            throw new BusinessException("Start date cannot be after end date");
        }

        CashBookLedgerDTO ledger = cashBookService.getLedger(start, end);
        CashBookSummaryDTO summary = cashBookService.getSummary(start, end);
        var recons = cashBookService.getReconciliations(start, end);

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles s = new Styles(wb);
            String society = societyName();
            buildCashBookSheet(wb, s, society, ledger);
            buildSummarySheet(wb, s, society, summary);
            buildReconciliationSheet(wb, s, society, start, end, recons);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private void buildCashBookSheet(XSSFWorkbook wb, Styles s, String society, CashBookLedgerDTO l) {
        Sheet sheet = wb.createSheet("Cash Book");
        int[] widths = {12, 16, 22, 60, 22, 16, 16, 16};
        for (int i = 0; i < widths.length; i++) sheet.setColumnWidth(i, widths[i] * 256);

        int r = title(sheet, s, society, "Cash Book (Cash in Hand)", period(l.getStartDate(), l.getEndDate()), 7);
        r++;
        String[] headers = {"Date", "Entry No", "Type", "Particulars", "Reference", "Receipts (Dr)",
                "Payments (Cr)", "Balance"};
        Row head = sheet.createRow(r++);
        for (int i = 0; i < headers.length; i++) {
            text(head, i, headers[i], i >= 5 ? s.headerRight : s.header);
        }

        Row open = sheet.createRow(r++);
        text(open, 0, l.getStartDate().format(DATE_FMT), s.text);
        text(open, 1, "", s.text);
        text(open, 2, "", s.text);
        text(open, 3, "Opening cash balance (brought forward)", s.bold);
        text(open, 4, "", s.text);
        text(open, 5, "", s.text);
        text(open, 6, "", s.text);
        num(open, 7, l.getOpeningBalance(), s.amountBold);

        for (CashBookLedgerRowDTO row : l.getRows()) {
            Row x = sheet.createRow(r++);
            text(x, 0, row.getEntryDate().format(DATE_FMT), s.text);
            text(x, 1, row.getEntryNumber(), s.text);
            text(x, 2, row.getEntryTypeLabel(), s.text);
            text(x, 3, row.getParticulars(), s.text);
            text(x, 4, row.getReferenceNumber() != null ? row.getReferenceNumber() : "", s.text);
            num(x, 5, row.getReceipt(), s.amount);
            num(x, 6, row.getPayment(), s.amount);
            num(x, 7, row.getBalance(), s.amount);
        }

        Row total = sheet.createRow(r++);
        text(total, 3, "TOTAL", s.totalLabel);
        num(total, 5, l.getTotalReceipts(), s.totalAmount);
        num(total, 6, l.getTotalPayments(), s.totalAmount);
        num(total, 7, l.getClosingBalance(), s.totalAmount);

        r++;
        Row chk = sheet.createRow(r++);
        text(chk, 3, "Check: Opening + Receipts - Payments = Closing", s.note);
        BigDecimal calc = l.getOpeningBalance().add(l.getTotalReceipts()).subtract(l.getTotalPayments());
        text(chk, 4, calc.compareTo(l.getClosingBalance()) == 0 ? "TALLIED" : "MISMATCH", s.bold);

        Row gen = sheet.createRow(r);
        text(gen, 3, "Generated on: " + LocalDate.now().format(DATE_FMT), s.note);
        sheet.createFreezePane(0, 5);
    }

    private void buildSummarySheet(XSSFWorkbook wb, Styles s, String society, CashBookSummaryDTO m) {
        Sheet sheet = wb.createSheet("Summary");
        sheet.setColumnWidth(0, 50 * 256);
        sheet.setColumnWidth(1, 20 * 256);

        int r = title(sheet, s, society, "Cash Book Summary", period(m.getStartDate(), m.getEndDate()), 1);
        r++;
        r = line(sheet, r, "Opening cash balance", m.getOpeningBalance(), s, false);
        r = line(sheet, r, "Add: Cash withdrawn from bank", m.getTotalWithdrawn(), s, false);
        r = line(sheet, r, "Add: Cash excess adjustments", m.getTotalAdjustmentsIn(), s, false);
        r = line(sheet, r, "Less: Cash expenses", m.getTotalExpenses(), s, false);
        r = line(sheet, r, "Less: Cash deposited to bank", m.getTotalDeposited(), s, false);
        r = line(sheet, r, "Less: Cash shortage adjustments", m.getTotalAdjustmentsOut(), s, false);
        r = line(sheet, r, "Closing cash balance", m.getClosingBalance(), s, true);

        r++;
        Row h = sheet.createRow(r++);
        text(h, 0, "Expenses by category", s.header);
        text(h, 1, "Amount (INR)", s.headerRight);
        for (CashBookSummaryDTO.CategoryTotal c : m.getExpenseByCategory()) {
            r = line(sheet, r, c.getCategoryName(), c.getAmount(), s, false);
        }
        if (m.getExpenseByCategory().isEmpty()) {
            text(sheet.createRow(r++), 0, "No cash expenses in this period.", s.note);
        }
        r = line(sheet, r, "Total expenses", m.getTotalExpenses(), s, true);
    }

    private void buildReconciliationSheet(XSSFWorkbook wb, Styles s, String society, LocalDate start,
                                          LocalDate end, java.util.List<CashBookReconciliationDTO> recons) {
        Sheet sheet = wb.createSheet("Cash Verification");
        int[] widths = {14, 18, 18, 18, 14, 60, 20};
        for (int i = 0; i < widths.length; i++) sheet.setColumnWidth(i, widths[i] * 256);

        int r = title(sheet, s, society, "Physical Cash Verification", period(start, end), 6);
        r++;
        String[] headers = {"Date", "Book balance", "Counted cash", "Difference", "Result", "Remarks", "Verified by"};
        Row head = sheet.createRow(r++);
        for (int i = 0; i < headers.length; i++) {
            text(head, i, headers[i], i >= 1 && i <= 3 ? s.headerRight : s.header);
        }
        for (CashBookReconciliationDTO d : recons) {
            Row x = sheet.createRow(r++);
            text(x, 0, d.getReconDate().format(DATE_FMT), s.text);
            num(x, 1, d.getBookBalance(), s.amount);
            num(x, 2, d.getPhysicalCash(), s.amount);
            num(x, 3, d.getDifference(), s.amount);
            text(x, 4, d.getResult(), s.text);
            text(x, 5, d.getRemarks() != null ? d.getRemarks() : "", s.text);
            text(x, 6, d.getCreatedBy() != null ? d.getCreatedBy() : "", s.text);
        }
        if (recons.isEmpty()) {
            text(sheet.createRow(r), 0, "No cash verification recorded in this period.", s.note);
        }
    }

    // ---------- helpers ----------

    private int title(Sheet sheet, Styles s, String society, String title, String subtitle, int lastCol) {
        int r = 0;
        for (String[] t : new String[][]{{society, "society"}, {title, "title"}, {subtitle, "sub"}}) {
            Row row = sheet.createRow(r++);
            Cell c = row.createCell(0);
            c.setCellValue(t[0]);
            c.setCellStyle("society".equals(t[1]) ? s.society : "title".equals(t[1]) ? s.title : s.subtitle);
            if (lastCol > 0) {
                sheet.addMergedRegion(new CellRangeAddress(row.getRowNum(), row.getRowNum(), 0, lastCol));
            }
        }
        return r;
    }

    private int line(Sheet sheet, int r, String label, BigDecimal value, Styles s, boolean total) {
        Row row = sheet.createRow(r);
        text(row, 0, label, total ? s.totalLabel : s.text);
        num(row, 1, value, total ? s.totalAmount : s.amount);
        return r + 1;
    }

    private String period(LocalDate start, LocalDate end) {
        return "For the period " + start.format(DATE_FMT) + " to " + end.format(DATE_FMT);
    }

    private String societyName() {
        try {
            SocietySettings st = settingsService.getSettings();
            return st != null && st.getSocietyName() != null ? st.getSocietyName() : "Society Management";
        } catch (Exception e) {
            log.warn("Could not load society settings for cash book header: {}", e.getMessage());
            return "Society Management";
        }
    }

    private static void text(Row row, int col, String value, CellStyle style) {
        Cell c = row.createCell(col);
        c.setCellValue(value != null ? value : "");
        if (style != null) c.setCellStyle(style);
    }

    private static void num(Row row, int col, BigDecimal value, CellStyle style) {
        Cell c = row.createCell(col);
        c.setCellValue(value != null ? value.doubleValue() : 0d);
        if (style != null) c.setCellStyle(style);
    }

    private static final class Styles {
        final CellStyle society, title, subtitle, header, headerRight, text, bold, amount, amountBold,
                totalLabel, totalAmount, note;

        Styles(Workbook wb) {
            Font big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 14);
            Font mid = wb.createFont();
            mid.setBold(true);
            mid.setFontHeightInPoints((short) 12);
            Font bold = wb.createFont();
            bold.setBold(true);
            Font white = wb.createFont();
            white.setBold(true);
            white.setColor(IndexedColors.WHITE.getIndex());
            Font grey = wb.createFont();
            grey.setItalic(true);
            grey.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
            short inr = wb.createDataFormat().getFormat("#,##0.00");

            society = centered(wb, big);
            title = centered(wb, mid);
            subtitle = centered(wb, null);

            header = wb.createCellStyle();
            box(header);
            header.setFont(white);
            header.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            headerRight = wb.createCellStyle();
            headerRight.cloneStyleFrom(header);
            headerRight.setAlignment(HorizontalAlignment.RIGHT);

            text = wb.createCellStyle();
            box(text);
            text.setWrapText(true);
            text.setVerticalAlignment(VerticalAlignment.TOP);

            this.bold = wb.createCellStyle();
            box(this.bold);
            this.bold.setFont(bold);

            amount = wb.createCellStyle();
            box(amount);
            amount.setDataFormat(inr);
            amount.setAlignment(HorizontalAlignment.RIGHT);

            amountBold = wb.createCellStyle();
            amountBold.cloneStyleFrom(amount);
            amountBold.setFont(bold);

            totalLabel = wb.createCellStyle();
            box(totalLabel);
            totalLabel.setFont(bold);
            totalLabel.setAlignment(HorizontalAlignment.RIGHT);
            totalLabel.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            totalLabel.setFillPattern(FillPatternType.SOLID_FOREGROUND);

            totalAmount = wb.createCellStyle();
            totalAmount.cloneStyleFrom(amountBold);
            totalAmount.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            totalAmount.setFillPattern(FillPatternType.SOLID_FOREGROUND);

            note = wb.createCellStyle();
            note.setFont(grey);
        }

        private static CellStyle centered(Workbook wb, Font font) {
            CellStyle st = wb.createCellStyle();
            if (font != null) st.setFont(font);
            st.setAlignment(HorizontalAlignment.CENTER);
            return st;
        }

        private static void box(CellStyle st) {
            st.setBorderTop(BorderStyle.THIN);
            st.setBorderBottom(BorderStyle.THIN);
            st.setBorderLeft(BorderStyle.THIN);
            st.setBorderRight(BorderStyle.THIN);
        }
    }
}
