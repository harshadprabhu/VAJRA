# Vajra Free

A tiny Cloudflare Worker that gives every Vajra user a free AI (Qwen) with no sign-in.
It holds the provider keys, so the open-source app never contains them.

- First choice: Groq's free tier (`qwen/qwen3-32b`). Backup: OpenRouter's free Qwen (`qwen/qwen3-30b-a3b:free`).
- Limit: 20 requests a minute per phone (a random id per install, not tied to the person).
- Text only. Nothing is stored or logged by the Worker.
- Free hosts have daily limits shared by everyone; heavy users should pick their own AI in the app.

## Set up once (about 10 minutes, all free)

1. Groq key: sign up at console.groq.com → API Keys → Create. (Optional backup: openrouter.ai/keys.)
2. Cloudflare: sign up at dash.cloudflare.com. Copy your Account ID (Workers & Pages page, right side).
   Create a token: My Profile → API Tokens → Create Token → "Edit Cloudflare Workers" template.
3. In GitHub: repo → Settings → Secrets and variables → Actions.
   - Secrets: `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, `GROQ_API_KEY` (and `OPENROUTER_API_KEY` if you made one).
4. Actions tab → "Free proxy" → Run workflow. The log ends with the Worker's address,
   like `https://vajra-free.<your-name>.workers.dev`.
5. Back in Settings → Secrets and variables → Actions → Variables: add `VAJRA_FREE_URL` with that address.
6. Actions → "Build Android app" → Run workflow. The new APK has Vajra Free switched on.
