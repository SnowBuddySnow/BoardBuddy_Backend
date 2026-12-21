import { postToForum } from "./discord.ts";
import settings from "../config.json" with { type: "json" };

const text = (value) => String(value);

// Durable Object storage has no native TTL. Expire values on reads and sweep
// one bounded page per alarm, including keys which are never read again.
export class ExpiringStorage {
  constructor(raw) { this.raw = raw; }
  async get(key) {
    if (Array.isArray(key)) {
      const entries = await Promise.all(key.map(async (item) => [item, await this.get(item)]));
      return new Map(entries.filter(([, value]) => value !== undefined));
    }
    const entry = await this.raw.get(key);
    if (entry === undefined) return undefined;
    if (entry.__expiry_version !== 1) return entry;
    if (entry.expires_at_ms <= Date.now()) {
      await this.raw.delete(key);
      return undefined;
    }
    return entry.value;
  }
  async put(key, value, { expirationTtl } = {}) {
    if (!Number.isFinite(expirationTtl) || expirationTtl <= 0) throw new Error("storage TTL required");
    await this.raw.put(key, { __expiry_version: 1, expires_at_ms: Date.now() + expirationTtl * 1000, value });
  }
  delete(key) { return this.raw.delete(key); }
  transaction(fn) { return this.raw.transaction((txn) => fn(new ExpiringStorage(txn))); }
  async setAlarm(at) {
    const previous = await this.raw.getAlarm();
    return this.raw.setAlarm(previous > Date.now() ? Math.min(previous, at) : at);
  }
  async list(options) {
    const entries = await this.raw.list(options);
    const result = new Map();
    for (const [key] of entries) {
      const value = await this.get(key);
      if (value !== undefined) result.set(key, value);
    }
    return result;
  }
  async prune() {
    await this.raw.transaction(async (txn) => {
      const cursor = await txn.get("_expiry_cursor");
      const page = await txn.list({ limit: 128, ...(cursor ? { startAfter: cursor } : {}) });
      for (const [key, entry] of page) {
        if (entry?.__expiry_version === 1 && entry.expires_at_ms <= Date.now()) await txn.delete(key);
      }
      if (page.size === 128) await txn.put("_expiry_cursor", [...page.keys()].at(-1));
      else await txn.delete("_expiry_cursor");
    });
  }
}

/** @typedef {{ DISCORD_MONITORING_WEBHOOK_URL?: string, PIPELINE_ENABLED?: string, GITHUB_DISPATCH_TOKEN?: string, GITHUB_OWNER: string, GITHUB_REPOSITORY: string, GITHUB_WORKFLOW: string, GITHUB_REF_STAGING: string, GITHUB_REF_PRODUCTION: string, GITHUB_API_VERSION: string }} Env */

export class IncidentState {
  /** @param {DurableObjectState} state @param {Env} env */
  constructor(state, env) {
    this.state = state;
    this.storage = new ExpiringStorage(state.storage);
    this.env = env;
  }

