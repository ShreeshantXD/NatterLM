# Changelog

## Unreleased

### Added
- Models that run on the phone itself, without a laptop, and without internet after the download. Four models to start with, and a download manager with pause, resume and a check of the finished file. New, and not tested on many phones yet
- GGUF models run on the phone too, with llama.cpp. Needs Android 9 or newer
- Find models: search Hugging Face, paste a link, or add a file from the phone. Every file shows its size, licence and whether it should run well here. Downloads survive a restart
- Free online models: sign in with OpenRouter and use only its free models, without typing a key. Groq and Z.ai are ready to pick when adding an API provider
- Before the first message to an online service, the app says who receives your messages and asks once
- Report reply, in both chats. It opens a prepared GitHub issue, and nothing is sent until you submit it there
- Projects in Chat: chats that share instructions and, if you like, a folder the model can read. It asks before it changes a file there
- Reply styles, Lite mode, and a Usage page with an estimate of what your chats used
- The Ollama setup script for Windows can open the firewall for only your phone, and the app shows the phone's address
- NatterCode, a coding agent that runs on the phone (beta)
- Optional web search and page reading, off by default
- PDF, Word, PowerPoint and Excel attachments
- Models can make, read and edit PDF, Word, PowerPoint, Excel, Markdown, HTML, CSV and text files. Files get a designed layout and real charts, follow-up changes go into the same file, and attached Word and PowerPoint files keep their design
- Models can save, update and forget facts about you by themselves, never in incognito. You can edit what is saved
- Clean up chats: the model suggests chats that look useless, and only the ones you confirm are deleted
- NatterCode commands: type `/` for undo and redo, timeline, fork, compact, diff, side questions, running a command yourself, and more
- A Tools panel in the NatterCode menu shows the most useful commands under plain names
- NatterCode plugins, MCP servers and skills, a storage page that shows and frees space, and a context meter
- Questions from the coding agent appear as a card you can tap to answer
- Plugins in Chat, each with its own switch: alarms and timers, calendar, contacts, email, scheduled tasks and GitHub
- Alarms can be set, changed and turned off in the phone's own Clock app. Android does not let apps see alarms made elsewhere
- The model can see, add, change and delete events in the phone's calendars, including Google Calendar, and asks before every change
- Email: search, read and send from your own account with an app password. Sending always asks first
- Scheduled tasks: the model does something at a set time and tells you the result. Make one in the settings or by asking in a chat
- PDF, Word, PowerPoint, Excel, web page and text files open inside the app, and a Files screen lists everything your chats made
- After a reply has read something private, such as an email, and something from outside, the app asks before anything goes to the web
- Font picker, and a new logo and opening animation
- A setup screen when there is no model yet, in both chats
- An About page with the limits of AI, all open-source licences and how to get the source code, and a short reminder below replies

### Changed
- Most icons are now from the Mono icon theme
- Files deleted on the phone in NatterCode are now deleted in Documents too, unless they were changed there since
- Phone models under 1 GB chat without tools, because tools made them refuse simple questions
- Errors are one plain sentence with a short code, in both chats. The server's own words are shown only when "Summarized errors" is off
- NatterCode uses only your own models: Ollama or your API key. OpenCode's free models are gone, because OpenCode does not allow apps to offer them. Old sessions stay readable and continue with the model you choose
- The app connects and picks your last model by itself, and looks for new models on its own
- NatterCode starts answering much sooner with local thinking models: sessions are named by the app instead of the model
- Every step has an icon and a plain name, and a dot-matrix animation shows when the model is thinking or NatterCode is starting
- Messages fade out behind the message box, sending closes the keyboard, and the jump-to-latest button is smaller and sits in the corner
- NatterCode glides from its start screen into your session, without flashing an empty one
- Saving a NatterCode project to Documents and switching projects is many times faster
- The two sides of the app are now called Chat and Code
- Tools work better with small models: shorter prompts, forgiving inputs, clearer errors, and reasoning kept between steps, following [oppi](https://github.com/huggingface/oppi)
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
