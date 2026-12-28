/**
 * ASTRA central AI gateway.
 * Build marker: template-literal syntax verified for Cloudflare deployment.
 * Provider credentials stay in Worker secrets. Only explicitly enabled free
 * routes are eligible; paid models are never a fallback.
 *
 * Optional D1 binding: DB. Set ASTRA_ADMIN_TOKEN as a Worker secret before
 * using /v1/admin/keys. App keys are stored as SHA-256 hashes, never plaintext.
 */
const reply = (data, status = 200, origin = "") => new Response(JSON.stringify(data), {
  status,
  headers: {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    ...(origin ? { "access-control-allow-origin": origin, "vary": "Origin" } : {})
  }
});

function allowedOrigin(request, env) {
  const origin = request.headers.get("Origin");
  if (!origin) return "";
  const origins = (env.ALLOWED_ORIGINS || "").split(",").map(x => x.trim()).filter(Boolean);
  return origins.includes(origin) ? origin : null;
}

function bearer(request) {
  return (request.headers.get("Authorization") || "").match(/^Bearer\s+(.+)$/i)?.[1] || "";
}

async function sha256(value) {
  const bytes = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return [...new Uint8Array(bytes)].map(b => b.toString(16).padStart(2, "0")).join("");
}

function makeApiKey() {
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  return "astra_live_" + [...bytes].map(b => b.toString(16).padStart(2, "0")).join("");
}

function adminAllowed(request, env) {
  const token = bearer(request);
  return Boolean(env.ASTRA_ADMIN_TOKEN && token && token === env.ASTRA_ADMIN_TOKEN);
}

async function authenticate(request, env) {
  const token = bearer(request);
  if (!token) return { ok: false };
  // Backward-compatible credentials while existing clients migrate to managed keys.
  if ((env.ASTRA_ANDROID_TOKEN && token === env.ASTRA_ANDROID_TOKEN) ||
      (env.YOUTUBE_CREATOR_TOKEN && token === env.YOUTUBE_CREATOR_TOKEN)) {
    return { ok: true, legacy: true, app: env.ASTRA_ANDROID_TOKEN === token ? "ASTRA_ANDROID" : "YOUTUBE_AI_CREATOR" };
  }
  if (!env.DB) return { ok: false };
  const requestedApp = request.headers.get("X-ASTRA-Client-App") || "";
  if (!["ASTRA_ANDROID", "YOUTUBE_AI_CREATOR"].includes(requestedApp)) {
    return { ok: false, scope: true };
  }
  const keyHash = await sha256(token);
  const key = await env.DB.prepare(
    "SELECT id, app, label, request_limit, request_count FROM api_keys WHERE key_hash = ? AND revoked_at IS NULL"
  ).bind(keyHash).first();
  if (!key) return { ok: false };
  if (key.app !== requestedApp) return { ok: false, scope: true };
  if (key.request_limit !== null && key.request_count >= key.request_limit) {
    return { ok: false, limited: true };
  }
  const update = await env.DB.prepare(
    "UPDATE api_keys SET request_count = request_count + 1, last_used_at = ? WHERE id = ? AND revoked_at IS NULL AND (request_limit IS NULL OR request_count < request_limit)"
  ).bind(new Date().toISOString(), key.id).run();
  if (!update.meta?.changes) return { ok: false, limited: true };
  return { ok: true, key };
}

function validateMessages(messages) {
  if (!Array.isArray(messages) || messages.length < 1 || messages.length > 40) {
    throw new Error("messages must contain 1–40 entries");
  }
  return messages.map(m => {
    if (!m || !["system", "user", "assistant"].includes(m.role) ||
        typeof m.content !== "string" || m.content.length > 30000) {
      throw new Error("Invalid message role or content");
    }
    return { role: m.role, content: m.content };
  });
}

