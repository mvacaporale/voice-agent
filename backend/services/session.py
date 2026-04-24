"""
Session management service.
Supports in-memory and Firestore backends for conversation history.
"""

import logging
import uuid
from abc import ABC, abstractmethod
from datetime import datetime
from typing import Optional

from backend.config import get_settings
from backend.models import Session, SessionMessage

logger = logging.getLogger(__name__)


class SessionStore(ABC):
    """Abstract base class for session storage."""

    @abstractmethod
    async def get(self, session_id: str) -> Optional[Session]:
        """Get session by ID."""
        pass

    @abstractmethod
    async def save(self, session: Session) -> None:
        """Save session."""
        pass

    @abstractmethod
    async def delete(self, session_id: str) -> None:
        """Delete session."""
        pass


class MemorySessionStore(SessionStore):
    """In-memory session storage for development."""

    def __init__(self):
        self._sessions: dict[str, Session] = {}

    async def get(self, session_id: str) -> Optional[Session]:
        return self._sessions.get(session_id)

    async def save(self, session: Session) -> None:
        session.updated_at = datetime.utcnow()
        self._sessions[session.session_id] = session

    async def delete(self, session_id: str) -> None:
        self._sessions.pop(session_id, None)


class FirestoreSessionStore(SessionStore):
    """Firestore session storage for production."""

    def __init__(self):
        from google.cloud import firestore

        self.db = firestore.AsyncClient()
        self.collection = self.db.collection("voice_agent_sessions")

    async def get(self, session_id: str) -> Optional[Session]:
        doc = await self.collection.document(session_id).get()
        if not doc.exists:
            return None

        data = doc.to_dict()
        messages = [
            SessionMessage(
                role=msg["role"],
                content=msg["content"],
                timestamp=msg["timestamp"],
            )
            for msg in data.get("messages", [])
        ]

        return Session(
            session_id=session_id,
            messages=messages,
            created_at=data.get("created_at", datetime.utcnow()),
            updated_at=data.get("updated_at", datetime.utcnow()),
        )

    async def save(self, session: Session) -> None:
        session.updated_at = datetime.utcnow()
        data = {
            "messages": [
                {
                    "role": msg.role,
                    "content": msg.content,
                    "timestamp": msg.timestamp,
                }
                for msg in session.messages
            ],
            "created_at": session.created_at,
            "updated_at": session.updated_at,
        }
        await self.collection.document(session.session_id).set(data)

    async def delete(self, session_id: str) -> None:
        await self.collection.document(session_id).delete()


class SessionService:
    """Session management service."""

    def __init__(self, store: SessionStore):
        self.store = store

    def create_session_id(self) -> str:
        """Generate a new unique session ID."""
        return str(uuid.uuid4())

    async def get_or_create(self, session_id: Optional[str] = None) -> Session:
        """
        Get existing session or create a new one.

        Args:
            session_id: Optional existing session ID

        Returns:
            Session object
        """
        if session_id:
            session = await self.store.get(session_id)
            if session:
                return session

        new_session = Session(session_id=session_id or self.create_session_id())
        await self.store.save(new_session)
        logger.info(f"Created new session: {new_session.session_id[:8]}...")
        return new_session

    async def add_message(
        self, session_id: str, role: str, content: str
    ) -> Session:
        """
        Add a message to a session.

        Args:
            session_id: Session ID
            role: Message role ("user" or "assistant")
            content: Message content

        Returns:
            Updated session
        """
        session = await self.store.get(session_id)
        if not session:
            session = Session(session_id=session_id)

        session.messages.append(SessionMessage(role=role, content=content))
        await self.store.save(session)
        return session

    async def get_messages(self, session_id: str) -> list[SessionMessage]:
        """Get all messages for a session."""
        session = await self.store.get(session_id)
        return session.messages if session else []

    async def clear_session(self, session_id: str) -> None:
        """Clear all messages from a session."""
        await self.store.delete(session_id)


_session_service: Optional[SessionService] = None


def get_session_service() -> SessionService:
    """Get or create singleton session service instance."""
    global _session_service
    if _session_service is None:
        settings = get_settings()
        if settings.session_store_type == "firestore":
            store = FirestoreSessionStore()
        else:
            store = MemorySessionStore()
        _session_service = SessionService(store)
    return _session_service
