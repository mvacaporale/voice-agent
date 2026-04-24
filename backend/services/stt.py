"""
Google Cloud Speech-to-Text service.
Handles audio transcription using Google Cloud Speech API.
"""

import logging
from typing import Optional

from google.cloud import speech

from backend.config import get_settings
from backend.models import TranscriptionResult

logger = logging.getLogger(__name__)


class STTService:
    """Google Cloud Speech-to-Text service wrapper."""

    def __init__(self):
        """Initialize the STT client."""
        self.settings = get_settings()
        self.client = speech.SpeechClient()
        self.config = speech.RecognitionConfig(
            encoding=speech.RecognitionConfig.AudioEncoding.LINEAR16,
            sample_rate_hertz=self.settings.stt_sample_rate,
            language_code=self.settings.stt_language_code,
            enable_automatic_punctuation=True,
            model="latest_long",
        )

    async def transcribe(self, audio_data: bytes) -> TranscriptionResult:
        """
        Transcribe audio data to text.

        Args:
            audio_data: Raw audio bytes (LINEAR16, 16kHz)

        Returns:
            TranscriptionResult with transcript and confidence
        """
        audio = speech.RecognitionAudio(content=audio_data)

        try:
            response = self.client.recognize(config=self.config, audio=audio)

            if not response.results:
                logger.warning("No transcription results returned")
                return TranscriptionResult(
                    transcript="",
                    confidence=0.0,
                    language_code=self.settings.stt_language_code,
                )

            result = response.results[0]
            alternative = result.alternatives[0]

            logger.info(f"Transcribed: {alternative.transcript[:50]}...")

            return TranscriptionResult(
                transcript=alternative.transcript,
                confidence=alternative.confidence,
                language_code=self.settings.stt_language_code,
            )

        except Exception as e:
            logger.error(f"STT error: {e}")
            raise

    async def transcribe_streaming(self, audio_generator):
        """
        Stream audio for real-time transcription.

        Args:
            audio_generator: Async generator yielding audio chunks

        Yields:
            TranscriptionResult for each recognized phrase
        """
        streaming_config = speech.StreamingRecognitionConfig(
            config=self.config,
            interim_results=True,
        )

        def request_generator():
            yield speech.StreamingRecognizeRequest(streaming_config=streaming_config)
            for chunk in audio_generator:
                yield speech.StreamingRecognizeRequest(audio_content=chunk)

        try:
            responses = self.client.streaming_recognize(requests=request_generator())

            for response in responses:
                for result in response.results:
                    if result.is_final:
                        alternative = result.alternatives[0]
                        yield TranscriptionResult(
                            transcript=alternative.transcript,
                            confidence=alternative.confidence,
                            language_code=self.settings.stt_language_code,
                        )

        except Exception as e:
            logger.error(f"Streaming STT error: {e}")
            raise


_stt_service: Optional[STTService] = None


def get_stt_service() -> STTService:
    """Get or create singleton STT service instance."""
    global _stt_service
    if _stt_service is None:
        _stt_service = STTService()
    return _stt_service