async function fetchWithRetry(url, options, maxAttempts = 3) {
  let lastError;
  for (let attempt = 1; attempt <= maxAttempts; attempt++) {
    try {
      const response = await fetch(url, options);
      if (response.ok || ![408, 425, 429, 500, 502, 503, 504].includes(response.status) || attempt === maxAttempts) {
        return { response, attempts: attempt };
      }
      const retryAfterHeader = response.headers.get("Retry-After");
      const retryAfterSeconds = Number(retryAfterHeader);
      const retryAfterDate = retryAfterHeader && !Number.isFinite(retryAfterSeconds)
        ? Date.parse(retryAfterHeader) - Date.now()
        : NaN;
      const serverDelay = Number.isFinite(retryAfterSeconds) && retryAfterSeconds > 0
        ? retryAfterSeconds * 1000
        : retryAfterDate;
      const backoffDelay = Math.min(1500 * (2 ** (attempt - 1)), 8000);
      const delayMs = Number.isFinite(serverDelay) && serverDelay > 0
        ? Math.min(serverDelay, 10000)
        : backoffDelay;
      try { await response.body?.cancel(); } catch {}
      await new Promise(resolve => setTimeout(resolve, delayMs));
    } catch (error) {
      lastError = error;
      const retryable = error?.name === "TimeoutError" || error?.name === "AbortError" || error instanceof TypeError;
      if (!retryable || attempt === maxAttempts) throw error;
      await new Promise(resolve => setTimeout(resolve, Math.min(1500 * (2 ** (attempt - 1)), 8000)));
    }
  }
  if (lastError) throw lastError;
  throw new Error("Provider retry loop ended unexpectedly");
}

async function invoke(route, messages, env) {
  if (route.enabled !== true || route.free !== true) {
    throw new Error("Only explicitly enabled free routes are permitted");
  }
  if (typeof route.baseUrl !== "string" || !route.baseUrl.startsWith("https://")) {
    throw new Error("Provider endpoint must use HTTPS");
  }
  const key = env[route.keyBinding];
  if (!key) throw new Error("Provider secret is not configured");
  let data;
  if (route.protocol === "gemini-native") {
    const systemText = messages.filter(m => m.role === "system").map(m => m.content).join("\n\n");
    const contents = [];
    for (const message of messages.filter(m => m.role !== "system")) {
      const role = message.role === "assistant" ? "model" : "user";
      const previous = contents[contents.length - 1];
      if (previous && previous.role === role) previous.parts[0].text += "\n\n" + message.content;
      else contents.push({ role, parts: [{ text: message.content }] });
    }
    if (!contents.length) throw new Error("Gemini requires at least one user or assistant message");
    const payload = {
      contents,
      ...(systemText ? { systemInstruction: { parts: [{ text: systemText }] } } : {}),
      generationConfig: { temperature: 0.7 }
    };
    const { response: upstream } = await fetchWithRetry(route.baseUrl, {
      method: "POST",
      headers: { "x-goog-api-key": key, "content-type": "application/json" },
      body: JSON.stringify(payload),
      signal: AbortSignal.timeout(60000)
    }, 3);
    const raw = await upstream.text();
    if (!upstream.ok) throw new Error(`HTTP ${upstream.status}: ${raw.slice(0, 300)}`);
    data = JSON.parse(raw);
    const candidate = data?.candidates?.[0];
    const generatedText = candidate?.content?.parts?.filter(p => typeof p.text === "string").map(p => p.text).join("");
    if (typeof generatedText !== "string" || !generatedText.trim()) {
      throw new Error(data?.promptFeedback?.blockReason ? `Request blocked: ${data.promptFeedback.blockReason}` : "Empty Gemini response");
    }
    const usage = data.usageMetadata || {};
    data = {
      id: data.responseId || `astra-${crypto.randomUUID()}`,
      created: Math.floor(Date.now() / 1000),
      model: data.modelVersion || route.model,
      choices: [{
        index: 0,
        message: { role: "assistant", content: generatedText },
        finish_reason: candidate.finishReason === "MAX_TOKENS" ? "length" : "stop"
      }],
      usage: {
        prompt_tokens: usage.promptTokenCount || 0,
        completion_tokens: usage.candidatesTokenCount || 0,
        total_tokens: usage.totalTokenCount || 0
      }
    };
  } else {
    const { response: upstream } = await fetchWithRetry(route.baseUrl, {
      method: "POST",
      headers: { authorization: `Bearer ${key}`, "content-type": "application/json" },
      body: JSON.stringify({ model: route.model, messages, temperature: 0.7, stream: false }),
      signal: AbortSignal.timeout(45000)
    }, 3);
    const raw = await upstream.text();
    if (!upstream.ok) throw new Error(`HTTP ${upstream.status}: ${raw.slice(0, 300)}`);
    data = JSON.parse(raw);
  }
  const text = data?.choices?.[0]?.message?.content;
  if (typeof text !== "string" || !text.trim()) throw new Error("Empty provider response");
  return {
    id: data.id || `astra-${crypto.randomUUID()}`,
    object: "chat.completion",
    created: data.created || Math.floor(Date.now() / 1000),
    model: data.model || route.model,
    choices: [{ index: 0, message: { role: "assistant", content: text }, finish_reason: data.choices?.[0]?.finish_reason || "stop" }],
    usage: data.usage || null,
    astra: { provider: route.name || "free-provider", paidModelsEnabled: false }
  };
}

