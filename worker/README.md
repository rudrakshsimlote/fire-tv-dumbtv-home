Cloudflare Worker backing two of the launcher's native screens: the shared drawing
board and the free-model assistant. Deployed with the raw Cloudflare REST API in this
project (wrangler had a local connection quirk on the dev machine), but works the
same with `wrangler deploy` for anyone else using this.

Setup:
  1. A free Cloudflare account, with Workers AI enabled (also free).
  2. Create a KV namespace and put its id into metadata.json's kv_namespace binding
     in place of the one here (that id is this project's own, not a secret, but not
     yours either).
  3. Deploy index.js with the AI and DRAWING bindings from metadata.json.
  4. Enable the workers.dev route for the deployed script (Dashboard -> your worker
     -> Settings -> Domains & Routes) -- this specific toggle only works from the
     dashboard, not the API, as far as I could find.
  5. Point DrawingBoardActivity.java and AssistantActivity.java's BASE constant at
     your own worker's URL.
  6. Set two secrets on the worker (Dashboard -> Settings -> Variables and Secrets,
     or the API): FAMILY_PIN, the 4-digit PIN the phone page asks for, and TV_KEY,
     any long random string. Put the same TV_KEY on the TV as a line in home.conf:
     worker.key=<the same string>. Without both secrets every endpoint except /phone
     answers 401 -- it fails closed. metadata.json keeps secrets across deploys
     (keep_bindings), so redeploying the code doesn't wipe them.

Access: the phone page asks for the PIN once and remembers it on that phone. Eight
wrong PINs from one address lock it out for 15 minutes, since a 4-digit PIN only
has 10,000 values.

The model in /ask (@cf/meta/llama-3.1-8b-instruct) is Cloudflare's own hosted Llama,
free up to 10,000 "neurons" a day -- comfortably enough for personal use. Workers AI
retires model names over time; if /ask starts failing, that's the first thing to
check.
