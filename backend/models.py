"""
Pydantic models for request/response schemas.
"""

from datetime import datetime
from typing import Optional

from pydantic import BaseModel, Field


class ConversationRequest(BaseModel):
    """Request model for text-based conversation."""

    text: str = Field(..., description="User message text")
    session_id: Optional[str] = Field(None, description="Session ID for conversation continuity")


class ConversationResponse(BaseModel):
    """Response model for conversation endpoint."""

    session_id: str = Field(..., description="Session ID for conversation continuity")
    transcript: str = Field(..., description="Transcribed user input (from audio) or echoed text")
    response_text: str = Field(..., description="Agent response text")
    audio_base64: Optional[str] = Field(None, description="Base64-encoded audio response (MP3)")


class TranscriptionResult(BaseModel):
    """Result from speech-to-text service."""

    transcript: str
    confidence: float
    language_code: str


class TTSResult(BaseModel):
    """Result from text-to-speech service."""

    audio_data: bytes
    content_type: str = "audio/mpeg"


class SessionMessage(BaseModel):
    """A single message in a conversation session."""

    role: str  # "user" or "assistant"
    content: str
    timestamp: datetime = Field(default_factory=datetime.utcnow)


class Session(BaseModel):
    """Conversation session with message history."""

    session_id: str
    messages: list[SessionMessage] = Field(default_factory=list)
    created_at: datetime = Field(default_factory=datetime.utcnow)
    updated_at: datetime = Field(default_factory=datetime.utcnow)


class HealthResponse(BaseModel):
    """Health check response."""

    status: str = "healthy"
    version: str = "0.1.0"
    timestamp: datetime = Field(default_factory=datetime.utcnow)


class TokenRequest(BaseModel):
    """Request for JWT token."""

    username: str
    password: str


class TokenResponse(BaseModel):
    """JWT token response."""

    access_token: str
    token_type: str = "bearer"
    expires_in: int
