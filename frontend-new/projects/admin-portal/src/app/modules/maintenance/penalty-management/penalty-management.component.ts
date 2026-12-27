import { Component, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ReactiveFormsModule, FormBuilder, FormGroup, Validators } from '@angular/forms';
import { RouterModule } from '@angular/router';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatTableModule } from '@angular/material/table';
import { MatChipsModule } from '@angular/material/chips';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';
import { MaintenanceService } from '@core/services/maintenance.service';
import { OwnerService } from '@core/services/owner.service';
import { AuthService } from '@core/services/auth.service';
import { SearchableSelectComponent } from '@shared/components/searchable-select';
import { BackButtonComponent } from '@shared/components/back-button';

import { BulkImportButtonComponent } from '@shared/components/bulk-import';

@Component({
  selector: 'app-penalty-management',
  standalone: true,
  imports: [
    CommonModule, ReactiveFormsModule, RouterModule, MatFormFieldModule,
    MatInputModule, MatSelectModule, MatButtonModule, MatCardModule,
    MatIconModule, MatTableModule, MatChipsModule, MatSnackBarModule, MatTooltipModule,
    SearchableSelectComponent, BackButtonComponent, BulkImportButtonComponent
  ],
  template: `
    <div class="container">
      <app-back-button link="/maintenance" label="Back to Bills"></app-back-button>
      <div class="page-header">
        <h2>Penalty / Fine Management</h2>
        <app-bulk-import-button *ngIf="canManage()" type="PENALTY" label="Bulk Upload Penalties"
                                (imported)="loadPenalties()"></app-bulk-import-button>
      </div>

      <!-- Add Penalty Form (only for roles that can manage penalties) -->
      <mat-card class="form-card" *ngIf="canManage()">
        <mat-card-header>
          <mat-card-title>Add Penalty</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <form [formGroup]="penaltyForm" (ngSubmit)="onSubmit()">
            <div class="form-row">
              <app-searchable-select
                class="col-owner"
                formControlName="unitId"
                label="Unit / Owner *"
                placeholder="Search by unit number or owner name..."
                [options]="units"
                valueKey="unitId"
                [labelWith]="unitLabel"
                [required]="true"
                errorText="Please select a unit">
              </app-searchable-select>

              <mat-form-field appearance="outline" class="col-quarter">
                <mat-label>Category *</mat-label>
                <mat-select formControlName="category">
                  <mat-option value="WATER_WASTAGE">Water Wastage</mat-option>
                  <mat-option value="WRONG_PARKING">Wrong Parking</mat-option>
                  <mat-option value="NOISE_COMPLAINT">Noise Complaint</mat-option>
                  <mat-option value="RULE_VIOLATION">Rule Violation</mat-option>
                  <mat-option value="DAMAGE_TO_PROPERTY">Damage to Property</mat-option>
                  <mat-option value="OTHER">Other</mat-option>
                </mat-select>
              </mat-form-field>

              <mat-form-field appearance="outline" class="col-quarter">
                <mat-label>Amount (₹) *</mat-label>
                <input matInput type="number" formControlName="amount">
                <mat-error *ngIf="penaltyForm.get('amount')?.hasError('required')">Amount is required</mat-error>
                <mat-error *ngIf="penaltyForm.get('amount')?.hasError('min')">Amount must be at least ₹1</mat-error>
              </mat-form-field>
            </div>

            <div class="form-row">
              <mat-form-field appearance="outline">
                <mat-label>Bill Month *</mat-label>
                <mat-select formControlName="billMonth">
                  <mat-option *ngFor="let m of months" [value]="m.value">{{ m.label }}</mat-option>
                </mat-select>
              </mat-form-field>

              <mat-form-field appearance="outline">
                <mat-label>Bill Year *</mat-label>
                <input matInput type="number" formControlName="billYear">
              </mat-form-field>
            </div>

            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Reason *</mat-label>
              <textarea matInput formControlName="reason" rows="2"
                        placeholder="e.g., Water tank overflow due to negligence"></textarea>
              <mat-error *ngIf="penaltyForm.get('reason')?.hasError('required')">Reason is required</mat-error>
            </mat-form-field>

            <div class="action-buttons">
              <button mat-raised-button color="warn" type="submit" [disabled]="penaltyForm.invalid">
                <mat-icon>gavel</mat-icon> Impose Penalty
              </button>
            </div>
          </form>
        </mat-card-content>
      </mat-card>

      <!-- Pending Penalties Table -->
      <mat-card>
        <mat-card-header>
          <mat-card-title>Penalty History</mat-card-title>
          <mat-card-subtitle>Pending penalties are included in the next bill generation</mat-card-subtitle>
        </mat-card-header>
        <mat-card-content>
          <mat-form-field appearance="outline" style="width:220px; margin-top:12px;">
            <mat-label>Status</mat-label>
            <mat-select [value]="statusFilter" (selectionChange)="statusFilter = $event.value">
              <mat-option value="ALL">All</mat-option>
              <mat-option value="PENDING">Pending</mat-option>
              <mat-option value="BILLED">Billed</mat-option>
              <mat-option value="CANCELLED">Cancelled</mat-option>
            </mat-select>
          </mat-form-field>
          <table mat-table [dataSource]="filteredPenalties" class="mat-elevation-z1">
            <ng-container matColumnDef="unitNumber">
              <th mat-header-cell *matHeaderCellDef>Unit</th>
              <td mat-cell *matCellDef="let p">{{ p.unitNumber }}</td>
            </ng-container>
            <ng-container matColumnDef="category">
              <th mat-header-cell *matHeaderCellDef>Category</th>
              <td mat-cell *matCellDef="let p">{{ p.category?.replace('_', ' ') }}</td>
            </ng-container>
            <ng-container matColumnDef="reason">
              <th mat-header-cell *matHeaderCellDef>Reason</th>
              <td mat-cell *matCellDef="let p">{{ p.reason }}</td>
            </ng-container>
            <ng-container matColumnDef="amount">
              <th mat-header-cell *matHeaderCellDef>Amount</th>
              <td mat-cell *matCellDef="let p" class="amount-cell">₹ {{ p.amount | number:'1.0-0' }}</td>
            </ng-container>
            <ng-container matColumnDef="billMonth">
              <th mat-header-cell *matHeaderCellDef>For Month</th>
              <td mat-cell *matCellDef="let p">{{ p.billMonth }}/{{ p.billYear }}</td>
            </ng-container>
            <ng-container matColumnDef="status">
              <th mat-header-cell *matHeaderCellDef>Status</th>
              <td mat-cell *matCellDef="let p">
                <span class="status-badge" [ngClass]="p.status.toLowerCase()">{{ p.status }}</span>
              </td>
            </ng-container>
            <ng-container matColumnDef="actions">
              <th mat-header-cell *matHeaderCellDef>Actions</th>
              <td mat-cell *matCellDef="let p">
                <button mat-icon-button color="warn" (click)="cancelPenalty(p.penaltyId)"
                        matTooltip="Cancel penalty"
                        *ngIf="(p.status === 'PENDING' || p.status === 'BILLED') && canManage()">
                  <mat-icon>cancel</mat-icon>
                </button>
                <button mat-icon-button color="primary" (click)="cancelPenalty(p.penaltyId)"
                        matTooltip="Remove this cancelled penalty from its bill (if still on the bill)"
                        *ngIf="p.status === 'CANCELLED' && canManage()">
                  <mat-icon>remove_circle_outline</mat-icon>
                </button>
              </td>
            </ng-container>

            <tr mat-header-row *matHeaderRowDef="displayedColumns"></tr>
            <tr mat-row *matRowDef="let row; columns: displayedColumns;"></tr>

            <tr class="mat-row" *matNoDataRow>
              <td class="mat-cell" [attr.colspan]="displayedColumns.length" style="text-align:center; padding:24px; color:#666;">
                No penalties found.
              </td>
            </tr>
          </table>
        </mat-card-content>
      </mat-card>
    </div>
  `,
  styles: [`
    .form-card { margin-bottom: 24px; }
    .form-row { display: flex; gap: 16px; flex-wrap: wrap; }
    .form-row mat-form-field { flex: 1; min-width: 180px; }
    /* First-row proportions: Unit/Owner 50%, Category 25%, Amount 25% */
    .form-row .col-owner { flex: 0 0 calc(50% - 8px); min-width: 220px; }
    .form-row app-searchable-select.col-owner { display: block; }
    .form-row .col-quarter { flex: 0 0 calc(25% - 12px); min-width: 150px; }
    .full-width { width: 100%; }
    .action-buttons { display: flex; justify-content: flex-end; margin-top: 8px; }
    .amount-cell { font-weight: 600; font-family: monospace; }
    .status-badge { padding: 2px 8px; border-radius: 4px; font-size: 0.8em; }
    .status-badge.pending { background: #fff3e0; color: #e65100; }
    .status-badge.billed { background: #e8f5e9; color: #2e7d32; }
    .status-badge.cancelled { background: #fce4ec; color: #c62828; }
  `]
})
export class PenaltyManagementComponent implements OnInit {
  penaltyForm!: FormGroup;
  penalties: any[] = [];
  statusFilter = 'ALL';
  units: any[] = [];

