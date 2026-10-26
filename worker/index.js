/**
 * dumbtv home services: a drawing-board relay and a free-model assistant, both for the TV's own
 * native screens. One Worker, two jobs, kept deliberately small.
 *
 * /draw   POST  phone uploads a snapshot { image: "data:image/png;base64,..." }
 * /draw   GET   TV polls for the latest snapshot: { image, updated }
 * /ask    POST  TV sends a question { question: "..." }, gets back { answer }
 * /phone  GET   the phone's own drawing page (plain HTML/CSS/JS, no build step)
 */

const SYSTEM_PROMPT =
  "You are a plain-spoken assistant on a home TV. Keep answers short: 2-4 sentences, unless the " +
  "question clearly needs a list. If asked for movie or show recommendations, suggest 3 real " +
  "titles, each as 'Title (year) - one line on why it fits', and nothing else before or after.";

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (url.pathname === "/draw" && request.method === "POST") {
      const body = await request.json();
      if (!body.image) return json({ error: "missing image" }, 400);
      await env.DRAWING.put("latest", JSON.stringify({ image: body.image, updated: Date.now() }));
      return json({ ok: true });
    }

    if (url.pathname === "/draw" && request.method === "GET") {
      const raw = await env.DRAWING.get("latest");
      return json(raw ? JSON.parse(raw) : { image: null, updated: 0 });
    }

    if (url.pathname === "/ask" && request.method === "POST") {
      const body = await request.json();
      const question = (body.question || "").trim();
      if (!question) return json({ error: "missing question" }, 400);
      try {
        const result = await env.AI.run("@cf/meta/llama-3.1-8b-instruct", {
          messages: [
            { role: "system", content: SYSTEM_PROMPT },
            { role: "user", content: question },
          ],
        });
        return json({ answer: (result.response || "").trim() });
      } catch (e) {
        return json({ error: "The assistant is unavailable right now." }, 502);
      }
    }

    if (url.pathname === "/phone" && request.method === "GET") {
      return new Response(PHONE_PAGE, { headers: { "content-type": "text/html; charset=utf-8" } });
    }

    return json({ error: "not found" }, 404);
  },
};

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "content-type": "application/json" },
  });
}

const PHONE_PAGE = `<!doctype html>
<html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no">
<title>Draw for the TV</title>
<style>
  html,body{margin:0;height:100%;background:#111;touch-action:none;overscroll-behavior:none}
  canvas{display:block;width:100vw;height:calc(100vh - 64px);background:#fff}
  #bar{height:64px;display:flex;gap:10px;align-items:center;justify-content:center;background:#111}
  button{font:16px system-ui;padding:14px 22px;border-radius:10px;border:none;color:#fff}
  #send{background:#2563eb}#clear{background:#444}#status{color:#9ca3af;font:13px system-ui;margin-left:8px}
</style></head><body>
<canvas id="c"></canvas>
<div id="bar"><button id="clear">Clear</button><button id="send">Send to TV</button><span id="status"></span></div>
<script>
const c = document.getElementById('c'), ctx = c.getContext('2d');
function size(){ c.width = c.clientWidth; c.height = c.clientHeight; ctx.fillStyle = '#fff'; ctx.fillRect(0,0,c.width,c.height); }
size(); addEventListener('resize', size);
ctx.lineWidth = 6; ctx.lineCap = 'round'; ctx.strokeStyle = '#111';
let drawing = false, last = null;
function pos(e){ const r = c.getBoundingClientRect(), t = e.touches ? e.touches[0] : e;
  return [t.clientX - r.left, t.clientY - r.top]; }
function start(e){ drawing = true; last = pos(e); }
function move(e){ if(!drawing) return; e.preventDefault(); const p = pos(e);
  ctx.beginPath(); ctx.moveTo(last[0], last[1]); ctx.lineTo(p[0], p[1]); ctx.stroke(); last = p; }
function end(){ drawing = false; }
c.addEventListener('touchstart', start); c.addEventListener('touchmove', move); c.addEventListener('touchend', end);
c.addEventListener('mousedown', start); c.addEventListener('mousemove', move); addEventListener('mouseup', end);
document.getElementById('clear').onclick = size;
document.getElementById('send').onclick = async () => {
  const status = document.getElementById('status'); status.textContent = 'Sending...';
  try {
    const image = c.toDataURL('image/png');
    const r = await fetch('/draw', { method: 'POST', headers: {'content-type':'application/json'},
      body: JSON.stringify({ image }) });
    status.textContent = r.ok ? 'Sent' : 'Failed';
  } catch (e) { status.textContent = 'No connection'; }
  setTimeout(() => status.textContent = '', 1500);
};
</script></body></html>`;
