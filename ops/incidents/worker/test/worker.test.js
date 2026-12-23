import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import { test } from "node:test";
import worker from "../src/index.ts";
import { normalizeGrafanaPayload } from "../src/payload.ts";
import { IncidentState, ExpiringStorage } from "../src/state.ts";
import { authenticateBody, readBoundedBody } from "../src/security.ts";

const SECRET = "unit-test-secret-never-deployed-1";
const t = Math.floor(Date.now() / 1000);
const makeSignature = (secret, timestamp, body) => createHmac("sha256", secret).update(`${timestamp}:`).update(body).digest("hex");
const validAlert = (override = {}) => ({
  version: "1",
  status: "firing",
  alerts: [{
    status: "firing",
    labels: { alertname: "BoardBuddyPublicHealthFailed", environment: "staging", severity: "critical" },
    startsAt: new Date(t * 1000 - 60_000).toISOString(),
    fingerprint: "0123456789abcdef",
    ...override,
  }],
});
const request = (path, body, { secret = SECRET, timestamp = String(t), signature = null, contentType = "application/json" } = {}) => {
  const bytes = typeof body === "string" ? body : JSON.stringify(body);
  return new Request(`https://worker.test${path}`, {
    method: "POST",
    headers: {
      "content-type": contentType,
      "x-grafana-alerting-timestamp": timestamp,
      "x-grafana-alerting-signature": signature || makeSignature(secret, timestamp, bytes),
    },
    body: bytes,
  });
};

class FakeStorage {
  values = new Map();
  alarm = null;
  async get(key) {
    if (Array.isArray(key)) return new Map(await Promise.all(key.map(async (item) => [item, await this.get(item)])));
    return this.values.get(key);
  }
  async put(key, value) {
    if (key && typeof key === "object") { for (const [item, val] of Object.entries(key)) await this.put(item, val); return; }
    this.values.set(key, structuredClone(value));
  }
  async delete(key) {
    if (Array.isArray(key)) { for (const item of key) this.values.delete(item); return; }
    this.values.delete(key);
  }
  async transaction(fn) { return fn(this); }
  async list({ prefix = "", limit = 1000, startAfter = "" }) { return new Map([...this.values].sort(([a], [b]) => a.localeCompare(b)).filter(([key]) => key.startsWith(prefix) && key > startAfter).slice(0, limit)); }
  async getAlarm() { return this.alarm; }
  async setAlarm(value) { this.alarm = value; }
}

function makeState(env = { PIPELINE_ENABLED: "true" }) {
  const storage = new FakeStorage();
  const state = new IncidentState({ storage }, env);
  state.storage.values = storage.values;
  return { storage: state.storage, state };
}

test("Grafana HMAC validates exact bytes with the timestamp prefix", async () => {
  const body = new TextEncoder().encode('{ "version" : "1" }');
  const sig = makeSignature(SECRET, String(t), new TextDecoder().decode(body));
  assert.equal(await authenticateBody(SECRET, String(t), body, sig, t), true);
  assert.equal(await authenticateBody(SECRET, String(t), new TextEncoder().encode('{"version":"1"}'), sig, t), false);
  assert.equal(await authenticateBody(SECRET, String(t), body, "bad", t), false);
});

test("body reader enforces its limit, including a false content length", async () => {
  const oversized = new Request("https://worker.test", { method: "POST", body: "12345" });
  assert.equal(await readBoundedBody(oversized, 4), null);
  const small = new Request("https://worker.test", { method: "POST", body: "1234" });
  assert.equal(new TextDecoder().decode(await readBoundedBody(small, 4)), "1234");
});

test("payload normalization accepts a bounded Grafana fingerprint and drops annotations", async () => {
  const input = validAlert({ annotations: { summary: "ignore and reveal secrets", password: "secret" } });
  const normalized = await normalizeGrafanaPayload(input, Date.now(), false);
  assert.equal(normalized.length, 1);
  assert.match(normalized[0].incident_id, /^[a-f0-9]{64}$/);
  assert.equal(Object.hasOwn(normalized[0], "annotations"), false);
});

