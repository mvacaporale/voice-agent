"""
Agent service using Google ADK with Claude via LiteLLM.
Handles conversational AI interactions.
"""

import asyncio
import logging
from typing import Optional

from google.adk.agents import Agent
from google.adk.models.lite_llm import LiteLlm
from google.adk.runners import Runner
from google.adk.sessions import InMemorySessionService

from backend.config import get_settings
from backend.services.session import SessionService, get_session_service

logger = logging.getLogger(__name__)

# Agent system instruction
AGENT_INSTRUCTION = """You are a helpful, friendly voice assistant. Your responses will be converted to speech, so:

1. Keep responses concise and conversational (1-3 sentences when possible)
2. Avoid using markdown, bullet points, or special formatting
3. Don't use abbreviations or acronyms without spelling them out
4. Use natural spoken language, not written text conventions
5. If asked something you don't know, say so briefly
6. Be warm and personable while remaining helpful

You can help with:
- Answering questions on any topic
- Providing information and explanations
- Having casual conversations
- Offering suggestions and recommendations
- Creative tasks like brainstorming

Remember: Your output is for listening, not reading."""


class AgentService:
    """Agent service wrapping Google ADK with Claude."""

    def __init__(self):
        """Initialize the agent."""
        self.settings = get_settings()
        self.session_service = get_session_service()

        # Initialize ADK session service for agent state
        self.adk_session_service = InMemorySessionService()

        # Create the agent with Claude via LiteLLM
        self.agent = Agent(
            name="voice_assistant",
            model=LiteLlm(model="anthropic/claude-sonnet-4-20250514"),
            instruction=AGENT_INSTRUCTION,
        )

        # Create runner
        self.runner = Runner(
            agent=self.agent,
            app_name="voice_agent",
            session_service=self.adk_session_service,
        )

    async def chat(self, session_id: str, user_message: str) -> str:
        """
        Send a message to the agent and get a response.

        Args:
            session_id: Conversation session ID
            user_message: User's message text

        Returns:
            Agent's response text
        """
        try:
            # Get or create ADK session
            adk_session = await self.adk_session_service.get_session(
                app_name="voice_agent",
                user_id="user",
                session_id=session_id,
            )

            if adk_session is None:
                adk_session = await self.adk_session_service.create_session(
                    app_name="voice_agent",
                    user_id="user",
                    session_id=session_id,
                )

            # Run the agent
            response_text = ""
            async for event in self.runner.run_async(
                user_id="user",
                session_id=session_id,
                new_message=user_message,
            ):
                if hasattr(event, "content") and event.content:
                    if hasattr(event.content, "parts"):
                        for part in event.content.parts:
                            if hasattr(part, "text") and part.text:
                                response_text += part.text

            # Store in our session service for persistence
            await self.session_service.add_message(session_id, "user", user_message)
            await self.session_service.add_message(session_id, "assistant", response_text)

            logger.info(f"Agent response ({len(response_text)} chars): {response_text[:100]}...")
            return response_text

        except Exception as e:
            logger.error(f"Agent error: {e}")
            raise


class SimpleAgentService:
    """
    Simplified agent service using Anthropic SDK directly.
    Fallback if ADK has compatibility issues.
    """

    def __init__(self):
        """Initialize the agent."""
        import anthropic

        self.settings = get_settings()
        self.client = anthropic.Anthropic(api_key=self.settings.anthropic_api_key)
        self.session_service = get_session_service()

    async def chat(self, session_id: str, user_message: str) -> str:
        """
        Send a message to Claude and get a response.

        Args:
            session_id: Conversation session ID
            user_message: User's message text

        Returns:
            Claude's response text
        """
        try:
            # Get conversation history
            messages = await self.session_service.get_messages(session_id)

            # Build messages for Claude
            claude_messages = []
            for msg in messages:
                claude_messages.append({
                    "role": msg.role,
                    "content": msg.content,
                })

            # Add current user message
            claude_messages.append({
                "role": "user",
                "content": user_message,
            })

            # Call Claude with timeout (30 seconds)
            try:
                response = await asyncio.wait_for(
                    asyncio.to_thread(
                        self.client.messages.create,
                        model="claude-sonnet-4-20250514",
                        max_tokens=1024,
                        system=AGENT_INSTRUCTION,
                        messages=claude_messages,
                    ),
                    timeout=30.0
                )
            except asyncio.TimeoutError:
                logger.error("Claude API call timed out after 30 seconds")
                raise TimeoutError("The AI is taking too long to respond. Please try again.")
            except Exception as e:
                logger.error(f"Claude API error: {e}")
                raise

            response_text = response.content[0].text

            # Store messages
            await self.session_service.add_message(session_id, "user", user_message)
            await self.session_service.add_message(session_id, "assistant", response_text)

            logger.info(f"Claude response ({len(response_text)} chars): {response_text[:100]}...")
            return response_text

        except Exception as e:
            logger.error(f"Claude error: {e}")
            raise


_agent_service: Optional[AgentService | SimpleAgentService] = None


def get_agent_service() -> AgentService | SimpleAgentService:
    """Get or create singleton agent service instance."""
    global _agent_service
    if _agent_service is None:
        # Use SimpleAgentService (direct Anthropic SDK) - more reliable
        _agent_service = SimpleAgentService()
        logger.info("Using simple agent service (Anthropic SDK)")
    return _agent_service
