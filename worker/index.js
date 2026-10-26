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
        // @cf/meta/llama-3.2-3b-instruct is the leaner fallback if the free daily
        // allocation (10,000 neurons) ever needs to stretch further.
        const result = await env.AI.run("@cf/meta/llama-3.1-8b-instruct-fast", {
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
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover">
<title>Draw for the TV</title>
<style>
  :root{color-scheme:dark}
  html,body{margin:0;height:100%;background:#111;overscroll-behavior:none}
  *{-webkit-tap-highlight-color:transparent;-webkit-touch-callout:none;
    -webkit-user-select:none;user-select:none}
  body{display:flex;flex-direction:column;height:100vh;height:100dvh;
       padding-bottom:env(safe-area-inset-bottom,0px)}
  #wrap{flex:1 1 auto;min-height:0;position:relative;touch-action:none}
  canvas{display:block;width:100%;height:100%;background:#fff;touch-action:none}
  #tools{flex:0 0 auto;display:flex;align-items:center;gap:12px;padding:10px 12px;
         background:#181818;overflow-x:auto;-webkit-overflow-scrolling:touch;
         scrollbar-width:none}
  #tools::-webkit-scrollbar{display:none}
  #actions{flex:0 0 auto;display:flex;gap:10px;align-items:center;justify-content:center;
           padding:10px;background:#111}
  button{font:15px system-ui;padding:14px 22px;border-radius:10px;border:none;color:#fff;
         white-space:nowrap}
  #clear{background:#444}#send{background:#2563eb;font-weight:600}
  #status{color:#9ca3af;font:13px system-ui}
  .swatch{width:38px;height:38px;border-radius:50%;border:2px solid transparent;flex:0 0 auto}
  .swatch.active{border-color:#fff}
  #erase{flex:0 0 auto;height:44px;padding:0 16px;border-radius:10px;background:#2a2a2a;
         font:14px system-ui;color:#fff;display:flex;align-items:center;gap:6px;border:none}
  #erase svg{width:18px;height:18px}
  #erase.active{background:#2563eb}
  #size{width:90px;flex:0 0 auto;height:44px}
  /* The native color input's own swatch styling is unreliable across browsers (iOS Safari in
     particular ignores the rainbow we'd set on it) — so the rainbow circle is a plain label we
     fully control, with the actual input invisible but still handling the real tap. */
  #colorWrap{position:relative;width:38px;height:38px;flex:0 0 auto}
  #colorWrap label{display:block;width:100%;height:100%;border-radius:50%;
      background:conic-gradient(red,yellow,lime,cyan,blue,magenta,red);border:2px solid #555}
  #colorInput{position:absolute;inset:0;width:100%;height:100%;opacity:0;padding:0;border:none}
</style></head><body>
<div id="wrap"><canvas id="c"></canvas></div>
<div id="tools">
  <button id="erase" aria-label="Eraser">
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round">
      <path d="M16 3 L21 8 L10 19 L4 19 L4 15 Z"/><path d="M4 19 L9 14 L15 20"/>
    </svg>Erase
  </button>
  <div class="swatch active" data-color="#111111" style="background:#111"></div>
  <div class="swatch" data-color="#e53935" style="background:#e53935"></div>
  <div class="swatch" data-color="#1e88e5" style="background:#1e88e5"></div>
  <div class="swatch" data-color="#43a047" style="background:#43a047"></div>
  <div class="swatch" data-color="#fdd835" style="background:#fdd835"></div>
  <div id="colorWrap">
    <label for="colorInput" aria-label="Choose any color"></label>
    <input type="color" id="colorInput" value="#111111">
  </div>
  <input type="range" id="size" min="2" max="40" value="6">
</div>
<div id="actions"><button id="clear">Clear</button><button id="send">Send to TV</button><span id="status"></span></div>
<script>
const c = document.getElementById('c'), ctx = c.getContext('2d'), wrap = document.getElementById('wrap');
function fitSize(rescale){
  const prevCanvas = (rescale && c.width) ? c : null;
  if (prevCanvas) {
    // Keep the drawing: copy the old bitmap scaled into the new size, not just pasted at (0,0) —
    // a straight pixel copy crops anything that no longer fits instead of resizing it.
    const snap = document.createElement('canvas');
    snap.width = c.width; snap.height = c.height;
    snap.getContext('2d').drawImage(c, 0, 0);
    c.width = wrap.clientWidth; c.height = wrap.clientHeight;
    ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, c.width, c.height);
    ctx.drawImage(snap, 0, 0, snap.width, snap.height, 0, 0, c.width, c.height);
  } else {
    c.width = wrap.clientWidth; c.height = wrap.clientHeight;
    ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, c.width, c.height);
  }
}
fitSize(false);
// A mobile browser's address bar hiding or showing as someone scrolls or just touches the screen
// fires a plain resize event too — treating every one of those as "the canvas changed size" is
// exactly what corrupted a real drawing (see the comment above). Only an actual orientation
// change is a real resize; anything else is left alone, and the CSS box simply shows the same
// bitmap at a very slightly different scale, which is harmless.
addEventListener('orientationchange', () => fitSize(true));
ctx.lineCap = 'round'; ctx.lineJoin = 'round';

let penColor = '#111111', penSize = 6, eraseSize = 28, erasing = false, drawing = false, last = null;
function applyStroke(){
  ctx.lineWidth = erasing ? eraseSize : penSize;
  ctx.strokeStyle = erasing ? '#ffffff' : penColor;
}
applyStroke();

document.querySelectorAll('.swatch').forEach(s => s.addEventListener('click', () => {
  document.querySelectorAll('.swatch').forEach(x => x.classList.remove('active'));
  s.classList.add('active');
  penColor = s.dataset.color; document.getElementById('colorInput').value = penColor;
  erasing = false; document.getElementById('erase').classList.remove('active');
  applyStroke();
}));
document.getElementById('colorInput').addEventListener('input', e => {
  document.querySelectorAll('.swatch').forEach(x => x.classList.remove('active'));
  penColor = e.target.value; erasing = false;
  document.getElementById('erase').classList.remove('active');
  applyStroke();
});
document.getElementById('size').addEventListener('input', e => {
  const v = +e.target.value;
  if (erasing) eraseSize = v; else penSize = v;
  applyStroke();
});
document.getElementById('erase').addEventListener('click', () => {
  erasing = !erasing;
  document.getElementById('erase').classList.toggle('active', erasing);
  document.getElementById('size').value = erasing ? eraseSize : penSize;
  applyStroke();
});

function pos(e){ const r = c.getBoundingClientRect(), t = e.touches ? e.touches[0] : e;
  return [t.clientX - r.left, t.clientY - r.top]; }
function start(e){ e.preventDefault(); drawing = true; last = pos(e); }
function move(e){ if(!drawing) return; e.preventDefault(); const p = pos(e);
  ctx.beginPath(); ctx.moveTo(last[0], last[1]); ctx.lineTo(p[0], p[1]); ctx.stroke(); last = p; }
function end(e){ if (e) e.preventDefault(); drawing = false; }
c.addEventListener('touchstart', start, { passive: false });
c.addEventListener('touchmove', move, { passive: false });
c.addEventListener('touchend', end, { passive: false });
c.addEventListener('mousedown', start); c.addEventListener('mousemove', move); addEventListener('mouseup', end);

document.getElementById('clear').onclick = () => { ctx.fillStyle = '#fff'; ctx.fillRect(0,0,c.width,c.height); };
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
