// Tech Vision Pro — Cloudflare Worker (Ready-to-Deploy)
// Deploy in Cloudflare Dashboard > Workers > tech-vision-pro (or via `npx wrangler deploy`)
//
// Required Secrets (Cloudflare Dashboard > Settings > Variables and Secrets):
//   GEMINI_API_KEY
//   FIREBASE_SERVICE_ACCOUNT_JSON  (Firebase service account JSON with RTDB access)
//   ADMIN_SECRET                   (Strong random secret for /admin?key=<ADMIN_SECRET>)
//
// Required Env Var:
//   FIREBASE_DATABASE_URL = https://<YOUR-PROJECT>-default-rtdb.firebaseio.com
//
// Optional Cloudflare KV Binding:
//   TECH_VISION_KV  (If bound, device activations and trial counters are mirrored in KV)
//
// Optional Free Trial Env Vars (Google Play flavor, zero-key reviewer/new-user trial):
//   TRIAL_ENABLED                 = "true"  (set "false" as emergency kill-switch)
//   TRIAL_DURATION_SECONDS        = "300"   (5 minutes total AI usage per device)
//   TRIAL_MAX_REQUESTS_PER_DEVICE = "40"    (max trial requests per device)
//   TRIAL_DAILY_GLOBAL_LIMIT      = "300"   (max total trial requests/day across all users)
//   TRIAL_DAILY_PER_IP_LIMIT      = "120"   (max trial requests/day per hashed IP)
//   TRIAL_WS_CHARGE_SECONDS       = "60"    (seconds charged per Live WebSocket session)
//
// Firebase Realtime Database schema:
//   license_keys/
//     TV-PRO-1002/
//       active: true
//       status: "active"         // "active" | "paused" | "revoked"
//       expiry_date: "2027-12-31"
//       device_id: ""
//       device_model: ""
//       activated_at: ""
//   devices/
//     a0b1b274eea94921/
//       device_id: "a0b1b274eea94921"
//       active: true
//       status: "active"         // "active" | "blocked"
//       expiry_date: "2027-01-29"
//       updated_at: "2026-12-30T05:00:00.000Z"
//   trial_devices/
//     a0b1b274eea94921/
//       device_id: "a0b1b274eea94921"
//       used_seconds: 60
//       requests_used: 3
//       first_used_at: 1798640000
//       last_used_at: 1798640060
//   trial_daily/
//     2026-12-30/
//       count: 14
//       ips/
//         <sha256_16>: 3

const GEMINI_HOST = "https://generativelanguage.googleapis.com";
const GEMINI_WS_HOST = "https://generativelanguage.googleapis.com";

