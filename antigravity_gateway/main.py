"""Minimal HTTP bridge between YouCode Android and Google's Antigravity SDK."""
import os
import hmac
from contextlib import asynccontextmanager

from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field
from google.antigravity import Agent, LocalAgentConfig, policy


class ChatRequest(BaseModel):
    prompt: str = Field(min_length=1, max_length=50000)
    model: str = Field(default="gemini-4-hydrogen", min_length=1, max_length=160)
    system_instructions: str = Field(default="You are a helpful assistant.", max_length=12000)


class ChatResponse(BaseModel):
    response: str


app = FastAPI(title="YouCode Antigravity Gateway", version="1.0.0")


def verify_token(authorization: str | None):
    expected = os.getenv("ANTIGRAVITY_GATEWAY_TOKEN", "")
    if not expected:
        raise HTTPException(status_code=503, detail="Gateway token is not configured on the server")
    supplied = (authorization or "").removeprefix("Bearer ").strip()
    if not hmac.compare_digest(supplied, expected):
        raise HTTPException(status_code=401, detail="Invalid gateway token")


@app.get("/health")
async def health():
    return {"status": "ok"}


@app.post("/chat", response_model=ChatResponse)
async def chat(payload: ChatRequest, authorization: str | None = Header(default=None)):
    verify_token(authorization)
    if not os.getenv("GEMINI_API_KEY"):
        raise HTTPException(status_code=503, detail="GEMINI_API_KEY is not configured on the server")
    try:
        config = LocalAgentConfig(
            api_key=os.environ["GEMINI_API_KEY"],
            model=payload.model,
            system_instructions=payload.system_instructions,
            # This mobile chat endpoint is text-only: do not grant workspace or shell tools.
            policies=[policy.deny_all()],
        )
        async with Agent(config) as agent:
            result = await agent.chat(payload.prompt)
            answer = await result.text()
        return ChatResponse(response=answer)
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Antigravity agent error: {type(exc).__name__}: {exc}") from exc
