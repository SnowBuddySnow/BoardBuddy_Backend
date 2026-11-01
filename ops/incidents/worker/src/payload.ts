import settings from "../config.json" with { type: "json" };
import { digestHex } from "./security.ts";

const ALLOWED_ENVIRONMENTS = new Set(["staging", "production"]);
const FINGERPRINT = /^[a-f\d]{16,64}$/i;
const RFC3339 = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$/;

/** @typedef {{schema_version: number, incident_id: string, environment: string, alertname: string, severity: string, host: string, service: string, fingerprint: string, starts_at: string, received_at: string, simulated: boolean, status: string, investigate: boolean}} NormalizedEvent */

/** @param {unknown} payload @param {number} nowMs @param {boolean} allowSimulation @returns {Promise<NormalizedEvent[] | null>} */
export async function normalizeGrafanaPayload(payload, nowMs, allowSimulation) {
  if (!payload || typeof payload !== "object" || Array.isArray(payload)) return null;
  if (payload.version !== "1" || !Array.isArray(payload.alerts) || payload.alerts.length < 1 || payload.alerts.length > 10) return null;

  const normalized = [];
  for (const alert of payload.alerts) {
    if (!alert || typeof alert !== "object" || !["firing", "resolved"].includes(alert.status)) return null;
    const labels = alert.labels;
    if (!labels || typeof labels !== "object" || Array.isArray(labels)) return null;
    const alertname = labels.alertname;
    const environment = labels.environment;
    const definition = typeof alertname === "string" && Object.hasOwn(settings.alerts, alertname) ? settings.alerts[alertname] : null;
    if (!definition || !ALLOWED_ENVIRONMENTS.has(environment)) return null;

    const host = settings.hosts[environment];
    if (labels.host && labels.host !== host) return null;
    if (labels.application && labels.application !== "boardbuddy-backend") return null;
    if (typeof alert.startsAt !== "string" || !RFC3339.test(alert.startsAt)) return null;
    const startsAtMs = Date.parse(alert.startsAt);
    if (!Number.isFinite(startsAtMs) || startsAtMs > nowMs + 30_000) return null;
    if (alert.status === "resolved") {
      if (typeof alert.endsAt !== "string" || !RFC3339.test(alert.endsAt)) return null;
      const endsAtMs = Date.parse(alert.endsAt);
      if (!Number.isFinite(endsAtMs) || endsAtMs < startsAtMs || endsAtMs > nowMs + 30_000) return null;
    }
    if (typeof alert.fingerprint !== "string" || !FINGERPRINT.test(alert.fingerprint)) return null;
    if (definition.simulation_only && !(environment === "staging" && allowSimulation && labels.simulated === "true")) return null;
    if (labels.simulated === "true" && (environment !== "staging" || !allowSimulation || !definition.simulation_only)) return null;
    if (typeof labels.severity === "string" && labels.severity !== definition.severity) return null;

    const incidentId = await digestHex(`${environment}|${alertname}|${alert.fingerprint}|${new Date(startsAtMs).toISOString()}`);
    normalized.push({
      schema_version: 1,
      incident_id: incidentId,
      environment,
      alertname,
      severity: definition.severity,
      host,
      service: definition.service,
      fingerprint: alert.fingerprint,
      starts_at: new Date(startsAtMs).toISOString(),
      received_at: new Date(nowMs).toISOString(),
      simulated: labels.simulated === "true",
      status: alert.status,
      investigate: definition.investigate,
    });
  }
  return normalized;
}