// In-memory OAuth2 access token cache for Firebase RTDB Service Account
let cachedFbToken = null;
let cachedFbTokenExp = 0;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (request.method === "GET" && url.pathname === "/") {
      return new Response("Tech Vision Server is Online", {
        headers: {
          "Content-Type": "text/plain; charset=utf-8",
          "Cache-Control": "no-store"
        }
      });
    }

    // ------------------------------------------------------------------
    // 1. Mobile-Friendly Admin Activation Page (GET /admin, POST /admin)
    //    URL: https://<worker-url>/admin?key=<ADMIN_SECRET>
    // ------------------------------------------------------------------
    if (url.pathname === "/admin" || url.pathname === "/admin/") {
      return handleAdmin(request, env, url);
    }

    // ------------------------------------------------------------------
    // 2. One-Click Deep Link fallback page (GET /activate?key=...)
    // ------------------------------------------------------------------
    if (request.method === "GET" && url.pathname === "/activate") {
      const key = (url.searchParams.get("key") || "").trim().toUpperCase();
      const deepLink = `techvision://activate?key=${encodeURIComponent(key)}`;
      return new Response(
        `<!doctype html><html lang="kn"><meta name="viewport" content="width=device-width,initial-scale=1">
        <body style="font-family:sans-serif;background:#0b1220;color:#fff;padding:24px;text-align:center">
        <h2>Tech Vision Pro Activation</h2>
        <p>License Key: <b>${esc(key || "—")}</b></p>
        <a href="${esc(deepLink)}" style="display:inline-block;padding:14px 24px;background:#0288d1;color:#fff;border-radius:10px;text-decoration:none;font-weight:bold">Open Tech Vision &amp; Activate</a>
        <script>if(${JSON.stringify(key)})location.href=${JSON.stringify(deepLink)};</script>
        </body></html>`,
        { headers: { "Content-Type": "text/html; charset=utf-8" } }
      );
    }

    // ------------------------------------------------------------------
    // 3. Activation endpoint (POST /activate)
    // ------------------------------------------------------------------
    if (request.method === "POST" && url.pathname === "/activate") {
      const body = await request.json().catch(() => ({}));
      const key = String(body.license_key || "").trim().toUpperCase();
      const deviceId = cleanDeviceId(body.device_id);
      const deviceModel = String(body.device_model || "").trim();
      const activatedAt = String(body.activated_at || new Date().toISOString()).trim();

      if (!deviceId) {
        return json({ active: false, status: "invalid", error: "device_id required" }, 400);
      }

      // First check direct Device ID activation (from /admin page)
      if (!key) {
        const devRec = await getDeviceRecord(env, deviceId);
        const evalDev = evaluateRecord(devRec);
        if (evalDev.ok) {
          return json({ active: true, status: "active", expiry_date: evalDev.expiry, device_id: deviceId }, 200);
        }
        return json({ active: false, status: evalDev.status, error: evalDev.error }, 403);
      }

      const rec = await fbFetch(env, `/license_keys/${encodeURIComponent(key)}.json`);
      if (!rec) {
        // Fallback: if this device was activated directly from /admin, allow it
        const devRec = await getDeviceRecord(env, deviceId);
        const evalDev = evaluateRecord(devRec);
        if (evalDev.ok) {
          return json({ active: true, status: "active", expiry_date: evalDev.expiry, device_id: deviceId }, 200);
        }
        return json({ active: false, status: "invalid", error: "Invalid license key" }, 404);
      }

      const evalRec = evaluateRecord(rec);
      if (!evalRec.ok) {
        return json({ active: false, status: evalRec.status, error: evalRec.error }, 403);
      }

      // Device ID lock: reject if bound to another phone; allow if empty
      const boundId = cleanDeviceId(rec.device_id);
      if (boundId && boundId !== deviceId) {
        return json({ active: false, status: "active", error: "device_mismatch already activated on another device" }, 403);
      }

      // Persist device_id, device_model, activated_at in Firebase RTDB
      await fbFetch(env, `/license_keys/${encodeURIComponent(key)}.json`, "PATCH", {
        device_id: deviceId,
        device_model: deviceModel || rec.device_model || "Android",
        activated_at: boundId ? (rec.activated_at || activatedAt) : activatedAt
      });

      return json({ active: true, status: "active", expiry_date: evalRec.expiry, device_id: deviceId }, 200);
    }

    // ------------------------------------------------------------------
    // 3b. Read-only free trial status check (GET /trial-status)
    // ------------------------------------------------------------------
    if (request.method === "GET" && url.pathname === "/trial-status") {
      const devId = cleanDeviceId(request.headers.get("X-Device-ID") || url.searchParams.get("device_id"));
      if (!isValidTrialDeviceId(devId)) {
        return json({ error: "invalid_device_id", message: "Valid X-Device-ID required" }, 400);
      }
      const cfg = getTrialConfig(env);
      if (!cfg.enabled) {
        return json({ available: false, reason: "daily_limit_reached", limit_seconds: cfg.durationSeconds }, 200);
      }
      if (!env.FIREBASE_DATABASE_URL) {
        return json({ available: false, reason: "trial_storage_unavailable" }, 503);
      }
      const today = utcDateKey();
      const ipHash = await hashIp(request.headers.get("CF-Connecting-IP") || request.headers.get("X-Forwarded-For"));
      const [adminDev, rec, dailyCount, ipCount] = await Promise.all([
        getDeviceRecord(env, devId),
        getTrialDeviceRecord(env, devId),
        getDailyTrialCount(env, today),
        getIpDailyTrialCount(env, today, ipHash)
      ]);
      if (adminDev) {
        const adminEval = evaluateRecord(adminDev);
        if (adminEval.status === "blocked" || adminEval.status === "revoked") {
          return json({ available: false, reason: adminEval.status, limit_seconds: cfg.durationSeconds }, 200);
        }
      }
      const usedSec = Number((rec && rec.used_seconds) || 0);
      const reqUsed = Number((rec && rec.requests_used) || 0);
      const remainingSec = Math.max(0, cfg.durationSeconds - usedSec);
      const remainingReq = Math.max(0, cfg.maxRequestsPerDevice - reqUsed);
      let available = true;
      let reason = "ok";
      if (usedSec >= cfg.durationSeconds || reqUsed >= cfg.maxRequestsPerDevice) {
        available = false;
        reason = "trial_expired";
      } else if (dailyCount >= cfg.dailyGlobalLimit || ipCount >= cfg.dailyPerIpLimit) {
        available = false;
        reason = "daily_limit_reached";
      }
      return json({
        available,
        reason,
        used_seconds: usedSec,
        remaining_seconds: remainingSec,
        limit_seconds: cfg.durationSeconds,
        requests_used: reqUsed,
        requests_remaining: remainingReq,
        request_limit: cfg.maxRequestsPerDevice,
        daily_remaining: Math.max(0, cfg.dailyGlobalLimit - dailyCount),
        ip_daily_remaining: Math.max(0, cfg.dailyPerIpLimit - ipCount)
      }, 200);
    }

    const userApiKey = String(request.headers.get("X-User-Api-Key") || "").trim();
    if (userApiKey) {
      if (!isAllowedTrialRequest(request, url)) {
        return json({ error: "forbidden_path", message: "Endpoint is not available through this proxy" }, 403);
      }
      return handleByokRequest(request, url, userApiKey);
    }

    // ------------------------------------------------------------------
    // 4. All AI HTTP + WebSocket requests:
    //    - Play flavor free trial: X-Trial-Mode: play (or ?trial=play) + X-Device-ID
    //    - Direct flavor licensed: X-License-Key &/or admin-activated X-Device-ID
    // ------------------------------------------------------------------
    const licKey = (request.headers.get("X-License-Key") || "").trim().toUpperCase();
    const devId = cleanDeviceId(request.headers.get("X-Device-ID"));
    const trialMode = !licKey && (
      String(request.headers.get("X-Trial-Mode") || "").toLowerCase() === "play" ||
      String(url.searchParams.get("trial") || "").toLowerCase() === "play"
    );

    if (!devId) {
      return json({ error: "License headers required" }, 401);
    }

    if (trialMode) {
      return handlePlayTrialRequest(request, env, url, devId);
    }

    let authorized = false;
    let lastError = "Invalid license key";
    let lastStatus = "invalid";

    // Check Device ID activation record first (if admin activated/blocked this device directly)
    const devRec = await getDeviceRecord(env, devId);
    if (devRec) {
      const devEval = evaluateRecord(devRec);
      if (devEval.ok) {
        authorized = true;
      } else if (devEval.status === "blocked" || devEval.status === "revoked" || devEval.status === "paused") {
        // Explicit admin block on this Device ID overrides everything
        return json({ error: devEval.error, status: devEval.status }, 403);
      } else {
        lastError = devEval.error;
        lastStatus = devEval.status;
      }
    }

    // If not already authorized by Device ID, verify X-License-Key in Firebase
    if (!authorized) {
      if (!licKey) {
        return json({ error: "License headers required" }, 401);
      }
      const rec = await fbFetch(env, `/license_keys/${encodeURIComponent(licKey)}.json`);
      if (!rec) {
        return json({ error: lastError, status: lastStatus }, 403);
      }
      const evalRec = evaluateRecord(rec);
      if (!evalRec.ok) {
        return json({ error: evalRec.error, status: evalRec.status }, 403);
      }
      const boundId = cleanDeviceId(rec.device_id);
      if (boundId && boundId !== devId) {
        return json({ error: "device_mismatch", status: "active" }, 403);
      }
      authorized = true;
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
    fwdHeaders.delete("X-Trial-Mode");
    fwdHeaders.set("x-goog-api-key", env.GEMINI_API_KEY);
    return fetch(target.toString(), {
      method: request.method,
      headers: fwdHeaders,
      body: request.method === "GET" ? undefined : request.body
    });
  }
};

async function handleByokRequest(request, url, userApiKey) {
  if (url.pathname.startsWith("/ws/")) {
    const wsUrl = new URL(url.pathname + url.search, GEMINI_WS_HOST);
    wsUrl.searchParams.delete("trial");
    wsUrl.searchParams.delete("key");
    wsUrl.searchParams.set("key", userApiKey);
    const headers = new Headers(request.headers);
    headers.delete("X-User-Api-Key");
    headers.delete("X-License-Key");
    headers.delete("X-Device-ID");
    headers.delete("X-Trial-Mode");
    return fetch(new Request(wsUrl.toString(), { method: "GET", headers }));
  }

  const target = new URL(url.pathname + url.search, GEMINI_HOST);
  target.searchParams.delete("trial");
  target.searchParams.delete("key");
  const fwdHeaders = new Headers(request.headers);
  fwdHeaders.delete("X-User-Api-Key");
  fwdHeaders.delete("X-License-Key");
  fwdHeaders.delete("X-Device-ID");
  fwdHeaders.delete("X-Trial-Mode");
  fwdHeaders.set("x-goog-api-key", userApiKey);
  return fetch(target.toString(), {
    method: request.method,
    headers: fwdHeaders,
    body: request.method === "GET" || request.method === "HEAD" ? undefined : request.body
  });
}

