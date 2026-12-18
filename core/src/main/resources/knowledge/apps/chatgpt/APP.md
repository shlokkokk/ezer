---
name: chatgpt
display: ChatGPT
packages: ["com.openai.chatgpt"]
aliases: ["ChatGPT", "chatgpt", "OpenAI"]
open: ChatGPT
description: OpenAI's official chat AI: text Q&A, voice conversations and image understanding
---
## What it is
ChatGPT is OpenAI's official AI assistant app, package `com.openai.chatgpt`. It offers natural-language chat, writing, coding help, image understanding and live voice conversation.

## Layout
The main screen is minimal, with these areas:
- **Top bar**: a two-line menu on the left (opens the chat history sidebar and settings), the model switcher pill in the middle (such as "ChatGPT" or a specific model name), and the new chat icon (a pen) at the top right.
- **Sidebar**: slides in from the left, with a chat history search box and "New chat" at the top, past chat titles grouped by date in the middle, and the account and settings gear at the bottom.
- **Conversation**: the message stream in the middle (user bubbles on the right; ChatGPT replies on the left with copy, retry, read aloud and rating icons).
- **Input bar**: a "+" attach button (camera, photos, upload a file, or search), a headphones icon (Advanced Voice Mode), the "Message" text field, and an up-arrow send button on the right.

## Features
- **Starting a new chat and switching history**:
  - Tap the pen icon at the top right to clear the screen and start a new topic.
  - Open the sidebar and tap a title in the history list to return to an earlier chat and continue it.
- **Asking**:
  - Type the question in the input field and tap the send arrow. While generating, the button becomes a black square (stop), which interrupts the answer.
- **Image understanding**:
  - Tap "+" left of the input and choose "Camera" to take a photo, or "Photos" to pick a saved screenshot, then add a note in the input and send.
- **Voice Mode**:
  - Tap the headphones icon to enter the full-screen animated orb, where you talk with the AI by microphone without typing. The round microphone at the bottom mutes, and the "×" at the bottom right exits back to text chat.

## Known behavior
- **Voice mode covers the screen**: in voice mode the text UI is hidden behind a dark animated background; tap "×" to exit before reading text again.
- **Model limit notices**: heavy use of advanced reasoning models, or a free account, may show a notice that the model's limit was reached and it switched to a standard model.
- **Sign-in checks**: on first open or when sign-in expires, "Continue with Google", "Sign in with Apple" or an email prompt appears; this is the normal sign-in check.
