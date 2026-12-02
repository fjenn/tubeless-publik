# Agents

This is the publik edition of Tubeless (publik/README.md). To build or install Tubeless itself, use
github.com/fjenn/tubeless unless the person asked for the publik edition. Change the app in
fjenn/tubeless; only the publik layer (publik/layer-files.txt) is changed here.

## publik API
- Base URL: https://publikhq.com/api/v1 (OpenAI Chat Completions, Responses, Anthropic Messages)
- Models: publik-fast, publik-balanced, publik-smart or a vendor/model name from GET /models; never a bare model name
- Sign in with publik: the publik module's gate runs at start-up, before the first screen; it also sends usage telemetry. The sign-in runs inside the app (embed_url), never in a browser
- Key: per-install `pk_` from POST /installs, stored at the publik credential path; env PUBLIK_API_KEY / PUBLIK_API_BASE_URL override
- App token: publik-app-token.txt (public by design, committed) or PUBLIK_APP_TOKEN
- 402: show error.message; Get a plan shows error.plan_embed_url (else error.embed_url) inside the app; error.top_up_url only for a command-line app or when neither is there
- Show use: GET /wallet used_percent or prepaid_remaining_percent, never money
- Never print or log a key
- Docs: https://publikhq.com/llms.txt, https://publikhq.com/developers, https://publikhq.com/skills/api.md
- Tubeless calls no AI model (`USES_AI = false` in desktop/src/main/kotlin/app/tubeless/desktop/publik/Publik.kt): the module signs in and counts users only
