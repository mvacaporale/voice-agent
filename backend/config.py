"""
Configuration management using Pydantic Settings.
Loads from environment variables and .env file.
"""

from functools import lru_cache
from typing import Literal

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Application settings loaded from environment variables."""

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    # Google Cloud
    google_project_id: str = "voice-agent"
    google_application_credentials: str | None = None

    # Claude (Anthropic)
    anthropic_api_key: str

    # ElevenLabs TTS
    elevenlabs_api_key: str
    elevenlabs_voice_id: str = "21m00Tcm4TlvDq8ikWAM"  # Rachel voice
    elevenlabs_model_id: str = "eleven_multilingual_v2"

    # Session storage
    session_store_type: Literal["memory", "firestore"] = "memory"

    # Authentication
    jwt_secret: str
    jwt_algorithm: str = "HS256"
    jwt_expiration_hours: int = 24

    # Server
    host: str = "0.0.0.0"
    port: int = 8080
    debug: bool = False

    # Audio settings
    stt_sample_rate: int = 16000
    stt_language_code: str = "en-US"


@lru_cache
def get_settings() -> Settings:
    """Get cached settings instance."""
    return Settings()
