import { Component, Inject } from '@angular/core';
import { CommonModule, CurrencyPipe } from '@angular/common';
import { AbstractControl, FormBuilder, FormGroup, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';

export interface CancelOpeningCreditDialogData {
  amount: number;
  unitNumber: string;
  appliedAmount?: number;
}

const notBlank = (c: AbstractControl): ValidationErrors | null =>
  (c.value ?? '').toString().trim().length ? null : { required: true };

/**
 * Asks for the reason when cancelling an opening credit.
 * Returns the trimmed reason on confirm, or undefined on cancel.
 */
@Component({
  selector: 'app-cancel-opening-credit-dialog',
  standalone: true,
  imports: [
    CommonModule, ReactiveFormsModule, MatDialogModule, MatFormFieldModule,
    MatInputModule, MatButtonModule, MatIconModule, CurrencyPipe
  ],
  template: `
    <h2 mat-dialog-title>Cancel Opening Credit</h2>
    <mat-dialog-content>
      <p class="dialog-subtitle">
        Cancel the opening credit of <strong>{{ data.amount | currency:'INR' }}</strong>
        for unit <strong>{{ data.unitNumber }}</strong>? It will no longer be applied to any bill.
      </p>
      <p class="warn-note" *ngIf="data.appliedAmount && data.appliedAmount > 0">
        <mat-icon>warning</mat-icon>
        {{ data.appliedAmount | currency:'INR' }} was already applied to a generated bill.
        Regenerate that bill afterwards to remove it.
      </p>

      <form [formGroup]="form">
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Reason for cancellation</mat-label>
          <textarea matInput formControlName="reason" rows="3" cdkFocusInitial
                    placeholder="e.g. Entered against the wrong unit"></textarea>
          <mat-error *ngIf="form.get('reason')?.hasError('required')">A reason is required</mat-error>
          <mat-error *ngIf="form.get('reason')?.hasError('maxlength')">Reason must be 500 characters or fewer</mat-error>
        </mat-form-field>
      </form>
    </mat-dialog-content>

    <mat-dialog-actions align="end">
      <button mat-button mat-dialog-close>Keep Credit</button>
      <button mat-raised-button color="warn" (click)="onConfirm()" [disabled]="form.invalid">
        <mat-icon>cancel</mat-icon> Cancel Credit
      </button>
    </mat-dialog-actions>
  `,
  styles: [`
    .full-width { width: 100%; }
    .dialog-subtitle { color: #555; margin-bottom: 12px; line-height: 1.5; }
    .warn-note { display: flex; gap: 8px; align-items: center; color: #b45309; margin-bottom: 16px; font-size: 13px; }
  `]
})
export class CancelOpeningCreditDialogComponent {
  form: FormGroup;

  constructor(
    private fb: FormBuilder,
    private dialogRef: MatDialogRef<CancelOpeningCreditDialogComponent>,
    @Inject(MAT_DIALOG_DATA) public data: CancelOpeningCreditDialogData
  ) {
    this.form = this.fb.group({
      reason: ['', [Validators.required, notBlank, Validators.maxLength(500)]]
    });
  }

  onConfirm(): void {
    if (this.form.invalid) { return; }
    this.dialogRef.close((this.form.value.reason as string).trim());
  }
}