// ======================================================================
// Play Store Free Trial Proxy (Per-Device 5-min + Global/IP Daily Caps)
// ======================================================================
function getTrialConfig(env) {
  const posInt = (val, fallback) => {
    const n = parseInt(String(val ?? ""), 10);
    return Number.isFinite(n) && n > 0 ? n : fallback;
  };
  return {
    enabled: String(env.TRIAL_ENABLED ?? "true").trim().toLowerCase() !== "false",
    durationSeconds: posInt(env.TRIAL_DURATION_SECONDS, 300),
    maxRequestsPerDevice: posInt(env.TRIAL_MAX_REQUESTS_PER_DEVICE, 40),
    dailyGlobalLimit: posInt(env.TRIAL_DAILY_GLOBAL_LIMIT, 300),
    dailyPerIpLimit: posInt(env.TRIAL_DAILY_PER_IP_LIMIT, 120),
    wsChargeSeconds: posInt(env.TRIAL_WS_CHARGE_SECONDS, 60)
  };
}

function isValidTrialDeviceId(devId) {
  return /^[a-zA-Z0-9_-]{8,64}$/.test(String(devId || ""));
}

function isAllowedTrialRequest(request, url) {
  if (url.pathname === "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent") {
    return request.method === "GET" &&
      String(request.headers.get("Upgrade") || "").toLowerCase() === "websocket";
  }
  return request.method === "POST" &&
    /^\/v1beta\/models\/[A-Za-z0-9._-]+:generateContent$/.test(url.pathname);
}

function utcDateKey() {
  return new Date().toISOString().slice(0, 10);
}

async function hashIp(ip) {
  const safe = String(ip || "unknown").trim() || "unknown";
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(`tv-trial:${safe}`));
  const bytes = new Uint8Array(digest);
  let hex = "";
  for (let i = 0; i < 8; i++) hex += bytes[i].toString(16).padStart(2, "0");
  return hex;
}

// Close a trial Live session once the seconds charged for it are used up
function relayWithTimeLimit(upstreamResponse, seconds) {
  const upstream = upstreamResponse.webSocket;
  if (!upstream) return upstreamResponse;
  const [client, server] = Object.values(new WebSocketPair());
  upstream.binaryType = "arraybuffer";
  server.binaryType = "arraybuffer";
  upstream.accept();
  server.accept();
  const closeBoth = (reason) => {
    clearTimeout(timer);
    for (const ws of [upstream, server]) {
      try { ws.close(1000, reason); } catch (_) { /* already closed */ }
    }
  };
  const timer = setTimeout(() => closeBoth("trial_time_limit"), seconds * 1000);
  const pipe = (from, to) => {
    from.addEventListener("message", (e) => {
      try { to.send(e.data); } catch (_) { closeBoth("relay_error"); }
    });
    from.addEventListener("close", () => closeBoth("closed"));
    from.addEventListener("error", () => closeBoth("error"));
  };
  pipe(upstream, server);
  pipe(server, upstream);
  return new Response(null, {
    status: 101,
    webSocket: client,
    headers: { "X-Trial-Session-Seconds": String(seconds) }
  });
}

async function firebaseTransaction(env, path, update) {
  const dbBase = String(env.FIREBASE_DATABASE_URL || "").replace(/\/+$/, "");
  if (!dbBase) throw new Error("FIREBASE_DATABASE_URL is not configured");
  let url = `${dbBase}${path}`;
  const token = await getFirebaseAccessToken(env);
  if (token) url += `?access_token=${encodeURIComponent(token)}`;

  for (let attempt = 0; attempt < 64; attempt++) {
    const read = await fetch(url, { headers: { "X-Firebase-ETag": "true" } });
    if (!read.ok) throw new Error(`Firebase transaction read failed: HTTP ${read.status}`);
    const etag = read.headers.get("ETag");
    if (!etag) throw new Error("Firebase did not return an ETag for a trial transaction");
    const change = update(await read.json());
    if (!change.write) return { committed: false, result: change.result };

    const write = await fetch(url, {
      method: "PUT",
      headers: { "Content-Type": "application/json", "If-Match": etag },
      body: JSON.stringify(change.value)
    });
    if (write.status === 412) {
      await new Promise(resolve => setTimeout(resolve, 2 + Math.floor(Math.random() * 8)));
      continue;
    }
    if (!write.ok) throw new Error(`Firebase transaction write failed: HTTP ${write.status}`);
    return { committed: true, result: change.result };
  }
  throw new Error("Firebase trial transaction contention exceeded retry limit");
}

async function reserveTrialCounter(env, path, limit) {
  const transaction = await firebaseTransaction(env, path, current => {
    const count = Math.max(0, Number(current) || 0);
    if (count >= limit) return { write: false, result: { allowed: false, count } };
    return { write: true, value: count + 1, result: { allowed: true, count: count + 1 } };
  });
  return transaction.result;
}

async function changeTrialCounter(env, path, delta) {
  await firebaseTransaction(env, path, current => ({
    write: true,
    value: Math.max(0, (Number(current) || 0) + delta)
  }));
}

async function reserveTrialDevice(env, devId, cfg, nowSec, isWs, wsChargeSeconds) {
  const path = `/trial_devices/${encodeURIComponent(devId)}.json`;
  const transaction = await firebaseTransaction(env, path, current => {
    const record = current || {};
    const usedSec = Math.max(0, Number(record.used_seconds) || 0);
    const requestsUsed = Math.max(0, Number(record.requests_used) || 0);
    if (usedSec >= cfg.durationSeconds || requestsUsed >= cfg.maxRequestsPerDevice) {
      return {
        write: false,
        result: { allowed: false, reason: "trial_expired", record }
      };
    }

    const lastUsedAt = Number(record.last_used_at) || 0;
    const remainingBefore = cfg.durationSeconds - usedSec;
    const addSec = isWs
      ? Math.min(remainingBefore, wsChargeSeconds)
      : lastUsedAt > 0 && nowSec >= lastUsedAt && nowSec - lastUsedAt <= 60
        ? Math.max(3, Math.min(30, nowSec - lastUsedAt))
        : 5;
    const updated = {
      device_id: devId,
      used_seconds: Math.min(cfg.durationSeconds, usedSec + addSec),
      requests_used: requestsUsed + 1,
      first_used_at: Number(record.first_used_at) || nowSec,
      last_used_at: nowSec
    };
    return {
      write: true,
      value: updated,
      result: {
        allowed: true,
        record: updated,
        addSec,
        remainingSec: Math.max(0, cfg.durationSeconds - updated.used_seconds),
        remainingReq: Math.max(0, cfg.maxRequestsPerDevice - updated.requests_used)
      }
    };
  });
  return transaction.result;
}

