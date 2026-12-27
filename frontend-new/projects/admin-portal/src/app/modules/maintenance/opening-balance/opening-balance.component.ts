import { Component, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient } from '@angular/common/http';
import { MatCardModule } from '@angular/material/card';
import { MatTableModule } from '@angular/material/table';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatDialogModule, MatDialog } from '@angular/material/dialog';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';
import { MatChipsModule } from '@angular/material/chips';
import { MatTooltipModule } from '@angular/material/tooltip';
import { environment } from '@env/environment';
import { AuthService } from '@core/services/auth.service';
import { SearchableSelectComponent } from '@shared/components/searchable-select';
import { BackButtonComponent } from '@shared/components/back-button';

interface OpeningBalance {
  openingBalanceId: number;
  unitId: number;
  unitNumber: string;
  ownerName: string;
  principalArrears: number;
  interestArrears: number;
  amount: number;
  asOfDate: string;
  remarks: string;
  enteredBy: string;
  paidAmount: number;
  balanceAmount: number;
  currentOutstanding: number;
  createdOn: string;
}

interface UnitOption {
  unitId: number;
  unitNumber: string;
  primaryOwnerName?: string;
  allOwnerNames?: string;
}

import { BulkImportButtonComponent } from '@shared/components/bulk-import';

@Component({
  selector: 'app-opening-balance',
  standalone: true,
  imports: [
    CommonModule, FormsModule, MatCardModule, MatTableModule, MatButtonModule,
    MatIconModule, MatFormFieldModule, MatInputModule, MatSelectModule,
    MatDialogModule, MatSnackBarModule, MatChipsModule, MatTooltipModule,
    SearchableSelectComponent, BackButtonComponent, BulkImportButtonComponent
  ],
  template: `
    <div class="container">
      <app-back-button link="/maintenance" label="Back to Bills"></app-back-button>
      <div class="page-header">
        <h2>Opening Balances (Legacy Arrears)</h2>
        <div style="display: flex; gap: 8px; align-items: center;">
        <app-bulk-import-button *ngIf="canManage()" type="OPENING_BALANCE"
                                (imported)="loadBalances(); loadSummary()"></app-bulk-import-button>
        <button mat-raised-button color="primary" (click)="showAddForm = !showAddForm" *ngIf="canManage()">
          <mat-icon>{{ showAddForm ? 'close' : 'add' }}</mat-icon>
          {{ showAddForm ? 'Cancel' : 'Add Opening Balance' }}
        </button>
        </div>
      </div>

      <p class="subtitle">
        Enter outstanding amounts from before the system was deployed, split into Principal Arrears
        and Interest Arrears. These carry into each unit's bill and show transparently to members.
      </p>

      <!-- Summary Cards -->
      <div class="summary-cards" *ngIf="summary">
        <mat-card>
          <mat-card-content>
            <div class="summary-label">Total Entries</div>
            <div class="summary-value">{{ summary.totalEntries }}</div>
          </mat-card-content>
        </mat-card>
        <mat-card>
          <mat-card-content>
            <div class="summary-label">Outstanding Entries</div>
            <div class="summary-value">{{ summary.outstandingEntries }}</div>
          </mat-card-content>
        </mat-card>
        <mat-card>
          <mat-card-content>
            <div class="summary-label">Total Outstanding</div>
            <div class="summary-value">{{ summary.totalOutstandingAmount | currency:'INR' }}</div>
          </mat-card-content>
        </mat-card>
      </div>

      <!-- Add/Edit Form -->
      <mat-card *ngIf="showAddForm" class="form-card">
        <mat-card-header>
          <mat-card-title>{{ editingId ? 'Update' : 'Add' }} Opening Balance</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <div class="form-row">
            <app-searchable-select
              [(ngModel)]="formData.unitId"
              name="obUnitId"
              [ngModelOptions]="{ standalone: true }"
              label="Select Unit"
              placeholder="Search by unit or owner..."
              [options]="units"
              valueKey="unitId"
              [labelWith]="unitLabel">
            </app-searchable-select>
          </div>

          <div class="form-row">
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Principal Arrears (Rs)</mat-label>
              <input matInput type="number" min="0" [(ngModel)]="formData.principalArrears" placeholder="0.00">
              <mat-hint>Unpaid principal carried in from before go-live</mat-hint>
            </mat-form-field>

            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Interest Arrears (Rs)</mat-label>
              <input matInput type="number" min="0" [(ngModel)]="formData.interestArrears" placeholder="0.00">
              <mat-hint>Accrued interest carried in from before go-live</mat-hint>
            </mat-form-field>
          </div>

          <div class="total-preview">
            Total Opening Balance:
            <strong>{{ totalArrears() | currency:'INR' }}</strong>
          </div>

          <div class="form-row">
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>As of Date</mat-label>
              <input matInput type="date" [(ngModel)]="formData.asOfDate">
            </mat-form-field>

            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Remarks</mat-label>
              <input matInput [(ngModel)]="formData.remarks" placeholder="e.g., Arrears from April 2019 to March 2026">
            </mat-form-field>
          </div>

          <div class="action-buttons">
            <button mat-button (click)="showAddForm = false; resetForm()">Cancel</button>
            <button mat-raised-button color="primary" (click)="saveOpeningBalance()"
                    [disabled]="!formData.unitId || totalArrears() <= 0">
              <mat-icon>save</mat-icon> Save
            </button>
          </div>
        </mat-card-content>
      </mat-card>

      <!-- Table -->
      <mat-card>
        <mat-card-content>
          <table mat-table [dataSource]="balances" class="mat-elevation-z0">
            <ng-container matColumnDef="unitNumber">
              <th mat-header-cell *matHeaderCellDef>Unit</th>
              <td mat-cell *matCellDef="let b">{{ b.unitNumber }}</td>
            </ng-container>
            <ng-container matColumnDef="ownerName">
              <th mat-header-cell *matHeaderCellDef>Owner</th>
              <td mat-cell *matCellDef="let b">{{ b.ownerName || '-' }}</td>
            </ng-container>
            <ng-container matColumnDef="principalArrears">
              <th mat-header-cell *matHeaderCellDef>Principal Arrears</th>
              <td mat-cell *matCellDef="let b">{{ b.principalArrears | currency:'INR' }}</td>
            </ng-container>
            <ng-container matColumnDef="interestArrears">
              <th mat-header-cell *matHeaderCellDef>Interest Arrears</th>
              <td mat-cell *matCellDef="let b">{{ b.interestArrears | currency:'INR' }}</td>
            </ng-container>
            <ng-container matColumnDef="amount">
              <th mat-header-cell *matHeaderCellDef>Total</th>
              <td mat-cell *matCellDef="let b">{{ b.amount | currency:'INR' }}</td>
            </ng-container>
            <ng-container matColumnDef="paidAmount">
              <th mat-header-cell *matHeaderCellDef>Paid</th>
              <td mat-cell *matCellDef="let b">{{ b.paidAmount | currency:'INR' }}</td>
            </ng-container>
            <ng-container matColumnDef="balanceAmount">
              <th mat-header-cell *matHeaderCellDef>Balance Due</th>
              <td mat-cell *matCellDef="let b">
                <span [class.text-warn]="b.balanceAmount > 0">{{ b.balanceAmount | currency:'INR' }}</span>
              </td>
            </ng-container>
            <ng-container matColumnDef="currentOutstanding">
              <th mat-header-cell *matHeaderCellDef>Current Outstanding</th>
              <td mat-cell *matCellDef="let b">
                <span [class.text-warn]="b.currentOutstanding > 0">{{ b.currentOutstanding | currency:'INR' }}</span>
              </td>
            </ng-container>
            <ng-container matColumnDef="asOfDate">
              <th mat-header-cell *matHeaderCellDef>As of Date</th>
              <td mat-cell *matCellDef="let b">{{ b.asOfDate | date }}</td>
            </ng-container>
            <ng-container matColumnDef="remarks">
              <th mat-header-cell *matHeaderCellDef>Remarks</th>
              <td mat-cell *matCellDef="let b">{{ b.remarks || '-' }}</td>
            </ng-container>
            <ng-container matColumnDef="actions">
              <th mat-header-cell *matHeaderCellDef>Actions</th>
              <td mat-cell *matCellDef="let b">
                <button mat-icon-button (click)="editBalance(b)" matTooltip="Edit" *ngIf="canManage()">
                  <mat-icon>edit</mat-icon>
                </button>
              </td>
            </ng-container>
            <tr mat-header-row *matHeaderRowDef="displayedColumns"></tr>
            <tr mat-row *matRowDef="let row; columns: displayedColumns;"></tr>
          </table>

          <div *ngIf="balances.length === 0" class="no-data">
            <mat-icon>account_balance_wallet</mat-icon>
            <p>No opening balances entered yet</p>
          </div>
        </mat-card-content>
      </mat-card>
    </div>
  `,
  styles: [`
    .subtitle { color: #666; margin-bottom: 16px; }
    .summary-cards { display: flex; gap: 16px; margin-bottom: 20px; flex-wrap: wrap; }
    .summary-cards mat-card { flex: 1; min-width: 150px; text-align: center; }
    .summary-label { font-size: 12px; color: #666; }
    .summary-value { font-size: 1.5rem; font-weight: 500; color: #1976d2; }
    .form-card { margin-bottom: 20px; }
    .total-preview { margin: 4px 0 12px; font-size: 0.95rem; color: #444; }
    .total-preview strong { color: #1976d2; font-size: 1.1rem; }
    .form-row { display: flex; gap: 16px; }
    .form-row > mat-form-field,
    .form-row > app-searchable-select { flex: 1 1 0; min-width: 0; }
    .full-width { width: 100%; }
    .text-warn { color: #c62828; font-weight: 500; }
    .no-data { text-align: center; padding: 32px; color: #999; }
    .no-data mat-icon { font-size: 48px; height: 48px; width: 48px; }

    @media (max-width: 768px) {
      .form-row { flex-direction: column; gap: 0; }
      .summary-cards { flex-direction: column; }
    }
  `]
})
export class OpeningBalanceComponent implements OnInit {
  balances: OpeningBalance[] = [];
  units: UnitOption[] = [];

