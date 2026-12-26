import { Component, EventEmitter, Inject, Input, Output } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient, HttpParams } from '@angular/common/http';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatTableModule } from '@angular/material/table';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { environment } from '@env/environment';

export type BulkImportType = 'PENALTY' | 'OPENING_BALANCE' | 'OPENING_CREDIT' | 'SUSPENSE' | 'ACCOUNTANT_BILL';

interface ColumnHelp { name: string; required: boolean; note: string; }
interface TypeConfig { title: string; needsMonth: boolean; intro: string; columns: ColumnHelp[]; }

const CONFIG: Record<BulkImportType, TypeConfig> = {
  PENALTY: {
    title: 'Bulk Upload Penalties',
    needsMonth: true,
    intro: 'Adds penalties for the selected bill month. They are added to the bill when that month is generated (or regenerated).',
    columns: [
      { name: 'unit_number', required: true, note: 'e.g. C-101' },
      { name: 'amount', required: true, note: 'Penalty amount' },
      { name: 'category', required: false, note: 'WATER_WASTAGE, WRONG_PARKING, NOISE_COMPLAINT, RULE_VIOLATION, DAMAGE_TO_PROPERTY, OTHER (default)' },
      { name: 'reason', required: true, note: 'Shown on the bill' },
    ],
  },
  OPENING_BALANCE: {
    title: 'Bulk Upload Opening Balances',
    needsMonth: false,
    intro: 'Creates or updates each unit\'s legacy arrears from before go-live. It feeds the unit\'s FIRST generated bill.',
    columns: [
      { name: 'unit_number', required: true, note: 'e.g. C-101' },
      { name: 'principal_arrears', required: true, note: 'Old principal dues' },
      { name: 'interest_arrears', required: false, note: 'Old interest dues (default 0)' },
      { name: 'as_of_date', required: false, note: 'dd-MM-yyyy (default today)' },
      { name: 'remarks', required: false, note: '' },
    ],
  },
  OPENING_CREDIT: {
    title: 'Bulk Upload Opening Credits',
    needsMonth: false,
    intro: 'Adds money owners prepaid before go-live. It is applied automatically to the unit\'s next generated bill.',
    columns: [
      { name: 'unit_number', required: true, note: 'e.g. C-101' },
      { name: 'amount', required: true, note: 'Prepaid amount' },
      { name: 'received_date', required: false, note: 'dd-MM-yyyy (default today)' },
      { name: 'remarks', required: false, note: '' },
    ],
  },
  SUSPENSE: {
    title: 'Bulk Upload Suspense Entries',
    needsMonth: false,
    intro: 'Adds unidentified receipts. Fill unit_number to assign the entry to that flat immediately (applied to its dues).',
    columns: [
      { name: 'amount', required: true, note: 'Amount received' },
      { name: 'received_date', required: false, note: 'dd-MM-yyyy (default today)' },
      { name: 'payment_mode', required: false, note: 'CASH, CHEQUE, UPI, NEFT, RTGS, IMPS, BANK_TRANSFER, ONLINE' },
      { name: 'reference_number', required: false, note: 'UTR / cheque no. Used to skip duplicates' },
      { name: 'description', required: false, note: 'Bank narration' },
      { name: 'unit_number', required: false, note: 'Assign to this unit now' },
      { name: 'apply_to_opening_balance', required: false, note: 'yes / no (only with unit_number)' },
      { name: 'interest_outstanding_on_receipt', required: false, note: 'Old interest owed when received (only with unit_number)' },
    ],
  },
  ACCOUNTANT_BILL: {
    title: 'Upload Accountant Bill Figures',
    needsMonth: true,
    intro: 'Overwrites the selected month\'s bill with the accountant\'s figures, only for the flats in the file. '
      + 'Charges, payments and advance credit stay as they are; the bill\'s arrears and total are corrected and '
      + 'next month carries the corrected balance. Download the template to get the portal\'s current figures to edit.',
    columns: [
      { name: 'unit_number', required: true, note: 'e.g. C-101' },
      { name: 'total_payable', required: true, note: 'Accountant\'s payable for the month (after advance credit)' },
      { name: 'principal_arrears', required: false, note: 'Previous balance (principal). Recommended' },
      { name: 'interest_arrears', required: false, note: 'Interest incl. this month\'s interest. Recommended' },
    ],
  },
};

