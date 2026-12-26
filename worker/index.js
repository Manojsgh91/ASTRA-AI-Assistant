/**
 * ASTRA central AI gateway.
 * Provider credentials stay in Worker secrets. Only explicitly enabled free
 * routes are eligible; there is no paid-model fallback.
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

function authorised(request, env) {
  const match = (request.headers.get("Authorization") || "").match(/^Bearer\s+(.+)$/i);
  if (!match) return false;
  const value = match[1];
  return Boolean(
    (env.ASTRA_ANDROID_TOKEN && value === env.ASTRA_ANDROID_TOKEN) ||
    (env.YOUTUBE_CREATOR_TOKEN && value === env.YOUTUBE_CREATOR_TOKEN)
  );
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

async function invoke(route, messages, env) {
  if (route.enabled !== true || route.free !== true) {
    throw new Error("Only explicitly enabled free routes are permitted");
  }
  if (typeof route.baseUrl !== "string" || !route.baseUrl.startsWith("https://")) {
    throw new Error("Provider endpoint must use HTTPS");
  }
  const key = env[route.keyBinding];
  if (!key) throw new Error("Provider secret is not configured");

  const upstream = await fetch(route.baseUrl, {
    method: "POST",
    headers: { authorization: `Bearer ${key}`, "content-type": "application/json" },
    body: JSON.stringify({ model: route.model, messages, temperature: 0.7, stream: false }),
    signal: AbortSignal.timeout(45000)
  });
  const raw = await upstream.text();
  if (!upstream.ok) throw new Error(`HTTP ${upstream.status}: ${raw.slice(0, 300)}`);
  const data = JSON.parse(raw);
  const text = data?.choices?.[0]?.message?.content;
  if (typeof text !== "string" || !text.trim()) throw new Error("Empty provider response");
  return {
    id: data.id || `astra-${crypto.randomUUID()}`,
    object: "chat.completion",
    created: data.created || Math.floor(Date.now() / 1000),
    model: data.model || route.model,
    choices: [{ index: 0, message: { role: "assistant", content: text }, finish_reason: "stop" }],
    usage: data.usage || null,
    astra: { provider: route.name || "free-provider", paidModelsEnabled: false }
  };
}

export default {
  async fetch(request, env) {
    const origin = allowedOrigin(request, env);
    if (origin === null) return reply({ error: "Origin not allowed" }, 403);
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: {
      "access-control-allow-origin": origin || "null",
      "access-control-allow-methods": "GET, POST, OPTIONS",
      "access-control-allow-headers": "Authorization, Content-Type",
      "access-control-max-age": "86400",
      "vary": "Origin"
    }});

    const path = new URL(request.url).pathname;
    if (request.method === "GET" && path === "/health") {
      return reply({ service: "ASTRA AI Gateway", status: "online", apiVersion: "v1", paidModelsEnabled: false }, 200, origin);
    }
    if (request.method !== "POST" || path !== "/v1/chat/completions") {
      return reply({ error: "Not found" }, 404, origin);
    }
    if (!authorised(request, env)) return reply({ error: "Unauthorised application credential" }, 401, origin);

    let messages;
    try {
      messages = validateMessages((await request.json()).messages);
    } catch (e) {
      return reply({ error: e.message || "Invalid request" }, 400, origin);
    }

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
        return reply(await invoke(route, messages, env), 200, origin);
      } catch (e) {
        errors.push(`${route.name || "provider"}: ${e.message}`);
      }
    }
    return reply({ error: "No configured free AI provider is available", providerFailures: errors, paidModelsEnabled: false }, 503, origin);
  }
};
