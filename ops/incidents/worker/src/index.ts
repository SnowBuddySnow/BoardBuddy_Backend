import config from "../config.json" with { type: "json" };
import { normalizeGrafanaPayload } from "./payload.ts";
import { authenticateBody, bodyDigestHex, isFreshTimestamp, jsonResponse, readBoundedBody } from "./security.ts";
import { IncidentState } from "./state.ts";

const MAX_CLAIM_BYTES = 4096;

/** @typedef {{ GRAFANA_WEBHOOK_SECRET?: string, DISCORD_MONITORING_SCOPE?: string, WORKFLOW_CLAIM_TOKEN?: string, PIPELINE_ENABLED?: string, ALLOW_STAGING_SIMULATION?: string, GITHUB_DISPATCH_TOKEN?: string, GITHUB_OWNER: string, GITHUB_REPOSITORY: string, GITHUB_WORKFLOW: string, GITHUB_REF_STAGING: string, GITHUB_REF_PRODUCTION: string, GITHUB_API_VERSION: string, INCIDENTS: { idFromName(name: string): unknown, get(id: unknown): { fetch(url: string, init?: RequestInit): Promise<Response> } } }} Env */

/** @param {Env} env */
function incidentObject(env) {
  return env.INCIDENTS.get(env.INCIDENTS.idFromName("boardbuddy-incidents-v1"));
}

/** @param {Request} request @param {Env} env @param {number} nowSeconds */
async function signedClaim(request, env, nowSeconds) {
  const timestamp = request.headers.get("x-workflow-timestamp") || "";
  const signature = request.headers.get("x-workflow-signature") || "";
  const body = await readBoundedBody(request, MAX_CLAIM_BYTES);
  if (!body || typeof env.WORKFLOW_CLAIM_TOKEN !== "string" || env.WORKFLOW_CLAIM_TOKEN.length < 32 || !isFreshTimestamp(timestamp, nowSeconds)) return null;
  if (!await authenticateBody(env.WORKFLOW_CLAIM_TOKEN, timestamp, body, signature, nowSeconds)) return null;
  try { return JSON.parse(new TextDecoder().decode(body)); } catch { return null; }
}

export default {
  /** @param {Request} request @param {Env} env */
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/_health") return jsonResponse(200, "ok");
    if (request.method !== "POST") return jsonResponse(405, "method_not_allowed");

    if (url.pathname === "/v1/grafana") {
      const contentType = request.headers.get("content-type") || "";
      if (!contentType.toLowerCase().startsWith("application/json")) return jsonResponse(415, "unsupported_media_type");
      const timestamp = request.headers.get("x-grafana-alerting-timestamp") || "";
      const signature = request.headers.get("x-grafana-alerting-signature") || "";
      const body = await readBoundedBody(request);
      if (!body || typeof env.GRAFANA_WEBHOOK_SECRET !== "string" || env.GRAFANA_WEBHOOK_SECRET.length < 32) return jsonResponse(body ? 401 : 413, body ? "unauthorized" : "payload_too_large");
      const nowSeconds = Math.floor(Date.now() / 1000);
      if (!await authenticateBody(env.GRAFANA_WEBHOOK_SECRET, timestamp, body, signature, nowSeconds)) return jsonResponse(401, "unauthorized");
      let payload;
      try { payload = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(body)); } catch { return jsonResponse(400, "invalid_json"); }
      const events = await normalizeGrafanaPayload(payload, Date.now(), env.ALLOW_STAGING_SIMULATION === "true");
      if (!events) return jsonResponse(400, "invalid_payload");
      // Only authenticated, schema-checked notifications reach the independent forum route.
      let delivered = true;
      const scope = env.DISCORD_MONITORING_SCOPE ?? "off";
      const notifications = scope === "staging" ? events.filter(e => e.environment === "staging") : events;
      if (!["off", "staging", "all"].includes(scope)) delivered = false;
      else if (scope !== "off" && notifications.length) {
        try {
          const receipt = await incidentObject(env).fetch("https://incident-state/forum", {
            method: "POST", body: JSON.stringify({ events: notifications }),
          });
          delivered = receipt.ok;
        } catch { delivered = false; }
      }
      if (env.PIPELINE_ENABLED !== "true") {
        if (!delivered) return jsonResponse(503, "forum_unavailable");
        return Response.json({ accepted: 0, status: "disabled" }, { headers: { "cache-control": "no-store" } });
      }

      const replayKey = await bodyDigestHex(new TextEncoder().encode(`${timestamp}:${signature}`));
      const result = await incidentObject(env).fetch("https://incident-state/accept", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ events, replay_key: replayKey, now_ms: Date.now() }),
      });
      if (!result.ok) return jsonResponse(503, "temporarily_unavailable");
      if (!delivered) return jsonResponse(503, "forum_unavailable");
      return Response.json(await result.json(), { status: 202, headers: { "cache-control": "no-store" } });
    }

    if (url.pathname === "/v1/investigations/claim" || url.pathname === "/v1/investigations/complete") {
      const nowSeconds = Math.floor(Date.now() / 1000);
      const input = await signedClaim(request, env, nowSeconds);
      if (!input || input.schema_version !== 1 || !/^\d{1,20}$/.test(String(input.run_id || "")) || !/^\d{1,4}$/.test(String(input.run_attempt || ""))) return jsonResponse(401, "unauthorized");
      const state = incidentObject(env);
      if (url.pathname.endsWith("/claim")) {
        const response = await state.fetch("https://incident-state/claim", {
          method: "POST", headers: { "content-type": "application/json" },
          body: JSON.stringify({ incident_id: input.incident_id, run_id: String(input.run_id), run_attempt: String(input.run_attempt) }),
        });
        const result = await response.json();
        return result.ok ? Response.json(result, { headers: { "cache-control": "no-store" } }) : jsonResponse(409, "claim_denied");
      }
      const succeeded = input.succeeded === true;
      const response = await state.fetch("https://incident-state/complete", {
        method: "POST", headers: { "content-type": "application/json" },
        body: JSON.stringify({ incident_id: input.incident_id, run_id: String(input.run_id), run_attempt: String(input.run_attempt), succeeded }),
      });
      const ok = (await response.json()).ok === true;
      return ok ? jsonResponse(200, "recorded") : jsonResponse(409, "claim_denied");
    }
    return jsonResponse(404, "not_found");
  },
};

export { IncidentState };
