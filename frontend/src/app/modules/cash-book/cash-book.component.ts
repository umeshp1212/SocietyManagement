import { Component, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient, HttpParams } from '@angular/common/http';
import { MatCardModule } from '@angular/material/card';
import { MatTableModule } from '@angular/material/table';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatTabsModule } from '@angular/material/tabs';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';
import { environment } from '@env/environment';
import { AuthService } from '@core/services/auth.service';

type EntryMode = 'OPENING_BALANCE' | 'BANK_WITHDRAWAL' | 'EXPENSE' | 'BANK_DEPOSIT';

interface CashBookEntry {
  entryId: number;
  entryNumber: string;
  entryDate: string;
  entryType: string;
  entryTypeLabel: string;
  inflow: boolean;
  amount: number;
  category: string | null;
  categoryName: string | null;
  description: string | null;
  payeeName: string | null;
  billNumber: string | null;
  bankName: string | null;
  referenceNumber: string | null;
  status: string;
  cancellationReason: string | null;
  cancelledBy: string | null;
  cancelledOn: string | null;
  createdBy: string | null;
}

interface CategoryOption {
  code: string;
  name: string;
}

/** Local (IST browser) date as yyyy-MM-dd without UTC shifting. */
function toIsoDate(d: Date): string {
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${d.getFullYear()}-${m}-${day}`;
}

function financialYearStart(d: Date): Date {
  const year = d.getMonth() >= 3 ? d.getFullYear() : d.getFullYear() - 1;
  return new Date(year, 3, 1);
}

@Component({
  selector: 'app-cash-book',
  standalone: true,
  imports: [
    CommonModule, FormsModule, MatCardModule, MatTableModule, MatPaginatorModule,
    MatButtonModule, MatIconModule, MatFormFieldModule, MatInputModule, MatSelectModule,
    MatCheckboxModule, MatTabsModule, MatTooltipModule, MatSnackBarModule
  ],
  template: `
    <div class="container">
      <div class="page-header">
        <h2>Cash Book</h2>
        <div class="header-actions">
          <button mat-raised-button color="primary" (click)="openForm('BANK_WITHDRAWAL')"
                  *ngIf="canCreate()">
            <mat-icon>account_balance</mat-icon> Withdraw from Bank
          </button>
          <button mat-raised-button color="accent" (click)="openForm('EXPENSE')"
                  *ngIf="canCreate()">
            <mat-icon>shopping_cart</mat-icon> Record Expense
          </button>
          <button mat-stroked-button (click)="openForm('BANK_DEPOSIT')"
                  *ngIf="canCreate()">
            <mat-icon>savings</mat-icon> Deposit to Bank
          </button>
          <button mat-stroked-button (click)="openReconForm()"
                  *ngIf="canReconcile()">
            <mat-icon>fact_check</mat-icon> Verify Cash
          </button>
          <button mat-stroked-button (click)="exportExcel()" *ngIf="canExport()" [disabled]="exporting">
            <mat-icon>download</mat-icon> Export Excel
          </button>
        </div>
      </div>
      <p class="subtitle">
        Cash in hand: Opening cash + Withdrawn from bank - Expenses - Deposited to bank = Closing cash.
        Count the physical cash regularly with "Verify Cash" so the book always tallies.
      </p>

      <!-- Backend not reachable / not updated -->
      <mat-card *ngIf="loadError" class="form-card warn-card">
        <mat-card-content>
          <p><strong>Could not load the cash book:</strong> {{ loadError }}</p>
          <p class="text-muted">If this says "not found" or "access denied", restart the backend with the latest
            code, then log out and log in again.</p>
          <button mat-stroked-button (click)="loadAll()"><mat-icon>refresh</mat-icon> Retry</button>
        </mat-card-content>
      </mat-card>

      <!-- Opening balance needed -->
      <mat-card *ngIf="summary && !summary.openingBalanceSet" class="form-card" id="opening-card">
        <mat-card-header><mat-card-title>Set Opening Cash Balance</mat-card-title></mat-card-header>
        <mat-card-content>
          <p>This is done only once, as the starting point of the cash book. To enter old withdrawals and expenses,
            set the date to the start of the financial year (01-04) and enter the cash that was in hand on that
            day (enter 0 if there was none). All later entries can then be back-dated from that date.</p>
          <div class="form-row" *ngIf="canCreate(); else noOpeningPermission">
            <mat-form-field appearance="outline">
              <mat-label>As on date</mat-label>
              <input matInput type="date" [(ngModel)]="entryForm.entryDate" [max]="today">
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Cash in hand (Rs)</mat-label>
              <input matInput type="number" min="0" [(ngModel)]="entryForm.amount">
            </mat-form-field>
            <mat-form-field appearance="outline" style="flex:2">
              <mat-label>Remarks</mat-label>
              <input matInput [(ngModel)]="entryForm.description" maxlength="500">
            </mat-form-field>
            <button mat-raised-button color="primary" (click)="setOpening()"
                    [disabled]="saving || !entryForm.entryDate || entryForm.amount === null || entryForm.amount < 0">
              <mat-icon>save</mat-icon> Save
            </button>
          </div>
          <ng-template #noOpeningPermission>
            <p class="text-muted">The opening balance has not been set yet. Ask a user with cash book entry access.</p>
          </ng-template>
        </mat-card-content>
      </mat-card>

      <!-- Period filter -->
      <div class="period-bar">
        <mat-form-field appearance="outline">
          <mat-label>From</mat-label>
          <input matInput type="date" [(ngModel)]="startDate" [max]="endDate">
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>To</mat-label>
          <input matInput type="date" [(ngModel)]="endDate" [min]="startDate">
        </mat-form-field>
        <button mat-stroked-button (click)="currentPage = 0; loadAll()"><mat-icon>refresh</mat-icon> Apply</button>
      </div>

      <!-- Summary cards -->
      <div class="summary-cards" *ngIf="summary?.openingBalanceSet">
        <mat-card class="summary-card hand">
          <mat-card-content>
            <div class="summary-label">Cash in hand (today)</div>
            <div class="summary-amount big">{{ summary.currentBalance | currency:'INR' }}</div>
            <div class="summary-note" *ngIf="summary.lastReconciledOn">
              Last verified {{ summary.lastReconciledOn | date }}:
              <strong [ngClass]="reconClass(summary.lastReconciliationDifference)">
                {{ reconText(summary.lastReconciliationDifference) }}</strong>
            </div>
            <div class="summary-note warn" *ngIf="!summary.lastReconciledOn">Cash not verified yet</div>
          </mat-card-content>
        </mat-card>
        <mat-card class="summary-card">
          <mat-card-content>
            <div class="summary-label">Opening (period)</div>
            <div class="summary-amount">{{ summary.openingBalance | currency:'INR' }}</div>
          </mat-card-content>
        </mat-card>
        <mat-card class="summary-card in">
          <mat-card-content>
            <div class="summary-label">Withdrawn from bank</div>
            <div class="summary-amount">{{ summary.totalWithdrawn | currency:'INR' }}</div>
          </mat-card-content>
        </mat-card>
        <mat-card class="summary-card out">
          <mat-card-content>
            <div class="summary-label">Cash expenses</div>
            <div class="summary-amount">{{ summary.totalExpenses | currency:'INR' }}</div>
          </mat-card-content>
        </mat-card>
        <mat-card class="summary-card out" *ngIf="summary.totalDeposited > 0">
          <mat-card-content>
            <div class="summary-label">Deposited to bank</div>
            <div class="summary-amount">{{ summary.totalDeposited | currency:'INR' }}</div>
          </mat-card-content>
        </mat-card>
        <mat-card class="summary-card">
          <mat-card-content>
            <div class="summary-label">Closing (period)</div>
            <div class="summary-amount">{{ summary.closingBalance | currency:'INR' }}</div>
          </mat-card-content>
        </mat-card>
      </div>

      <!-- Entry form (withdraw / expense / deposit / edit) -->
      <mat-card *ngIf="showEntryForm && summary?.openingBalanceSet" class="form-card" id="entry-form">
        <mat-card-header>
          <mat-card-title>{{ formTitle() }}</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <div class="form-row">
            <mat-form-field appearance="outline">
              <mat-label>Date</mat-label>
              <input matInput type="date" [(ngModel)]="entryForm.entryDate" [max]="today"
                     [min]="summary.openingBalanceDate" [disabled]="!!editingEntry">
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Amount (Rs)</mat-label>
              <input matInput type="number" min="0" [(ngModel)]="entryForm.amount" [disabled]="!!editingEntry">
            </mat-form-field>
            <mat-form-field appearance="outline" *ngIf="entryMode === 'EXPENSE'">
              <mat-label>Expense category</mat-label>
              <mat-select [(ngModel)]="entryForm.category">
                <mat-option *ngFor="let c of categories" [value]="c.code">{{ c.name }}</mat-option>
              </mat-select>
            </mat-form-field>
            <mat-form-field appearance="outline" *ngIf="entryMode !== 'EXPENSE'">
              <mat-label>Bank</mat-label>
              <input matInput [(ngModel)]="entryForm.bankName" maxlength="100" placeholder="e.g. TDCC Bank">
            </mat-form-field>
          </div>
          <div class="form-row">
            <mat-form-field appearance="outline" *ngIf="entryMode !== 'EXPENSE'">
              <mat-label>Cheque / slip / reference no</mat-label>
              <input matInput [(ngModel)]="entryForm.referenceNumber" maxlength="100">
            </mat-form-field>
            <mat-form-field appearance="outline" *ngIf="entryMode === 'EXPENSE'">
              <mat-label>Paid to</mat-label>
              <input matInput [(ngModel)]="entryForm.payeeName" maxlength="150" placeholder="Shop / person paid">
            </mat-form-field>
            <mat-form-field appearance="outline" *ngIf="entryMode === 'EXPENSE'">
              <mat-label>Bill / receipt no</mat-label>
              <input matInput [(ngModel)]="entryForm.billNumber" maxlength="50">
            </mat-form-field>
            <mat-form-field appearance="outline" style="flex:2">
              <mat-label>{{ entryMode === 'EXPENSE' ? 'Description' : 'Remarks' }}</mat-label>
              <input matInput [(ngModel)]="entryForm.description" maxlength="500">
            </mat-form-field>
          </div>
          <div class="hint" *ngIf="entryMode === 'EXPENSE' && !editingEntry">
            Cash balance available now: <strong>{{ summary.currentBalance | currency:'INR' }}</strong>.
            An expense cannot exceed the cash in hand.
          </div>
          <div class="action-buttons">
            <button mat-button (click)="closeForm()">Cancel</button>
            <button mat-raised-button color="primary" (click)="submitEntry()" [disabled]="saving || !entryFormValid()">
              <mat-icon>save</mat-icon> {{ editingEntry ? 'Update' : 'Save' }}
            </button>
          </div>
        </mat-card-content>
      </mat-card>

      <!-- Cash verification form -->
      <mat-card *ngIf="showReconForm" class="form-card">
        <mat-card-header><mat-card-title>Verify Physical Cash</mat-card-title></mat-card-header>
        <mat-card-content>
          <div class="form-row">
            <mat-form-field appearance="outline">
              <mat-label>Count date</mat-label>
              <input matInput type="date" [(ngModel)]="reconForm.reconDate" [max]="today"
                     (change)="loadBookBalance()">
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Cash counted (Rs)</mat-label>
              <input matInput type="number" min="0" [(ngModel)]="reconForm.physicalCash">
            </mat-form-field>
            <div class="recon-box">
              <div class="summary-label">Balance per book</div>
              <div class="summary-amount">{{ bookBalance | currency:'INR' }}</div>
            </div>
            <div class="recon-box" *ngIf="reconForm.physicalCash !== null">
              <div class="summary-label">Difference</div>
              <div class="summary-amount" [ngClass]="reconClass(reconDifference())">
                {{ reconText(reconDifference()) }}
              </div>
            </div>
          </div>
          <div class="form-row" *ngIf="reconForm.physicalCash !== null && reconDifference() !== 0">
            <mat-form-field appearance="outline" style="flex:2">
              <mat-label>Reason for difference (required)</mat-label>
              <input matInput [(ngModel)]="reconForm.remarks" maxlength="500">
            </mat-form-field>
            <mat-checkbox [(ngModel)]="reconForm.postAdjustment">
              Post {{ reconDifference() < 0 ? 'shortage' : 'excess' }} entry so the book matches the count
            </mat-checkbox>
          </div>
          <div class="action-buttons">
            <button mat-button (click)="showReconForm = false">Cancel</button>
            <button mat-raised-button color="primary" (click)="submitRecon()"
                    [disabled]="saving || reconForm.physicalCash === null || reconForm.physicalCash < 0 ||
                                (reconDifference() !== 0 && !reconForm.remarks.trim())">
              <mat-icon>fact_check</mat-icon> Save Verification
            </button>
          </div>
        </mat-card-content>
      </mat-card>

      <!-- Cancel form -->
      <mat-card *ngIf="cancelTarget" class="form-card warn-card">
        <mat-card-header>
          <mat-card-title>Cancel {{ cancelTarget.entryNumber }}</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <p>{{ cancelTarget.entryTypeLabel }} of <strong>{{ cancelTarget.amount | currency:'INR' }}</strong> dated
            {{ cancelTarget.entryDate | date }} will be removed from the balance. It stays visible as cancelled.</p>
          <div class="form-row">
            <mat-form-field appearance="outline" style="flex:1">
              <mat-label>Reason (required)</mat-label>
              <input matInput [(ngModel)]="cancelReason" maxlength="500">
            </mat-form-field>
          </div>
          <div class="action-buttons">
            <button mat-button (click)="cancelTarget = null">Keep entry</button>
            <button mat-raised-button color="warn" (click)="confirmCancel()"
                    [disabled]="saving || !cancelReason.trim()">
              <mat-icon>block</mat-icon> Cancel entry
            </button>
          </div>
        </mat-card-content>
      </mat-card>

      <mat-tab-group *ngIf="summary?.openingBalanceSet" animationDuration="0ms">
        <!-- CASH BOOK (running balance) -->
        <mat-tab label="Cash Book">
          <mat-card *ngIf="ledger">
            <mat-card-content>
              <div class="tally-strip">
                <span>Opening <strong>{{ ledger.openingBalance | currency:'INR' }}</strong></span>
                <span>+ Receipts <strong>{{ ledger.totalReceipts | currency:'INR' }}</strong></span>
                <span>- Payments <strong>{{ ledger.totalPayments | currency:'INR' }}</strong></span>
                <span>= Closing <strong>{{ ledger.closingBalance | currency:'INR' }}</strong></span>
                <span class="tally-ok" *ngIf="ledgerTallies()"><mat-icon>check_circle</mat-icon> Tallied</span>
                <span class="tally-bad" *ngIf="!ledgerTallies()"><mat-icon>error</mat-icon> Mismatch</span>
              </div>
              <div class="table-wrap">
                <table mat-table [dataSource]="ledger.rows" class="mat-elevation-z0">
                  <ng-container matColumnDef="entryDate">
                    <th mat-header-cell *matHeaderCellDef>Date</th>
                    <td mat-cell *matCellDef="let r">{{ r.entryDate | date }}</td>
                  </ng-container>
                  <ng-container matColumnDef="entryNumber">
                    <th mat-header-cell *matHeaderCellDef>Entry no</th>
                    <td mat-cell *matCellDef="let r">{{ r.entryNumber }}</td>
                  </ng-container>
                  <ng-container matColumnDef="particulars">
                    <th mat-header-cell *matHeaderCellDef>Particulars</th>
                    <td mat-cell *matCellDef="let r">
                      {{ r.particulars }}
                      <span class="text-muted" *ngIf="r.referenceNumber"> ({{ r.referenceNumber }})</span>
                    </td>
                  </ng-container>
                  <ng-container matColumnDef="receipt">
                    <th mat-header-cell *matHeaderCellDef class="num">Receipts</th>
                    <td mat-cell *matCellDef="let r" class="num in-text">
                      {{ r.receipt > 0 ? (r.receipt | currency:'INR') : '' }}</td>
                  </ng-container>
                  <ng-container matColumnDef="payment">
                    <th mat-header-cell *matHeaderCellDef class="num">Payments</th>
                    <td mat-cell *matCellDef="let r" class="num out-text">
                      {{ r.payment > 0 ? (r.payment | currency:'INR') : '' }}</td>
                  </ng-container>
                  <ng-container matColumnDef="balance">
                    <th mat-header-cell *matHeaderCellDef class="num">Balance</th>
                    <td mat-cell *matCellDef="let r" class="num"><strong>{{ r.balance | currency:'INR' }}</strong></td>
                  </ng-container>
                  <tr mat-header-row *matHeaderRowDef="ledgerColumns"></tr>
                  <tr mat-row *matRowDef="let row; columns: ledgerColumns;"></tr>
                </table>
              </div>
              <div class="no-data" *ngIf="ledger.rows.length === 0">
                <mat-icon>menu_book</mat-icon>
                <p>No cash movements in this period.</p>
              </div>
            </mat-card-content>
          </mat-card>
        </mat-tab>

        <!-- ALL ENTRIES -->
        <mat-tab label="All Entries">
          <div class="search-bar">
            <mat-form-field appearance="outline">
              <mat-label>Search</mat-label>
              <input matInput [(ngModel)]="searchTerm" (keyup.enter)="currentPage = 0; loadEntries()"
                     placeholder="Entry no, payee, bill, description">
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Type</mat-label>
              <mat-select [(ngModel)]="typeFilter" (selectionChange)="currentPage = 0; loadEntries()">
                <mat-option value="">All</mat-option>
                <mat-option value="BANK_WITHDRAWAL">Withdrawn from bank</mat-option>
                <mat-option value="EXPENSE">Expense</mat-option>
                <mat-option value="BANK_DEPOSIT">Deposited to bank</mat-option>
                <mat-option value="OPENING_BALANCE">Opening balance</mat-option>
                <mat-option value="SHORTAGE_ADJUSTMENT">Shortage adjustment</mat-option>
                <mat-option value="EXCESS_ADJUSTMENT">Excess adjustment</mat-option>
              </mat-select>
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Status</mat-label>
              <mat-select [(ngModel)]="statusFilter" (selectionChange)="currentPage = 0; loadEntries()">
                <mat-option value="">All</mat-option>
                <mat-option value="ACTIVE">Active</mat-option>
                <mat-option value="CANCELLED">Cancelled</mat-option>
              </mat-select>
            </mat-form-field>
          </div>
          <mat-card>
            <mat-card-content>
              <div class="table-wrap">
                <table mat-table [dataSource]="entries" class="mat-elevation-z0">
                  <ng-container matColumnDef="entryDate">
                    <th mat-header-cell *matHeaderCellDef>Date</th>
                    <td mat-cell *matCellDef="let e">{{ e.entryDate | date }}</td>
                  </ng-container>
                  <ng-container matColumnDef="entryNumber">
                    <th mat-header-cell *matHeaderCellDef>Entry no</th>
                    <td mat-cell *matCellDef="let e">{{ e.entryNumber }}</td>
                  </ng-container>
                  <ng-container matColumnDef="type">
                    <th mat-header-cell *matHeaderCellDef>Type</th>
                    <td mat-cell *matCellDef="let e">{{ e.entryTypeLabel }}</td>
                  </ng-container>
                  <ng-container matColumnDef="details">
                    <th mat-header-cell *matHeaderCellDef>Details</th>
                    <td mat-cell *matCellDef="let e">
                      <div *ngIf="e.categoryName"><strong>{{ e.categoryName }}</strong></div>
                      <div *ngIf="e.payeeName">{{ e.payeeName }}</div>
                      <div *ngIf="e.bankName">{{ e.bankName }}</div>
                      <div *ngIf="e.description">{{ e.description }}</div>
                      <div class="text-muted" *ngIf="e.billNumber">Bill: {{ e.billNumber }}</div>
                      <div class="text-muted" *ngIf="e.referenceNumber">Ref: {{ e.referenceNumber }}</div>
                      <div class="cancel-note" *ngIf="e.status === 'CANCELLED'">
                        Cancelled by {{ e.cancelledBy }} on {{ e.cancelledOn | date:'dd-MM-yyyy HH:mm' }}:
                        {{ e.cancellationReason }}
                      </div>
                    </td>
                  </ng-container>
                  <ng-container matColumnDef="amount">
                    <th mat-header-cell *matHeaderCellDef class="num">Amount</th>
                    <td mat-cell *matCellDef="let e" class="num"
                        [ngClass]="e.inflow ? 'in-text' : 'out-text'" [class.struck]="e.status === 'CANCELLED'">
                      <strong>{{ e.inflow ? '+' : '-' }}{{ e.amount | currency:'INR' }}</strong>
                    </td>
                  </ng-container>
                  <ng-container matColumnDef="status">
                    <th mat-header-cell *matHeaderCellDef>Status</th>
                    <td mat-cell *matCellDef="let e">
                      <span class="status-badge" [ngClass]="e.status.toLowerCase()">{{ e.status }}</span>
                    </td>
                  </ng-container>
                  <ng-container matColumnDef="actions">
                    <th mat-header-cell *matHeaderCellDef>Actions</th>
                    <td mat-cell *matCellDef="let e">
                      <button mat-icon-button (click)="openEdit(e)" matTooltip="Edit details"
                              *ngIf="e.status === 'ACTIVE' && canCreate()">
                        <mat-icon>edit</mat-icon>
                      </button>
                      <button mat-icon-button color="warn" (click)="openCancel(e)" matTooltip="Cancel entry"
                              *ngIf="e.status === 'ACTIVE' && canCancel()">
                        <mat-icon>block</mat-icon>
                      </button>
                    </td>
                  </ng-container>
                  <tr mat-header-row *matHeaderRowDef="entryColumns"></tr>
                  <tr mat-row *matRowDef="let row; columns: entryColumns;"
                      [class.cancelled-row]="row.status === 'CANCELLED'"></tr>
                </table>
              </div>
              <div class="no-data" *ngIf="entries.length === 0">
                <mat-icon>receipt_long</mat-icon>
                <p>No entries found</p>
              </div>
              <mat-paginator [length]="totalElements" [pageIndex]="currentPage" [pageSize]="pageSize"
                             [pageSizeOptions]="[10, 20, 50]" (page)="onPageChange($event)"></mat-paginator>
            </mat-card-content>
          </mat-card>
        </mat-tab>

        <!-- EXPENSES BY CATEGORY -->
        <mat-tab label="Expenses by Category">
          <mat-card>
            <mat-card-content>
              <table class="simple-table" *ngIf="summary.expenseByCategory?.length">
                <tr><th>Category</th><th class="num">Amount</th></tr>
                <tr *ngFor="let c of summary.expenseByCategory">
                  <td>{{ c.categoryName }}</td><td class="num">{{ c.amount | currency:'INR' }}</td>
                </tr>
                <tr class="total-row"><td>Total</td><td class="num">{{ summary.totalExpenses | currency:'INR' }}</td></tr>
              </table>
              <div class="no-data" *ngIf="!summary.expenseByCategory?.length">
                <mat-icon>pie_chart</mat-icon>
                <p>No cash expenses in this period.</p>
              </div>
            </mat-card-content>
          </mat-card>
        </mat-tab>

        <!-- CASH VERIFICATION HISTORY -->
        <mat-tab label="Cash Verification">
          <mat-card>
            <mat-card-content>
              <div class="table-wrap">
                <table mat-table [dataSource]="reconciliations" class="mat-elevation-z0">
                  <ng-container matColumnDef="reconDate">
                    <th mat-header-cell *matHeaderCellDef>Date</th>
                    <td mat-cell *matCellDef="let r">{{ r.reconDate | date }}</td>
                  </ng-container>
                  <ng-container matColumnDef="bookBalance">
                    <th mat-header-cell *matHeaderCellDef class="num">Per book</th>
                    <td mat-cell *matCellDef="let r" class="num">{{ r.bookBalance | currency:'INR' }}</td>
                  </ng-container>
                  <ng-container matColumnDef="physicalCash">
                    <th mat-header-cell *matHeaderCellDef class="num">Counted</th>
                    <td mat-cell *matCellDef="let r" class="num">{{ r.physicalCash | currency:'INR' }}</td>
                  </ng-container>
                  <ng-container matColumnDef="difference">
                    <th mat-header-cell *matHeaderCellDef class="num">Difference</th>
                    <td mat-cell *matCellDef="let r" class="num" [ngClass]="reconClass(r.difference)">
                      <strong>{{ reconText(r.difference) }}</strong></td>
                  </ng-container>
                  <ng-container matColumnDef="remarks">
                    <th mat-header-cell *matHeaderCellDef>Remarks</th>
                    <td mat-cell *matCellDef="let r">
                      {{ r.remarks || '-' }}
                      <span class="text-muted" *ngIf="r.adjustmentEntryId"> (adjustment posted)</span>
                    </td>
                  </ng-container>
                  <ng-container matColumnDef="createdBy">
                    <th mat-header-cell *matHeaderCellDef>Verified by</th>
                    <td mat-cell *matCellDef="let r">{{ r.createdBy }}</td>
                  </ng-container>
                  <tr mat-header-row *matHeaderRowDef="reconColumns"></tr>
                  <tr mat-row *matRowDef="let row; columns: reconColumns;"></tr>
                </table>
              </div>
              <div class="no-data" *ngIf="reconciliations.length === 0">
                <mat-icon>fact_check</mat-icon>
                <p>No cash verification recorded yet.</p>
              </div>
            </mat-card-content>
          </mat-card>
        </mat-tab>
      </mat-tab-group>
    </div>
  `,
  styles: [`
    .container { max-width: 1200px; margin: 0 auto; }
    .page-header { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 12px; }
    .page-header h2 { margin: 0; }
    .header-actions { display: flex; flex-wrap: wrap; gap: 8px; }
    .subtitle { color: #666; margin: 4px 0 16px; }
    .period-bar { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
    .period-bar button { margin-bottom: 20px; }
    .summary-cards { display: flex; flex-wrap: wrap; gap: 12px; margin-bottom: 16px; }
    .summary-card { flex: 1 1 160px; }
    .summary-card.hand { flex: 2 1 260px; border-left: 4px solid #1976d2; }
    .summary-card.in { border-left: 4px solid #2e7d32; }
    .summary-card.out { border-left: 4px solid #c62828; }
    .summary-label { font-size: 12px; color: #777; text-transform: uppercase; letter-spacing: .3px; }
    .summary-amount { font-size: 20px; font-weight: 600; }
    .summary-amount.big { font-size: 28px; color: #1976d2; }
    .summary-note { font-size: 12px; color: #555; margin-top: 4px; }
    .summary-note.warn { color: #e65100; }
    .form-card { margin-bottom: 16px; border: 2px solid #1976d2; }
    .warn-card { border-color: #c62828; }
    .form-row { display: flex; gap: 12px; flex-wrap: wrap; align-items: center; }
    .form-row mat-form-field { flex: 1; min-width: 180px; }
    .recon-box { flex: 1; min-width: 150px; padding: 0 8px 16px; }
    .hint { background: #e3f2fd; padding: 8px 12px; border-radius: 4px; margin-bottom: 12px; font-size: 13px; }
    .action-buttons { display: flex; justify-content: flex-end; gap: 8px; }
    .search-bar { display: flex; gap: 12px; flex-wrap: wrap; margin-top: 12px; }
    .search-bar mat-form-field { flex: 1; min-width: 180px; }
    .table-wrap { overflow-x: auto; }
    table { width: 100%; }
    .num { text-align: right; }
    .in-text { color: #2e7d32; }
    .out-text { color: #c62828; }
    .struck { text-decoration: line-through; opacity: .6; }
    .cancelled-row { background: #fafafa; color: #888; }
    .cancel-note { font-size: 12px; color: #c62828; font-style: italic; }
    .text-muted { color: #999; font-size: 12px; }
    .no-data { text-align: center; padding: 32px; color: #999; }
    .no-data mat-icon { font-size: 48px; height: 48px; width: 48px; }
    .status-badge { padding: 2px 8px; border-radius: 10px; font-size: 12px; }
    .status-badge.active { background: #e8f5e9; color: #2e7d32; }
    .status-badge.cancelled { background: #ffebee; color: #c62828; }
    .tally-strip { display: flex; flex-wrap: wrap; gap: 16px; align-items: center; padding: 8px 0 16px;
      font-size: 14px; }
    .tally-ok { color: #2e7d32; display: inline-flex; align-items: center; gap: 4px; font-weight: 600; }
    .tally-bad { color: #c62828; display: inline-flex; align-items: center; gap: 4px; font-weight: 600; }
    .tally-ok { color: #2e7d32; }
    .simple-table { width: 100%; border-collapse: collapse; }
    .simple-table th, .simple-table td { padding: 8px; border-bottom: 1px solid #eee; text-align: left; }
    .simple-table th.num, .simple-table td.num { text-align: right; }
    .total-row td { font-weight: 700; border-top: 2px solid #999; }
    .ok-text { color: #2e7d32; }
    .warn-text { color: #c62828; }
    @media (max-width: 768px) {
      .form-row { flex-direction: column; align-items: stretch; gap: 0; }
      .summary-cards { flex-direction: column; }
    }
  `]
})
export class CashBookComponent implements OnInit {
  summary: any = null;
  ledger: any = null;
  entries: CashBookEntry[] = [];
  reconciliations: any[] = [];
  categories: CategoryOption[] = [];

  ledgerColumns = ['entryDate', 'entryNumber', 'particulars', 'receipt', 'payment', 'balance'];
  entryColumns = ['entryDate', 'entryNumber', 'type', 'details', 'amount', 'status', 'actions'];
  reconColumns = ['reconDate', 'bookBalance', 'physicalCash', 'difference', 'remarks', 'createdBy'];

  today = toIsoDate(new Date());
  startDate = toIsoDate(financialYearStart(new Date()));
  endDate = this.today;

  totalElements = 0;
  pageSize = 20;
  currentPage = 0;
  searchTerm = '';
  typeFilter = '';
  statusFilter = '';

  showEntryForm = false;
  showReconForm = false;
  entryMode: EntryMode = 'EXPENSE';
  editingEntry: CashBookEntry | null = null;
  cancelTarget: CashBookEntry | null = null;
  cancelReason = '';
  saving = false;
  exporting = false;
  loadError = '';

  entryForm = this.blankEntryForm();
  reconForm = { reconDate: this.today, physicalCash: null as number | null, remarks: '', postAdjustment: true };
  bookBalance = 0;

  private apiUrl = environment.apiUrl;

  constructor(private http: HttpClient, private snackBar: MatSnackBar, private authService: AuthService) {}

  canCreate(): boolean { return this.authService.hasPermission('CASH_BOOK_CREATE'); }
  canCancel(): boolean { return this.authService.hasPermission('CASH_BOOK_CANCEL'); }
  canReconcile(): boolean { return this.authService.hasPermission('CASH_BOOK_RECONCILE'); }
  canExport(): boolean { return this.authService.hasPermission('CASH_BOOK_EXPORT'); }

  ngOnInit(): void {
    this.http.get<any>(`${this.apiUrl}/voucher-categories/active`, { params: { type: 'EXPENSE' } })
      .subscribe(res => { if (res.success) this.categories = res.data; });
    this.loadAll();
  }

  private blankEntryForm() {
    return {
      entryDate: toIsoDate(new Date()),
      amount: null as number | null,
      category: '',
      description: '',
      payeeName: '',
      billNumber: '',
      bankName: '',
      referenceNumber: ''
    };
  }

  private periodParams(): HttpParams {
    return new HttpParams().set('startDate', this.startDate).set('endDate', this.endDate);
  }

  private fail(err: any, fallback: string): void {
    this.saving = false;
    this.snackBar.open(err.error?.message || fallback, 'Close', { duration: 6000 });
  }

  // ===== LOAD =====
  loadAll(): void {
    this.loadError = '';
    this.http.get<any>(`${this.apiUrl}/cash-book/summary`, { params: this.periodParams() }).subscribe({
      next: res => {
        if (!res.success) return;
        this.summary = res.data;
        // Opening balance is normally the cash in hand at the start of the financial year,
        // so old entries from April onwards can be back-dated after it.
        if (!this.summary.openingBalanceSet && !this.showEntryForm) {
          this.entryForm.entryDate = toIsoDate(financialYearStart(new Date()));
        }
      },
      error: err => {
        this.loadError = err.status === 404 ? 'Cash book API not found (backend not updated)'
          : err.status === 403 ? 'Access denied (CASH_BOOK_VIEW permission missing)'
          : err.status === 0 ? 'Backend is not reachable'
          : (err.error?.message || `Error ${err.status}`);
      }
    });
    this.http.get<any>(`${this.apiUrl}/cash-book/ledger`, { params: this.periodParams() }).subscribe({
      next: res => { if (res.success) this.ledger = res.data; },
      error: () => {}
    });
    this.loadEntries();
    this.http.get<any>(`${this.apiUrl}/cash-book/reconciliations`).subscribe({
      next: res => { if (res.success) this.reconciliations = res.data; },
      error: () => {}
    });
  }

  loadEntries(): void {
    let params = this.periodParams().set('page', this.currentPage).set('size', this.pageSize);
    if (this.typeFilter) params = params.set('type', this.typeFilter);
    if (this.statusFilter) params = params.set('status', this.statusFilter);
    if (this.searchTerm) params = params.set('search', this.searchTerm);
    this.http.get<any>(`${this.apiUrl}/cash-book`, { params }).subscribe({
      next: res => {
        if (res.success) {
          this.entries = res.data.content;
          this.totalElements = res.data.totalElements;
        }
      },
      error: err => this.fail(err, 'Failed to load entries')
    });
  }

  onPageChange(event: PageEvent): void {
    this.currentPage = event.pageIndex;
    this.pageSize = event.pageSize;
    this.loadEntries();
  }

  ledgerTallies(): boolean {
    if (!this.ledger) return true;
    const calc = this.ledger.openingBalance + this.ledger.totalReceipts - this.ledger.totalPayments;
    return Math.abs(calc - this.ledger.closingBalance) < 0.005;
  }

  // ===== ENTRY FORM =====
  formTitle(): string {
    if (this.editingEntry) return `Edit ${this.editingEntry.entryNumber} (amount and date cannot be changed)`;
    switch (this.entryMode) {
      case 'BANK_WITHDRAWAL': return 'Cash Withdrawn from Bank';
      case 'BANK_DEPOSIT': return 'Cash Deposited to Bank';
      default: return 'Record Cash Expense';
    }
  }

  openForm(mode: EntryMode): void {
    if (!this.summary) {
      this.snackBar.open(this.loadError || 'Cash book is still loading, try again', 'Close', { duration: 5000 });
      return;
    }
    if (!this.summary.openingBalanceSet) {
      this.snackBar.open('First set the opening cash balance (enter 0 if there is no cash), then withdraw',
        'Close', { duration: 6000 });
      document.getElementById('opening-card')?.scrollIntoView({ behavior: 'smooth' });
      return;
    }
    this.entryMode = mode;
    this.editingEntry = null;
    this.entryForm = this.blankEntryForm();
    this.showEntryForm = true;
    this.showReconForm = false;
    this.cancelTarget = null;
    setTimeout(() => document.getElementById('entry-form')?.scrollIntoView({ behavior: 'smooth' }));
  }

  openEdit(e: CashBookEntry): void {
    this.entryMode = (e.entryType === 'EXPENSE' || e.entryType === 'BANK_WITHDRAWAL'
      || e.entryType === 'BANK_DEPOSIT') ? e.entryType as EntryMode : 'EXPENSE';
    this.editingEntry = e;
    this.entryForm = {
      entryDate: e.entryDate,
      amount: e.amount,
      category: e.category || '',
      description: e.description || '',
      payeeName: e.payeeName || '',
      billNumber: e.billNumber || '',
      bankName: e.bankName || '',
      referenceNumber: e.referenceNumber || ''
    };
    this.showEntryForm = !this.isNonEditableType(e);
    if (!this.showEntryForm) {
      this.snackBar.open('Opening balance and adjustment entries cannot be edited', 'Close', { duration: 4000 });
    }
    this.showReconForm = false;
    this.cancelTarget = null;
  }

  private isNonEditableType(e: CashBookEntry): boolean {
    return e.entryType === 'OPENING_BALANCE' || e.entryType.endsWith('_ADJUSTMENT');
  }

  closeForm(): void {
    this.showEntryForm = false;
    this.editingEntry = null;
  }

  entryFormValid(): boolean {
    const f = this.entryForm;
    if (!this.editingEntry && (!f.entryDate || f.amount === null || f.amount <= 0)) return false;
    if (this.entryMode === 'EXPENSE') return !!f.category && !!f.description.trim();
    return !!f.bankName.trim();
  }

  private buildPayload(type: string): any {
    const f = this.entryForm;
    return {
      entryType: type,
      entryDate: f.entryDate,
      amount: f.amount,
      category: type === 'EXPENSE' ? f.category : null,
      description: f.description,
      payeeName: type === 'EXPENSE' ? f.payeeName : null,
      billNumber: type === 'EXPENSE' ? f.billNumber : null,
      bankName: type === 'EXPENSE' ? null : f.bankName,
      referenceNumber: type === 'EXPENSE' ? null : f.referenceNumber
    };
  }

  submitEntry(): void {
    if (!this.entryFormValid() || this.saving) return;
    this.saving = true;
    if (this.editingEntry) {
      const p = this.buildPayload(this.editingEntry.entryType);
      const body = { category: p.category, description: p.description, payeeName: p.payeeName,
        billNumber: p.billNumber, bankName: p.bankName, referenceNumber: p.referenceNumber };
      this.http.put<any>(`${this.apiUrl}/cash-book/${this.editingEntry.entryId}`, body).subscribe({
        next: res => this.afterSave(res, 'Entry updated'),
        error: err => this.fail(err, 'Failed to update entry')
      });
      return;
    }
    this.http.post<any>(`${this.apiUrl}/cash-book`, this.buildPayload(this.entryMode)).subscribe({
      next: res => this.afterSave(res, 'Entry recorded'),
      error: err => this.fail(err, 'Failed to save entry')
    });
  }

  private afterSave(res: any, message: string): void {
    this.saving = false;
    if (res.success) {
      this.snackBar.open(message, 'Close', { duration: 3000 });
      this.closeForm();
      this.loadAll();
    }
  }

  setOpening(): void {
    if (this.saving || this.entryForm.amount === null) return;
    this.saving = true;
    this.http.post<any>(`${this.apiUrl}/cash-book`, {
      entryType: 'OPENING_BALANCE',
      entryDate: this.entryForm.entryDate,
      amount: this.entryForm.amount,
      description: this.entryForm.description
    }).subscribe({
      next: res => { this.entryForm = this.blankEntryForm(); this.afterSave(res, 'Opening balance saved'); },
      error: err => this.fail(err, 'Failed to save opening balance')
    });
  }

  // ===== CANCEL =====
  openCancel(e: CashBookEntry): void {
    this.cancelTarget = e;
    this.cancelReason = '';
    this.showEntryForm = false;
    this.showReconForm = false;
  }

  confirmCancel(): void {
    if (!this.cancelTarget || !this.cancelReason.trim() || this.saving) return;
    this.saving = true;
    this.http.patch<any>(`${this.apiUrl}/cash-book/${this.cancelTarget.entryId}/cancel`,
      { reason: this.cancelReason.trim() }).subscribe({
      next: res => { this.cancelTarget = null; this.afterSave(res, 'Entry cancelled'); },
      error: err => this.fail(err, 'Failed to cancel entry')
    });
  }

  // ===== CASH VERIFICATION =====
  openReconForm(): void {
    if (!this.summary?.openingBalanceSet) {
      this.snackBar.open('First set the opening cash balance', 'Close', { duration: 5000 });
      return;
    }
    this.reconForm = { reconDate: this.today, physicalCash: null, remarks: '', postAdjustment: true };
    this.showReconForm = true;
    this.showEntryForm = false;
    this.cancelTarget = null;
    this.loadBookBalance();
  }

  /** Book balance at end of the chosen date = closing balance of a period ending that day. */
  loadBookBalance(): void {
    if (!this.reconForm.reconDate) return;
    const params = new HttpParams().set('startDate', this.reconForm.reconDate).set('endDate', this.reconForm.reconDate);
    this.http.get<any>(`${this.apiUrl}/cash-book/summary`, { params }).subscribe(res => {
      if (res.success) this.bookBalance = res.data.closingBalance;
    });
  }

  reconDifference(): number {
    if (this.reconForm.physicalCash === null) return 0;
    return Math.round((this.reconForm.physicalCash - this.bookBalance) * 100) / 100;
  }

  reconClass(diff: number | null): string {
    if (diff === null || diff === 0) return 'ok-text';
    return 'warn-text';
  }

  reconText(diff: number | null): string {
    if (diff === null || diff === undefined) return '-';
    if (diff === 0) return 'Tallied';
    const amt = Math.abs(diff).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
    return diff < 0 ? `Short Rs ${amt}` : `Excess Rs ${amt}`;
  }

  submitRecon(): void {
    if (this.reconForm.physicalCash === null || this.saving) return;
    this.saving = true;
    this.http.post<any>(`${this.apiUrl}/cash-book/reconciliations`, this.reconForm).subscribe({
      next: res => {
        this.showReconForm = false;
        this.afterSave(res, res.data?.result === 'TALLIED' ? 'Cash tallies with the book' : 'Cash verification saved');
      },
      error: err => this.fail(err, 'Failed to save cash verification')
    });
  }

  // ===== EXPORT =====
  exportExcel(): void {
    this.exporting = true;
    this.http.get(`${this.apiUrl}/cash-book/export`, { params: this.periodParams(), responseType: 'blob' })
      .subscribe({
        next: blob => {
          this.exporting = false;
          const url = URL.createObjectURL(blob);
          const a = document.createElement('a');
          a.href = url;
          a.download = `Cash_Book_${this.startDate}_to_${this.endDate}.xlsx`;
          a.click();
          URL.revokeObjectURL(url);
        },
        error: async err => {
          this.exporting = false;
          let message = 'Failed to export cash book';
          try { message = JSON.parse(await err.error.text()).message || message; } catch { /* keep default */ }
          this.snackBar.open(message, 'Close', { duration: 6000 });
        }
      });
  }
}
