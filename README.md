# Flexyo

Flexyo is an Android AI assistant app (based on SwiftSlate) with a red/black glass UI, in-app chat, floating bubble, screen tools, image generation, and remote-config/OTA support.

## Download

- **Latest APK (GitHub Release):** https://github.com/amankhwn/Flexyo/releases/latest
- Direct release used: https://github.com/amankhwn/Flexyo/releases/tag/v1.8-flexyo

Install the APK on Android (allow install from unknown source / package installer when prompted).

## Highlights

- **In-app AI Chat** with persistent memory (`?reset`, `/undo`, `/help`)
- **Model picker in chat** (use the model/provider you choose)
- **API key input in chat** (save key per provider) + API Keys settings
- **Screen read** (Accessibility snapshot) and **screen control commands**: `back`, `home`, `recent apps`, `notifications`, `quick settings`, `scroll down/up`, `tap <text>`, `type <text>`
- **Image generation**: `/image <prompt>` or Image mode (uses selected provider/model)
- **Quick actions**: Screen summary, Read screen, Make image, Fix text, Scroll down, Back, Home
- **Floating bubble** overlay for quick access
- **Live video wallpaper** background with sound toggle and playback position persistence
- **Remote config / OTA update flow** (GitHub raw config + APK install flow)
- **Providers**: Gemini, OpenAI, Groq, Custom OpenAI-compatible endpoint

## Chat Commands

- `/help` - show command help
- `/screen` - read/summarize current screen
- `/image <prompt>` or `/img <prompt>` - generate image
- `/undo` - undo last exchange
- `/reset` or `?reset` - clear chat + session memory
- `?hinglish <text>` - convert text to Hinglish
- `screen read karo` / `tap <text>` / `type <text>` / `back` / `home` etc. - screen tools

## Notes

- AI replies are text-only in chat (TTS voice reply disabled in current UI).
- Screen read/control requires **Flexyo Accessibility** to be enabled.
- Some advanced features (full Jarvis live agent, full OpenCode local integration, custom plugin runtime, video generation) are planned/in progress depending on build.

## Build (Debug)

```bash
cd swiftslate-base
export ANDROID_HOME=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk-21
./gradlew :app:assembleDebug
```

APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Tech

- Kotlin + Jetpack Compose
- Android Accessibility Service
- OkHttp / JSON APIs
- MediaPlayer + TextureView wallpaper

## Credits / License

This project is based on [SwiftSlate](https://github.com/Musheer360/SwiftSlate) by Musheer360 and keeps the original MIT license.

See [LICENSE](LICENSE).
