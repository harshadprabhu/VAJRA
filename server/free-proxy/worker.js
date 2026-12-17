// Vajra Free proxy. The app sends OpenAI-style chat requests here with model "vajra-free";
// this forwards them to a free Qwen host using keys stored as Worker secrets
// (GROQ_API_KEY, OPENROUTER_API_KEY). Text only, small answers, rate-limited per device.
// Nothing is stored or logged here.

const MAX_TOKENS = 600;
const MAX_BODY = 60_000; // characters: the command + the screen's text

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/health") return json({ ok: true });
    if (request.method !== "POST" || !url.pathname.endsWith("/chat/completions")) return json({ error: "not found" }, 404);

    const device = (request.headers.get("X-Vajra-Device") || "").slice(0, 64);
    if (!device) return json({ error: "missing device id" }, 400);
    const { success } = await env.PER_DEVICE.limit({ key: device });
    if (!success) return json({ error: "Vajra Free is busy for you: wait a minute, or add your own AI in settings." }, 429);

    const text = await request.text();
    if (text.length > MAX_BODY) return json({ error: "request too large" }, 413);
    let body;
    try { body = JSON.parse(text); } catch { return json({ error: "bad json" }, 400); }
    if (!Array.isArray(body.messages)) return json({ error: "no messages" }, 400);
    // Text only: drop images, keep the words.
    const messages = body.messages.map((m) => ({
      role: m.role === "system" ? "system" : m.role === "assistant" ? "assistant" : "user",
      content: Array.isArray(m.content) ? m.content.filter((p) => p.type === "text").map((p) => p.text).join("\n") : String(m.content ?? ""),
    }));
    const stream = body.stream === true;
    const common = { messages, stream, temperature: 0.2, max_tokens: Math.min(Number(body.max_tokens) || 400, MAX_TOKENS) };

    const hosts = [];
    if (env.GROQ_API_KEY) hosts.push({ url: "https://api.groq.com/openai/v1/chat/completions", key: env.GROQ_API_KEY,
      body: { ...common, model: env.GROQ_MODEL, reasoning_effort: "none" } });
    if (env.OPENROUTER_API_KEY) hosts.push({ url: "https://openrouter.ai/api/v1/chat/completions", key: env.OPENROUTER_API_KEY,
      body: { ...common, model: env.OPENROUTER_MODEL }, extra: { "HTTP-Referer": "https://github.com/harshadprabhu/VAJRA", "X-Title": "Vajra" } });
    if (hosts.length === 0) return json({ error: "Vajra Free isn't set up yet" }, 503);

    let last = null;
    for (const h of hosts) {
      try {
        const r = await fetch(h.url, {
          method: "POST",
          headers: { "Content-Type": "application/json", Authorization: `Bearer ${h.key}`, ...(h.extra || {}) },
          body: JSON.stringify(h.body),
        });
        if (r.ok) {
          return new Response(r.body, { status: 200, headers: { "Content-Type": r.headers.get("Content-Type") || "application/json" } });
        }
        last = `${r.status}`;
        // Try the backup host when this one is out of free quota or down.
        if (![429, 500, 502, 503, 504, 400, 404].includes(r.status)) break;
      } catch (e) {
        last = String(e);
      }
    }
    return json({ error: `free AI unavailable (${last}); try again soon or add your own AI in settings` }, 503);
  },
};

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), { status, headers: { "Content-Type": "application/json" } });
}
