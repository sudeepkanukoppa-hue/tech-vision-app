// Tech Vision Pro — Cloudflare Worker (Ready-to-Deploy Reference)
// Deploy in Cloudflare Dashboard > Workers > tech-vision-pro
// Required Secrets:
//   GEMINI_API_KEY
//   FIREBASE_SERVICE_ACCOUNT_JSON  (Firebase service account JSON with RTDB access)
// Required Env Var:
//   FIREBASE_DATABASE_URL = https://<YOUR-PROJECT>-default-rtdb.firebaseio.com
//
// Firebase Realtime Database schema:
//   license_keys/
//     TV-PRO-1002/
//       active: true
//       status: "active"         // "active" | "paused" | "revoked"
//       expiry_date: "2027-12-31"
//       device_id: ""            // Clear in Firebase to let user move to a new phone
//       device_model: ""
//       activated_at: ""

const GEMINI_HOST = "https://generativelanguage.googleapis.com";
const GEMINI_WS_HOST = "https://generativelanguage.googleapis.com";

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    // One-Click Deep Link fallback page (when clicked in WhatsApp browser)
    if (request.method === "GET" && url.pathname === "/activate") {
      const key = (url.searchParams.get("key") || "").trim().toUpperCase();
      const deepLink = `techvision://activate?key=${encodeURIComponent(key)}`;
      return new Response(
        `<!doctype html><html lang="kn"><meta name="viewport" content="width=device-width,initial-scale=1">
        <body style="font-family:sans-serif;background:#0b1220;color:#fff;padding:24px;text-align:center">
        <h2>Tech Vision Pro Activation</h2>
        <p>License Key: <b>${key || "—"}</b></p>
        <a href="${deepLink}" style="display:inline-block;padding:14px 24px;background:#0288d1;color:#fff;border-radius:10px;text-decoration:none;font-weight:bold">Open Tech Vision &amp; Activate</a>
        <script>if(${JSON.stringify(key)})location.href=${JSON.stringify(deepLink)};</script>
        </body></html>`,
        { headers: { "Content-Type": "text/html; charset=utf-8" } }
      );
    }

    // Activation endpoint (POST /activate)
    if (request.method === "POST" && url.pathname === "/activate") {
      const body = await request.json().catch(() => ({}));
      const key = String(body.license_key || "").trim().toUpperCase();
      const deviceId = String(body.device_id || "").trim();
      const deviceModel = String(body.device_model || "").trim();
      const activatedAt = String(body.activated_at || new Date().toISOString()).trim();
      if (!key || !deviceId) {
        return json({ active: false, status: "invalid", error: "License key and device_id required" }, 400);
      }

      const dbBase = (env.FIREBASE_DATABASE_URL || "").replace(/\/+$/, "");
      const recRes = await fetch(`${dbBase}/license_keys/${encodeURIComponent(key)}.json`);
      const rec = await recRes.json();
      if (!rec) return json({ active: false, status: "invalid", error: "Invalid license key" }, 404);

      const status = String(rec.status || (rec.active ? "active" : "revoked")).toLowerCase();
      if (status === "paused") {
        return json({ active: false, status: "paused", error: "paused" }, 403);
      }
      if (status === "revoked" || rec.active === false) {
        return json({ active: false, status: "revoked", error: "revoked refund" }, 403);
      }

      // Check expiry date (yyyy-MM-dd inclusive)
      const expiry = String(rec.expiry_date || "");
      if (!expiry || Date.now() > Date.parse(`${expiry}T23:59:59.999Z`)) {
        return json({ active: false, status: "revoked", error: "expired" }, 403);
      }

      // Device ID lock: reject if bound to another phone; allow if empty
      const boundId = String(rec.device_id || "").trim();
      if (boundId && boundId !== deviceId) {
        return json({ active: false, status: "active", error: "device_mismatch already activated on another device" }, 403);
      }

      // Persist device_id, device_model, activated_at in Firebase RTDB
      await fetch(`${dbBase}/license_keys/${encodeURIComponent(key)}.json`, {
        method: "PATCH",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          device_id: deviceId,
          device_model: deviceModel || rec.device_model || "Android",
          activated_at: boundId ? (rec.activated_at || activatedAt) : activatedAt
        })
      });

      return json({ active: true, status: "active", expiry_date: expiry, device_id: deviceId }, 200);
    }

    // All AI HTTP + WebSocket requests require X-License-Key & X-Device-ID
    const licKey = (request.headers.get("X-License-Key") || "").trim().toUpperCase();
    const devId = (request.headers.get("X-Device-ID") || "").trim();
    if (!licKey || !devId) {
      return json({ error: "License headers required" }, 401);
    }

    const dbBase = (env.FIREBASE_DATABASE_URL || "").replace(/\/+$/, "");
    const recRes = await fetch(`${dbBase}/license_keys/${encodeURIComponent(licKey)}.json`);
    const rec = await recRes.json();
    if (!rec) return json({ error: "Invalid license key", status: "invalid" }, 403);
    const status = String(rec.status || (rec.active ? "active" : "revoked")).toLowerCase();
    if (status === "paused") return json({ error: "paused", status: "paused" }, 403);
    if (status === "revoked" || rec.active === false) return json({ error: "revoked", status: "revoked" }, 403);
    if (!rec.expiry_date || Date.now() > Date.parse(`${rec.expiry_date}T23:59:59.999Z`)) {
      return json({ error: "expired", status: "revoked" }, 403);
    }
    if (rec.device_id && rec.device_id !== devId) {
      return json({ error: "device_mismatch", status: "active" }, 403);
    }

    // WebSocket BidiGenerateContent proxy
    if (url.pathname.startsWith("/ws/")) {
      const wsUrl = new URL(url.pathname + url.search, GEMINI_WS_HOST);
      wsUrl.searchParams.set("key", env.GEMINI_API_KEY);
      return fetch(wsUrl.toString(), request);
    }

    // REST generateContent proxy
    const target = new URL(url.pathname + url.search, GEMINI_HOST);
    const fwdHeaders = new Headers(request.headers);
    fwdHeaders.delete("X-License-Key");
    fwdHeaders.delete("X-Device-ID");
    fwdHeaders.set("x-goog-api-key", env.GEMINI_API_KEY);
    return fetch(target.toString(), {
      method: request.method,
      headers: fwdHeaders,
      body: request.method === "GET" ? undefined : request.body
    });
  }
};

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "Content-Type": "application/json" }
  });
}
