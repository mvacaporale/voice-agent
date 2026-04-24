"""
FastAPI application for voice-enabled Claude agent.

Endpoints:
- GET /health - Health check
- POST /api/token - Get JWT token
- POST /api/conversation - Voice/text conversation
- WS /ws/conversation - Real-time voice streaming
"""

import asyncio
import base64
import json
import logging
from contextlib import asynccontextmanager
from datetime import timedelta
from typing import Optional

from fastapi import (
    Depends,
    FastAPI,
    File,
    Form,
    HTTPException,
    Query,
    UploadFile,
    WebSocket,
    WebSocketDisconnect,
    status,
)
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

from backend.config import get_settings
from backend.middleware.auth import create_access_token, get_current_user, require_auth
from backend.models import (
    ConversationRequest,
    ConversationResponse,
    HealthResponse,
    TokenRequest,
    TokenResponse,
)
from backend.services.agent import get_agent_service
from backend.services.session import get_session_service
from backend.services.stt import get_stt_service
from backend.services.tts import get_tts_service

# Configure logging
logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s - %(name)s - %(levelname)s - %(message)s",
)
logger = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(app: FastAPI):
    """Application lifespan handler."""
    logger.info("Starting voice agent backend...")
    settings = get_settings()
    logger.info(f"Session store type: {settings.session_store_type}")
    yield
    logger.info("Shutting down voice agent backend...")


app = FastAPI(
    title="Voice Agent API",
    description="Voice-enabled conversational agent using Claude",
    version="0.1.0",
    lifespan=lifespan,
)

# CORS middleware
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],  # Configure appropriately for production
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.get("/health", response_model=HealthResponse)
async def health_check():
    """Health check endpoint."""
    return HealthResponse()


@app.post("/api/token", response_model=TokenResponse)
async def get_token(request: TokenRequest):
    """
    Get JWT access token.
    In production, validate credentials properly.
    """
    settings = get_settings()

    # Simple validation for development
    # In production, implement proper user authentication
    if not request.username or not request.password:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid credentials",
        )

    token = create_access_token(
        subject=request.username,
        expires_delta=timedelta(hours=settings.jwt_expiration_hours),
    )

    return TokenResponse(
        access_token=token,
        expires_in=settings.jwt_expiration_hours * 3600,
    )


@app.post("/api/conversation", response_model=ConversationResponse)
async def conversation(
    audio: Optional[UploadFile] = File(None),
    text: Optional[str] = Form(None),
    session_id: Optional[str] = Query(None),
    user_id: str = Depends(require_auth),
):
    """
    Handle voice or text conversation.

    Accepts either:
    - audio file (multipart/form-data) - will be transcribed
    - text input (form field)

    Returns agent response with optional audio.
    """
    stt_service = get_stt_service()
    tts_service = get_tts_service()
    agent_service = get_agent_service()
    session_service = get_session_service()

    # Get or create session
    session = await session_service.get_or_create(session_id)

    # Get user input
    if audio:
        # Transcribe audio
        audio_data = await audio.read()
        transcription = await stt_service.transcribe(audio_data)
        user_text = transcription.transcript
        logger.info(f"Transcribed: {user_text}")
    elif text:
        user_text = text
    else:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Either audio or text input required",
        )

    if not user_text.strip():
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Empty input",
        )

    # Get agent response
    response_text = await agent_service.chat(session.session_id, user_text)

    # Generate audio response
    tts_result = await tts_service.synthesize(response_text)
    audio_base64 = tts_service.audio_to_base64(tts_result.audio_data)

    return ConversationResponse(
        session_id=session.session_id,
        transcript=user_text,
        response_text=response_text,
        audio_base64=audio_base64,
    )


@app.post("/api/conversation/text", response_model=ConversationResponse)
async def conversation_text(
    request: ConversationRequest,
    user_id: str = Depends(require_auth),
):
    """
    Handle text-only conversation (JSON body).
    Simpler endpoint for testing without audio.
    """
    tts_service = get_tts_service()
    agent_service = get_agent_service()
    session_service = get_session_service()

    # Get or create session
    session = await session_service.get_or_create(request.session_id)

    if not request.text.strip():
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Empty input",
        )

    # Get agent response
    response_text = await agent_service.chat(session.session_id, request.text)

    # Generate audio response (optional - gracefully handle TTS failures)
    audio_base64 = None
    try:
        tts_result = await tts_service.synthesize(response_text)
        audio_base64 = tts_service.audio_to_base64(tts_result.audio_data)
    except Exception as e:
        logger.warning(f"TTS failed, returning text-only response: {e}")

    return ConversationResponse(
        session_id=session.session_id,
        transcript=request.text,
        response_text=response_text,
        audio_base64=audio_base64,
    )


