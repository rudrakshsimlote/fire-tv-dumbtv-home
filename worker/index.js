/**
 * dumbtv home services: a drawing-board relay and a free-model assistant, both for the TV's own
 * native screens. One Worker, two jobs, kept deliberately small.
 *
 * /draw   POST  phone uploads a snapshot { image: "data:image/png;base64,..." }
 * /draw   GET   TV polls for the latest snapshot: { image, updated }
 * /ask    POST  TV sends a question { question: "..." }, gets back { answer }
 * /phone  GET   the phone's own drawing page (plain HTML/CSS/JS, no build step)
 * /check  POST  the phone page checks a family PIN before unlocking
 * /apps   POST  TV publishes its home-screen apps { apps: [{ pkg, label }] }
 * /apps   GET   phone page reads that list for its Send tab
 * /send   POST  phone sends { type: "app", pkg } or { type: "note", text, urgent }
 * /send   GET   TV polls for the latest command: { cmd, now, photos } (photos: the album's revision)
 * /photos         GET     the family album: { photos: [{ id, added }], rev }
 * /photos         POST    phone adds one { image, thumb } (JPEG data URLs, already resized)
 * /photos/:id     GET     the full photo (TV); /photos/:id/thumb the small one (phone)
 * /photos/:id     DELETE  removes it from the album (and from the TV at its next sync)
 * /stats  GET   family moments for TV Wrapped: { drawings, notes, photos, since }
 *
 * Urgent notes also turn the TV on: if the VM_TOKEN and VM_DEVICE secrets are set, the Worker
 * triggers a Voice Monkey routine trigger, and an Alexa routine on that trigger tells the Fire TV
 * to turn the TV on (Fire OS only lets Alexa and its own remote send the TV that HDMI command).
 *
 * Access: every endpoint except /phone needs either the family PIN (X-Pin header, from the phone
 * page) or the TV's own key (X-TV-Key header, kept in the TV's home.conf as worker.key). Both live
 * only as Cloudflare secrets (FAMILY_PIN, TV_KEY), never in this file, since this repo is public.
 * A 4-digit PIN has only 10,000 values, so repeated wrong PINs from one address lock it out.
 */

const MAX_FAILS = 8, LOCK_SECONDS = 15 * 60;

/** true, false, or "locked". Fails closed when the secrets aren't set. */
async function authorize(request, env) {
  const tv = request.headers.get("x-tv-key");
  if (tv && env.TV_KEY && tv === env.TV_KEY) return true;
  const pin = request.headers.get("x-pin");
  if (!pin || !env.FAMILY_PIN) return false;
  const lockKey = "lock:" + (request.headers.get("cf-connecting-ip") || "unknown");
  const fails = parseInt((await env.DRAWING.get(lockKey)) || "0", 10);
  if (fails >= MAX_FAILS) return "locked";
  if (pin === env.FAMILY_PIN) {
    if (fails) await env.DRAWING.delete(lockKey);
    return true;
  }
  await env.DRAWING.put(lockKey, String(fails + 1), { expirationTtl: LOCK_SECONDS });
  return false;
}