async function adminKeys(request, env, path) {
  if (!adminAllowed(request, env)) return reply({ error: "Admin authentication required" }, 401);

  // Admin-only outbound network diagnostic. Sends no provider credentials.
  if (request.method === "GET" && path === "/v1/admin/provider-diagnostics/network") {
    const targets = [
      { name: "cloudflare-public-https", url: "https://www.cloudflare.com/cdn-cgi/trace" },
      { name: "google-general-https", url: "https://www.googleapis.com/" },
      { name: "google-gemini-host", url: "https://generativelanguage.googleapis.com/" }
    ];
    const timeoutMs = 8000;
    const checks = await Promise.all(targets.map(async target => {
      const started = Date.now();
      try {
        const response = await fetch(target.url, {
          method: "GET",
          redirect: "manual",
          signal: AbortSignal.timeout(timeoutMs),
          headers: { "cache-control": "no-cache" }
        });
        const result = {
          name: target.name,
          reachable: true,
          httpStatus: response.status,
          durationMs: Date.now() - started
        };
        try { await response.body?.cancel(); } catch {}
        return result;
      } catch (e) {
        return {
          name: target.name,
          reachable: false,
          errorName: e?.name || "Error",
          error: e?.name === "TimeoutError" || e?.name === "AbortError" ? "Connection timed out" : (e?.message || "Fetch failed"),
          durationMs: Date.now() - started
        };
      }
    }));
    return reply({
      ok: checks.every(check => check.reachable),
      stage: "outbound-network",
      timeoutMs,
      checks,
      note: "HTTP responses including 4xx/5xx prove the host was reached. No API key or provider credential was sent.",
      paidModelsEnabled: false
    }, 200);
  }

  // Admin-only Cloudflare Workers AI diagnostic. Never returns or logs provider credentials.
  if (request.method === "GET" && path === "/v1/admin/provider-diagnostics/cloudflare") {
    let routes;
    try {
      routes = JSON.parse(env.FREE_PROVIDERS_JSON || "[]");
      if (!Array.isArray(routes)) throw new Error("Expected an array");
    } catch (e) {
      return reply({ ok: false, stage: "configuration", error: e.message, paidModelsEnabled: false }, 503);
    }
    const route = routes.find(r =>
      r?.enabled === true && r?.free === true &&
      (r?.keyBinding === "CLOUDFLARE_AI_TOKEN" || r?.protocol === "cloudflare-workers-ai" ||
       r?.name === "Cloudflare Workers AI Free")
    );
    if (!route) {
      return reply({ ok: false, stage: "configuration", error: "No enabled free Cloudflare Workers AI route is configured", paidModelsEnabled: false }, 503);
    }
    if (!env.CLOUDFLARE_AI_TOKEN) {
      return reply({ ok: false, stage: "configuration", error: "CLOUDFLARE_AI_TOKEN secret is missing from this Worker", provider: route.name || "Cloudflare Workers AI", paidModelsEnabled: false }, 503);
    }
    if (!env.CLOUDFLARE_ACCOUNT_ID) {
      return reply({ ok: false, stage: "configuration", error: "CLOUDFLARE_ACCOUNT_ID variable is missing from this Worker", provider: route.name || "Cloudflare Workers AI", paidModelsEnabled: false }, 503);
    }
    const started = Date.now();
    try {
      const result = await invoke(route, [
        { role: "user", content: "Reply with exactly: ASTRA_WORKER_CLOUDFLARE_OK" }
      ], env);
      const generatedText = result?.choices?.[0]?.message?.content || "";
      return reply({
        ok: Boolean(generatedText.trim()),
        stage: "generation",
        provider: route.name || "Cloudflare Workers AI",
        configuredModel: route.model || null,
        generated: Boolean(generatedText.trim()),
        responsePreview: generatedText.slice(0, 120) || undefined,
        durationMs: Date.now() - started,
        paidModelsEnabled: false
      }, generatedText.trim() ? 200 : 502);
    } catch (e) {
      return reply({
        ok: false,
        stage: "generation",
        provider: route.name || "Cloudflare Workers AI",
        configuredModel: route.model || null,
        error: e?.message || "Cloudflare Workers AI request failed",
        durationMs: Date.now() - started,
        hint: "Check the Workers AI token permissions, Account ID, model availability, and free-plan allowance. The API token is never returned.",
        paidModelsEnabled: false
      }, 502);
    }
  }

  // Admin-only Gemini diagnostic. Never returns or logs provider credentials.
  if (request.method === "GET" && path === "/v1/admin/provider-diagnostics/gemini") {
    let routes;
    try {
      routes = JSON.parse(env.FREE_PROVIDERS_JSON || "[]");
      if (!Array.isArray(routes)) throw new Error("Expected an array");
    } catch (e) {
      return reply({ ok: false, stage: "configuration", error: e.message, paidModelsEnabled: false }, 503);
    }
    const route = routes.find(r => r?.protocol === "gemini-native" && r?.enabled === true && r?.free === true);
    if (!route) return reply({ ok: false, stage: "configuration", error: "No enabled free Gemini-native route is configured", paidModelsEnabled: false }, 503);
    if (!env[route.keyBinding]) return reply({ ok: false, stage: "configuration", error: "Gemini provider secret is missing from this Worker", provider: route.name || "Gemini", paidModelsEnabled: false }, 503);

    const started = Date.now();
    const timeoutMs = 20000;
    let modelsResponse;
    let modelsAttempts = 0;
    try {
      let lastModelsError;
      for (let attempt = 1; attempt <= 3; attempt++) {
        modelsAttempts = attempt;
        try {
          modelsResponse = await fetch("https://generativelanguage.googleapis.com/v1beta/models", {
            method: "GET",
            headers: { "x-goog-api-key": env[route.keyBinding], "cache-control": "no-cache" },
            signal: AbortSignal.timeout(timeoutMs)
          });
          if (modelsResponse.ok || ![429, 500, 502, 503, 504].includes(modelsResponse.status) || attempt === 3) break;
          try { await modelsResponse.body?.cancel(); } catch {}
        } catch (error) {
          lastModelsError = error;
          const retryable = error?.name === "TimeoutError" || error?.name === "AbortError" || error instanceof TypeError;
          if (!retryable || attempt === 3) throw error;
        }
        await new Promise(resolve => setTimeout(resolve, 500 * attempt));
      }
      if (!modelsResponse && lastModelsError) throw lastModelsError;
      const modelsRaw = await modelsResponse.text();
      if (!modelsResponse.ok) {
        return reply({
          ok: false, stage: "google-model-list", httpStatus: modelsResponse.status,
          modelsAttempts, timeoutMs, durationMs: Date.now() - started,
          detail: modelsRaw.slice(0, 500),
          hint: modelsResponse.status === 401 || modelsResponse.status === 403 ? "Check the Gemini API key and Google AI Studio project restrictions." : "Google returned an error before generation.",
          paidModelsEnabled: false
        }, 502);
      }
      let modelsData = {};
      try { modelsData = JSON.parse(modelsRaw); } catch {}
      const modelName = String(route.model || "").replace(/^models\//, "");
      const modelFound = Array.isArray(modelsData.models) && modelsData.models.some(m => m.name === `models/${modelName}`);
      if (!modelFound) {
        return reply({
          ok: false, stage: "model-availability", durationMs: Date.now() - started,
          configuredModel: route.model || null, modelFound: false,
          hint: "The configured model was not returned by Google's model list. Check the model ID in FREE_PROVIDERS_JSON.",
          paidModelsEnabled: false
        }, 502);
      }

      const { response: generationResponse, attempts: generationAttempts } = await fetchWithRetry(route.baseUrl, {
        method: "POST",
        headers: { "x-goog-api-key": env[route.keyBinding], "content-type": "application/json" },
        body: JSON.stringify({
          contents: [{ role: "user", parts: [{ text: "Reply with exactly: ASTRA_WORKER_GEMINI_OK" }] }],
          generationConfig: { maxOutputTokens: 32, temperature: 0 }
        }),
        signal: AbortSignal.timeout(20000)
      }, 3);
      const generationRaw = await generationResponse.text();
      let generationData = {};
      try { generationData = JSON.parse(generationRaw); } catch {}
      const generatedText = generationData?.candidates?.[0]?.content?.parts?.filter(p => typeof p.text === "string").map(p => p.text).join("") || "";
      return reply({
        ok: generationResponse.ok && Boolean(generatedText.trim()),
        stage: "generation",
        modelsEndpoint: "reachable",
        modelsHttpStatus: modelsResponse.status,
        modelsAttempts,
        configuredModel: route.model || null,
        modelFound: true,
        generationHttpStatus: generationResponse.status,
        generated: Boolean(generatedText.trim()),
        generationAttempts,
        responsePreview: generatedText.slice(0, 120) || undefined,
        providerDetail: generationResponse.ok ? undefined : generationRaw.slice(0, 500),
        durationMs: Date.now() - started,
        paidModelsEnabled: false
      }, generationResponse.ok && generatedText.trim() ? 200 : 502);
    } catch (e) {
      const timedOut = e?.name === "TimeoutError" || e?.name === "AbortError";
      return reply({
        ok: false, stage: "google-fetch",
        error: timedOut ? "Google API request timed out from the Cloudflare Worker." : (e?.message || "Google API fetch failed"),
        errorName: e?.name || "Error",
        durationMs: Date.now() - started,
        timeoutMs,
        modelsAttempts,
        hint: "If the direct Gemini API test works on your phone but this fails here, compare the Worker deployment and Google API project/key restrictions. No credential is included in this response.",
        paidModelsEnabled: false
      }, 502);
    }
  }

  if (!env.DB) return reply({ error: "D1 database binding DB is not configured. Create the database and apply migrations first." }, 503);

  if (request.method === "POST" && path === "/v1/admin/keys") {
    let body;
    try { body = await request.json(); } catch { return reply({ error: "Invalid JSON body" }, 400); }
    const app = body?.app;
    const label = typeof body?.label === "string" ? body.label.trim().slice(0, 80) : "";
    const requestLimit = body?.requestLimit === undefined || body.requestLimit === null ? null : Number(body.requestLimit);
    if (!["ASTRA_ANDROID", "YOUTUBE_AI_CREATOR"].includes(app) || !label ||
        (requestLimit !== null && (!Number.isSafeInteger(requestLimit) || requestLimit < 1 || requestLimit > 1000000))) {
      return reply({ error: "Provide app (ASTRA_ANDROID or YOUTUBE_AI_CREATOR), a label and optional requestLimit (1–1000000)." }, 400);
    }
    const key = makeApiKey();
    const id = crypto.randomUUID();
    const now = new Date().toISOString();
    await env.DB.prepare(
      "INSERT INTO api_keys (id, app, label, key_hash, key_prefix, created_at, request_limit, request_count) VALUES (?, ?, ?, ?, ?, ?, ?, 0)"
    ).bind(id, app, label, await sha256(key), key.slice(0, 20), now, requestLimit).run();
    return reply({ id, app, label, apiKey: key, keyPrefix: key.slice(0, 20), createdAt: now, warning: "Copy this key now. It cannot be retrieved again." }, 201);
  }

  if (request.method === "GET" && path === "/v1/admin/keys") {
    const result = await env.DB.prepare(
      "SELECT id, app, label, key_prefix, created_at, revoked_at, request_limit, request_count, last_used_at FROM api_keys ORDER BY created_at DESC LIMIT 200"
    ).all();
    return reply({ keys: result.results || [] });
  }

  const revoke = path.match(/^\/v1\/admin\/keys\/([0-9a-f-]{36})\/revoke$/i);
  if (request.method === "POST" && revoke) {
    const now = new Date().toISOString();
    const result = await env.DB.prepare(
      "UPDATE api_keys SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL"
    ).bind(now, revoke[1]).run();
    return reply({ revoked: Boolean(result.meta?.changes), id: revoke[1], revokedAt: now });
  }

  if (request.method === "GET" && path === "/v1/admin/usage") {
    const keyId = new URL(request.url).searchParams.get("keyId");
    const query = keyId
      ? env.DB.prepare("SELECT key_id, app, provider, status, created_at FROM api_usage WHERE key_id = ? ORDER BY created_at DESC LIMIT 500").bind(keyId)
      : env.DB.prepare("SELECT key_id, app, provider, status, created_at FROM api_usage ORDER BY created_at DESC LIMIT 500");
    const result = await query.all();
    return reply({ usage: result.results || [] });
  }
  return reply({ error: "Not found" }, 404);
}

export default {
  async fetch(request, env) {
    const origin = allowedOrigin(request, env);
    if (origin === null) return reply({ error: "Origin not allowed" }, 403);
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: {
      "access-control-allow-origin": origin || "null",
      "access-control-allow-methods": "GET, POST, OPTIONS",
      "access-control-allow-headers": "Authorization, Content-Type, X-ASTRA-Client-App",
      "access-control-max-age": "86400",
      "vary": "Origin"
    }});

    const url = new URL(request.url);
    const path = url.pathname;
    if (request.method === "GET" && path === "/health") {
      return reply({ service: "ASTRA AI Gateway", status: "online", apiVersion: "v1", paidModelsEnabled: false, managedKeys: Boolean(env.DB) }, 200, origin);
    }
    if (path.startsWith("/v1/admin/")) {
      const result = await adminKeys(request, env, path);
      return new Response(result.body, { status: result.status, headers: { ...Object.fromEntries(result.headers), ...(origin ? { "access-control-allow-origin": origin, "vary": "Origin" } : {}) } });
    }
    if (request.method !== "POST" || path !== "/v1/chat/completions") {
      return reply({ error: "Not found" }, 404, origin);
    }
    const auth = await authenticate(request, env);
    if (!auth.ok) return reply({ error: auth.limited ? "API key request limit reached" : auth.scope ? "API key is missing its app identity or is not authorised for this application" : "Unauthorised application credential" }, auth.limited ? 429 : 401, origin);

    let messages;
    try { messages = validateMessages((await request.json()).messages); }
    catch (e) { return reply({ error: e.message || "Invalid request" }, 400, origin); }

    let routes;
    try {
      routes = JSON.parse(env.FREE_PROVIDERS_JSON || "[]");
      if (!Array.isArray(routes)) throw new Error("Expected an array");
    } catch (e) {
      return reply({ error: "Invalid free-provider configuration", detail: e.message }, 503, origin);
    }

    const errors = [];
    for (const route of routes) {
      if (route?.enabled !== true || route?.free !== true) continue;
      try {
        const result = await invoke(route, messages, env);
        if (auth.key && env.DB) {
          await env.DB.prepare("INSERT INTO api_usage (id, key_id, app, provider, status, created_at) VALUES (?, ?, ?, ?, ?, ?)")
            .bind(crypto.randomUUID(), auth.key.id, auth.key.app, route.name || "free-provider", 200, new Date().toISOString()).run();
        }
        return reply(result, 200, origin);
      } catch (e) {
        errors.push(`${route.name || "provider"}: ${e.message}`);
      }
    }
    if (auth.key && env.DB) {
      await env.DB.prepare("INSERT INTO api_usage (id, key_id, app, provider, status, created_at) VALUES (?, ?, ?, ?, ?, ?)")
        .bind(crypto.randomUUID(), auth.key.id, auth.key.app, "no-free-provider-available", 503, new Date().toISOString()).run();
    }
    return reply({ error: "No configured free AI provider is available", providerFailures: errors, paidModelsEnabled: false }, 503, origin);
  }
};
