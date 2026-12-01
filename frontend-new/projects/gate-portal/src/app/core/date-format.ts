import { Provider } from '@angular/core';
import { DATE_PIPE_DEFAULT_OPTIONS } from '@angular/common';

/** App-wide date display: dd-MM-yyyy in the user's local timezone. */
export function provideDateFormats(): Provider[] {
  return [{ provide: DATE_PIPE_DEFAULT_OPTIONS, useValue: { dateFormat: 'dd-MM-yyyy' } }];
}