const SYSTEM_PROMPT =
  "You are a plain-spoken assistant on a home TV. Keep answers short: 2-4 sentences, unless the " +
  "question clearly needs a list. If asked for movie or show recommendations, suggest 3 real " +
  "titles, each as 'Title (year) - one line on why it fits', and nothing else before or after.";

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);

    if (url.pathname === "/phone" && request.method === "GET") {
      return new Response(PHONE_PAGE, { headers: { "content-type": "text/html; charset=utf-8" } });
    }

    const ok = await authorize(request, env);
    if (ok === "locked") return json({ error: "Too many wrong PINs. Try again in 15 minutes." }, 429);
    if (!ok) return json({ error: "PIN required" }, 401);

    if (url.pathname === "/check" && request.method === "POST") return json({ ok: true });

    if (url.pathname === "/apps" && request.method === "POST") {
      const body = await request.json();
      const apps = (Array.isArray(body.apps) ? body.apps : [])
        .filter(a => a && typeof a.pkg === "string" && typeof a.label === "string")
        .slice(0, 60)
        .map(a => ({ pkg: a.pkg.slice(0, 200), label: a.label.slice(0, 60) }));
      await env.DRAWING.put("apps", JSON.stringify(apps));
      return json({ ok: true, count: apps.length });
    }

    if (url.pathname === "/apps" && request.method === "GET") {
      return json({ apps: JSON.parse((await env.DRAWING.get("apps")) || "[]") });
    }

    if (url.pathname === "/send" && request.method === "POST") {
      const body = await request.json();
      let cmd;
      if (body.type === "app") {
        // Only apps the TV itself published can be opened; anything else is refused here.
        const apps = JSON.parse((await env.DRAWING.get("apps")) || "[]");
        const app = apps.find(a => a.pkg === body.pkg);
        if (!app) return json({ error: "not an app on the TV" }, 400);
        cmd = { type: "app", pkg: app.pkg, label: app.label };
      } else if (body.type === "note") {
        const text = String(body.text || "").trim().slice(0, 80);
        if (!text) return json({ error: "empty note" }, 400);
        cmd = { type: "note", text, urgent: body.urgent === true };
      } else {
        return json({ error: "unknown type" }, 400);
      }
      cmd.id = Date.now();
      await env.DRAWING.put("cmd", JSON.stringify(cmd));
      if (cmd.type === "note") await bump(env, "notes");
      if (cmd.type === "note" && cmd.urgent) ctx.waitUntil(turnTvOn(env));
      return json({ ok: true, id: cmd.id });
    }

    if (url.pathname === "/send" && request.method === "GET") {
      // "now" lets the TV judge a command's age by the Worker's clock, not its own. "photos" tells
      // it when the album changed, so it only re-syncs photos when there is something new.
      const [cmd, rev] = await Promise.all([env.DRAWING.get("cmd"), env.DRAWING.get("photos:rev")]);
      return json({ cmd: JSON.parse(cmd || "null"), now: Date.now(), photos: Number(rev || 0) });
    }

    if (url.pathname.startsWith("/photos")) return photos(request, env, url);

    if (url.pathname === "/stats" && request.method === "GET") {
      const [counts, list] = await Promise.all([env.DRAWING.get("counts"), env.DRAWING.get("photos")]);
      const c = JSON.parse(counts || "{}");
      return json({ drawings: c.drawings || 0, notes: c.notes || 0,
        photos: JSON.parse(list || "[]").length, since: c.since || null });
    }

    if (url.pathname === "/draw" && request.method === "POST") {
      const body = await request.json();
      if (!body.image) return json({ error: "missing image" }, 400);
      await env.DRAWING.put("latest", JSON.stringify({ image: body.image, updated: Date.now() }));
      await bump(env, "drawings");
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

    return json({ error: "not found" }, 404);
  },
};

/**
 * Asks Alexa to turn the TV on, through a Voice Monkey routine trigger. Does nothing until the
 * VM_TOKEN and VM_DEVICE secrets are set. Harmless when the TV is already on: the Fire TV just
 * takes over the screen, which an urgent note wants anyway.
 */
async function turnTvOn(env) {
  if (!env.VM_TOKEN || !env.VM_DEVICE) return;
  try {
    const r = await fetch("https://api-v3.voicemonkey.io/trigger", {
      method: "POST",
      headers: { "content-type": "application/json", authorization: "Bearer " + env.VM_TOKEN },
      body: JSON.stringify({ device: env.VM_DEVICE }),
    });
    await env.DRAWING.put("tvon:last", JSON.stringify({ at: Date.now(), status: r.status, body: (await r.text()).slice(0, 200) }));
  } catch (e) {
    await env.DRAWING.put("tvon:last", JSON.stringify({ at: Date.now(), error: String(e).slice(0, 200) }));
  }
}

