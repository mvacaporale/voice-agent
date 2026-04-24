/**
 * Voice Agent Web Client
 *
 * Simple web client for testing the voice agent backend.
 * Note: This client works for desktop testing but NOT for mobile
 * with locked screen due to browser restrictions.
 */

const API_BASE = 'https://voice-agent-526741643129.us-central1.run.app';

const WS_BASE = API_BASE.replace('http', 'ws');

// State
let token = null;
let sessionId = null;
let ws = null;
let mediaRecorder = null;
let audioChunks = [];
let isRecording = false;

// DOM Elements
const authContainer = document.getElementById('authContainer');
const authForm = document.getElementById('authForm');
const statusDot = document.getElementById('statusDot');
const statusText = document.getElementById('statusText');
const transcript = document.getElementById('transcript');
const textInput = document.getElementById('textInput');
const sendBtn = document.getElementById('sendBtn');
const voiceBtn = document.getElementById('voiceBtn');
const voiceBtnText = document.getElementById('voiceBtnText');
const statusMessage = document.getElementById('statusMessage');

// Authentication
authForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    const username = document.getElementById('username').value;
    const password = document.getElementById('password').value;

    try {
        const response = await fetch(`${API_BASE}/api/token`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ username, password }),
        });

        if (!response.ok) {
            throw new Error('Authentication failed');
        }

        const data = await response.json();
        token = data.access_token;
        authContainer.classList.add('hidden');
        connectWebSocket();
    } catch (error) {
        alert('Authentication failed: ' + error.message);
    }
});

// WebSocket Connection
function connectWebSocket() {
    setStatus('Connecting...', false);

    const wsUrl = `${WS_BASE}/ws/conversation?token=${token}${sessionId ? `&session_id=${sessionId}` : ''}`;
    ws = new WebSocket(wsUrl);

    ws.onopen = () => {
        setStatus('Connected', true);
        enableControls(true);
    };

    ws.onmessage = async (event) => {
        const message = JSON.parse(event.data);
        handleWebSocketMessage(message);
    };

    ws.onclose = (event) => {
        setStatus('Disconnected', false);
        enableControls(false);

        // Reconnect after delay
        setTimeout(() => {
            if (token) {
                connectWebSocket();
            }
        }, 3000);
    };

    ws.onerror = (error) => {
        console.error('WebSocket error:', error);
        setStatus('Error', false);
    };
}

function handleWebSocketMessage(message) {
    switch (message.type) {
        case 'session':
            sessionId = message.session_id;
            console.log('Session ID:', sessionId);
            break;

        case 'transcript':
            // User's transcribed speech
            addMessage('user', message.data);
            setStatusMessage('Processing...');
            break;

        case 'response':
            // Agent's response
            addMessage('assistant', message.data);
            setStatusMessage('');

            // Play audio response
            if (message.audio) {
                playAudio(message.audio);
            }
            break;
    }
}

// UI Helpers
function setStatus(text, connected) {
    statusText.textContent = text;
    statusDot.classList.toggle('connected', connected);
}

function enableControls(enabled) {
    textInput.disabled = !enabled;
    sendBtn.disabled = !enabled;
    voiceBtn.disabled = !enabled;
}

function setStatusMessage(text) {
    statusMessage.textContent = text;
}

function addMessage(role, content) {
    const div = document.createElement('div');
    div.className = `message ${role}`;
    div.innerHTML = `
        <div class="role">${role === 'user' ? 'You' : 'Assistant'}</div>
        <div class="content">${escapeHtml(content)}</div>
    `;
    transcript.appendChild(div);
    transcript.scrollTop = transcript.scrollHeight;
}

function escapeHtml(text) {
    const div = document.createElement('div');
    div.textContent = text;
    return div.innerHTML;
}

// Audio Playback
function playAudio(base64Audio) {
    const audio = new Audio(`data:audio/mpeg;base64,${base64Audio}`);
    audio.play().catch(e => console.error('Audio playback error:', e));
}

// Text Input
sendBtn.addEventListener('click', sendTextMessage);
textInput.addEventListener('keypress', (e) => {
    if (e.key === 'Enter' && !e.shiftKey) {
        e.preventDefault();
        sendTextMessage();
    }
});

function sendTextMessage() {
    const text = textInput.value.trim();
    if (!text || !ws || ws.readyState !== WebSocket.OPEN) return;

    addMessage('user', text);
    ws.send(JSON.stringify({ type: 'text', data: text }));
    textInput.value = '';
    setStatusMessage('Processing...');
}

// Voice Recording
voiceBtn.addEventListener('mousedown', startRecording);
voiceBtn.addEventListener('mouseup', stopRecording);
voiceBtn.addEventListener('mouseleave', stopRecording);
voiceBtn.addEventListener('touchstart', (e) => {
    e.preventDefault();
    startRecording();
});
voiceBtn.addEventListener('touchend', (e) => {
    e.preventDefault();
    stopRecording();
});

async function startRecording() {
    if (isRecording || !ws || ws.readyState !== WebSocket.OPEN) return;

    try {
        const stream = await navigator.mediaDevices.getUserMedia({
            audio: {
                channelCount: 1,
                sampleRate: 16000,
            }
        });

        // Use MediaRecorder for simpler handling
        // Note: This records in webm/opus format, which needs conversion
        // For production, consider using AudioWorklet for raw PCM
        mediaRecorder = new MediaRecorder(stream, {
            mimeType: 'audio/webm;codecs=opus'
        });

        audioChunks = [];

        mediaRecorder.ondataavailable = (e) => {
            if (e.data.size > 0) {
                audioChunks.push(e.data);
            }
        };

        mediaRecorder.onstop = async () => {
            const audioBlob = new Blob(audioChunks, { type: 'audio/webm' });

            // Convert to base64 and send
            const reader = new FileReader();
            reader.onloadend = () => {
                const base64 = reader.result.split(',')[1];
                ws.send(JSON.stringify({ type: 'audio', data: base64 }));
            };
            reader.readAsDataURL(audioBlob);

            // Stop all tracks
            stream.getTracks().forEach(track => track.stop());
        };

        mediaRecorder.start();
        isRecording = true;
        voiceBtn.classList.add('recording');
        voiceBtnText.textContent = 'Listening...';

    } catch (error) {
        console.error('Recording error:', error);
        setStatusMessage('Microphone access denied');
    }
}

function stopRecording() {
    if (!isRecording || !mediaRecorder) return;

    mediaRecorder.stop();
    isRecording = false;
    voiceBtn.classList.remove('recording');
    voiceBtnText.textContent = 'Hold to Talk';
    setStatusMessage('Transcribing...');
}

// Alternative: PCM Recording using AudioWorklet
// This would be needed for LINEAR16 format that matches backend STT
// For now, the backend should handle WebM/Opus conversion or use a different approach

/**
 * For production mobile use with screen-locked recording,
 * see the native Android app in the /android directory.
 * Web browsers cannot maintain microphone access when the screen is locked.
 */