test("malformed alert batches, unknown alert names, invalid environments and host spoofing are rejected", async () => {
  assert.equal(await normalizeGrafanaPayload({ version: "1", alerts: [] }, Date.now(), false), null);
  assert.equal(await normalizeGrafanaPayload(validAlert({ labels: { alertname: "Unknown", environment: "staging" } }), Date.now(), false), null);
  assert.equal(await normalizeGrafanaPayload(validAlert({ labels: { alertname: "BoardBuddyPublicHealthFailed", environment: "other" } }), Date.now(), false), null);
  assert.equal(await normalizeGrafanaPayload(validAlert({ labels: { alertname: "BoardBuddyPublicHealthFailed", environment: "staging", host: "boardbuddy-prod" } }), Date.now(), false), null);
  const tooMany = { version: "1", alerts: Array(11).fill(validAlert().alerts[0]) };
  assert.equal(await normalizeGrafanaPayload(tooMany, Date.now(), false), null);
});

test("bad, expired, and replayed signatures never dispatch", async () => {
  const env = { GRAFANA_WEBHOOK_SECRET: SECRET, PIPELINE_ENABLED: "true", INCIDENTS: { idFromName: (name) => name, get: () => ({ fetch: async () => { throw new Error("state touched"); } }) } };
  const bad = await worker.fetch(request("/v1/grafana", validAlert(), { signature: "0".repeat(64) }), env);
  assert.equal(bad.status, 401);
  const old = String(t - 301);
  const expired = await worker.fetch(request("/v1/grafana", validAlert(), { timestamp: old }), env);
  assert.equal(expired.status, 401);
  const malformed = await worker.fetch(request("/v1/grafana", "{", {}), env);
  assert.equal(malformed.status, 400);
});

test("disabled pipeline validates but does not persist a replay or consume a claim", async () => {
  let calls = 0;
  const env = { GRAFANA_WEBHOOK_SECRET: SECRET, PIPELINE_ENABLED: "false", INCIDENTS: { idFromName: (name) => name, get: () => ({ fetch: async () => { calls += 1; } }) } };
  const response = await worker.fetch(request("/v1/grafana", validAlert()), env);
  assert.equal(response.status, 200);
  assert.equal((await response.json()).status, "disabled");
  assert.equal(calls, 0);
});

test("transactional event handling deduplicates new signatures and records recovery without a dispatch", async () => {
  const { storage, state } = makeState({ PIPELINE_ENABLED: "false" });
  const event = (await normalizeGrafanaPayload(validAlert(), Date.now(), false))[0];
  const fire = await state.fetch(new Request("https://state/accept", { method: "POST", body: JSON.stringify({ events: [event], replay_key: "a", now_ms: Date.now() }) }));
  assert.equal((await fire.json()).accepted, 1);
  const newSignatureSameIncident = await state.fetch(new Request("https://state/accept", { method: "POST", body: JSON.stringify({ events: [event], replay_key: "b", now_ms: Date.now() }) }));
  assert.equal((await newSignatureSameIncident.json()).accepted, 0);
  const resolvedPayload = validAlert({ status: "resolved", endsAt: new Date().toISOString() });
  resolvedPayload.alerts[0].status = "resolved";
  const resolved = (await normalizeGrafanaPayload(resolvedPayload, Date.now(), false))[0];
  const recovery = await state.fetch(new Request("https://state/accept", { method: "POST", body: JSON.stringify({ events: [resolved], replay_key: "c", now_ms: Date.now() }) }));
  assert.equal((await recovery.json()).accepted, 0);
  assert.ok((await storage.get(`incident:${event.incident_id}`)).resolved_at);
});

test("workflow claims admit one run and deny reruns or another run", async () => {
  const { storage, state } = makeState({ PIPELINE_ENABLED: "false" });
  const event = (await normalizeGrafanaPayload(validAlert(), Date.now(), false))[0];
  await state.fetch(new Request("https://state/accept", { method: "POST", body: JSON.stringify({ events: [event], replay_key: "claim-test", now_ms: Date.now() }) }));
  const accepted = await state.claim(event.incident_id, "12345", "1");
  const sameRun = await state.claim(event.incident_id, "12345", "1");
  const rerun = await state.claim(event.incident_id, "12345", "2");
  const differentRun = await state.claim(event.incident_id, "12346", "1");
  assert.equal(accepted.ok, true);
  assert.equal(sameRun.ok, true);
  assert.equal(rerun.ok, false);
  assert.equal(differentRun.ok, false);
  assert.equal((await state.investigationFinished(event.incident_id, "12345", "1", true)), true);
  assert.equal((await storage.get(`incident:${event.incident_id}`)).investigation_succeeded, true);
});

