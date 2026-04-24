"""
ElevenLabs Text-to-Speech service.
Handles audio synthesis using ElevenLabs API.
"""

import base64
import logging
from typing import Optional

import httpx

from backend.config import get_settings
from backend.models import TTSResult

logger = logging.getLogger(__name__)


class TTSService:
    """ElevenLabs Text-to-Speech service wrapper."""

    BASE_URL = "https://api.elevenlabs.io/v1"

    def __init__(self):
        """Initialize the TTS client."""
        self.settings = get_settings()
        self.headers = {
            "xi-api-key": self.settings.elevenlabs_api_key,
            "Content-Type": "application/json",
        }

    async def synthesize(self, text: str) -> TTSResult:
        """
        Convert text to speech.

        Args:
            text: Text to convert to speech

        Returns:
            TTSResult with audio data (MP3)
        """
        url = f"{self.BASE_URL}/text-to-speech/{self.settings.elevenlabs_voice_id}"

        payload = {
            "text": text,
            "model_id": self.settings.elevenlabs_model_id,
            "voice_settings": {
                "stability": 0.5,
                "similarity_boost": 0.75,
                "style": 0.0,
                "use_speaker_boost": True,
            },
        }

        try:
            async with httpx.AsyncClient() as client:
                response = await client.post(
                    url,
                    json=payload,
                    headers=self.headers,
                    timeout=30.0,
                )
                response.raise_for_status()

                logger.info(f"Synthesized {len(text)} chars to {len(response.content)} bytes audio")

                return TTSResult(
                    audio_data=response.content,
                    content_type="audio/mpeg",
                )

        except httpx.HTTPStatusError as e:
            logger.error(f"TTS HTTP error: {e.response.status_code} - {e.response.text}")
            raise
        except Exception as e:
            logger.error(f"TTS error: {e}")
            raise

    async def synthesize_streaming(self, text: str):
        """
        Stream audio synthesis for lower latency.

        Args:
            text: Text to convert to speech

        Yields:
            Audio chunks (MP3)
        """
        url = f"{self.BASE_URL}/text-to-speech/{self.settings.elevenlabs_voice_id}/stream"

        payload = {
            "text": text,
            "model_id": self.settings.elevenlabs_model_id,
            "voice_settings": {
                "stability": 0.5,
                "similarity_boost": 0.75,
                "style": 0.0,
                "use_speaker_boost": True,
            },
        }

        try:
            async with httpx.AsyncClient() as client:
                async with client.stream(
                    "POST",
                    url,
                    json=payload,
                    headers=self.headers,
                    timeout=60.0,
                ) as response:
                    response.raise_for_status()
                    async for chunk in response.aiter_bytes(chunk_size=1024):
                        yield chunk

        except httpx.HTTPStatusError as e:
            logger.error(f"TTS streaming HTTP error: {e.response.status_code}")
            raise
        except Exception as e:
            logger.error(f"TTS streaming error: {e}")
            raise

    def audio_to_base64(self, audio_data: bytes) -> str:
        """
        Convert audio bytes to base64 string.

        Args:
            audio_data: Raw audio bytes

        Returns:
            Base64-encoded string
        """
        return base64.b64encode(audio_data).decode("utf-8")


_tts_service: Optional[TTSService] = None


def get_tts_service() -> TTSService:
    """Get or create singleton TTS service instance."""
    global _tts_service
    if _tts_service is None:
        _tts_service = TTSService()
    return _tts_service
