# Flexyo

Flexyo is an Android AI assistant app (based on SwiftSlate) with a red/black glass UI, in-app chat, floating bubble, screen tools, image generation, and remote-config/OTA support.

## Download

- **Latest release page:** https://github.com/lordflexx/Flexyo/releases/latest
- **Direct APK (v1.8.5):** https://github.com/lordflexx/Flexyo/releases/download/v1.8.5-flexyo/Flexyo-v1.8.5-debug.apk

> Use the APK from the release link above (`Flexyo-v1.8.5-debug.apk`). Old `Flexyo.apk` files labelled version `1.0` (versionCode 1) predate the activation system and will never accept activation codes. Install over the existing app (do not uninstall) so chats, memory and API keys are kept.

## Activation Codes (Paid mode)

- `FX-XXXX-XXXX` — **Device-Locked** code, valid only for the buyer Device ID shown in the activation dialog (or chat `Device ID`).
- `FXU-XXXXXXXX-XXXXXXXX` — **Universal** code, valid on any phone.
- Activation input accepts lowercase, spaces/dashes, or even a pasted WhatsApp/Telegram message containing the code.
- Once inside the app, you can also run `/activate <code>` in chat to unlock.
- Admin codes are generated offline in the Admin Panel **Codes** tab. The public web panel asks for the Master Secret (`Flexyo-Admin-Secret.txt`) and verifies it against the app's secret fingerprint before allowing generation. Never share the Master Secret or personal `Flexyo-Admin.html` with buyers.

## Floating Bubble Controls

- Drag bubble anywhere on screen (no edge snap; position saved).
- Long-press bubble for bubble size (`Chhota` / `Normal` / `Bada`) or to close it.
- Drag chat window by its header; `Size` cycles window size; `App` opens full app.
- Input box grows with message text (up to 6 lines) and window stays put when keyboard opens.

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
- `/activate <code>` - unlock Paid mode with activation code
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