  /** Display label for a unit option in the searchable dropdown. */
  readonly unitLabel = (u: UnitOption): string =>
    `${u.unitNumber} - ${u.allOwnerNames || u.primaryOwnerName || 'No owner'}`;
  summary: any = null;
  showAddForm = false;
  editingId: number | null = null;
  displayedColumns = ['unitNumber', 'ownerName', 'principalArrears', 'interestArrears', 'amount', 'paidAmount', 'balanceAmount', 'currentOutstanding', 'asOfDate', 'remarks', 'actions'];

  formData = {
    unitId: null as number | null,
    principalArrears: null as number | null,
    interestArrears: null as number | null,
    asOfDate: '',
    remarks: ''
  };

  /** Derived total = principal + interest arrears. */
  totalArrears(): number {
    return (Number(this.formData.principalArrears) || 0) + (Number(this.formData.interestArrears) || 0);
  }

  private apiUrl = environment.apiUrl;

  constructor(private http: HttpClient, private snackBar: MatSnackBar, private authService: AuthService) {}

  canManage(): boolean {
    return this.authService.hasPermission('MAINTENANCE_OPENING_BALANCE');
  }

  ngOnInit(): void {
    this.loadBalances();
    this.loadUnits();
    this.loadSummary();
  }

  loadBalances(): void {
    this.http.get<any>(`${this.apiUrl}/opening-balances`).subscribe(res => {
      if (res.success) this.balances = res.data;
    });
  }