  /** Display label for a unit option: unit number + owner name. */
  readonly unitLabel = (u: any): string =>
    u.primaryOwnerName ? `${u.unitNumber} - ${u.primaryOwnerName}` : `${u.unitNumber}`;
  displayedColumns = ['unitNumber', 'category', 'reason', 'amount', 'billMonth', 'status', 'actions'];
  months = [
    { value: 1, label: 'January' }, { value: 2, label: 'February' },
    { value: 3, label: 'March' }, { value: 4, label: 'April' },
    { value: 5, label: 'May' }, { value: 6, label: 'June' },
    { value: 7, label: 'July' }, { value: 8, label: 'August' },
    { value: 9, label: 'September' }, { value: 10, label: 'October' },
    { value: 11, label: 'November' }, { value: 12, label: 'December' }
  ];

  constructor(
    private fb: FormBuilder,
    private maintenanceService: MaintenanceService,
    private ownerService: OwnerService,
    private snackBar: MatSnackBar,
    private authService: AuthService
  ) {}

  canManage(): boolean {
    return this.authService.hasPermission('MAINTENANCE_PENALTY');
  }

  ngOnInit(): void {
    const now = new Date();
    this.penaltyForm = this.fb.group({
      unitId: [null, Validators.required],
      category: ['WATER_WASTAGE', Validators.required],
      amount: [null, [Validators.required, Validators.min(1)]],
      reason: ['', Validators.required],
      billMonth: [now.getMonth() + 1, Validators.required],
      billYear: [now.getFullYear(), Validators.required]
    });

    this.ownerService.getAllUnits(0, 300).subscribe(res => {
      if (res.success) this.units = res.data.content;
    });

    this.loadPenalties();
  }