export interface BulkImportDialogData { type: BulkImportType; month?: number; year?: number; }

interface ImportRow {
  rowNumber: number; unitNumber?: string; status: string; action?: string;
  message?: string; before?: string; after?: string;
}
interface ImportResult {
  type: string; month?: number; year?: number; applied: boolean;
  totalRows: number; okRows: number; warningRows: number; errorRows: number; skippedRows: number;
  rows: ImportRow[];
}

@Component({
  selector: 'app-bulk-import-dialog',
  standalone: true,
  imports: [
    CommonModule, FormsModule, MatDialogModule, MatButtonModule, MatIconModule, MatFormFieldModule,
    MatInputModule, MatSelectModule, MatTableModule, MatProgressBarModule, MatCheckboxModule
  ],
  template: `
    <h2 mat-dialog-title>{{ cfg.title }}</h2>
    <mat-dialog-content>
      <p class="intro">{{ cfg.intro }}</p>

      <details class="columns">
        <summary>File columns (CSV or Excel, first row = headers)</summary>
        <table class="help">
          <tr *ngFor="let c of cfg.columns">
            <td><code>{{ c.name }}</code></td>
            <td>{{ c.required ? 'Required' : 'Optional' }}</td>
            <td>{{ c.note }}</td>
          </tr>
        </table>
      </details>

      <div class="controls">
        <ng-container *ngIf="cfg.needsMonth">
          <mat-form-field appearance="outline" class="small">
            <mat-label>Month</mat-label>
            <mat-select [(ngModel)]="month" (selectionChange)="reset()" [disabled]="busy || !!result?.applied">
              <mat-option *ngFor="let m of months; let i = index" [value]="i + 1">{{ m }}</mat-option>
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline" class="small">
            <mat-label>Year</mat-label>
            <input matInput type="number" [(ngModel)]="year" (change)="reset()" [disabled]="busy || !!result?.applied">
          </mat-form-field>
        </ng-container>
        <button mat-stroked-button (click)="downloadTemplate()" [disabled]="busy">
          <mat-icon>download</mat-icon> Template
        </button>
        <input type="file" #fileInput hidden accept=".csv,.xlsx,.xls" (change)="onFile($event)">
        <button mat-stroked-button color="primary" (click)="fileInput.value = ''; fileInput.click()"
                [disabled]="busy || !!result?.applied">
          <mat-icon>upload_file</mat-icon> {{ file ? 'Change file' : 'Choose file' }}
        </button>
        <span class="file-name" *ngIf="file">{{ file.name }}</span>
      </div>

      <mat-progress-bar mode="indeterminate" *ngIf="busy"></mat-progress-bar>
      <div class="error" *ngIf="error">{{ error }}</div>

      <ng-container *ngIf="result">
        <div class="summary" [class.applied]="result.applied">
          <strong>{{ result.applied ? 'Saved' : 'Preview' }}:</strong>
          {{ result.totalRows }} rows &middot;
          <span class="ok">{{ result.okRows }} {{ result.applied ? 'saved' : 'ready' }}</span>
          <span *ngIf="result.warningRows"> ({{ result.warningRows }} with warnings)</span> &middot;
          <span class="skip">{{ result.skippedRows }} skipped</span> &middot;
          <span class="err">{{ result.errorRows }} {{ result.applied ? 'failed' : 'errors' }}</span>
          <mat-checkbox class="only-issues" [(ngModel)]="onlyIssues">Show only warnings / errors</mat-checkbox>
        </div>

        <div class="table-wrap">
          <table mat-table [dataSource]="visibleRows()">
            <ng-container matColumnDef="row">
              <th mat-header-cell *matHeaderCellDef>Row</th>
              <td mat-cell *matCellDef="let r">{{ r.rowNumber }}</td>
            </ng-container>
            <ng-container matColumnDef="unit">
              <th mat-header-cell *matHeaderCellDef>Unit</th>
              <td mat-cell *matCellDef="let r">{{ r.unitNumber || '-' }}</td>
            </ng-container>
            <ng-container matColumnDef="status">
              <th mat-header-cell *matHeaderCellDef>Status</th>
              <td mat-cell *matCellDef="let r"><span class="badge" [ngClass]="r.status.toLowerCase()">{{ r.status }}</span></td>
            </ng-container>
            <ng-container matColumnDef="action">
              <th mat-header-cell *matHeaderCellDef>Action</th>
              <td mat-cell *matCellDef="let r">{{ r.action || '' }}</td>
            </ng-container>
            <ng-container matColumnDef="before">
              <th mat-header-cell *matHeaderCellDef>Current</th>
              <td mat-cell *matCellDef="let r">{{ r.before || '' }}</td>
            </ng-container>
            <ng-container matColumnDef="after">
              <th mat-header-cell *matHeaderCellDef>New</th>
              <td mat-cell *matCellDef="let r">{{ r.after || '' }}</td>
            </ng-container>
            <ng-container matColumnDef="message">
              <th mat-header-cell *matHeaderCellDef>Message</th>
              <td mat-cell *matCellDef="let r" class="msg">{{ r.message || '' }}</td>
            </ng-container>
            <tr mat-header-row *matHeaderRowDef="columns; sticky: true"></tr>
            <tr mat-row *matRowDef="let row; columns: columns;"></tr>
          </table>
        </div>
        <p class="confirm-note" *ngIf="!result.applied && result.okRows > 0">
          Only the {{ result.okRows }} ready row(s) will be saved. Rows with errors and skipped rows are ignored.
        </p>
      </ng-container>
    </mat-dialog-content>

    <mat-dialog-actions align="end">
      <button mat-button (click)="close()" [disabled]="busy">{{ result?.applied ? 'Close' : 'Cancel' }}</button>
      <button mat-stroked-button color="primary" (click)="preview()" *ngIf="!result?.applied"
              [disabled]="busy || !file || !monthValid()">
        <mat-icon>visibility</mat-icon> Preview
      </button>
      <button mat-raised-button color="primary" (click)="apply()" *ngIf="result && !result.applied"
              [disabled]="busy || result.okRows === 0">
        <mat-icon>done_all</mat-icon> Apply {{ result.okRows }} row(s)
      </button>
    </mat-dialog-actions>
  `,
  styles: [`
    .intro { margin: 0 0 8px; color: #555; font-size: 13px; }
    .columns { margin-bottom: 12px; font-size: 13px; }
    .columns summary { cursor: pointer; color: #1565c0; }
    .help td { padding: 2px 8px; vertical-align: top; }
    .controls { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
    .controls .small { width: 130px; }
    .file-name { font-size: 13px; color: #333; }
    .error { color: #c62828; margin: 8px 0; }
    .summary { margin: 12px 0 8px; font-size: 14px; display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
    .summary .ok { color: #2e7d32; } .summary .skip { color: #616161; } .summary .err { color: #c62828; }
    .summary .only-issues { margin-left: auto; }
    .table-wrap { max-height: 45vh; overflow: auto; border: 1px solid #eee; }
    table { width: 100%; }
    td.msg { max-width: 320px; white-space: normal; font-size: 12px; }
    .badge { padding: 2px 6px; border-radius: 4px; font-size: 11px; font-weight: 500; }
    .badge.ok, .badge.applied { background: #e8f5e9; color: #2e7d32; }
    .badge.warning { background: #fff3e0; color: #e65100; }
    .badge.error, .badge.failed { background: #ffebee; color: #c62828; }
    .badge.skipped { background: #eceff1; color: #546e7a; }
    .confirm-note { font-size: 13px; color: #555; margin-top: 8px; }
  `]
})
export class BulkImportDialogComponent {
  readonly months = ['January', 'February', 'March', 'April', 'May', 'June', 'July',
    'August', 'September', 'October', 'November', 'December'];
  readonly columns = ['row', 'unit', 'status', 'action', 'before', 'after', 'message'];
  private readonly baseUrl = `${environment.apiUrl}/maintenance/import`;