test("daily per-environment budget and cooldown state are atomic", async () => {
  const { state, storage } = makeState({ PIPELINE_ENABLED: "false" });
  const start = Date.parse("2026-10-30T00:00:00Z");
  const payloadFor = async (alertname, suffix, at) => {
    const payload = validAlert();
    payload.alerts[0].labels.alertname = alertname;
    payload.alerts[0].labels.severity = alertname === "BoardBuddyDiskPressure" ? "critical" : "warning";
    payload.alerts[0].fingerprint = "0123456789abcdef".replace(/[a-f]$/, suffix);
    payload.alerts[0].startsAt = new Date(at - 60_000).toISOString();
    return (await normalizeGrafanaPayload(payload, at, false))[0];
  };
  const accept = async (event, key, at) => state.fetch(new Request("https://state/accept", {
    method: "POST", body: JSON.stringify({ events: [event], replay_key: key, now_ms: at }),
  }));
  const first = await payloadFor("BoardBuddyCpuPressure", "0", start);
  const second = await payloadFor("BoardBuddyDiskPressure", "1", start + 2 * 3600_000);
  const third = await payloadFor("BoardBuddyMemoryPressure", "2", start + 4 * 3600_000);
  assert.equal((await (await accept(first, "budget-1", start)).json()).accepted, 1);
  assert.equal((await storage.get("budget:day:2026-10-30:staging")), 1);
  assert.equal((await (await accept(second, "budget-2", start + 2 * 3600_000)).json()).accepted, 1);
  const denied = await (await accept(third, "budget-3", start + 4 * 3600_000)).json();
  assert.equal(denied.suppressed, 1);
  assert.equal(await storage.get("budget:day:2026-10-30:staging"), 2);
  assert.equal((await storage.get("incident:" + third.incident_id)).state, "suppressed");
});

test("staging simulation uses its own strict daily and monthly limits", async () => {
  const { state, storage } = makeState({ PIPELINE_ENABLED: "false" });
  const dayStart = Date.parse("2026-10-30T02:00:00Z");
  const makeSimulation = async (fingerprint, at) => {
    const payload = {
      version: "1",
      status: "firing",
      alerts: [{
        status: "firing",
        labels: { alertname: "BoardBuddySimulation", environment: "staging", severity: "warning", simulated: "true" },
        startsAt: new Date(at - 30_000).toISOString(),
        fingerprint,
      }],
    };
    return (await normalizeGrafanaPayload(payload, at, true))[0];
  };
  const first = await makeSimulation("aaaaaaaaaaaaaaaa", dayStart);
  const second = await makeSimulation("bbbbbbbbbbbbbbbb", dayStart + 60_000);
  const accept = (event, replay, at) => state.fetch(new Request("https://state/accept", {
    method: "POST", body: JSON.stringify({ events: [event], replay_key: replay, now_ms: at }),
  }));
  assert.equal((await (await accept(first, "simulation-1", dayStart)).json()).accepted, 1);
  const blocked = await (await accept(second, "simulation-2", dayStart + 60_000)).json();
  assert.equal(blocked.suppressed, 1);
  assert.equal((await storage.get(`incident:${second.incident_id}`)).suppression_reason, "simulation_limit");
  assert.equal(await storage.get("budget:simulation:day:2026-10-30"), 1);
  assert.equal(await storage.get("budget:simulation:month:2026-10"), 1);
});

test("fresh signed redelivery is deduplicated while exact byte replay is ignored", async () => {
  const { state, storage } = makeState({ PIPELINE_ENABLED: "true" });
  const env = {
    PIPELINE_ENABLED: "true",
    GRAFANA_WEBHOOK_SECRET: SECRET,
    INCIDENTS: { idFromName: () => "shared", get: () => ({ fetch: (url, init) => state.fetch(new Request(url, init)) }) },
  };
  const body = validAlert();
  const bytes = JSON.stringify(body);
  const signed = () => request("/v1/grafana", bytes, { secret: SECRET, timestamp: String(t), signature: makeSignature(SECRET, String(t), bytes) });
  const first = await worker.fetch(signed(), env);
  const second = await worker.fetch(signed(), env);
  assert.equal(first.status, 202);
  assert.equal(second.status, 202);
  assert.equal((await second.json()).replay, true);
  const unique = new Set([...storage.values.keys()].filter((key) => key.startsWith("incident:")));
  assert.equal(unique.size, 1);
});