  loadUnits(): void {
    this.http.get<any>(`${this.apiUrl}/units?page=0&size=500`).subscribe(res => {
      if (res.success) this.units = res.data.content;
    });
  }

  loadSummary(): void {
    this.http.get<any>(`${this.apiUrl}/opening-balances/summary`).subscribe(res => {
      if (res.success) this.summary = res.data;
    });
  }

  saveOpeningBalance(): void {
    if (!this.formData.unitId || this.totalArrears() <= 0) return;

    this.http.post<any>(`${this.apiUrl}/opening-balances`, {
      unitId: this.formData.unitId,
      principalArrears: Number(this.formData.principalArrears) || 0,
      interestArrears: Number(this.formData.interestArrears) || 0,
      asOfDate: this.formData.asOfDate || null,
      remarks: this.formData.remarks || null
    }).subscribe({
      next: (res) => {
        if (res.success) {
          this.snackBar.open('Opening balance saved', 'Close', { duration: 3000 });
          this.showAddForm = false;
          this.resetForm();
          this.loadBalances();
          this.loadSummary();
        }
      },
      error: (err) => {
        this.snackBar.open(err.error?.message || 'Failed to save', 'Close', { duration: 5000 });
      }
    });
  }

  editBalance(balance: OpeningBalance): void {
    this.formData = {
      unitId: balance.unitId,
      principalArrears: balance.principalArrears ?? balance.amount ?? null,
      interestArrears: balance.interestArrears ?? 0,
      asOfDate: balance.asOfDate || '',
      remarks: balance.remarks || ''
    };
    this.editingId = balance.openingBalanceId;
    this.showAddForm = true;
  }

  resetForm(): void {
    this.formData = { unitId: null, principalArrears: null, interestArrears: null, asOfDate: '', remarks: '' };
    this.editingId = null;
  }
}