function dailyTrialLimitResponse(cfg) {
  return json({
    error: "daily_limit_reached",
    status: "daily_limit_reached",
    message: "Daily free trial capacity reached. Please enter your own Google Gemini API key in Settings or try again tomorrow.",
    daily_limit: cfg.dailyGlobalLimit
  }, 429);
}

function trialExpiredResponse(cfg, record) {
  const usedSec = Math.max(0, Number(record && record.used_seconds) || 0);
  const requestsUsed = Math.max(0, Number(record && record.requests_used) || 0);
  return json({
    error: "trial_expired",
    status: "trial_expired",
    message: "Your 5-minute free trial has ended. Please enter your own Google Gemini API key in Settings to continue free unlimited use.",
    used_seconds: usedSec,
    limit_seconds: cfg.durationSeconds,
    requests_used: requestsUsed,
    request_limit: cfg.maxRequestsPerDevice
  }, 429);
}

async function handlePlayTrialRequest(request, env, url, devId) {
  if (!isValidTrialDeviceId(devId)) {
    return json({ error: "invalid_device_id", message: "Valid X-Device-ID required" }, 400);
  }
  if (!isAllowedTrialRequest(request, url)) {
    return json({ error: "forbidden_path", message: "Endpoint not available in free trial mode" }, 403);
  }
  if (!env.GEMINI_API_KEY) {
    return json({ error: "server_misconfigured", message: "Trial service unavailable" }, 503);
  }
  if (!env.FIREBASE_DATABASE_URL) {
    // Firebase ETag transactions are required to enforce quotas under concurrency.
    return json({ error: "trial_storage_unavailable", message: "Atomic free trial storage is not configured" }, 503);
  }

  const cfg = getTrialConfig(env);
  if (!cfg.enabled) {
    return json({
      error: "daily_limit_reached",
      status: "daily_limit_reached",
      message: "Daily free trial limit reached. Please enter your own Google Gemini API key in Settings or try again tomorrow."
    }, 429);
  }

  // Respect explicit admin block on a Device ID even in trial mode
  const adminDev = await getDeviceRecord(env, devId);
  if (adminDev) {
    const adminEval = evaluateRecord(adminDev);
    if (adminEval.status === "blocked" || adminEval.status === "revoked") {
      return json({ error: adminEval.error, status: adminEval.status }, 403);
    }
  }

  const today = utcDateKey();
  const ipHash = await hashIp(request.headers.get("CF-Connecting-IP") || request.headers.get("X-Forwarded-For"));
  const nowSec = Math.floor(Date.now() / 1000);
  const isWs = url.pathname.startsWith("/ws/");
  const globalPath = `/trial_daily/${encodeURIComponent(today)}/count.json`;
  const ipPath = `/trial_daily/${encodeURIComponent(today)}/ips/${encodeURIComponent(ipHash)}.json`;
  let globalReserved = false;
  let ipReserved = false;
  let globalReservation;
  let ipReservation;
  let deviceReservation;
  try {
    globalReservation = await reserveTrialCounter(env, globalPath, cfg.dailyGlobalLimit);
    if (!globalReservation.allowed) return dailyTrialLimitResponse(cfg);
    globalReserved = true;

    ipReservation = await reserveTrialCounter(env, ipPath, cfg.dailyPerIpLimit);
    if (!ipReservation.allowed) {
      await changeTrialCounter(env, globalPath, -1);
      globalReserved = false;
      return dailyTrialLimitResponse(cfg);
    }
    ipReserved = true;

    deviceReservation = await reserveTrialDevice(
      env, devId, cfg, nowSec, isWs, cfg.wsChargeSeconds
    );
    if (!deviceReservation.allowed) {
      await Promise.allSettled([
        changeTrialCounter(env, ipPath, -1),
        changeTrialCounter(env, globalPath, -1)
      ]);
      ipReserved = false;
      globalReserved = false;
      if (deviceReservation.reason === "daily_limit_reached") return dailyTrialLimitResponse(cfg);
      return trialExpiredResponse(cfg, deviceReservation.record);
    }
  } catch (err) {
    const rollbacks = [];
    if (ipReserved) rollbacks.push(changeTrialCounter(env, ipPath, -1));
    if (globalReserved) rollbacks.push(changeTrialCounter(env, globalPath, -1));
    if (rollbacks.length > 0) await Promise.allSettled(rollbacks);
    throw err;
  }

  const { record: updatedRec, addSec, remainingSec, remainingReq } = deviceReservation;
  await Promise.allSettled([
    saveTrialDeviceRecord(env, updatedRec),
    saveDailyTrialCount(env, today, globalReservation.count),
    saveIpDailyTrialCount(env, today, ipHash, ipReservation.count)
  ]);

  // WebSocket BidiGenerateContent proxy (strip internal proxy headers)
  if (isWs) {
    const wsUrl = new URL(url.pathname + url.search, GEMINI_WS_HOST);
    wsUrl.searchParams.delete("trial");
    wsUrl.searchParams.delete("key");
    wsUrl.searchParams.set("key", env.GEMINI_API_KEY);
    const fwdHeaders = new Headers(request.headers);
    fwdHeaders.delete("X-License-Key");
    fwdHeaders.delete("X-Device-ID");
    fwdHeaders.delete("X-Trial-Mode");
    fwdHeaders.delete("X-User-Api-Key");
    return relayWithTimeLimit(await fetch(new Request(wsUrl.toString(), { method: "GET", headers: fwdHeaders })), addSec);
  }

  // REST generateContent proxy
  const target = new URL(url.pathname + url.search, GEMINI_HOST);
  target.searchParams.delete("trial");
  const fwdHeaders = new Headers(request.headers);
  fwdHeaders.delete("X-License-Key");
  fwdHeaders.delete("X-Device-ID");
  fwdHeaders.delete("X-Trial-Mode");
  fwdHeaders.set("x-goog-api-key", env.GEMINI_API_KEY);

  const upstream = await fetch(target.toString(), {
    method: request.method,
    headers: fwdHeaders,
    body: request.method === "GET" ? undefined : request.body
  });
  const respHeaders = new Headers(upstream.headers);
  respHeaders.set("X-Trial-Remaining-Seconds", String(remainingSec));
  respHeaders.set("X-Trial-Requests-Remaining", String(remainingReq));
  respHeaders.set("Cache-Control", "no-store");
  return new Response(upstream.body, {
    status: upstream.status,
    statusText: upstream.statusText,
    headers: respHeaders
  });
}