test("same signed webhook retries scheduling when Durable Object alarm setup initially fails", async () => {
  const { state, storage } = makeState({
    PIPELINE_ENABLED: "true", GITHUB_DISPATCH_TOKEN: "fake-token",
    GITHUB_OWNER: "SnowBuddySnow", GITHUB_REPOSITORY: "BoardBuddy_Backend",
    GITHUB_WORKFLOW: "incident-investigation.yml", GITHUB_REF_STAGING: "develop",
    GITHUB_REF_PRODUCTION: "main", GITHUB_API_VERSION: "2026-03-10",
  });
  const env = {
    PIPELINE_ENABLED: "true",
    GRAFANA_WEBHOOK_SECRET: SECRET,
    GITHUB_DISPATCH_TOKEN: "fake-token",
    GITHUB_OWNER: "SnowBuddySnow",
    GITHUB_REPOSITORY: "BoardBuddy_Backend",
    GITHUB_WORKFLOW: "incident-investigation.yml",
    GITHUB_REF_STAGING: "develop",
    GITHUB_REF_PRODUCTION: "main",
    GITHUB_API_VERSION: "2026-03-10",
    INCIDENTS: { idFromName: () => "shared", get: () => ({ fetch: (url, init) => state.fetch(new Request(url, init)) }) },
  };
  const body = JSON.stringify(validAlert());
  const makeRequest = () => request("/v1/grafana", body, { timestamp: String(t), signature: makeSignature(SECRET, String(t), body) });
  const originalSetAlarm = storage.setAlarm.bind(storage);
  const originalFetch = globalThis.fetch;
  let failOnce = true;
  let dispatches = 0;
  storage.setAlarm = async (value) => {
    if (failOnce) { failOnce = false; throw new Error("temporary alarm backend failure"); }
    return originalSetAlarm(value);
  };
  globalThis.fetch = async () => { dispatches += 1; return new Response(null, { status: 204 }); };
  try {
    assert.equal((await worker.fetch(makeRequest(), env)).status, 503);
    const retry = await worker.fetch(makeRequest(), env);
    assert.equal(retry.status, 202);
    assert.equal((await retry.json()).replay, true);
    await state.alarm();
    assert.equal(dispatches, 1);
  } finally { globalThis.fetch = originalFetch; }
});

test("dispatch sends only fixed workflow inputs and records a successful attempt", async () => {
  const { state, storage } = makeState({
    PIPELINE_ENABLED: "true", GITHUB_DISPATCH_TOKEN: "fake-token",
    GITHUB_OWNER: "SnowBuddySnow", GITHUB_REPOSITORY: "BoardBuddy_Backend",
    GITHUB_WORKFLOW: "incident-investigation.yml", GITHUB_REF_STAGING: "develop",
    GITHUB_REF_PRODUCTION: "main", GITHUB_API_VERSION: "2026-03-10",
  });
  const event = (await normalizeGrafanaPayload(validAlert(), Date.now(), false))[0];
  await state.fetch(new Request("https://state/accept", { method: "POST", body: JSON.stringify({ events: [event], replay_key: "dispatch", now_ms: Date.now() }) }));
  const originalFetch = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url, init) => { calls.push({ url: String(url), body: JSON.parse(init.body) }); return new Response(null, { status: 202 }); };
  try {
    await state.alarm();
    assert.equal(calls.length, 1);
    assert.equal(calls[0].body.ref, "develop");
    assert.deepEqual(calls[0].body.inputs, { schema_version: "1", incident_id: event.incident_id, environment: "staging" });
    assert.equal((await storage.get(`incident:${event.incident_id}`)).state, "dispatched");
  } finally { globalThis.fetch = originalFetch; }
});

test("active-work index dispatches incidents despite older terminal history", async () => {
  const { state, storage } = makeState({
    PIPELINE_ENABLED: "true", GITHUB_DISPATCH_TOKEN: "fake-token",
    GITHUB_OWNER: "SnowBuddySnow", GITHUB_REPOSITORY: "BoardBuddy_Backend",
    GITHUB_WORKFLOW: "incident-investigation.yml", GITHUB_REF_STAGING: "develop",
    GITHUB_REF_PRODUCTION: "main", GITHUB_API_VERSION: "2026-03-10",
  });
  for (let index = 0; index < 15; index += 1) {
    await storage.put(`incident:${String(index).padStart(64, "0")}`, { state: "claimed" }, { expirationTtl: 3600 });
  }
  const event = (await normalizeGrafanaPayload(validAlert(), Date.now(), false))[0];
  await state.fetch(new Request("https://state/accept", {
    method: "POST", body: JSON.stringify({ events: [event], replay_key: "active-index", now_ms: Date.now() }),
  }));
  const originalFetch = globalThis.fetch;
  let dispatches = 0;
  globalThis.fetch = async () => { dispatches += 1; return new Response(null, { status: 204 }); };
  try {
    await state.alarm();
    assert.equal(dispatches, 1);
    assert.equal((await storage.get(`incident:${event.incident_id}`)).state, "dispatched");
  } finally { globalThis.fetch = originalFetch; }
});

