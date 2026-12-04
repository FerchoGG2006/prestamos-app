/**
 * Telemetría Operativa Centralizada (OpenTelemetry-style Spans + Captura de Errores sin PII +
 * Despacho en lote a Supabase `operational_telemetry` + RUM).
 */

export interface TelemetrySpan {
  traceId: string;
  operation: string;
  durationMs: number;
  timestamp: string;
  isSlow: boolean;
}

export interface OperationalTelemetryEvent {
  id: string;
  platform: 'DESKTOP' | 'MOBILE' | 'WEB';
  appVersion: string;
  category: 'ERROR' | 'SYNC' | 'PERF' | 'SECURITY' | 'LEDGER';
  eventCode: string;
  severity: 'INFO' | 'WARN' | 'ERROR' | 'CRITICAL';
  durationMs?: number | null;
  metadata: Record<string, any>;
  occurredAt: string;
}

const PII_KEY_PATTERNS = [
  'password',
  'pass',
  'pwd',
  'token',
  'secret',
  'session',
  'pin',
  'document',
  'cedula',
  'phone',
  'whatsapp',
  'telefono',
  'address',
  'direccion',
  'fullname',
  'full_name',
  'customername',
  'email',
];

export function scrubTelemetryMetadata(raw?: Record<string, any>): Record<string, any> {
  const clean: Record<string, any> = {};
  if (!raw || typeof raw !== 'object') return clean;
  for (const [key, val] of Object.entries(raw)) {
    const lower = key.toLowerCase();
    if (PII_KEY_PATTERNS.some((p) => lower.includes(p))) {
      clean[key] = '[REDACTED]';
    } else if (typeof val === 'string') {
      clean[key] = val.replace(/\b\d{7,15}\b/g, '[REDACTED_ID]');
    } else if (val && typeof val === 'object' && !Array.isArray(val)) {
      clean[key] = scrubTelemetryMetadata(val);
    } else {
      clean[key] = val;
    }
  }
  return clean;
}

class PerformanceTelemetryMonitor {
  private recentSpans: TelemetrySpan[] = [];
  private pendingEvents: OperationalTelemetryEvent[] = [];
  private slowThresholdMs = 80;
  private fcpMs: number | null = null;
  private lcpMs: number | null = null;
  private isRumInitialized = false;
  private appVersion = '1.2.38';

  public setAppVersion(version: string): void {
    if (version && version.trim()) this.appVersion = version.trim();
  }

  public initRealUserMonitoring(): void {
    if (this.isRumInitialized) return;
    this.isRumInitialized = true;

    if (typeof window !== 'undefined' && 'PerformanceObserver' in window) {
      try {
        const paintObserver = new PerformanceObserver((list) => {
          for (const entry of list.getEntries()) {
            if (entry.name === 'first-contentful-paint') {
              this.fcpMs = Math.round(entry.startTime);
            }
          }
        });
        paintObserver.observe({ type: 'paint', buffered: true });
      } catch {}

      try {
        const lcpObserver = new PerformanceObserver((list) => {
          const entries = list.getEntries();
          const last = entries[entries.length - 1];
          if (last) {
            this.lcpMs = Math.round(last.startTime);
          }
        });
        lcpObserver.observe({ type: 'largest-contentful-paint', buffered: true });
      } catch {}
    }
  }

  private nowMs(): number {
    if (typeof performance !== 'undefined' && typeof performance.now === 'function') {
      return performance.now();
    }
    return Date.now();
  }

  private detectPlatform(): 'MOBILE' | 'WEB' {
    return typeof window !== 'undefined' && typeof document !== 'undefined' ? 'WEB' : 'MOBILE';
  }

  public recordEvent(params: {
    category: OperationalTelemetryEvent['category'];
    eventCode: string;
    severity?: OperationalTelemetryEvent['severity'];
    durationMs?: number | null;
    metadata?: Record<string, any>;
  }): OperationalTelemetryEvent {
    const event: OperationalTelemetryEvent = {
      id: `tel-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`,
      platform: this.detectPlatform(),
      appVersion: this.appVersion,
      category: params.category,
      eventCode: params.eventCode,
      severity: params.severity || 'INFO',
      durationMs: params.durationMs ?? null,
      metadata: scrubTelemetryMetadata(params.metadata),
      occurredAt: new Date().toISOString(),
    };
    this.pendingEvents.unshift(event);
    if (this.pendingEvents.length > 120) {
      this.pendingEvents.pop();
    }
    return event;
  }

  public recordError(eventCode: string, error: unknown, metadata?: Record<string, any>): OperationalTelemetryEvent {
    const message = error instanceof Error ? error.message : String(error || 'Unknown error');
    return this.recordEvent({
      category: 'ERROR',
      eventCode,
      severity: 'ERROR',
      metadata: { ...(metadata || {}), errorMessage: message },
    });
  }

  public getPendingEvents(): OperationalTelemetryEvent[] {
    return [...this.pendingEvents];
  }

  public async flushToCloud(
    officeId: string,
    uploader: (officeId: string, batch: OperationalTelemetryEvent[]) => Promise<boolean>
  ): Promise<number> {
    if (!officeId || this.pendingEvents.length === 0) return 0;
    const batch = this.pendingEvents.slice(0, 50);
    try {
      const ok = await uploader(officeId, batch);
      if (ok) {
        const sentIds = new Set(batch.map((e) => e.id));
        this.pendingEvents = this.pendingEvents.filter((e) => !sentIds.has(e.id));
        return batch.length;
      }
    } catch {}
    return 0;
  }

  public recordSpan(operation: string, durationMs: number): void {
    const rounded = Math.round(durationMs * 100) / 100;
    const isSlow = rounded >= this.slowThresholdMs;
    const span: TelemetrySpan = {
      traceId: `tr-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`,
      operation,
      durationMs: rounded,
      timestamp: new Date().toISOString(),
      isSlow,
    };

    this.recentSpans.unshift(span);
    if (this.recentSpans.length > 60) {
      this.recentSpans.pop();
    }
    if (isSlow) {
      this.recordEvent({
        category: 'PERF',
        eventCode: 'SLOW_OPERATION',
        severity: 'WARN',
        durationMs: Math.round(rounded),
        metadata: { operation },
      });
    }
  }

  public traceSync<T>(operation: string, fn: () => T): T {
    const start = this.nowMs();
    try {
      return fn();
    } finally {
      this.recordSpan(operation, this.nowMs() - start);
    }
  }

  public async traceAsync<T>(operation: string, fn: () => Promise<T>): Promise<T> {
    const start = this.nowMs();
    try {
      return await fn();
    } finally {
      this.recordSpan(operation, this.nowMs() - start);
    }
  }

  public getMetricsSummary(): {
    fcpMs: number | null;
    lcpMs: number | null;
    averageSpanMs: number;
    slowOperationsCount: number;
    pendingTelemetryCount: number;
    recentSpans: TelemetrySpan[];
  } {
    const total = this.recentSpans.reduce((acc, s) => acc + s.durationMs, 0);
    const avg =
      this.recentSpans.length > 0
        ? Math.round((total / this.recentSpans.length) * 100) / 100
        : 0;
    const slowCount = this.recentSpans.filter((s) => s.isSlow).length;
    return {
      fcpMs: this.fcpMs,
      lcpMs: this.lcpMs,
      averageSpanMs: avg,
      slowOperationsCount: slowCount,
      pendingTelemetryCount: this.pendingEvents.length,
      recentSpans: this.recentSpans.slice(0, 10),
    };
  }
}

export const perfMonitor = new PerformanceTelemetryMonitor();
