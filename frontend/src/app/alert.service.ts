import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';

export type FeedMode = 'pull' | 'push' | 'hybrid';

export interface AlertItem {
  id: number;
  patientId: number;
  alertType: string;
  severity: string;
  message: string;
  createdAt: string;
}

export interface CreateAlertRequest {
  patientId: number;
  alertType: string;
  severity: string;
  message: string;
}

export interface HealthResponse {
  status: string;
  counts: Record<string, number>;
}

@Injectable({
  providedIn: 'root',
})
export class AlertService {
  constructor(private readonly http: HttpClient) {}

  getHealth(): Observable<HealthResponse> {
    return this.http.get<HealthResponse>('/api/health');
  }

  getFeed(clinicianId: number, mode: FeedMode, limit = 25): Observable<AlertItem[]> {
    return this.http.get<AlertItem[]>(
      `/api/clinicians/${clinicianId}/feed/${mode}?limit=${limit}`
    );
  }

  createAlert(mode: FeedMode, payload: CreateAlertRequest): Observable<AlertItem> {
    return this.http.post<AlertItem>(`/api/alerts?mode=${mode}`, payload);
  }
}
