import { Injectable } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '@env/environment';
import { ApiResponse, PagedResponse } from '../models/api-response.model';

@Injectable({ providedIn: 'root' })
export class MaintenanceService {

  private readonly apiUrl = `${environment.apiUrl}/maintenance`;

  constructor(private http: HttpClient) {}

  /**
   * Advance credit (prepaid/overpaid money) held for a unit. Returns { entries, availableTotal }.
   */
  getUnitAdvanceCredit(unitId: number): Observable<ApiResponse<{ entries: any[]; availableTotal: number }>> {
    return this.http.get<ApiResponse<{ entries: any[]; availableTotal: number }>>(
      `${this.apiUrl}/advance-credit/unit/${unitId}`);
  }

  // ======================== CHARGE CONFIG ========================

  getChargeConfigs(): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/charge-config`);
  }

  getAllChargeConfigs(): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/charge-config/all`);
  }

  getChargeConfigById(id: number): Observable<ApiResponse<any>> {
    return this.http.get<ApiResponse<any>>(`${this.apiUrl}/charge-config/${id}`);
  }

  createChargeConfig(config: any): Observable<ApiResponse<any>> {
    return this.http.post<ApiResponse<any>>(`${this.apiUrl}/charge-config`, config);
  }

  updateChargeConfig(id: number, config: any): Observable<ApiResponse<any>> {
    return this.http.put<ApiResponse<any>>(`${this.apiUrl}/charge-config/${id}`, config);
  }

  deleteChargeConfig(id: number): Observable<ApiResponse<any>> {
    return this.http.delete<ApiResponse<any>>(`${this.apiUrl}/charge-config/${id}`);
  }

  // ======================== UNIT TAGS ========================
  // Admin-defined labels (e.g. SOLAR_PANEL) used to bill an arbitrary group of units.

  getUnitTags(): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/unit-tags`);
  }

  getAllUnitTags(): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/unit-tags/all`);
  }

  createUnitTag(tag: any): Observable<ApiResponse<any>> {
    return this.http.post<ApiResponse<any>>(`${this.apiUrl}/unit-tags`, tag);
  }

  updateUnitTag(id: number, tag: any): Observable<ApiResponse<any>> {
    return this.http.put<ApiResponse<any>>(`${this.apiUrl}/unit-tags/${id}`, tag);
  }

  deleteUnitTag(id: number): Observable<ApiResponse<any>> {
    return this.http.delete<ApiResponse<any>>(`${this.apiUrl}/unit-tags/${id}`);
  }

  getUnitsForTag(id: number): Observable<ApiResponse<number[]>> {
    return this.http.get<ApiResponse<number[]>>(`${this.apiUrl}/unit-tags/${id}/units`);
  }

  setUnitsForTag(id: number, unitIds: number[]): Observable<ApiResponse<number[]>> {
    return this.http.put<ApiResponse<number[]>>(`${this.apiUrl}/unit-tags/${id}/units`, { unitIds });
  }

  generateBills(month: number, year: number, dueDayOfMonth?: number, regenerate?: boolean,
                adjustments?: { [unitId: number]: number }, unitId?: number | null): Observable<ApiResponse<any>> {
    const body: any = { month, year };
    if (unitId) body.unitId = unitId;
    if (dueDayOfMonth) body.dueDayOfMonth = dueDayOfMonth;
    if (regenerate) body.regenerate = true;
    if (adjustments && Object.keys(adjustments).length > 0) body.adjustments = adjustments;
    return this.http.post<ApiResponse<any>>(`${this.apiUrl}/bills/generate`, body);
  }

  getBillsByMonth(month: number, year: number, page = 0, size = 20, search = ''): Observable<ApiResponse<PagedResponse<any>>> {
    let params = new HttpParams()
      .set('month', month)
      .set('year', year)
      .set('page', page)
      .set('size', size);
    if (search.trim()) params = params.set('search', search.trim());
    return this.http.get<ApiResponse<PagedResponse<any>>>(`${this.apiUrl}/bills`, { params });
  }

  getBillById(billId: number): Observable<ApiResponse<any>> {
    return this.http.get<ApiResponse<any>>(`${this.apiUrl}/bills/${billId}`);
  }

  getBillsByUnit(unitId: number): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/bills/unit/${unitId}`);
  }

  getOutstandingByUnit(unitId: number): Observable<ApiResponse<any>> {
    return this.http.get<ApiResponse<any>>(`${this.apiUrl}/bills/outstanding/${unitId}`);
  }

  getDefaulters(month: number, year: number): Observable<ApiResponse<any[]>> {
    const params = new HttpParams().set('month', month).set('year', year);
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/bills/defaulters`, { params });
  }

  getCollectionSummary(month: number, year: number): Observable<ApiResponse<any>> {
    const params = new HttpParams().set('month', month).set('year', year);
    return this.http.get<ApiResponse<any>>(`${this.apiUrl}/bills/collection-summary`, { params });
  }

  recordOfflinePayment(request: any): Observable<ApiResponse<any>> {
    return this.http.post<ApiResponse<any>>(`${this.apiUrl}/payments/offline`, request);
  }

  getPaymentsByUnit(unitId: number, page = 0, size = 20): Observable<ApiResponse<PagedResponse<any>>> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.http.get<ApiResponse<PagedResponse<any>>>(`${this.apiUrl}/payments/unit/${unitId}`, { params });
  }

  getPaymentsByBill(billId: number): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/payments/bill/${billId}`);
  }

  // ======================== PAYMENT REVERSAL & LEDGER (audit) ========================

  reversePayment(paymentId: number, reason: string): Observable<ApiResponse<any>> {
    return this.http.post<ApiResponse<any>>(`${this.apiUrl}/payments/${paymentId}/reverse`, { reason });
  }

  /**
   * Reassign a wrongly-attributed payment to the correct unit's bill. Atomically reverses
   * the original payment and re-creates it against `targetBillId`.
   */
  reassignPayment(paymentId: number, targetBillId: number, reason: string): Observable<ApiResponse<any>> {
    return this.http.post<ApiResponse<any>>(
      `${this.apiUrl}/payments/${paymentId}/reassign`, { targetBillId, reason });
  }

  getLedgerByBill(billId: number): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/ledger/bill/${billId}`);
  }

  getLedgerByUnit(unitId: number): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/ledger/unit/${unitId}`);
  }

  generatePaymentLink(billId: number): Observable<ApiResponse<any>> {
    return this.http.post<ApiResponse<any>>(`${this.apiUrl}/bills/${billId}/payment-link`, {});
  }

  getWhatsAppLink(billId: number): Observable<ApiResponse<any>> {
    return this.http.get<ApiResponse<any>>(`${this.apiUrl}/bills/${billId}/whatsapp-link`);
  }

  getQrCode(billId: number): Observable<ApiResponse<any>> {
    return this.http.get<ApiResponse<any>>(`${this.apiUrl}/bills/${billId}/qr-code`);
  }

  // ======================== PDF DOWNLOADS ========================

  downloadBillPdf(billId: number): void {
    this.http.get(`${this.apiUrl}/bills/${billId}/pdf`, { responseType: 'blob' })
      .subscribe(blob => {
        const url = window.URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = `Bill_${billId}.pdf`;
        link.click();
        window.URL.revokeObjectURL(url);
      });
  }

  downloadBulkBillsPdf(month: number, year: number): void {
    this.http.get(`${this.apiUrl}/bills/pdf/bulk?month=${month}&year=${year}`, { responseType: 'blob' })
      .subscribe(blob => {
        const url = window.URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = `Bills_${month}_${year}.pdf`;
        link.click();
        window.URL.revokeObjectURL(url);
      });
  }

  /** Manager's monthly Collection Sheet + Register Bill as a single Excel download. */
  downloadCollectionRegister(month: number, year: number): void {
    this.http.get(`${this.apiUrl}/reports/collection-register?month=${month}&year=${year}`, { responseType: 'blob' })
      .subscribe(blob => {
        const url = window.URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = `Collection_Register_${year}_${String(month).padStart(2, '0')}.xlsx`;
        link.click();
        window.URL.revokeObjectURL(url);
      });
  }

  // ======================== PENALTIES ========================

  addPenalty(penalty: any): Observable<ApiResponse<any>> {
    return this.http.post<ApiResponse<any>>(`${this.apiUrl}/penalties`, penalty);
  }

  getPenaltiesByUnit(unitId: number): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/penalties/unit/${unitId}`);
  }

  getAllPenalties(): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/penalties/all`);
  }

  getPendingPenalties(): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/penalties/pending`);
  }

  getPenaltiesByMonth(month: number, year: number): Observable<ApiResponse<any[]>> {
    const params = new HttpParams().set('month', month).set('year', year);
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/penalties`, { params });
  }

  cancelPenalty(penaltyId: number): Observable<ApiResponse<any>> {
    return this.http.put<ApiResponse<any>>(`${this.apiUrl}/penalties/${penaltyId}/cancel`, {});
  }

  // ======================== WATER CHARGE CONFIG ========================

  getWaterChargeConfig(): Observable<ApiResponse<any>> {
    return this.http.get<ApiResponse<any>>(`${this.apiUrl}/water-charge-config`);
  }

  saveWaterChargeConfig(config: any): Observable<ApiResponse<any>> {
    return this.http.post<ApiResponse<any>>(`${this.apiUrl}/water-charge-config`, config);
  }

  previewWaterCharges(): Observable<ApiResponse<any[]>> {
    return this.http.get<ApiResponse<any[]>>(`${this.apiUrl}/water-charge-config/preview`);
  }
}