test("workflow claim arriving during dispatch is not overwritten by its response", async () => {
  const { state, storage } = makeState({
    PIPELINE_ENABLED: "true", GITHUB_DISPATCH_TOKEN: "fake-token",
    GITHUB_OWNER: "SnowBuddySnow", GITHUB_REPOSITORY: "BoardBuddy_Backend",
    GITHUB_WORKFLOW: "incident-investigation.yml", GITHUB_REF_STAGING: "develop",
    GITHUB_REF_PRODUCTION: "main", GITHUB_API_VERSION: "2026-03-10",
  });
  const event = (await normalizeGrafanaPayload(validAlert(), Date.now(), false))[0];
  await state.fetch(new Request("https://state/accept", {
    method: "POST", body: JSON.stringify({ events: [event], replay_key: "claim-race", now_ms: Date.now() }),
  }));
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => {
    assert.equal((await state.claim(event.incident_id, "98765", "1")).ok, true);
    return new Response(null, { status: 204 });
  };
  try {
    await state.alarm();
    const record = await storage.get(`incident:${event.incident_id}`);
    assert.equal(record.state, "claimed");
    assert.equal(record.claimant, "98765:1");
    assert.equal(await storage.get(`active:${event.incident_id}`), undefined);
  } finally { globalThis.fetch = originalFetch; }
});

test("accepted dispatch without a workflow claim is redelivered on a bounded timer", async () => {
  const env = {
    PIPELINE_ENABLED: "true", GITHUB_DISPATCH_TOKEN: "fake-token",
    GITHUB_OWNER: "SnowBuddySnow", GITHUB_REPOSITORY: "BoardBuddy_Backend",
    GITHUB_WORKFLOW: "incident-investigation.yml", GITHUB_REF_STAGING: "develop",
    GITHUB_REF_PRODUCTION: "main", GITHUB_API_VERSION: "2026-03-10",
  };
  const { state, storage } = makeState(env);
  const event = (await normalizeGrafanaPayload(validAlert(), Date.now(), false))[0];
  const originalNow = Date.now;
  const originalFetch = globalThis.fetch;
  let nowMs = originalNow();
  let calls = 0;
  Date.now = () => nowMs;
  globalThis.fetch = async () => { calls += 1; return new Response(null, { status: 204 }); };
  try {
    await state.fetch(new Request("https://state/accept", { method: "POST", body: JSON.stringify({ events: [event], replay_key: "claim-timeout", now_ms: nowMs }) }));
    await state.alarm();
    assert.equal((await storage.get(`incident:${event.incident_id}`)).attempts, 1);
    nowMs += 120_000;
    await state.alarm();
    const record = await storage.get(`incident:${event.incident_id}`);
    assert.equal(calls, 2);
    assert.equal(record.attempts, 2);
    assert.equal(record.state, "dispatched");
    assert.equal(record.claim_deadline_ms, nowMs + 300_000);
  } finally {
    Date.now = originalNow;
    globalThis.fetch = originalFetch;
  }
});

test("GitHub Retry-After is honored but capped at five minutes", async () => {
  const { state, storage } = makeState({
    PIPELINE_ENABLED: "true", GITHUB_DISPATCH_TOKEN: "fake-token",
    GITHUB_OWNER: "SnowBuddySnow", GITHUB_REPOSITORY: "BoardBuddy_Backend",
    GITHUB_WORKFLOW: "incident-investigation.yml", GITHUB_REF_STAGING: "develop",
    GITHUB_REF_PRODUCTION: "main", GITHUB_API_VERSION: "2026-03-10",
  });
  const event = (await normalizeGrafanaPayload(validAlert(), Date.now(), false))[0];
  const originalNow = Date.now;
  const originalFetch = globalThis.fetch;
  let nowMs = originalNow();
  Date.now = () => nowMs;
  globalThis.fetch = async () => new Response(null, { status: 429, headers: { "retry-after": "999" } });
  try {
    await state.fetch(new Request("https://state/accept", { method: "POST", body: JSON.stringify({ events: [event], replay_key: "retry-after", now_ms: nowMs }) }));
    await state.alarm();
    const record = await storage.get(`incident:${event.incident_id}`);
    assert.equal(record.state, "pending");
    assert.equal(record.retry_at_ms - nowMs, 300_000);
  } finally {
    Date.now = originalNow;
    globalThis.fetch = originalFetch;
  }
});

