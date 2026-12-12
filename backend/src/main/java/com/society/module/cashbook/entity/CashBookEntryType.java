package com.society.module.cashbook.entity;

/**
 * Kinds of cash book entries. The cash book only tracks physical cash in hand:
 * <ul>
 *   <li>Receipts side (cash IN): opening balance, bank withdrawal, excess adjustment.</li>
 *   <li>Payments side (cash OUT): expense, deposit back to bank, shortage adjustment.</li>
 * </ul>
 * Bank withdrawal / deposit are "contra" entries: they move money between bank and cash,
 * so they are NOT income or expense.
 */
public enum CashBookEntryType {
    OPENING_BALANCE(true, "Opening Balance"),
    BANK_WITHDRAWAL(true, "Withdrawn from Bank"),
    EXCESS_ADJUSTMENT(true, "Cash Excess Adjustment"),
    EXPENSE(false, "Cash Expense"),
    BANK_DEPOSIT(false, "Deposited to Bank"),
    SHORTAGE_ADJUSTMENT(false, "Cash Shortage Adjustment");

    private final boolean inflow;
    private final String label;

    CashBookEntryType(boolean inflow, String label) {
        this.inflow = inflow;
        this.label = label;
    }

    /** True when the entry increases cash in hand. */
    public boolean isInflow() {
        return inflow;
    }

    public String getLabel() {
        return label;
    }

    /** Adjustments are only created by a reconciliation, never directly by the user. */
    public boolean isAdjustment() {
        return this == EXCESS_ADJUSTMENT || this == SHORTAGE_ADJUSTMENT;
    }
}