/** Counts a family moment (a drawing or a note) for TV Wrapped. Counting started Dec 11, 2026. */
async function bump(env, what) {
  const c = JSON.parse((await env.DRAWING.get("counts")) || "{}");
  c[what] = (c[what] || 0) + 1;
  if (!c.since) c.since = Date.now();
  await env.DRAWING.put("counts", JSON.stringify(c));
}

// ---- family album ---------------------------------------------------------------------------
// Photos are resized on the phone before upload (TV-sized, plus a small thumbnail for the phone's
// grid), so each is a few hundred KB. They live in the same KV namespace as the drawings: the
// list under "photos", each image under "photo:<id>" and "thumb:<id>", and "photos:rev" bumped on
// every change so the TV can tell when to sync.
const MAX_PHOTOS = 300, MAX_PHOTO_BYTES = 3_000_000, MAX_THUMB_BYTES = 250_000;

async function photos(request, env, url) {
  const parts = url.pathname.split("/").filter(Boolean); // ["photos", id?, "thumb"?]
  const list = JSON.parse((await env.DRAWING.get("photos")) || "[]");
  const save = async next => {
    await env.DRAWING.put("photos", JSON.stringify(next));
    await env.DRAWING.put("photos:rev", String(Date.now()));
  };

  if (parts.length === 1 && request.method === "GET") {
    return json({ photos: list, rev: Number((await env.DRAWING.get("photos:rev")) || 0) });
  }

  if (parts.length === 1 && request.method === "POST") {
    if (list.length >= MAX_PHOTOS) return json({ error: "The album is full (" + MAX_PHOTOS + " photos)." }, 400);
    const body = await request.json();
    const image = jpeg(body.image), thumb = jpeg(body.thumb);
    if (!image || !thumb) return json({ error: "expected two JPEG images" }, 400);
    if (image.byteLength > MAX_PHOTO_BYTES || thumb.byteLength > MAX_THUMB_BYTES) {
      return json({ error: "photo too large" }, 400);
    }
    const id = Date.now().toString(36) + Math.random().toString(36).slice(2, 6);
    await env.DRAWING.put("photo:" + id, image);
    await env.DRAWING.put("thumb:" + id, thumb);
    const entry = { id, added: Date.now() };
    await save([entry, ...list]);
    return json({ ok: true, photo: entry });
  }

  const id = parts[1] || "";
  if (!/^[a-z0-9]{6,20}$/.test(id) || !list.some(p => p.id === id)) return json({ error: "no such photo" }, 404);

  if (request.method === "GET") {
    const bytes = await env.DRAWING.get((parts[2] === "thumb" ? "thumb:" : "photo:") + id, "arrayBuffer");
    if (!bytes) return json({ error: "no such photo" }, 404);
    return new Response(bytes, {
      headers: { "content-type": "image/jpeg", "cache-control": "private, max-age=604800, immutable" },
    });
  }

  if (request.method === "DELETE" && parts.length === 2) {
    await save(list.filter(p => p.id !== id));
    await env.DRAWING.delete("photo:" + id);
    await env.DRAWING.delete("thumb:" + id);
    return json({ ok: true });
  }

  return json({ error: "not found" }, 404);
}

/** A "data:image/jpeg;base64,..." URL as bytes, or null if it is anything else. */
function jpeg(dataUrl) {
  const prefix = "data:image/jpeg;base64,";
  if (typeof dataUrl !== "string" || !dataUrl.startsWith(prefix)) return null;
  try {
    const bin = atob(dataUrl.slice(prefix.length));
    const out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    // Every JPEG starts FF D8 FF.
    return out[0] === 0xff && out[1] === 0xd8 && out[2] === 0xff ? out.buffer : null;
  } catch (e) {
    return null;
  }
}

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "content-type": "application/json" },
  });
}