  /** @param {Request} request */
  async fetch(request) {
    if (request.method !== "POST") return new Response(null, { status: 404 });
    const path = new URL(request.url).pathname;
    if (path === "/claim" || path === "/complete") {
      let input;
      try { input = await request.json(); } catch { return new Response(null, { status: 400 }); }
      if (path === "/claim") {
        const result = await this.claim(input?.incident_id, text(input?.run_id), text(input?.run_attempt));
        return Response.json(result, { status: result.ok ? 200 : 409 });
      }
      const ok = await this.investigationFinished(input?.incident_id, text(input?.run_id), text(input?.run_attempt), input?.succeeded);
      return Response.json({ ok }, { status: ok ? 200 : 409 });
    }
    if (path === "/forum") {
      const { events } = await request.json();
      await this.storage.setAlarm(Date.now() + 3600_000);
      const ok = await postToForum(this.storage, this.env.DISCORD_MONITORING_WEBHOOK_URL, events);
      return new Response(null, { status: ok ? 204 : 503 });
    }
    if (path !== "/accept") return new Response(null, { status: 404 });
    let input;
    try { input = await request.json(); } catch { return new Response(null, { status: 400 }); }
    if (!Array.isArray(input?.events) || typeof input.replay_key !== "string") return new Response(null, { status: 400 });

    const nowMs = Number(input.now_ms);
    const now = Math.floor(nowMs / 1000);
    if (!Number.isSafeInteger(nowMs) || nowMs < 0) return new Response(null, { status: 400 });
    const result = await this.storage.transaction(async (txn) => {
      const replayStorageKey = `replay:${input.replay_key}`;
      if (await txn.get(replayStorageKey)) {
        let needsAlarm = false;
        for (const event of input.events) {
          const current = await txn.get(`incident:${event.incident_id}`);
          if (current && ["pending", "dispatching", "dispatched"].includes(current.state)) {
            await txn.put(`active:${event.incident_id}`, true, { expirationTtl: settings.budgets.retention_seconds });
            needsAlarm = true;
          }
        }
        return { duplicate: true, accepted: 0, suppressed: 0, needs_alarm: needsAlarm };
      }
      await txn.put(replayStorageKey, now + 600, { expirationTtl: 600 });
      let accepted = 0;
      let suppressed = 0;
      let needsAlarm = false;
      for (const event of input.events) {
        if (!event.investigate) continue;
        const recordKey = `incident:${event.incident_id}`;
        const current = await txn.get(recordKey);
        if (event.status === "resolved") {
          if (current) {
            current.resolved_at = event.received_at;
            if (current.state === "pending" || current.state === "dispatching") {
              current.state = "resolved";
              await txn.delete(`active:${event.incident_id}`);
            }
            await txn.put(recordKey, current, { expirationTtl: settings.budgets.retention_seconds });
          } else {
            await txn.put(recordKey, { ...event, state: "resolved", resolved_at: event.received_at, created_at_ms: nowMs }, { expirationTtl: settings.budgets.retention_seconds });
          }
          continue;
        }
        if (current) {
          if (["pending", "dispatching", "dispatched"].includes(current.state)) needsAlarm = true;
          continue;
        }

        const day = new Date(nowMs).toISOString().slice(0, 10);
        const month = day.slice(0, 7);
        if (event.simulated) {
          const dailyKey = `budget:simulation:day:${day}`;
          const monthlyKey = `budget:simulation:month:${month}`;
          const simulationCounts = await txn.get([dailyKey, monthlyKey]);
          const dailyCount = simulationCounts.get(dailyKey) ?? 0;
          const monthlyCount = simulationCounts.get(monthlyKey) ?? 0;
          if (dailyCount >= settings.budgets.simulation_daily || monthlyCount >= settings.budgets.simulation_monthly) {
            suppressed += 1;
            await txn.put(recordKey, { ...event, state: "suppressed", suppression_reason: "simulation_limit", created_at_ms: nowMs }, { expirationTtl: settings.budgets.retention_seconds });
            continue;
          }
          await txn.put(dailyKey, dailyCount + 1, { expirationTtl: 32 * 86400 });
          await txn.put(monthlyKey, monthlyCount + 1, { expirationTtl: 33 * 86400 });
          await txn.put(recordKey, { ...event, state: "pending", attempts: 0, created_at_ms: nowMs }, { expirationTtl: settings.budgets.retention_seconds });
          await txn.put(`active:${event.incident_id}`, true, { expirationTtl: settings.budgets.retention_seconds });
          accepted += 1;
          needsAlarm = true;
          continue;
        }
        const dailyEnvironmentKey = `budget:day:${day}:${event.environment}`;
        const dailyGlobalKey = `budget:day:${day}:global`;
        const monthlyKey = `budget:month:${month}:global`;
        const environmentCooldownKey = `cooldown:environment:${event.environment}`;
        const alertCooldownKey = `cooldown:alert:${event.environment}:${event.alertname}`;
        const counters = await txn.get([
          dailyEnvironmentKey, dailyGlobalKey, monthlyKey, environmentCooldownKey, alertCooldownKey,
        ]);
        const envCount = counters.get(dailyEnvironmentKey) ?? 0;
        const globalCount = counters.get(dailyGlobalKey) ?? 0;
        const monthCount = counters.get(monthlyKey) ?? 0;
        const envUntil = counters.get(environmentCooldownKey) ?? 0;
        const alertUntil = counters.get(alertCooldownKey) ?? 0;
        let reason = "";
        if (envCount >= settings.budgets.per_environment_daily) reason = "environment_daily_limit";
        else if (globalCount >= settings.budgets.global_daily) reason = "global_daily_limit";
        else if (monthCount >= settings.budgets.global_monthly) reason = "monthly_limit";
        else if (envUntil > now) reason = "environment_cooldown";
        else if (alertUntil > now) reason = "alert_cooldown";

        if (reason) {
          suppressed += 1;
          await txn.put(recordKey, { ...event, state: "suppressed", suppression_reason: reason, created_at_ms: nowMs }, { expirationTtl: settings.budgets.retention_seconds });
          continue;
        }

        await txn.put(dailyEnvironmentKey, envCount + 1, { expirationTtl: 32 * 86400 });
        await txn.put(dailyGlobalKey, globalCount + 1, { expirationTtl: 32 * 86400 });
        await txn.put(monthlyKey, monthCount + 1, { expirationTtl: 33 * 86400 });
        await txn.put(environmentCooldownKey, now + settings.budgets.environment_cooldown_seconds, { expirationTtl: settings.budgets.environment_cooldown_seconds + 60 });
        await txn.put(alertCooldownKey, now + settings.budgets.alert_cooldown_seconds, { expirationTtl: settings.budgets.alert_cooldown_seconds + 60 });
        await txn.put(recordKey, { ...event, state: "pending", attempts: 0, created_at_ms: nowMs }, { expirationTtl: settings.budgets.retention_seconds });
        await txn.put(`active:${event.incident_id}`, true, { expirationTtl: settings.budgets.retention_seconds });
        accepted += 1;
        needsAlarm = true;
      }
      return { duplicate: false, accepted, suppressed, needs_alarm: needsAlarm };
    });

    if (this.env.PIPELINE_ENABLED === "true") {
      try {
        await this.storage.setAlarm(Date.now() + (result.needs_alarm ? 1000 : 3600_000));
      } catch {
        console.error(JSON.stringify({ event: "incident_alarm_schedule_failed" }));
        return new Response(JSON.stringify({ accepted: result.accepted, status: "scheduled_retry" }), { status: 503 });
      }
    }
    return Response.json({ accepted: result.accepted, suppressed: result.suppressed, replay: result.duplicate });
  }

