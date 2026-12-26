# Changelog

## Unreleased

### Added
- NatterCode, a coding agent that runs on the phone (beta)
- Optional web search and page reading, off by default
- PDF and Word (`.docx`) attachments, and creating Markdown, text, HTML and PDF files from a chat
- Timers, alarms and other phone actions, each with a confirmation
- Font picker, and a new logo and opening animation

### Changed
- Replies fade in word by word at a steady pace, and the chat glides along, in both chats
- Runs at the phone's highest refresh rate, and streams replies with less work
- An optimised release build
- Redesigned side menu, panels, new-chat screens and pop-ups, shared by Natter and NatterCode
- In chat, a reply's thinking and steps fold into one line above it, and the source chips are gone

### Fixed
- Crash when opening very large chats
- Replies lost when they finished in the background
- Crashes on Android 12 and older
- Possible file loss when syncing NatterCode projects
- Opening a chat could change its saved model

## 0.1.0-alpha.1

First Android preview: chat with Ollama over Wi-Fi or with an OpenAI-compatible service, with chats stored on the phone.