@app.websocket("/ws/conversation")
async def websocket_conversation(
    websocket: WebSocket,
    session_id: Optional[str] = Query(None),
    token: Optional[str] = Query(None),
):
    """
    WebSocket endpoint for real-time voice conversation.

    Protocol:
    1. Client sends: {"type": "audio", "data": "<base64-audio>"} or {"type": "text", "data": "message"}
    2. Server responds: {"type": "transcript", "data": "..."} then {"type": "response", "data": "...", "audio": "<base64>"}
    """
    await websocket.accept()

    # Validate token
    if token:
        try:
            from backend.middleware.auth import verify_token

            verify_token(token)
        except HTTPException:
            await websocket.close(code=4001, reason="Invalid token")
            return
    else:
        # Allow unauthenticated for development
        logger.warning("WebSocket connection without authentication")

    stt_service = get_stt_service()
    tts_service = get_tts_service()
    agent_service = get_agent_service()
    session_service = get_session_service()

    # Get or create session
    session = await session_service.get_or_create(session_id)

    await websocket.send_json({
        "type": "session",
        "session_id": session.session_id,
    })

    try:
        while True:
            # Receive message with timeout (120 seconds idle)
            try:
                data = await asyncio.wait_for(
                    websocket.receive_text(),
                    timeout=120.0
                )
            except asyncio.TimeoutError:
                logger.info(f"WebSocket idle timeout: session {session.session_id[:8]}...")
                await websocket.send_json({
                    "type": "error",
                    "message": "Connection idle timeout. Please reconnect.",
                })
                await websocket.close(code=4008, reason="Idle timeout")
                return

            message = json.loads(data)

            msg_type = message.get("type")
            msg_data = message.get("data", "")

            user_text = ""

            try:
                if msg_type == "audio":
                    # Decode and transcribe audio with timeout
                    audio_bytes = base64.b64decode(msg_data)
                    try:
                        transcription = await asyncio.wait_for(
                            stt_service.transcribe(audio_bytes),
                            timeout=30.0
                        )
                        user_text = transcription.transcript
                    except asyncio.TimeoutError:
                        logger.error("STT transcription timed out")
                        await websocket.send_json({
                            "type": "error",
                            "message": "Speech recognition timed out. Please try again.",
                        })
                        continue

                    # Send transcript
                    await websocket.send_json({
                        "type": "transcript",
                        "data": user_text,
                    })

                elif msg_type == "text":
                    user_text = msg_data

                if not user_text.strip():
                    continue

                # Get agent response with timeout
                try:
                    response_text = await asyncio.wait_for(
                        agent_service.chat(session.session_id, user_text),
                        timeout=45.0  # Agent timeout (includes Claude API + overhead)
                    )
                except asyncio.TimeoutError:
                    logger.error("Agent response timed out")
                    await websocket.send_json({
                        "type": "error",
                        "message": "Response timed out. Please try again.",
                    })
                    continue
                except TimeoutError as e:
                    # Claude API timeout (from agent service)
                    await websocket.send_json({
                        "type": "error",
                        "message": str(e),
                    })
                    continue

                # Generate audio with timeout
                try:
                    tts_result = await asyncio.wait_for(
                        tts_service.synthesize(response_text),
                        timeout=30.0
                    )
                    audio_base64 = tts_service.audio_to_base64(tts_result.audio_data)
                except asyncio.TimeoutError:
                    logger.error("TTS synthesis timed out")
                    # Send response without audio
                    await websocket.send_json({
                        "type": "response",
                        "data": response_text,
                        "audio": None,
                    })
                    continue

                # Send response
                await websocket.send_json({
                    "type": "response",
                    "data": response_text,
                    "audio": audio_base64,
                })

            except Exception as e:
                logger.error(f"Error processing message: {e}")
                await websocket.send_json({
                    "type": "error",
                    "message": f"Processing error: {str(e)}",
                })

    except WebSocketDisconnect:
        logger.info(f"WebSocket disconnected: session {session.session_id[:8]}...")
    except Exception as e:
        logger.error(f"WebSocket error: {e}")
        try:
            await websocket.send_json({
                "type": "error",
                "message": f"Server error: {str(e)}",
            })
        except Exception:
            pass
        await websocket.close(code=4000, reason=str(e))


if __name__ == "__main__":
    import uvicorn

    settings = get_settings()
    uvicorn.run(
        "backend.main:app",
        host=settings.host,
        port=settings.port,
        reload=settings.debug,
    )
