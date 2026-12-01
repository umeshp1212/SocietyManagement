import { Provider } from '@angular/core';
import { DATE_PIPE_DEFAULT_OPTIONS } from '@angular/common';
import { DateAdapter, MAT_DATE_FORMATS, MAT_DATE_LOCALE, MatDateFormats, NativeDateAdapter } from '@angular/material/core';

/**
 * App-wide date display: dd-MM-yyyy, in the user's local timezone (no timezone override, so the
 * browser's local zone is used). Applies to the `date` pipe default and to Material datepickers.
 */
const pad = (n: number): string => String(n).padStart(2, '0');

export class DdMmYyyyDateAdapter extends NativeDateAdapter {
  override format(date: Date, displayFormat: any): string {
    if (displayFormat === 'dd-MM-yyyy') {
      return `${pad(date.getDate())}-${pad(date.getMonth() + 1)}-${date.getFullYear()}`;
    }
    return super.format(date, displayFormat);
  }

  override parse(value: any, parseFormat?: any): Date | null {
    if (typeof value === 'string') {
      const m = value.trim().match(/^(\d{1,2})[-/.](\d{1,2})[-/.](\d{4})$/);
      if (m) {
        const d = new Date(Number(m[3]), Number(m[2]) - 1, Number(m[1]));
        return d.getDate() === Number(m[1]) && d.getMonth() === Number(m[2]) - 1 ? d : this.invalid();
      }
    }
    return super.parse(value, parseFormat);
  }
}

export const DD_MM_YYYY_FORMATS: MatDateFormats = {
  parse: { dateInput: 'dd-MM-yyyy' },
  display: {
    dateInput: 'dd-MM-yyyy',
    monthYearLabel: { year: 'numeric', month: 'short' },
    dateA11yLabel: { year: 'numeric', month: 'long', day: 'numeric' },
    monthYearA11yLabel: { year: 'numeric', month: 'long' }
  }
};

export function provideDateFormats(): Provider[] {
  return [
    { provide: DATE_PIPE_DEFAULT_OPTIONS, useValue: { dateFormat: 'dd-MM-yyyy' } },
    { provide: MAT_DATE_LOCALE, useValue: 'en-IN' },
    { provide: DateAdapter, useClass: DdMmYyyyDateAdapter },
    { provide: MAT_DATE_FORMATS, useValue: DD_MM_YYYY_FORMATS }
  ];
}