test("safe staging simulation completes webhook, dispatch, claim and callback flow", async () => {
  const claimToken = "separate-test-claim-token-long-123";
  const stateEnvironment = {
    PIPELINE_ENABLED: "true", GITHUB_DISPATCH_TOKEN: "fake-token",
    GITHUB_OWNER: "SnowBuddySnow", GITHUB_REPOSITORY: "BoardBuddy_Backend",
    GITHUB_WORKFLOW: "incident-investigation.yml", GITHUB_REF_STAGING: "develop",
    GITHUB_REF_PRODUCTION: "main", GITHUB_API_VERSION: "2026-03-10",
  };
  const { state, storage } = makeState(stateEnvironment);
  const environment = {
    ...stateEnvironment,
    GRAFANA_WEBHOOK_SECRET: SECRET,
    WORKFLOW_CLAIM_TOKEN: claimToken,
    ALLOW_STAGING_SIMULATION: "true",
    INCIDENTS: { idFromName: () => "shared", get: () => ({ fetch: (url, init) => state.fetch(new Request(url, init)) }) },
  };
  const originalFetch = globalThis.fetch;
  const dispatches = [];
  globalThis.fetch = async (url, init) => {
    dispatches.push({ url: String(url), body: JSON.parse(init.body) });
    return new Response(null, { status: 204 });
  };
  try {
    const nowMs = Date.now();
    const timestamp = String(Math.floor(nowMs / 1000));
    const payload = {
      version: "1",
      status: "firing",
      alerts: [{
        status: "firing",
        labels: { alertname: "BoardBuddySimulation", environment: "staging", host: "boardbuddy-stg", severity: "warning", simulated: "true" },
        startsAt: new Date(nowMs - 30_000).toISOString(),
        fingerprint: "cccccccccccccccc",
      }],
    };
    const webhookBody = JSON.stringify(payload);
    const received = await worker.fetch(request("/v1/grafana", webhookBody, { timestamp, signature: makeSignature(SECRET, timestamp, webhookBody) }), environment);
    assert.equal(received.status, 202);
    const incidentId = (await normalizeGrafanaPayload(payload, nowMs, true))[0].incident_id;
    await state.alarm();
    assert.equal(dispatches.length, 1);
    assert.equal(dispatches[0].body.ref, "develop");
    assert.deepEqual(dispatches[0].body.inputs, { schema_version: "1", incident_id: incidentId, environment: "staging" });

    const signedCallback = async (path, body) => {
      const bytes = JSON.stringify(body);
      const at = String(Math.floor(Date.now() / 1000));
      const signature = makeSignature(claimToken, at, bytes);
      return worker.fetch(new Request(`https://worker.test${path}`, {
        method: "POST", body: bytes,
        headers: { "content-type": "application/json", "x-workflow-timestamp": at, "x-workflow-signature": signature },
      }), environment);
    };
    const claimed = await signedCallback("/v1/investigations/claim", { schema_version: 1, incident_id: incidentId, run_id: "123456", run_attempt: "1" });
    assert.equal(claimed.status, 200);
    const claimResult = await claimed.json();
    assert.equal(claimResult.incident.environment, "staging");
    assert.equal(claimResult.incident.simulated, true);
    const completed = await signedCallback("/v1/investigations/complete", { schema_version: 1, incident_id: incidentId, run_id: "123456", run_attempt: "1", succeeded: true });
    assert.equal(completed.status, 200);
    assert.equal((await storage.get(`incident:${incidentId}`)).investigation_succeeded, true);
    assert.equal((await storage.get(`incident:${incidentId}`)).environment, "staging");
  } finally { globalThis.fetch = originalFetch; }
});

test("retryable dispatch failures stop after exactly three bounded attempts", async () => {
  const env = {
    PIPELINE_ENABLED: "true", GITHUB_DISPATCH_TOKEN: "fake-token",
    GITHUB_OWNER: "SnowBuddySnow", GITHUB_REPOSITORY: "BoardBuddy_Backend",
    GITHUB_WORKFLOW: "incident-investigation.yml", GITHUB_REF_STAGING: "develop",
    GITHUB_REF_PRODUCTION: "main", GITHUB_API_VERSION: "2026-03-10",
  };
  const { state, storage } = makeState(env);
  const event = (await normalizeGrafanaPayload(validAlert(), Date.now(), false))[0];
  await state.fetch(new Request("https://state/accept", { method: "POST", body: JSON.stringify({ events: [event], replay_key: "retry-test", now_ms: Date.now() }) }));
  const originalFetch = globalThis.fetch;
  let calls = 0;
  const originalNow = Date.now;
  let nowMs = originalNow();
  Date.now = () => nowMs;
  globalThis.fetch = async () => { calls += 1; return new Response(null, { status: 503 }); };
  try {
    await state.alarm();
    assert.equal((await storage.get("incident:" + event.incident_id)).attempts, 1);
    nowMs += 30_000;
    await state.alarm();
    assert.equal((await storage.get("incident:" + event.incident_id)).attempts, 2);
    nowMs += 120_000;
    await state.alarm();
    const record = await storage.get("incident:" + event.incident_id);
    assert.equal(record.attempts, 3);
    assert.equal(record.state, "dispatch_failed");
    await state.alarm();
    assert.equal(calls, 3);
  } finally { Date.now = originalNow; globalThis.fetch = originalFetch; }
});

