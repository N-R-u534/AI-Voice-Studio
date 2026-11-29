import os
import io
import zipfile
from typing import Optional

import httpx
from fastapi import FastAPI, UploadFile, File, Form, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import Response
from pydantic import BaseModel, Field

API_BASE = "https://api.elevenlabs.io/v1"
API_KEY = os.getenv("ELEVENLABS_API_KEY", "").strip()

app = FastAPI(title="Nirala Voice Studio API", version="1.0.0")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],  # Restrict to your app domain when you host a web frontend.
    allow_credentials=False,
    allow_methods=["GET", "POST"],
    allow_headers=["*"],
)

class TTSRequest(BaseModel):
    text: str = Field(min_length=1, max_length=30000)
    voice_id: str = Field(min_length=3, max_length=100)
    model_id: str = "eleven_multilingual_v2"
    stability: float = Field(default=0.5, ge=0, le=1)
    similarity_boost: float = Field(default=0.75, ge=0, le=1)
    speed: float = Field(default=1.0, ge=0.7, le=1.2)
    style: float = Field(default=0.0, ge=0, le=1)

def require_key():
    if not API_KEY:
        raise HTTPException(status_code=503, detail="Server is missing ELEVENLABS_API_KEY. Add it in your hosting environment variables.")

async def elevenlabs_post_tts(payload: TTSRequest) -> bytes:
    require_key()
    url = f"{API_BASE}/text-to-speech/{payload.voice_id}"
    params = {"output_format": "mp3_44100_128"}
    body = {
        "text": payload.text,
        "model_id": payload.model_id,
        "voice_settings": {
            "stability": payload.stability,
            "similarity_boost": payload.similarity_boost,
            "speed": payload.speed,
            "style": payload.style,
            "use_speaker_boost": True
        }
    }
    async with httpx.AsyncClient(timeout=180) as client:
        resp = await client.post(url, params=params, headers={"xi-api-key": API_KEY, "Content-Type": "application/json"}, json=body)
    if resp.status_code >= 400:
        detail = resp.text[:1500]
        raise HTTPException(status_code=resp.status_code, detail=f"ElevenLabs error: {detail}")
    return resp.content

@app.get("/health")
async def health():
    return {"status": "ok", "service": "Nirala Voice Studio API", "api_key_configured": bool(API_KEY)}

@app.get("/api/voices")
async def voices():
    require_key()
    async with httpx.AsyncClient(timeout=45) as client:
        resp = await client.get(f"{API_BASE}/voices", headers={"xi-api-key": API_KEY})
    if resp.status_code >= 400:
        raise HTTPException(status_code=resp.status_code, detail=resp.text[:1000])
    data = resp.json()
    return {"voices": data.get("voices", [])}

@app.post("/api/tts")
async def tts(payload: TTSRequest):
    audio = await elevenlabs_post_tts(payload)
    return Response(content=audio, media_type="audio/mpeg", headers={"Content-Disposition": 'attachment; filename="nirala-voice.mp3"'})

@app.post("/api/tts/long")
async def tts_long(payload: TTSRequest):
    # Split on sentence/word boundaries. MP3 frame streams can be concatenated for a single downloadable file.
    text = payload.text.strip()
    chunks = []
    while text:
        if len(text) <= 4500:
            chunks.append(text)
            break
        cut = text.rfind(" ", 0, 4500)
        if cut < 1000:
            cut = 4500
        chunks.append(text[:cut].strip())
        text = text[cut:].strip()
    if not chunks:
        raise HTTPException(status_code=400, detail="No text to generate.")
    output = bytearray()
    for chunk in chunks:
        part = payload.model_copy(update={"text": chunk})
        output.extend(await elevenlabs_post_tts(part))
    return Response(content=bytes(output), media_type="audio/mpeg", headers={"Content-Disposition": 'attachment; filename="nirala-voice-studio.mp3"'})

@app.post("/api/clone")
async def clone_voice(
    name: str = Form(...),
    audio: UploadFile = File(...),
    description: Optional[str] = Form(default="User-authorized voice clone")
):
    require_key()
    raw = await audio.read()
    if len(raw) > 10 * 1024 * 1024:
        raise HTTPException(status_code=413, detail="Audio file must be 10 MB or smaller.")
    if not raw:
        raise HTTPException(status_code=400, detail="Audio file is empty.")
    files = {"files": (audio.filename or "voice-sample", raw, audio.content_type or "audio/mpeg")}
    data = {"name": name, "description": description or ""}
    async with httpx.AsyncClient(timeout=180) as client:
        resp = await client.post(f"{API_BASE}/voices/add", headers={"xi-api-key": API_KEY}, data=data, files=files)
    if resp.status_code >= 400:
        raise HTTPException(status_code=resp.status_code, detail=f"ElevenLabs cloning error: {resp.text[:1200]}")
    return resp.json()
