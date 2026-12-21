import { digestHex } from "./security.ts";

// Use normalized fields only. Grafana annotations, URLs and arbitrary labels may contain secrets.
export function forumPost(events) {
  const first = events[0];
  const status = events.some(event => event.status === "firing") ? "FIRING" : "RESOLVED";
  const environment = events.every(event => event.environment === first.environment) ? first.environment : "mixed";
  const suffix = events.length === 1 ? first.alertname : events.length + " alerts";
  return {
    thread_name: ("[" + status + "] " + environment + " · " + suffix).slice(0, 100),
    allowed_mentions: { parse: [] },
    content: events.map(event => [
      event.status.toUpperCase(), event.severity, event.environment, event.alertname,
      "started " + event.starts_at,
    ].join(" · ")).join("\n"),
  };
}

// Runs inside the singleton Durable Object. Only the claim is transactional.
// A transient failure returns 503 so Grafana can retry without replaying an investigation.
export async function postToForum(storage, webhook, events) {
  if (!/^https:\/\/discord\.com\/api\/webhooks\/[0-9]+\/[A-Za-z0-9_-]+$/.test(webhook)) return false;
  const identity = events.map(e => e.incident_id + ":" + e.status).sort().join("|");
  const key = "forum:" + await digestHex(identity);
  const claim = await storage.transaction(async txn => {
    const previous = await txn.get(key);
    if (previous) return previous;
    await txn.put(key, "sending", { expirationTtl: 30 });
    return "new";
  });
  if (claim !== "new") return claim === "sent";
  try {
    const response = await fetch(webhook + "?wait=true", {
      method: "POST", redirect: "error", signal: AbortSignal.timeout(5000),
      headers: { "content-type": "application/json" },
      body: JSON.stringify(forumPost(events)),
    });
    if (!response.ok) throw new Error("Delivery rejected");
    const receipt = await response.json();
    if (!receipt?.id || !receipt?.channel_id) throw new Error("Missing Discord receipt");
  } catch {
    await storage.delete(key);
    return false;
  }
  // Longer than the signature validity window and shorter than Grafana's 4h reminders.
  await storage.put(key, "sent", { expirationTtl: 600 });
  return true;
}