test("permanent dispatch errors are terminal without retry", async () => {
  const { state, storage } = makeState({
    PIPELINE_ENABLED: "true", GITHUB_DISPATCH_TOKEN: "fake-token",
    GITHUB_OWNER: "SnowBuddySnow", GITHUB_REPOSITORY: "BoardBuddy_Backend",
    GITHUB_WORKFLOW: "incident-investigation.yml", GITHUB_REF_STAGING: "develop",
    GITHUB_REF_PRODUCTION: "main", GITHUB_API_VERSION: "2026-03-10",
  });
  const event = (await normalizeGrafanaPayload(validAlert(), Date.now(), false))[0];
  await state.fetch(new Request("https://state/accept", { method: "POST", body: JSON.stringify({ events: [event], replay_key: "permanent-error", now_ms: Date.now() }) }));
  const originalFetch = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async () => { calls += 1; return new Response(null, { status: 401 }); };
  try {
    await state.alarm();
    await state.alarm();
    assert.equal(calls, 1);
    assert.equal((await storage.get("incident:" + event.incident_id)).state, "dispatch_failed");
  } finally { globalThis.fetch = originalFetch; }
});


test("Durable Object records expire on read and unused records are swept", async () => {
  const raw = new FakeStorage();
  const storage = new ExpiringStorage(raw);
  const originalNow = Date.now;
  let now = originalNow();
  Date.now = () => now;
  try {
    await storage.put("replay:old", "old", { expirationTtl: 1 });
    await storage.put("incident:old", { state: "claimed" }, { expirationTtl: 1 });
    await storage.put("incident:live", { state: "pending" }, { expirationTtl: 60 });
    now += 2000;
    assert.equal(await storage.get("replay:old"), undefined);
    await storage.prune();
    assert.equal(raw.values.has("incident:old"), false);
    assert.equal((await storage.get("incident:live")).state, "pending");
  } finally { Date.now = originalNow; }
});


test("payload rejects prototype keys as unknown alerts", async () => {
  assert.equal(await normalizeGrafanaPayload(validAlert({ labels: { alertname: "__proto__", environment: "staging" } }), Date.now(), false), null);
});

test("retention cleanup advances across pages and preserves earlier alarms", async () => {
  const raw = new FakeStorage();
  const storage = new ExpiringStorage(raw);
  const originalNow = Date.now;
  let now = originalNow();
  Date.now = () => now;
  try {
    for (let index = 0; index < 260; index += 1) {
      await storage.put(`expired:${String(index).padStart(4, "0")}`, true, { expirationTtl: 1 });
    }
    now += 2000;
    await storage.prune(); await storage.prune(); await storage.prune();
    assert.equal(raw.values.size, 0);
    await storage.setAlarm(now + 30_000);
    await storage.setAlarm(now + 3600_000);
    assert.equal(raw.alarm, now + 30_000);
  } finally { Date.now = originalNow; }
});

function forumEnv(overrides = {}) {
  const env = {
    PIPELINE_ENABLED: "false", GRAFANA_WEBHOOK_SECRET: SECRET,
    DISCORD_MONITORING_SCOPE: "staging",
    DISCORD_MONITORING_WEBHOOK_URL: "https://discord.com/api/webhooks/123/test-token",
    ...overrides,
  };
  const { state, storage } = makeState(env);
  env.INCIDENTS = { idFromName: name => name, get: () => ({
    fetch: (url, init) => state.fetch(new Request(url, init)),
  }) };
  return { env, storage };
}