  /** Cloudflare Durable Object alarm callback. */
  async alarm() {
    await this.storage.prune();
    if (this.env.PIPELINE_ENABLED !== "true" || !this.env.GITHUB_DISPATCH_TOKEN) {
      await this.storage.setAlarm(Date.now() + 3600_000);
      return;
    }
    const active = await this.storage.list({ prefix: "active:", limit: 100 });
    let nextAlarm = Date.now() + 3600_000;
    for (const [activeKey] of active) {
      const incidentId = activeKey.slice("active:".length);
      const key = `incident:${incidentId}`;
      const record = await this.storage.get(key);
      if (!record || !["pending", "dispatching", "dispatched"].includes(record.state)) {
        await this.storage.delete(activeKey);
        continue;
      }
      const now = Date.now();
      if (record.state === "dispatching" && record.lease_until_ms <= now) {
        const recovered = await this.storage.transaction(async (txn) => {
          const current = await txn.get(key);
          if (current?.state === "dispatching" && current.lease_until_ms <= Date.now()) {
            current.state = current.attempts < settings.retry_delays_seconds.length + 1 ? "pending" : "dispatch_failed";
            current.lease_until_ms = null;
            await txn.put(key, current, { expirationTtl: settings.budgets.retention_seconds });
            return current;
          }
          return current;
        });
        if (!recovered || !["pending", "dispatching", "dispatched"].includes(recovered.state)) {
          await this.storage.delete(activeKey);
          continue;
        }
        Object.assign(record, recovered);
      } else if (record.state === "dispatching" && record.lease_until_ms > now) {
        if (nextAlarm === null || record.lease_until_ms < nextAlarm) nextAlarm = record.lease_until_ms;
      }
      if (record.state === "dispatched" && !record.claimant && record.claim_deadline_ms > now) {
        if (nextAlarm === null || record.claim_deadline_ms < nextAlarm) nextAlarm = record.claim_deadline_ms;
        continue;
      }
      if (record.state === "dispatched" && !record.claimant && record.claim_deadline_ms <= now) {
        const retry = await this.storage.transaction(async (txn) => {
          const current = await txn.get(key);
          if (current?.state !== "dispatched" || current.claimant || current.claim_deadline_ms > Date.now()) return null;
          if (current.resolved_at) {
            current.state = "resolved";
          } else if (current.attempts >= settings.retry_delays_seconds.length + 1) {
            current.state = "dispatch_failed";
            current.failed_at_ms = Date.now();
            current.failure_reason = "workflow_claim_timeout";
          } else {
            current.state = "pending";
            current.retry_at_ms = Date.now();
          }
          await txn.put(key, current, { expirationTtl: settings.budgets.retention_seconds });
          return current;
        });
        if (retry) {
          Object.assign(record, retry);
          if (["resolved", "dispatch_failed"].includes(record.state)) {
            await this.storage.delete(activeKey);
            continue;
          }
        }
      }
      if (record.state !== "pending") continue;
      if (record.retry_at_ms > now) {
        if (nextAlarm === null || record.retry_at_ms < nextAlarm) nextAlarm = record.retry_at_ms;
        continue;
      }
      const outcome = await this.#dispatch(record);
      if (outcome.retryAt && (nextAlarm === null || outcome.retryAt < nextAlarm)) nextAlarm = outcome.retryAt;
      if (outcome.done) {
        const current = await this.storage.transaction(async (txn) => {
          const latest = await txn.get(key);
          if (latest?.state !== "dispatching" || latest.attempts !== outcome.record.attempts) return latest;
          await txn.put(key, outcome.record, { expirationTtl: settings.budgets.retention_seconds });
          return outcome.record;
        });
        if (!current || !["pending", "dispatching", "dispatched"].includes(current.state)) {
          await this.storage.delete(activeKey);
        }
      }
    }
    if (nextAlarm !== null) await this.storage.setAlarm(nextAlarm);
  }