  cfg: TypeConfig;
  month: number;
  year: number;
  file: File | null = null;
  result: ImportResult | null = null;
  busy = false;
  error = '';
  onlyIssues = false;
  private changed = false;

  constructor(
    private http: HttpClient,
    private dialogRef: MatDialogRef<BulkImportDialogComponent>,
    @Inject(MAT_DIALOG_DATA) public data: BulkImportDialogData
  ) {
    this.cfg = CONFIG[data.type];
    const now = new Date();
    this.month = data.month ?? now.getMonth() + 1;
    this.year = data.year ?? now.getFullYear();
  }

  private get path(): string { return this.data.type.toLowerCase(); }

  monthValid(): boolean {
    return !this.cfg.needsMonth || (this.month >= 1 && this.month <= 12 && this.year >= 2000 && this.year <= 2100);
  }

  private params(): HttpParams {
    let p = new HttpParams();
    if (this.cfg.needsMonth) p = p.set('month', this.month).set('year', this.year);
    return p;
  }

  reset(): void { this.result = null; this.error = ''; }

  onFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.file = input.files && input.files.length ? input.files[0] : null;
    this.reset();
  }

  downloadTemplate(): void {
    this.http.get(`${this.baseUrl}/${this.path}/template`, { params: this.params(), responseType: 'blob' })
      .subscribe({
        next: blob => {
          const url = URL.createObjectURL(blob);
          const a = document.createElement('a');
          a.href = url;
          a.download = `${this.path}_template${this.cfg.needsMonth ? '_' + this.month + '_' + this.year : ''}.csv`;
          a.click();
          URL.revokeObjectURL(url);
        },
        error: () => this.error = 'Could not download the template'
      });
  }

  preview(): void { this.send('preview'); }

  apply(): void {
    const period = this.cfg.needsMonth ? ` for ${this.months[this.month - 1]} ${this.year}` : '';
    if (!confirm(`Save ${this.result?.okRows} row(s)${period}? This changes live data.`)) return;
    this.send('apply');
  }

  private send(step: 'preview' | 'apply'): void {
    if (!this.file) return;
    const form = new FormData();
    form.append('file', this.file);
    this.busy = true;
    this.error = '';
    this.http.post<any>(`${this.baseUrl}/${this.path}/${step}`, form, { params: this.params() }).subscribe({
      next: res => {
        this.busy = false;
        this.result = res.data;
        if (step === 'apply') this.changed = true;
        this.onlyIssues = !!this.result && (this.result.errorRows + this.result.warningRows) > 0
          && this.result.totalRows > 20;
      },
      error: err => {
        this.busy = false;
        this.error = err?.error?.message || 'Upload failed';
      }
    });
  }

  visibleRows(): ImportRow[] {
    if (!this.result) return [];
    return this.onlyIssues
      ? this.result.rows.filter(r => r.status !== 'OK' && r.status !== 'APPLIED' && r.status !== 'SKIPPED')
      : this.result.rows;
  }

  close(): void { this.dialogRef.close(this.changed); }
}

/** Header button that opens the bulk import dialog and emits (imported) when rows were saved. */
@Component({
  selector: 'app-bulk-import-button',
  standalone: true,
  imports: [MatButtonModule, MatIconModule, MatDialogModule],
  template: `
    <button mat-stroked-button color="primary" type="button" (click)="open()">
      <mat-icon>upload_file</mat-icon> {{ label }}
    </button>
  `
})
export class BulkImportButtonComponent {
  @Input({ required: true }) type!: BulkImportType;
  @Input() month?: number;
  @Input() year?: number;
  @Input() label = 'Bulk Upload';
  @Output() imported = new EventEmitter<void>();

  constructor(private dialog: MatDialog) {}

  open(): void {
    this.dialog.open(BulkImportDialogComponent, {
      width: '1000px', maxWidth: '96vw', disableClose: true,
      data: { type: this.type, month: this.month, year: this.year } as BulkImportDialogData
    }).afterClosed().subscribe(changed => { if (changed) this.imported.emit(); });
  }
}