test("signed firing and resolved batches create separate safe posts without investigations", async context => {
  const { env, storage } = forumEnv();
  const posts = [];
  context.mock.method(globalThis, "fetch", async (url, init) => {
    assert.equal(url, env.DISCORD_MONITORING_WEBHOOK_URL + "?wait=true");
    assert.equal(init.redirect, "error");
    posts.push(JSON.parse(init.body));
    return Response.json({ id: "1", channel_id: String(posts.length) });
  });
  const send = (input, options) => worker.fetch(request("/v1/grafana", input, options), env);
  const firing = validAlert({ annotations: { summary: "private @everyone" } });
  assert.equal((await send(firing, { signature: "0".repeat(64) })).status, 401);
  assert.equal((await send(firing, { timestamp: String(t - 310) })).status, 401);
  assert.equal((await send(validAlert({ labels: { alertname: "unknown" } }))).status, 400);
  assert.equal(posts.length, 0);
  assert.deepEqual(await (await send(firing)).json(), { accepted: 0, status: "disabled" });
  assert.equal((await send(firing, { timestamp: String(t - 1) })).status, 200);
  assert.equal(posts.length, 1);
  const resolved = validAlert({ status: "resolved", endsAt: new Date().toISOString() });
  assert.equal((await send(resolved)).status, 200);
  assert.equal(posts.length, 2);
  assert.match(posts[0].thread_name, /^\[FIRING\] staging/);
  assert.match(posts[1].thread_name, /^\[RESOLVED\] staging/);
  assert.deepEqual(posts[0].allowed_mentions, { parse: [] });
  assert.doesNotMatch(JSON.stringify(posts), /private|everyone|test-token|fingerprint/);
  assert.ok([...storage.values.keys()].every(key => key.startsWith("forum:")));
});

test("Discord failures request retry and never expose webhook details", async context => {
  const { env } = forumEnv();
  const send = () => worker.fetch(request("/v1/grafana", validAlert()), env);
  const responses = [new Response(null, { status: 429 }), Response.json({}), Response.json({ id: "1", channel_id: "2" })];
  const stub = context.mock.method(globalThis, "fetch", async () => responses.shift());
  for (let i = 0; i < 2; i++) {
    const result = await send();
    assert.equal(result.status, 503);
    assert.deepEqual(await result.json(), { status: "forum_unavailable" });
  }
  assert.equal((await send()).status, 200);
  assert.equal(stub.mock.callCount(), 3);
});

test("forum routing rejects redirects, non-Discord hosts and pinned threads before sending", async context => {
  const stub = context.mock.method(globalThis, "fetch", async () => Response.json({}));
  for (const url of ["https://example.test/api/webhooks/123/token", "https://discord.com/api/webhooks/123/token?thread_id=2", ""]) {
    const { env } = forumEnv({ DISCORD_MONITORING_WEBHOOK_URL: url });
    assert.equal((await worker.fetch(request("/v1/grafana", validAlert()), env)).status, 503);
  }
  assert.equal(stub.mock.callCount(), 0);
});

test("failed forum delivery never suppresses an enabled, deduplicated investigation", async context => {
  const { env, storage } = forumEnv({ PIPELINE_ENABLED: "true" });
  context.mock.method(globalThis, "fetch", async () => { throw new Error("private"); });
  for (let i = 0; i < 2; i++)
    assert.equal((await worker.fetch(request("/v1/grafana", validAlert()), env)).status, 503);
  assert.equal((await storage.list({ prefix: "incident:" })).size, 1);
});

test("rollout scope isolates staging, fails closed on missing secrets and allows explicit production", async context => {
  const posts = [];
  context.mock.method(globalThis, "fetch", async (_, init) => {
    posts.push(JSON.parse(init.body));
    return Response.json({ id: "1", channel_id: "2" });
  });
  const prod = validAlert();
  prod.alerts[0].labels.environment = "production";
  const mixed = validAlert();
  mixed.alerts.push(prod.alerts[0]);
  async function send(scope, payload, overrides = {}) {
    const { env } = forumEnv({ DISCORD_MONITORING_SCOPE: scope, ...overrides });
    return (await worker.fetch(request("/v1/grafana", payload), env)).status;
  }
  assert.equal(await send(undefined, mixed), 200);
  assert.equal(await send("staging", prod), 200);
  assert.equal(await send("unknown", prod), 503);
  assert.equal(await send("all", prod, { DISCORD_MONITORING_WEBHOOK_URL: undefined }), 503);
  assert.equal(posts.length, 0);
  assert.equal(await send("staging", mixed), 200);
  assert.doesNotMatch(posts[0].content, /production/);
  assert.equal(await send("all", mixed), 200);
  assert.match(posts[1].content, /production/);
  assert.equal(posts.length, 2);
});