  /** @param {Record<string, any>} record */
  async #dispatch(record) {
    const started = await this.storage.transaction(async (txn) => {
      const key = `incident:${record.incident_id}`;
      const current = await txn.get(key);
      if (!current || current.state !== "pending") return null;
      current.attempts += 1;
      current.state = "dispatching";
      current.lease_until_ms = Date.now() + 20_000;
      await txn.put(key, current, { expirationTtl: settings.budgets.retention_seconds });
      return current;
    });
    if (!started) return { done: false };

    const ref = started.environment === "production" ? this.env.GITHUB_REF_PRODUCTION : this.env.GITHUB_REF_STAGING;
    const url = `https://api.github.com/repos/${this.env.GITHUB_OWNER}/${this.env.GITHUB_REPOSITORY}/actions/workflows/${this.env.GITHUB_WORKFLOW}/dispatches`;
    let status = 0;
    let response;
    try {
      response = await fetch(url, {
        method: "POST",
        headers: {
          accept: "application/vnd.github+json",
          authorization: `Bearer ${this.env.GITHUB_DISPATCH_TOKEN}`,
          "content-type": "application/json",
          "x-github-api-version": this.env.GITHUB_API_VERSION,
          "user-agent": "boardbuddy-incident-ingress",
        },
        body: JSON.stringify({
          ref,
          inputs: { schema_version: "1", incident_id: started.incident_id, environment: started.environment },
        }),
        signal: AbortSignal.timeout(10_000),
        redirect: "error",
      });
      status = response.status;
    } catch {
      status = 0;
    }