async function getTrialDeviceRecord(env, deviceId) {
  if (env.FIREBASE_DATABASE_URL) {
    return await fbFetch(env, `/trial_devices/${encodeURIComponent(deviceId)}.json`);
  }
  if (env.TECH_VISION_KV) {
    try {
      const kvVal = await env.TECH_VISION_KV.get(`trial_device:${deviceId}`, { type: "json" });
      if (kvVal) return kvVal;
    } catch (_) { /* fall through to Firebase */ }
  }
  return null;
}

async function saveTrialDeviceRecord(env, record) {
  const deviceId = cleanDeviceId(record.device_id);
  if (env.TECH_VISION_KV) {
    await env.TECH_VISION_KV.put(`trial_device:${deviceId}`, JSON.stringify(record));
  }
}

async function getDailyTrialCount(env, dateKey) {
  if (env.FIREBASE_DATABASE_URL) {
    const val = await fbFetch(env, `/trial_daily/${encodeURIComponent(dateKey)}/count.json`);
    return Math.max(0, Number(val) || 0);
  }
  if (env.TECH_VISION_KV) {
    try {
      const val = await env.TECH_VISION_KV.get(`trial_daily:${dateKey}`);
      if (val !== null) return Math.max(0, parseInt(val, 10) || 0);
    } catch (_) { /* fall through */ }
  }
  return 0;
}

async function saveDailyTrialCount(env, dateKey, newCount) {
  if (env.TECH_VISION_KV) {
    await env.TECH_VISION_KV.put(`trial_daily:${dateKey}`, String(newCount), { expirationTtl: 172800 });
  }
}

async function getIpDailyTrialCount(env, dateKey, ipHash) {
  if (env.FIREBASE_DATABASE_URL) {
    const val = await fbFetch(env, `/trial_daily/${encodeURIComponent(dateKey)}/ips/${encodeURIComponent(ipHash)}.json`);
    return Math.max(0, Number(val) || 0);
  }
  if (env.TECH_VISION_KV) {
    try {
      const val = await env.TECH_VISION_KV.get(`trial_daily_ip:${dateKey}:${ipHash}`);
      if (val !== null) return Math.max(0, parseInt(val, 10) || 0);
    } catch (_) { /* fall through */ }
  }
  return 0;
}

async function saveIpDailyTrialCount(env, dateKey, ipHash, newCount) {
  if (env.TECH_VISION_KV) {
    await env.TECH_VISION_KV.put(`trial_daily_ip:${dateKey}:${ipHash}`, String(newCount), { expirationTtl: 172800 });
  }
}

// ======================================================================
// Admin Activation Page Handler (GET / POST /admin?key=<ADMIN_SECRET>)
// ======================================================================
async function handleAdmin(request, env, url) {
  const configuredSecret = String(env.ADMIN_SECRET || "").trim();
  if (!configuredSecret) {
    return html(
      `<!doctype html><html lang="en"><meta name="viewport" content="width=device-width,initial-scale=1">
      <body style="font-family:sans-serif;background:#0b1220;color:#fff;padding:24px">
      <h1>Admin Setup Required</h1>
      <p>Please add <code>ADMIN_SECRET</code> in Cloudflare Worker &rarr; Settings &rarr; Variables and Secrets.</p>
      </body></html>`,
      503
    );
  }

  let providedKey = (url.searchParams.get("key") || request.headers.get("X-Admin-Key") || "").trim();
  let formData = null;

  if (request.method === "POST") {
    const ct = (request.headers.get("Content-Type") || "").toLowerCase();
    if (ct.includes("application/json")) {
      const b = await request.json().catch(() => ({}));
      if (!providedKey && b.key) providedKey = String(b.key).trim();
      formData = b;
    } else {
      const fd = await request.formData().catch(() => null);
      if (fd) {
        if (!providedKey && fd.get("key")) providedKey = String(fd.get("key")).trim();
        formData = {
          device_id: String(fd.get("device_id") || ""),
          duration: String(fd.get("duration") || "30"),
          custom_date: String(fd.get("custom_date") || ""),
          action: String(fd.get("action") || "activate"),
          license_key: String(fd.get("license_key") || "")
        };
      }
    }
  }

  if (!timingSafeEqual(providedKey, configuredSecret)) {
    return html(
      `<!doctype html><html lang="en"><meta name="viewport" content="width=device-width,initial-scale=1">
      <body style="font-family:sans-serif;background:#0b1220;color:#fff;padding:24px;text-align:center">
      <h1 style="color:#ff8a80">401 Unauthorized</h1>
      <p>Valid <code>?key=&lt;ADMIN_SECRET&gt;</code> is required to access Tech Vision Admin.</p>
      </body></html>`,
      401
    );
  }

  let flashMsg = "";
  let flashOk = true;
  let prefillDeviceId = cleanDeviceId(url.searchParams.get("device_id") || "");

  if (request.method === "POST" && formData) {
    const deviceId = cleanDeviceId(formData.device_id);
    const action = String(formData.action || "activate").trim().toLowerCase();
    const duration = String(formData.duration || "30").trim();
    const customDate = String(formData.custom_date || "").trim();
    const optLicKey = String(formData.license_key || "").trim().toUpperCase();
    prefillDeviceId = deviceId;

    if (!deviceId || !/^[a-zA-Z0-9_-]{4,64}$/.test(deviceId)) {
      flashOk = false;
      flashMsg = "Invalid Device ID. Enter 4–64 letters/numbers (example: a0b1b274eea94921).";
    } else if (action === "block" || action === "deactivate") {
      try {
        await saveDeviceRecord(env, {
          device_id: deviceId,
          active: false,
          status: "blocked",
          expiry_date: "1970-01-01",
          updated_at: new Date().toISOString()
        });
        // Also deactivate any matching license_keys/* entries
        await updateMatchingLicenseKeys(env, deviceId, {
          active: false,
          status: "revoked"
        }, optLicKey);
        flashOk = true;
        flashMsg = `Blocked / Deactivated Device ID: ${deviceId}`;
      } catch (e) {
        flashOk = false;
        flashMsg = `Failed to block ${deviceId}: ${e.message || e}`;
      }
    } else {
      const expiryDate = computeExpiryDate(duration, customDate);
      if (!expiryDate) {
        flashOk = false;
        flashMsg = "Please pick a valid custom expiry date (YYYY-MM-DD).";
      } else {
        try {
          await saveDeviceRecord(env, {
            device_id: deviceId,
            active: true,
            status: "active",
            expiry_date: expiryDate,
            updated_at: new Date().toISOString()
          });
          // Also extend/activate matching license_keys/* entries (or explicit license_key)
          await updateMatchingLicenseKeys(env, deviceId, {
            active: true,
            status: "active",
            expiry_date: expiryDate
          }, optLicKey);
          flashOk = true;
          flashMsg = `Activated / Extended ${deviceId} until ${expiryDate}`;
        } catch (e) {
          flashOk = false;
          flashMsg = `Failed to activate ${deviceId}: ${e.message || e}`;
        }
      }
    }
  }

  // Load current devices + license_keys for the Active Users list
  const usersList = await loadAllUsers(env);
  const activeCount = usersList.filter(u => u.displayStatus === "ACTIVE").length;

  return html(renderAdminHtml({
    adminKey: providedKey,
    flashMsg,
    flashOk,
    prefillDeviceId,
    usersList,
    activeCount,
    hasKv: Boolean(env.TECH_VISION_KV),
    hasDb: Boolean(env.FIREBASE_DATABASE_URL)
  }), 200);
}