  loadPenalties(): void {
    this.maintenanceService.getAllPenalties().subscribe(res => {
      if (res.success) this.penalties = res.data;
    });
  }

  get filteredPenalties(): any[] {
    return this.statusFilter === 'ALL'
      ? this.penalties
      : this.penalties.filter(p => p.status === this.statusFilter);
  }

  onSubmit(): void {
    if (this.penaltyForm.invalid) return;

    this.maintenanceService.addPenalty(this.penaltyForm.value).subscribe({
      next: (res) => {
        if (res.success) {
          this.snackBar.open('Penalty imposed successfully', 'Close', { duration: 3000 });
          this.penaltyForm.patchValue({ amount: null, reason: '' });
          this.loadPenalties();
        }
      },
      error: (err) => {
        this.snackBar.open(err.error?.message || 'Failed to add penalty', 'Close', { duration: 5000 });
      }
    });
  }

  cancelPenalty(penaltyId: number): void {
    this.maintenanceService.cancelPenalty(penaltyId).subscribe({
      next: (res) => {
        if (res.success) {
          this.snackBar.open('Penalty cancelled and removed from the bill (if billed)', 'Close', { duration: 4000 });
          this.loadPenalties();
        }
      },
      error: (err) => {
        this.snackBar.open(err.error?.message || 'Failed to cancel penalty', 'Close', { duration: 5000 });
      }
    });
  }
}
