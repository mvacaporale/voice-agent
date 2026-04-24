# Voice-Enabled Claude Agent

## Project Overview

Build a voice-enabled conversational agent that I can talk to on the go for general-purpose conversations—learning, advice, brainstorming, etc.

## Architecture

A voice-enabled conversational agent built with Google's Agent Development Kit (ADK) using Claude as the underlying model.

```
User speaks
    → Cloud Speech-to-Text API (transcription)
    → ADK Agent with Claude (conversation)
    → ElevenLabs TTS (speech synthesis)
    → User hears response
```

**Future enhancement:** Add an action executor sub-agent (Claude Agent SDK with skills) for tasks like adding to Todoist, creating Notion notes, etc. For now, focus on conversation only.

## Components to Build

### 1. Speech-to-Text Integration

Use Google Cloud Speech-to-Text API for transcription.

- Accept audio input (LINEAR16, 16kHz sample rate)
- Return transcript text
- Support streaming for lower latency (optional enhancement)

### 2. ADK Conversational Agent

The main conversational agent built with Google ADK using Claude as the model.

**Responsibilities:**
- Manage conversation sessions
- Handle general questions, advice, learning discussions
- Maintain context across turns

**Tools:**
```
web_search(query: str) -> str
    Search the web for current information.
    
    Use this when the user asks about:
    - Current events or news
    - Information that may have changed recently
    - Topics requiring up-to-date data
    
    Args:
        query: The search query
    
    Returns:
        Search results summary
```

### 3. Text-to-Speech Integration

Use ElevenLabs API for natural speech synthesis.

- Accept text input
- Return audio bytes
- Use a conversational voice model

### 4. API Endpoint

Create a simple API (FastAPI or similar) that:

- Accepts audio input via POST
- Manages session IDs for conversation continuity
- Returns audio response

```
POST /conversation
    Headers:
        X-Session-ID: <optional session identifier>
    Body:
        audio: <audio bytes>
    Response:
        audio: <audio bytes>
        transcript: <what the user said>
        response_text: <what Claude said>
```

### 5. Web Client

A simple web page for interacting with the agent via voice.

**Requirements:**
- Login/authentication (basic auth or OAuth is fine for now)
- Push-to-talk or voice activity detection for input
- Audio playback for responses
- Visual indicator of conversation state (listening, thinking, speaking)
- **Must maintain connection while phone screen is locked**

**Screen lock handling:**
- Must work on Android (Chrome)
- Use a WebSocket connection to keep the session alive
- Consider Web Audio API with appropriate wake locks
- Alternatively, use a service worker to maintain background audio
- **If web approach proves unreliable, build a simple Android app instead** (React Native or native Kotlin)

**Basic UI:**
- Large talk button
- Conversation transcript (optional, for reference)
- Session status indicator

## Environment & Configuration

**Required API credentials:**
- Google Cloud (Speech-to-Text, ADK/Vertex AI)
- Anthropic (for Claude model access)
- ElevenLabs (TTS)

**Required configuration:**
- ElevenLabs voice ID

Use environment variables for all credentials. Create a `.env.example` showing required variables.

## Deployment Target

Design for deployment on Google Cloud Run. The container should:

- Be stateless (session state in external store like Firestore or Redis)
- Handle concurrent requests

## Research Required

Before implementing, research the following to ensure you're using the latest APIs:

1. **ADK with Claude** — Research how to configure Google's Agent Development Kit to use Claude as the underlying model (via Vertex AI or direct Anthropic API). ADK defaults to Gemini, so you'll need to understand the model configuration options.

2. **Background audio on Android** — Research how to maintain audio recording/playback when an Android phone screen is locked. Look into Web Audio API, Screen Wake Lock API, and service workers on Android Chrome. If web approach is unreliable, research building a simple Android app (React Native or native Kotlin) that can maintain a foreground service for audio.

## Out of Scope (For Now)

- Action executor (Claude Agent SDK with skills) — will add later
- Multi-model routing (Gemini, ChatGPT) — just use Claude for conversation
- Streaming responses — batch is fine for v1

**Note:** If web client can't reliably maintain audio while Android screen is locked, pivot to building a native Android app.

## Success Criteria

1. I can open the web page on my phone, log in, and have a voice conversation
2. General conversation works ("What should I learn next?")
3. Web search works ("What's the latest news on AI?")
4. Session continuity works (follow-up questions remember context)
5. Conversation continues working when my phone screen locks