    if (status >= 200 && status < 300) {
      console.log(JSON.stringify({ event: "incident_dispatch_accepted", incident_id: started.incident_id, attempt: started.attempts }));
      const claimDelay = settings.claim_retry_delays_seconds[Math.min(started.attempts - 1, settings.claim_retry_delays_seconds.length - 1)];
      const claimDeadline = Date.now() + claimDelay * 1000;
      return { done: true, retryAt: claimDeadline, record: { ...started, state: "dispatched", dispatched_at_ms: Date.now(), claim_deadline_ms: claimDeadline, lease_until_ms: null } };
    }
    const retryable = status === 0 || status === 429 || status >= 500;
    if (retryable && started.attempts <= settings.retry_delays_seconds.length) {
      const backoff = settings.retry_delays_seconds[started.attempts - 1];
      let retryAfterSeconds = 0;
      if (status === 429 && response?.headers?.get("retry-after")) {
        const retryAfter = response.headers.get("retry-after").trim();
        const parsed = /^\d+$/.test(retryAfter) ? Number(retryAfter) : Math.ceil((Date.parse(retryAfter) - Date.now()) / 1000);
        if (Number.isFinite(parsed)) retryAfterSeconds = Math.min(300, Math.max(1, parsed));
      }
      const retryAt = Date.now() + Math.max(backoff, retryAfterSeconds) * 1000;
      console.error(JSON.stringify({ event: "incident_dispatch_retry", incident_id: started.incident_id, attempt: started.attempts, status_class: status === 0 ? "network" : `${Math.floor(status / 100)}xx` }));
      return { done: true, retryAt, record: { ...started, state: "pending", lease_until_ms: null, retry_at_ms: retryAt } };
    }
    console.error(JSON.stringify({ event: "incident_dispatch_failed", incident_id: started.incident_id, attempt: started.attempts, status_class: status === 0 ? "network" : `${Math.floor(status / 100)}xx` }));
    return { done: true, record: { ...started, state: "dispatch_failed", failed_at_ms: Date.now(), lease_until_ms: null } };
  }

  async claim(incidentId, runId, runAttempt) {
    if (!/^[a-f\d]{64}$/.test(incidentId) || !/^\d{1,20}$/.test(runId) || !/^\d{1,4}$/.test(runAttempt)) return { ok: false };
    return this.storage.transaction(async (txn) => {
      const key = `incident:${incidentId}`;
      const record = await txn.get(key);
      if (!record || !["pending", "dispatching", "dispatched", "claimed"].includes(record.state)) return { ok: false };
      const claimant = `${runId}:${runAttempt}`;
      if (record.claimant && record.claimant !== claimant) return { ok: false };
      if (!record.claimant) {
        record.claimant = claimant;
        record.state = "claimed";
        record.claimed_at_ms = Date.now();
        await txn.put(key, record, { expirationTtl: settings.budgets.retention_seconds });
        await txn.delete(`active:${incidentId}`);
      }
      return {
        ok: true,
        incident: {
          schema_version: record.schema_version,
          incident_id: record.incident_id,
          environment: record.environment,
          alertname: record.alertname,
          severity: record.severity,
          host: record.host,
          service: record.service,
          starts_at: record.starts_at,
          received_at: record.received_at,
          simulated: record.simulated,
        },
      };
    });
  }

  async investigationFinished(incidentId, runId, runAttempt, succeeded) {
    return this.storage.transaction(async (txn) => {
      const key = `incident:${incidentId}`;
      const record = await txn.get(key);
      if (!record || record.claimant !== `${runId}:${runAttempt}`) return false;
      record.investigation_finished_at_ms = Date.now();
      record.investigation_succeeded = succeeded === true;
      await txn.put(key, record, { expirationTtl: settings.budgets.retention_seconds });
      return true;
    });
  }
}