function computeExpiryDate(duration, customDate) {
  if (duration === "custom") {
    if (/^\d{4}-\d{2}-\d{2}$/.test(customDate) && !Number.isNaN(Date.parse(customDate + "T00:00:00Z"))) {
      return customDate;
    }
    return "";
  }
  const days = parseInt(duration, 10);
  if (!Number.isFinite(days) || days <= 0) return "";
  const d = new Date(Date.now() + days * 86400000);
  return d.toISOString().slice(0, 10);
}

function renderAdminHtml({ adminKey, flashMsg, flashOk, prefillDeviceId, usersList, activeCount, hasKv, hasDb }) {
  const storageLabel = hasKv && hasDb
    ? "Firebase RTDB + Cloudflare KV"
    : (hasKv ? "Cloudflare KV" : (hasDb ? "Firebase RTDB" : "NOT CONFIGURED"));

  const rowsHtml = usersList.length === 0
    ? `<p class="empty">No users found yet. Enter a Device ID above and tap Activate / Extend.</p>`
    : usersList.map(u => {
        const badgeClass = u.displayStatus === "ACTIVE"
          ? "badge-active"
          : (u.displayStatus === "PAUSED" ? "badge-paused" : "badge-blocked");
        const safeDev = esc(u.device_id || "—");
        const safeKey = esc(u.license_key || "");
        const safeExp = esc(u.expiry_date || "—");
        const safeModel = esc(u.device_model || "");
        const canAct = Boolean(u.device_id);
        return `
        <article class="user-card" aria-label="Device ${safeDev}, status ${esc(u.displayStatus)}, expiry ${safeExp}">
          <div class="user-top">
            <strong class="dev-id">${safeDev}</strong>
            <span class="badge ${badgeClass}">${esc(u.displayStatus)}</span>
          </div>
          <div class="user-meta">
            <span>Expiry: <b>${safeExp}</b></span>
            ${safeKey ? `<span>Key: <code>${safeKey}</code></span>` : ""}
            ${safeModel ? `<span>Model: ${safeModel}</span>` : ""}
          </div>
          ${canAct ? `
          <div class="user-actions">
            <button type="button" class="btn-mini btn-fill" onclick="fillDevice('${safeDev}', '${safeKey}')" aria-label="Select device ${safeDev} to extend">Fill &amp; Extend</button>
            <form method="POST" action="/admin?key=${encodeURIComponent(adminKey)}" style="margin:0;flex:1">
              <input type="hidden" name="key" value="${esc(adminKey)}" />
              <input type="hidden" name="device_id" value="${safeDev}" />
              <input type="hidden" name="license_key" value="${safeKey}" />
              <input type="hidden" name="action" value="block" />
              <button type="submit" class="btn-mini btn-block-mini" aria-label="Block device ${safeDev}">Block</button>
            </form>
          </div>` : ""}
        </article>`;
      }).join("\n");

  const todayIso = new Date(Date.now() + 30 * 86400000).toISOString().slice(0, 10);

  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <meta name="robots" content="noindex,nofollow" />
  <title>Tech Vision Admin — Device Activation</title>
  <style>
    :root {
      --bg: #07111f;
      --card: #102036;
      --border: #35598a;
      --text: #ffffff;
      --muted: #cfd8dc;
      --accent: #4fc3f7;
      --green: #1b7a2e;
      --green-border: #81c784;
      --red: #b71c1c;
      --red-border: #ff8a80;
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      padding: 16px 12px 48px;
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Noto Sans Kannada", sans-serif;
      background: var(--bg);
      color: var(--text);
      line-height: 1.5;
    }
    .wrap { max-width: 620px; margin: 0 auto; }
    .card {
      background: var(--card);
      border: 2px solid var(--border);
      border-radius: 16px;
      padding: 18px;
      margin-bottom: 16px;
    }
    h1 { margin: 0 0 4px; font-size: 1.45rem; color: var(--accent); }
    h2 { margin: 0 0 12px; font-size: 1.18rem; color: #ffd54f; }
    .sub { margin: 0; color: var(--muted); font-size: 0.92rem; }
    .flash {
      padding: 14px 16px;
      border-radius: 12px;
      font-weight: 700;
      margin-bottom: 16px;
      font-size: 1rem;
      border: 2px solid;
    }
    .flash-ok { background: #0d3317; border-color: #66bb6a; color: #e8f5e9; }
    .flash-err { background: #3e1212; border-color: #ff8a80; color: #ffebee; }
    label {
      display: block;
      font-weight: 700;
      font-size: 1rem;
      margin: 14px 0 6px;
      color: #ffffff;
    }
    input[type="text"], input[type="date"], select {
      width: 100%;
      min-height: 52px;
      padding: 12px 14px;
      font-size: 1.05rem;
      color: #ffffff;
      background: #081526;
      border: 2px solid #5c85bd;
      border-radius: 12px;
      outline: none;
    }
    input:focus, select:focus, button:focus {
      border-color: #ffd54f;
      box-shadow: 0 0 0 3px rgba(255, 213, 79, 0.35);
    }
    .btn-row { display: flex; flex-direction: column; gap: 12px; margin-top: 18px; }
    .btn {
      width: 100%;
      min-height: 56px;
      border-radius: 14px;
      font-size: 1.08rem;
      font-weight: 800;
      color: #ffffff;
      cursor: pointer;
      border: 2px solid transparent;
    }
    .btn-green { background: var(--green); border-color: var(--green-border); }
    .btn-red { background: var(--red); border-color: var(--red-border); }
    .user-card {
      background: #0a182b;
      border: 1.5px solid #2f4f7d;
      border-radius: 12px;
      padding: 12px 14px;
      margin-bottom: 10px;
    }
    .user-top { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
    .dev-id { font-family: monospace; font-size: 1.02rem; color: #ffffff; word-break: break-all; }
    .user-meta { display: flex; gap: 12px; flex-wrap: wrap; margin-top: 6px; font-size: 0.9rem; color: var(--muted); }
    .badge {
      padding: 3px 10px;
      border-radius: 999px;
      font-size: 0.78rem;
      font-weight: 800;
      letter-spacing: 0.04em;
    }
    .badge-active { background: #1b5e20; color: #e8f5e9; border: 1px solid #81c784; }
    .badge-paused { background: #e65100; color: #fff3e0; border: 1px solid #ffb74d; }
    .badge-blocked { background: #b71c1c; color: #ffebee; border: 1px solid #ff8a80; }
    .user-actions { display: flex; gap: 8px; margin-top: 10px; }
    .btn-mini {
      min-height: 44px;
      padding: 8px 12px;
      border-radius: 10px;
      font-weight: 700;
      font-size: 0.9rem;
      color: #fff;
      cursor: pointer;
      width: 100%;
    }
    .btn-fill { flex: 1; background: #0d47a1; border: 1.5px solid #64b5f6; }
    .btn-block-mini { background: #8e0000; border: 1.5px solid #ff8a80; }
    .empty { color: var(--muted); margin: 6px 0; }
    .hide { display: none; }
  </style>
</head>
<body>
  <main class="wrap">
    <section class="card" aria-label="Tech Vision Admin Header">
      <h1>Tech Vision Admin</h1>
      <p class="sub">1-Click Device Activation &bull; Active Users: <b>${activeCount}</b> &bull; Store: <b>${esc(storageLabel)}</b></p>
    </section>

    ${flashMsg ? `<div role="status" aria-live="polite" class="flash ${flashOk ? "flash-ok" : "flash-err"}">${esc(flashMsg)}</div>` : ""}

    <section class="card" aria-label="Activate or Block Device">
      <h2>Activate Device ID</h2>
      <form method="POST" action="/admin?key=${encodeURIComponent(adminKey)}" id="adminForm">
        <input type="hidden" name="key" value="${esc(adminKey)}" />

        <label for="device_id">1. Device ID (ಉದಾ: a0b1b274eea94921)</label>
        <input type="text" id="device_id" name="device_id" value="${esc(prefillDeviceId)}"
               placeholder="a0b1b274eea94921" autocomplete="off" spellcheck="false" required />

        <label for="duration">2. Expiry Date / Days</label>
        <select id="duration" name="duration" onchange="toggleCustomDate()">
          <option value="30">30 Days</option>
          <option value="90">90 Days</option>
          <option value="365">1 Year</option>
          <option value="custom">Custom Date</option>
        </select>

        <div id="customDateWrap" class="hide">
          <label for="custom_date">Custom Expiry Date</label>
          <input type="date" id="custom_date" name="custom_date" value="${todayIso}" />
        </div>

        <div class="btn-row">
          <button type="submit" name="action" value="activate" class="btn btn-green">Submit / Activate</button>
          <button type="submit" name="action" value="block" class="btn btn-red"
                  onclick="return confirm('Block / Deactivate this Device ID?');">Block / Deactivate</button>
        </div>

        <details style="margin-top:14px;color:#cfd8dc">
          <summary style="cursor:pointer;font-weight:700">Optional: License Key</summary>
          <label for="license_key">License Key (leave blank for Device ID only)</label>
          <input type="text" id="license_key" name="license_key"
                 placeholder="TV-PRO-1001" autocomplete="off" spellcheck="false" />
        </details>
      </form>
    </section>

    <section class="card" aria-label="Active Users List">
      <h2>Active &amp; Recent Users (${usersList.length})</h2>
      ${rowsHtml}
    </section>
  </main>

  <script>
    function toggleCustomDate() {
      var sel = document.getElementById('duration').value;
      document.getElementById('customDateWrap').className = (sel === 'custom') ? '' : 'hide';
    }
    function fillDevice(devId, licKey) {
      document.getElementById('device_id').value = devId;
      document.getElementById('license_key').value = licKey || '';
      document.getElementById('device_id').focus();
      window.scrollTo({ top: 0, behavior: 'smooth' });
    }
  </script>
</body>
</html>`;
}

// ======================================================================
// Storage Helpers: Firebase Realtime Database (Service Account OAuth2) + Optional KV
// ======================================================================
async function getDeviceRecord(env, deviceId) {
  if (!deviceId) return null;
  if (env.TECH_VISION_KV) {
    try {
      const kvVal = await env.TECH_VISION_KV.get(`device:${deviceId}`, { type: "json" });
      if (kvVal) return kvVal;
    } catch (_) { /* fall through to Firebase */ }
  }
  if (env.FIREBASE_DATABASE_URL) {
    try {
      return await fbFetch(env, `/devices/${encodeURIComponent(deviceId)}.json`);
    } catch (_) {
      return null;
    }
  }
  return null;
}

async function saveDeviceRecord(env, record) {
  const deviceId = cleanDeviceId(record.device_id);
  let wrote = false;
  if (env.TECH_VISION_KV) {
    await env.TECH_VISION_KV.put(`device:${deviceId}`, JSON.stringify(record));
    wrote = true;
  }
  if (env.FIREBASE_DATABASE_URL) {
    await fbFetch(env, `/devices/${encodeURIComponent(deviceId)}.json`, "PUT", record);
    wrote = true;
  }
  if (!wrote) {
    throw new Error("Neither TECH_VISION_KV nor FIREBASE_DATABASE_URL is configured");
  }
}

async function updateMatchingLicenseKeys(env, deviceId, patchObj, explicitKey) {
  if (!env.FIREBASE_DATABASE_URL) return;
  if (explicitKey) {
    const existing = await fbFetch(env, `/license_keys/${encodeURIComponent(explicitKey)}.json`);
    if (existing) {
      await fbFetch(env, `/license_keys/${encodeURIComponent(explicitKey)}.json`, "PATCH", {
        ...patchObj,
        device_id: deviceId
      });
    }
  }
  const allKeys = await fbFetch(env, `/license_keys.json`).catch(() => null);
  if (!allKeys || typeof allKeys !== "object") return;
  for (const [k, v] of Object.entries(allKeys)) {
    if (v && cleanDeviceId(v.device_id) === deviceId) {
      await fbFetch(env, `/license_keys/${encodeURIComponent(k)}.json`, "PATCH", patchObj);
    }
  }
}

async function loadAllUsers(env) {
  const byKey = new Map();

  // 1. Cloudflare KV devices (if bound)
  if (env.TECH_VISION_KV) {
    try {
      const list = await env.TECH_VISION_KV.list({ prefix: "device:", limit: 200 });
      for (const item of list.keys || []) {
        const rec = await env.TECH_VISION_KV.get(item.name, { type: "json" });
        if (rec && rec.device_id) {
          const id = cleanDeviceId(rec.device_id);
          byKey.set(`dev:${id}`, {
            device_id: id,
            license_key: "",
            device_model: rec.device_model || "",
            expiry_date: rec.expiry_date || "",
            displayStatus: displayStatusOf(rec),
            updated_at: rec.updated_at || ""
          });
        }
      }
    } catch (_) { /* ignore KV listing error */ }
  }

  // 2. Firebase RTDB /devices & /license_keys
  if (env.FIREBASE_DATABASE_URL) {
    try {
      const devs = await fbFetch(env, `/devices.json`);
      if (devs && typeof devs === "object") {
        for (const [idRaw, rec] of Object.entries(devs)) {
          if (!rec) continue;
          const id = cleanDeviceId(rec.device_id || idRaw);
          byKey.set(`dev:${id}`, {
            device_id: id,
            license_key: "",
            device_model: rec.device_model || "",
            expiry_date: rec.expiry_date || "",
            displayStatus: displayStatusOf(rec),
            updated_at: rec.updated_at || ""
          });
        }
      }
    } catch (_) { /* ignore */ }

    try {
      const keys = await fbFetch(env, `/license_keys.json`);
      if (keys && typeof keys === "object") {
        for (const [licKey, rec] of Object.entries(keys)) {
          if (!rec) continue;
          const id = cleanDeviceId(rec.device_id || "");
          const existing = id ? byKey.get(`dev:${id}`) : null;
          if (existing) {
            existing.license_key = licKey;
            existing.device_model = existing.device_model || rec.device_model || "";
          } else {
            byKey.set(`lic:${licKey}`, {
              device_id: id,
              license_key: licKey,
              device_model: rec.device_model || "",
              expiry_date: rec.expiry_date || "",
              displayStatus: displayStatusOf(rec),
              updated_at: rec.activated_at || ""
            });
          }
        }
      }
    } catch (_) { /* ignore */ }
  }

  const rank = { ACTIVE: 0, PAUSED: 1, EXPIRED: 2, BLOCKED: 3, REVOKED: 3 };
  return Array.from(byKey.values()).sort((a, b) => {
    const ra = rank[a.displayStatus] ?? 4;
    const rb = rank[b.displayStatus] ?? 4;
    if (ra !== rb) return ra - rb;
    return String(b.expiry_date || "").localeCompare(String(a.expiry_date || ""));
  });
}

function displayStatusOf(rec) {
  const s = String(rec.status || (rec.active ? "active" : "blocked")).toLowerCase();
  if (s === "blocked") return "BLOCKED";
  if (s === "paused") return "PAUSED";
  if (s === "revoked" || rec.active === false) return "REVOKED";
  const exp = String(rec.expiry_date || "");
  if (!exp || Date.now() > Date.parse(`${exp}T23:59:59.999Z`)) return "EXPIRED";
  return "ACTIVE";
}

function evaluateRecord(rec) {
  if (!rec) return { ok: false, status: "invalid", error: "Device not activated" };
  const s = String(rec.status || (rec.active ? "active" : "revoked")).toLowerCase();
  if (s === "blocked") return { ok: false, status: "blocked", error: "blocked" };
  if (s === "paused") return { ok: false, status: "paused", error: "paused" };
  if (s === "revoked" || rec.active === false) return { ok: false, status: "revoked", error: "revoked refund" };
  const expiry = String(rec.expiry_date || "");
  if (!expiry || Date.now() > Date.parse(`${expiry}T23:59:59.999Z`)) {
    return { ok: false, status: "revoked", error: "expired" };
  }
  return { ok: true, status: "active", expiry };
}

async function fbFetch(env, path, method = "GET", body = undefined) {
  const dbBase = String(env.FIREBASE_DATABASE_URL || "").replace(/\/+$/, "");
  if (!dbBase) throw new Error("FIREBASE_DATABASE_URL is not configured");
  let url = `${dbBase}${path}`;
  const token = await getFirebaseAccessToken(env);
  if (token) {
    url += (url.includes("?") ? "&" : "?") + `access_token=${encodeURIComponent(token)}`;
  }
  const init = { method, headers: {} };
  if (body !== undefined) {
    init.headers["Content-Type"] = "application/json";
    init.body = JSON.stringify(body);
  }
  const res = await fetch(url, init);
  if (!res.ok) {
    const txt = await res.text().catch(() => "");
    throw new Error(`Firebase HTTP ${res.status} ${txt.slice(0, 160)}`);
  }
  return res.json();
}

async function getFirebaseAccessToken(env) {
  if (!env.FIREBASE_SERVICE_ACCOUNT_JSON) return null;
  const nowSec = Math.floor(Date.now() / 1000);
  if (cachedFbToken && cachedFbTokenExp > nowSec + 60) return cachedFbToken;

  const sa = typeof env.FIREBASE_SERVICE_ACCOUNT_JSON === "string"
    ? JSON.parse(env.FIREBASE_SERVICE_ACCOUNT_JSON)
    : env.FIREBASE_SERVICE_ACCOUNT_JSON;

  const header = b64urlJson({ alg: "RS256", typ: "JWT" });
  const claim = b64urlJson({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/userinfo.email https://www.googleapis.com/auth/firebase.database",
    aud: sa.token_uri || "https://oauth2.googleapis.com/token",
    iat: nowSec,
    exp: nowSec + 3600
  });
  const unsigned = `${header}.${claim}`;

  const pem = String(sa.private_key || "")
    .replace(/-----BEGIN PRIVATE KEY-----/, "")
    .replace(/-----END PRIVATE KEY-----/, "")
    .replace(/\s+/g, "");
  const bin = Uint8Array.from(atob(pem), c => c.charCodeAt(0));
  const cryptoKey = await crypto.subtle.importKey(
    "pkcs8",
    bin.buffer,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    cryptoKey,
    new TextEncoder().encode(unsigned)
  );
  const jwt = `${unsigned}.${b64urlBytes(new Uint8Array(sig))}`;

  const tokRes = await fetch(sa.token_uri || "https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: `grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=${encodeURIComponent(jwt)}`
  });
  if (!tokRes.ok) {
    throw new Error(`Firebase OAuth2 HTTP ${tokRes.status}`);
  }
  const tokJson = await tokRes.json();
  cachedFbToken = tokJson.access_token;
  cachedFbTokenExp = nowSec + (tokJson.expires_in || 3500);
  return cachedFbToken;
}

// ======================================================================
// Utility Helpers
// ======================================================================
function cleanDeviceId(v) {
  return String(v || "").trim();
}

function timingSafeEqual(a, b) {
  const sa = String(a || "");
  const sb = String(b || "");
  const enc = new TextEncoder();
  const ba = enc.encode(sa);
  const bb = enc.encode(sb);
  if (ba.length !== bb.length || ba.length === 0) return false;
  let diff = 0;
  for (let i = 0; i < ba.length; i++) diff |= ba[i] ^ bb[i];
  return diff === 0;
}

function b64urlJson(obj) {
  return b64urlBytes(new TextEncoder().encode(JSON.stringify(obj)));
}

function b64urlBytes(bytes) {
  let s = "";
  for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function esc(s) {
  return String(s || "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" }
  });
}

function html(body, status = 200) {
  return new Response(body, {
    status,
    headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" }
  });
}
