import { Component, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { AlertItem, AlertService, FeedMode } from './alert.service';

interface CountEntry {
  key: string;
  label: string;
  value: number;
}

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './app.component.html',
  styleUrl: './app.component.css',
})
export class AppComponent implements OnInit {
  // Feed query state
  mode: FeedMode = 'pull';
  clinicianId = 1;
  limit = 25;
  alerts: AlertItem[] = [];
  loadingFeed = false;
  feedError = '';
  lastLoadMs: number | null = null;
  lastLoadMode: FeedMode | null = null;

  // Backend health and counts
  backendOnline = false;
  countsList: CountEntry[] = [];
  healthError = '';

  // Create alert form state
  newAlertMode: FeedMode = 'push';
  patientId = 1;
  alertType = 'FALL_DETECTED';
  severity = 'HIGH';
  message = 'Manual check from Angular UI';
  submittingAlert = false;
  createSuccess = '';
  createError = '';

  private readonly labelMap: Record<string, string> = {
    clinicians: 'Clinicians',
    patients: 'Patients',
    care_assignments: 'Care Assignments',
    alerts: 'Alerts (source table)',
    clinician_feed: 'Clinician Feed (push table)',
  };

  constructor(private readonly alertService: AlertService) {}

  ngOnInit(): void {
    this.loadHealth();
    this.loadFeed();
  }

  selectMode(nextMode: FeedMode): void {
    if (this.mode === nextMode) {
      return;
    }
    this.mode = nextMode;
    this.loadFeed();
  }

  loadHealth(): void {
    this.healthError = '';
    this.alertService.getHealth().subscribe({
      next: (res) => {
        this.backendOnline = res.status === 'ok';
        const counts = res.counts ?? {};
        this.countsList = Object.keys(counts).map((key) => ({
          key,
          label: this.labelMap[key] ?? key,
          value: counts[key],
        }));
      },
      error: () => {
        this.backendOnline = false;
        this.countsList = [];
        this.healthError = 'Could not reach Spring Boot API at localhost:8080.';
      },
    });
  }

  loadFeed(): void {
    const safeClinicianId = Math.max(1, Number(this.clinicianId) || 1);
    const safeLimit = Math.min(200, Math.max(1, Number(this.limit) || 25));
    this.clinicianId = safeClinicianId;
    this.limit = safeLimit;

    this.loadingFeed = true;
    this.feedError = '';
    const requestedMode = this.mode;
    const start = performance.now();

    this.alertService.getFeed(safeClinicianId, requestedMode, safeLimit).subscribe({
      next: (items) => {
        this.lastLoadMs = Math.round((performance.now() - start) * 10) / 10;
        this.lastLoadMode = requestedMode;
        this.alerts = items;
        this.loadingFeed = false;
      },
      error: () => {
        this.loadingFeed = false;
        this.feedError = 'Failed to load feed. Make sure the backend and Postgres are running.';
      },
    });
  }

  submitAlert(): void {
    this.createSuccess = '';
    this.createError = '';
    this.submittingAlert = true;

    const start = performance.now();
    this.alertService
      .createAlert(this.newAlertMode, {
        patientId: Math.max(1, Number(this.patientId) || 1),
        alertType: this.alertType,
        severity: this.severity,
        message: this.message.trim() || 'Clinical alert',
      })
      .subscribe({
        next: (created) => {
          const elapsed = Math.round((performance.now() - start) * 10) / 10;
          this.submittingAlert = false;
          this.createSuccess = `Created alert #${created.id} via ${this.newAlertMode} in ${elapsed} ms.`;
          this.loadHealth();
          if (this.mode === this.newAlertMode) {
            this.loadFeed();
          }
        },
        error: () => {
          this.submittingAlert = false;
          this.createError = 'Failed to post alert. Check backend logs.';
        },
      });
  }

  severityClass(severity: string): string {
    const normalized = (severity || '').toLowerCase();
    if (normalized === 'high' || normalized === 'critical') {
      return 'badge badge-high';
    }
    if (normalized === 'medium') {
      return 'badge badge-medium';
    }
    return 'badge badge-low';
  }
}
