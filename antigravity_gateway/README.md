# YouCode — Google Antigravity Agent Gateway

The official `google-antigravity` SDK is a Python runtime and is not an Android/Kotlin library. This small HTTPS service runs the SDK and exposes the `/chat` endpoint used by the YouCode Android provider.

## Run

Use Python 3.10–3.13 and a dedicated virtual environment:

```bash
python -m venv .venv
source .venv/bin/activate  # Windows: .venv\\Scripts\\activate
pip install -r requirements.txt
export GEMINI_API_KEY="your Gemini API key"
export ANTIGRAVITY_GATEWAY_TOKEN="a-long-random-secret"
uvicorn main:app --host 0.0.0.0 --port 8080
```

Publish it behind HTTPS before connecting a phone. Do not expose the development server directly to the public internet. Keep both secrets on the server; the Android app stores only the gateway token. The gateway denies all SDK tools for this text-chat endpoint and does not grant shell or workspace access.

## Configure YouCode

In **Провайдеры → Google Antigravity Agent**, set:

- Base URL: `https://your-domain.example` (without `/chat`)
- Model: a model ID supported by your Google Antigravity SDK/Gemini account
- Gateway token: the value of `ANTIGRAVITY_GATEWAY_TOKEN`

The app sends `POST /chat` with `model`, `prompt`, and `system_instructions`; the gateway returns `{"response":"..."}`.