// PHONE_PAGE is one big template literal: a backslash escape inside it (like \' in a JS string)
// is consumed here, not passed through to the browser. That once broke the whole page's script,
// so strings in the page that contain an apostrophe use double quotes instead.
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
  /* PIN screen: covers everything until the family PIN checks out, then stays away (the PIN is
     remembered on this phone). */
  #lock{position:fixed;inset:0;z-index:10;background:#0d0f14;display:flex;flex-direction:column;
        align-items:center;justify-content:center;gap:18px;font:16px system-ui;color:#e8eaf0;
        -webkit-user-select:auto;user-select:auto}
  #lock.hidden{display:none}
  #lock h1{font:600 22px system-ui;margin:0}
  #lock p{margin:0;color:#9ca3af;font-size:14px}
  #pin{width:200px;font:600 34px system-ui;letter-spacing:.5em;text-align:center;padding:12px 0 12px .5em;
       border-radius:14px;border:2px solid #2a3140;background:#161a22;color:#fff;outline:none;
       -webkit-user-select:auto;user-select:auto}
  #pin:focus{border-color:#2563eb}
  #unlock{background:#2563eb;font-weight:600;min-width:200px}
  #lockMsg{min-height:20px;color:#f87171;font-size:14px}
  /* Draw / Send tabs */
  #tabs{flex:0 0 auto;display:flex;gap:8px;padding:10px 12px 8px;background:#111}
  .tab{flex:1;background:#1c2028;color:#9ca3af;padding:11px;font-weight:600}
  .tab.on{background:#2563eb;color:#fff}
  #drawView{flex:1 1 auto;min-height:0;display:flex;flex-direction:column}
  #drawView.off{display:none}
  #sendView{flex:1 1 auto;min-height:0;overflow-y:auto;padding:14px 16px 24px;display:none;
            font:15px system-ui;color:#e8eaf0;box-sizing:border-box}
  #sendView.on{display:block}
  .h{font:600 12px system-ui;color:#9ca3af;letter-spacing:.1em;text-transform:uppercase;margin:8px 0 10px}
  #appGrid{display:grid;grid-template-columns:repeat(2,1fr);gap:10px;margin-bottom:26px}
  .app{background:#1c2028;padding:18px 14px;font-weight:600;text-align:left;border-radius:14px;
       overflow:hidden;text-overflow:ellipsis}
  .app:active,.preset:active{background:#2563eb}
  #note{width:100%;box-sizing:border-box;font:16px system-ui;padding:14px;border-radius:12px;
        border:2px solid #2a3140;background:#161a22;color:#fff;outline:none;
        -webkit-user-select:auto;user-select:auto}
  #note:focus{border-color:#2563eb}
  .presets{display:flex;flex-wrap:wrap;gap:8px;margin:12px 0 14px}
  .preset{background:#1c2028;padding:10px 14px;border-radius:999px;font-size:14px}
  #sendNote{width:100%;background:#2563eb;font-weight:600}
  #sendNote.urgent{background:#dc2626}
  #mode{display:flex;background:#161a22;border:2px solid #2a3140;border-radius:12px;padding:4px;margin:0 0 6px}
  #mode button{flex:1;background:none;color:#9ca3af;padding:10px;font-weight:600;border-radius:8px}
  #mode button.on{background:#2563eb;color:#fff}
  #mode button.on[data-urgent]{background:#dc2626}
  #modeHint{color:#9ca3af;font-size:13px;margin:0 0 14px;min-height:18px}
  #sendStatus{min-height:20px;margin-top:14px;color:#9ca3af;text-align:center;font-size:14px}
  /* Photos tab: the family album the TV screensaver rotates through */
  #photosView{flex:1 1 auto;min-height:0;overflow-y:auto;padding:14px 16px 24px;display:none;
              font:15px system-ui;color:#e8eaf0;box-sizing:border-box}
  #photosView.on{display:block}
  #addPhotos{display:flex;align-items:center;justify-content:center;gap:8px;width:100%;box-sizing:border-box;
             background:#2563eb;font-weight:600;border-radius:12px;padding:15px;color:#fff;font-size:15px}
  #addPhotos svg{width:20px;height:20px}
  #photoInput{display:none}
  #photoStatus{min-height:20px;margin:10px 0 16px;color:#9ca3af;text-align:center;font-size:13px}
  #photoGrid{display:grid;grid-template-columns:repeat(3,1fr);gap:6px}
  .ph{position:relative;aspect-ratio:1;border-radius:10px;overflow:hidden;background:#1c2028;padding:0}
  .ph img{width:100%;height:100%;object-fit:cover;display:block}
  .ph .x{position:absolute;right:6px;top:6px;width:24px;height:24px;border-radius:50%;
         background:rgba(0,0,0,.62);display:flex;align-items:center;justify-content:center}
  .ph .x svg{width:12px;height:12px}
  #photoEmpty{color:#9ca3af;font-size:14px;text-align:center;padding:24px 8px;line-height:1.5}
</style></head><body>
<div id="lock">
  <h1>Draw for the TV</h1>
  <p>Enter the family PIN</p>
  <input id="pin" type="password" inputmode="numeric" pattern="[0-9]*" maxlength="4" autocomplete="off">
  <button id="unlock">Unlock</button>
  <div id="lockMsg"></div>
</div>
<div id="tabs"><button class="tab on" data-view="draw">Draw</button><button class="tab" data-view="send">Send</button><button class="tab" data-view="photos">Photos</button></div>
<div id="photosView">
  <label id="addPhotos" for="photoInput">
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
      <rect x="3" y="5" width="18" height="14" rx="3"/><circle cx="9" cy="10" r="1.6"/><path d="M21 16l-5-5-8 8"/>
    </svg>Add photos
  </label>
  <input id="photoInput" type="file" accept="image/*" multiple>
  <div id="photoStatus">Pick several at once. They show up in the TV screensaver.</div>
  <div class="h" id="photoCount">On the TV</div>
  <div id="photoGrid"></div>
  <div id="photoEmpty" hidden>No family photos yet. Add some and they will rotate in the TV screensaver.</div>
</div>
<div id="sendView">
  <div class="h">Open on the TV</div>
  <div id="appGrid"></div>
  <div class="h">Send a note</div>
  <input id="note" maxlength="80" placeholder="Type a short message" autocomplete="off">
  <div class="presets">
    <button class="preset">Dinner's ready!</button>
    <button class="preset">Come downstairs</button>
    <button class="preset">Time for bed</button>
    <button class="preset">Pause it, I'm coming</button>
  </div>
  <div id="mode"><button class="on">Normal</button><button data-urgent>Urgent</button></div>
  <div id="modeHint">A big banner on the TV for 15 seconds, or when it is next turned on</div>
  <button id="sendNote">Show on TV</button>
  <div id="sendStatus"></div>
</div>
<div id="drawView">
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
</div>
<script>
// ---- family PIN -----------------------------------------------------------------------------
// Kept in this phone's browser storage once it checks out. Storage can be blocked (private
// browsing), so every read and write is guarded; worst case the PIN is asked for again.
function savedPin(){ try { return localStorage.getItem('pin') || ''; } catch (e) { return ''; } }
function savePin(p){ try { p ? localStorage.setItem('pin', p) : localStorage.removeItem('pin'); } catch (e) {} }
let pin = savedPin();
const lock = document.getElementById('lock'), pinBox = document.getElementById('pin'),
      lockMsg = document.getElementById('lockMsg');
function showLock(msg){ lock.classList.remove('hidden'); lockMsg.textContent = msg || ''; pinBox.value = ''; pinBox.focus(); }
async function tryPin(p){
  lockMsg.textContent = 'Checking...';
  try {
    const r = await fetch('/check', { method: 'POST', headers: { 'x-pin': p } });
    if (r.ok) { pin = p; savePin(p); lock.classList.add('hidden'); lockMsg.textContent = ''; return; }
    if (r.status === 429) { showLock('Too many wrong tries. Wait 15 minutes.'); return; }
    showLock("That PIN didn't work");
  } catch (e) { showLock('No connection'); }
}
document.getElementById('unlock').onclick = () => { if (pinBox.value.length === 4) tryPin(pinBox.value); };
pinBox.addEventListener('input', () => { if (pinBox.value.length === 4) tryPin(pinBox.value); });
if (pin) lock.classList.add('hidden'); else showLock();

// ---- Send tab: open apps and show notes on the TV ------------------------------------------------
async function api(path, opts) {
  opts = opts || {};
  opts.headers = Object.assign({ 'x-pin': pin, 'content-type': 'application/json' }, opts.headers || {});
  const r = await fetch(path, opts);
  if (r.status === 401) { savePin(''); pin = ''; showLock('Enter the PIN again'); throw new Error('pin'); }
  if (r.status === 429) throw new Error('locked');
  return r;
}
const sendStatus = document.getElementById('sendStatus');
function say(msg) { sendStatus.textContent = msg; clearTimeout(say.t); say.t = setTimeout(() => sendStatus.textContent = '', 2500); }
async function send(cmd, okMsg) {
  say('Sending...');
  try {
    const r = await api('/send', { method: 'POST', body: JSON.stringify(cmd) });
    say(r.ok ? okMsg : 'Could not send');
  } catch (e) { say(e.message === 'locked' ? 'Locked for 15 minutes' : e.message === 'pin' ? '' : 'No connection'); }
}
async function loadApps() {
  const grid = document.getElementById('appGrid');
  try {
    const apps = (await (await api('/apps')).json()).apps || [];
    grid.textContent = '';
    if (!apps.length) { grid.textContent = 'Open the TV home screen once to list its apps here.'; return; }
    for (const a of apps) {
      const b = document.createElement('button');
      b.className = 'app';
      b.textContent = a.label;
      b.onclick = () => send({ type: 'app', pkg: a.pkg }, 'Opening ' + a.label + ' on the TV');
      grid.appendChild(b);
    }
  } catch (e) { if (e.message !== 'pin') grid.textContent = "Could not load the TV's apps"; }
}
const noteBox = document.getElementById('note');
document.querySelectorAll('.preset').forEach(p => p.onclick = () => { noteBox.value = p.textContent; });
document.getElementById('sendNote').onclick = () => {
  const text = noteBox.value.trim();
  if (!text) { say('Type a message first'); return; }
  send({ type: 'note', text, urgent }, urgent ? 'Shown full screen on the TV' : 'Shown on the TV');
  noteBox.value = '';
  setUrgent(false);
};
// Normal: a banner over the show. Urgent: fills the screen with a chime until someone presses a
// button. It goes back to Normal after each send so nobody fires off an urgent one by accident.
let urgent = false;
const modeBtns = document.querySelectorAll('#mode button');
function setUrgent(u) {
  urgent = u;
  modeBtns.forEach(b => b.classList.toggle('on', b.hasAttribute('data-urgent') === u));
  document.getElementById('sendNote').classList.toggle('urgent', u);
  document.getElementById('modeHint').textContent = u
    ? 'Turns the TV on if needed, fills the screen and chimes until someone presses a button'
    : 'A big banner on the TV for 15 seconds, or when it is next turned on';
}
modeBtns.forEach(b => b.onclick = () => setUrgent(b.hasAttribute('data-urgent')));
document.querySelectorAll('.tab').forEach(t => t.onclick = () => {
  document.querySelectorAll('.tab').forEach(x => x.classList.toggle('on', x === t));
  const v = t.dataset.view;
  document.getElementById('sendView').classList.toggle('on', v === 'send');
  document.getElementById('photosView').classList.toggle('on', v === 'photos');
  document.getElementById('drawView').classList.toggle('off', v !== 'draw');
  if (v === 'send') loadApps();
  if (v === 'photos') loadPhotos();
});

// ---- Photos tab: the family album -----------------------------------------------------------
// Each photo is shrunk on this phone before it is sent: TV-sized (longest side 1920) for the
// screensaver, and a small one for the grid here, so uploads stay quick on mobile data.
const photoGrid = document.getElementById('photoGrid'), photoStatus = document.getElementById('photoStatus');
const thumbUrls = {};
function photoSay(msg) { photoStatus.textContent = msg; }
async function shrink(file, longest, quality) {
  const url = URL.createObjectURL(file);
  try {
    const img = new Image();
    img.src = url;
    await img.decode();
    const s = Math.min(1, longest / Math.max(img.naturalWidth, img.naturalHeight));
    const cv = document.createElement('canvas');
    cv.width = Math.round(img.naturalWidth * s);
    cv.height = Math.round(img.naturalHeight * s);
    cv.getContext('2d').drawImage(img, 0, 0, cv.width, cv.height);
    return cv.toDataURL('image/jpeg', quality);
  } finally { URL.revokeObjectURL(url); }
}
async function thumbFor(id) {
  if (thumbUrls[id]) return thumbUrls[id];
  const r = await api('/photos/' + id + '/thumb');
  if (!r.ok) throw new Error('thumb');
  thumbUrls[id] = URL.createObjectURL(await r.blob());
  return thumbUrls[id];
}
const X_ICON = '<svg viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="3" stroke-linecap="round"><path d="M6 6l12 12M18 6L6 18"/></svg>';
async function loadPhotos() {
  try {
    const list = (await (await api('/photos')).json()).photos || [];
    document.getElementById('photoCount').textContent = 'On the TV · ' + list.length;
    document.getElementById('photoEmpty').hidden = list.length > 0;
    photoGrid.textContent = '';
    for (const p of list) {
      const b = document.createElement('button');
      b.className = 'ph';
      b.setAttribute('aria-label', 'Remove this photo');
      const img = document.createElement('img');
      img.alt = '';
      b.appendChild(img);
      const x = document.createElement('span');
      x.className = 'x';
      x.innerHTML = X_ICON;
      b.appendChild(x);
      b.onclick = () => removePhoto(p.id);
      photoGrid.appendChild(b);
      thumbFor(p.id).then(u => { img.src = u; }).catch(() => {});
    }
  } catch (e) { if (e.message !== 'pin') photoSay('Could not load the album'); }
}
async function removePhoto(id) {
  if (!confirm('Remove this photo from the TV?')) return;
  try {
    const r = await api('/photos/' + id, { method: 'DELETE' });
    photoSay(r.ok ? 'Removed' : 'Could not remove it');
    loadPhotos();
  } catch (e) { if (e.message !== 'pin') photoSay('No connection'); }
}
document.getElementById('photoInput').onchange = async e => {
  const files = Array.from(e.target.files || []);
  e.target.value = '';
  let done = 0, failed = 0;
  // One at a time: the album list on the server is updated per upload.
  for (const f of files) {
    photoSay('Adding ' + (done + failed + 1) + ' of ' + files.length + '...');
    try {
      const image = await shrink(f, 1920, 0.85), thumb = await shrink(f, 360, 0.72);
      const r = await api('/photos', { method: 'POST', body: JSON.stringify({ image, thumb }) });
      if (r.ok) done++;
      else { failed++; const j = await r.json().catch(() => ({})); if (j.error) photoSay(j.error); }
    } catch (err) { if (err.message === 'pin') return; failed++; }
  }
  photoSay(done ? 'Added ' + done + (done === 1 ? ' photo' : ' photos') + '. The TV picks them up within a minute.'
                : 'Could not add ' + (failed === 1 ? 'that photo' : 'those photos'));
  if (failed && done) photoSay('Added ' + done + ', ' + failed + ' could not be added');
  loadPhotos();
};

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
    const r = await fetch('/draw', { method: 'POST', headers: {'content-type':'application/json', 'x-pin': pin},
      body: JSON.stringify({ image }) });
    if (r.status === 401) { savePin(''); pin = ''; status.textContent = ''; showLock('Enter the PIN again'); return; }
    if (r.status === 429) { status.textContent = 'Locked for 15 minutes'; return; }
    status.textContent = r.ok ? 'Sent' : 'Failed';
  } catch (e) { status.textContent = 'No connection'; }
  setTimeout(() => status.textContent = '', 1500);
};
</script></body></html>`;
