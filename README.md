# Nova — Hands-Free Voice Assistant for Android

Nova is a voice assistant I built in Kotlin, with a sci-fi HUD interface. It listens in the background for a wake word (**"Nova"**, **"computer"** or **"Jarvis"**), understands spoken commands, controls the phone, and chats like a person using a large language model.

<p>
  <img src="docs/screenshot-home.png" width="230" alt="Nova offline">
  <img src="docs/screenshot-listening.png" width="230" alt="Nova listening">
  <img src="docs/screenshot-chat.png" width="230" alt="Nova conversation log">
</p>

> Demo video: *(add your YouTube link here)*

## Features

- **Hands-free, always on:** offline wake-word detection running as a foreground microphone service
- **Animated HUD interface:** an arc-reactor style ring that changes color and speed with Nova's state, and a voice waveform that reacts to your microphone
- **Phone control:** open and close apps, lock the screen, go home/back, scroll and swipe in any app, tap on-screen items, type text
- **Control Center toggles:** Wi-Fi, Bluetooth, mobile data, hotspot, airplane mode, auto-rotate, do not disturb, location, battery saver
- **Calls and messages:** call a contact by name, prepare WhatsApp messages (you confirm before anything is sent)
- **Media:** "Play Anirudh songs" opens YouTube and starts the first result; pause, resume, next, volume
- **Alarms, timers and reminders** through the phone's Clock app
- **Live information:** weather (Open-Meteo) and news headlines for Tamil Nadu, India and world topics (Google News RSS)
- **Human-like conversation:** a Gemini LLM answers questions, remembers the conversation, and turns natural sentences into phone actions
- **Private on-device memory:** "Remember that..." notes stay on the phone
- **English and Tamil modes,** adjustable speech speed and voice
- **Voice switch for the AI:** "Turn off AI" sends nothing to the cloud

## How it works

```mermaid
flowchart LR
    A[Wake word<br>Vosk, offline] --> B[Speech to text<br>Android SpeechRecognizer]
    B --> C{Rule engine}
    C -->|known command| D[Phone actions<br>Intents + Accessibility Service]
    C -->|anything else| E[Gemini LLM]
    E -->|JSON: say + do| D
    D --> F[Text to speech]
    E --> F
```

A hybrid design: a fast **offline rule engine** handles common commands instantly, and only sentences it doesn't understand go to the **LLM**, which answers in JSON (`{"say": ..., "do": [...]}`). The LLM's actions are passed back through the same rule engine, and it is blocked from sending messages, changing memory, or switching the AI off.

## Tech stack

Kotlin · Android SDK (Foreground Service, AccessibilityService, Intents, SpeechRecognizer, TextToSpeech, custom Canvas views) · Vosk (offline speech) · Google Gemini API · OkHttp · Open-Meteo · Google News RSS

## Setup

1. Clone the repository and open it in **Android Studio**.
2. Download the small English model **vosk-model-small-en-us-0.15** from <https://alphacephei.com/vosk/models>, unzip it, and copy its contents (`am`, `conf`, `graph`, `ivector`, ...) into `app/src/main/assets/model-en-us/`.
3. Build and run on a real Android phone (Android 8.0+), or install the APK from the Releases page.
4. Open Nova and use the **Systems** panel: allow microphone and contacts, turn on the Nova accessibility service, allow display over other apps, and set battery to *Unrestricted*.
   If the accessibility switch is greyed out, open **Settings → Apps → Nova → ⋮ → Allow restricted settings**.
5. *(Optional)* Paste a free Gemini API key from <https://aistudio.google.com> into the **AI Link Key** box to enable chat and fluent commands. The key is stored only on your phone.
6. Tap **Initialize**, wait for "Nova is ready", then say "Nova".

## Example commands

| Say | What happens |
|---|---|
| "Open YouTube" / "Close YouTube" / "Close all apps" | Opens and closes apps |
| "Lock the phone" / "Go home" / "Scroll down a lot" | Controls the phone |
| "Turn on mobile data" / "Turn off hotspot" | Toggles Control Center tiles |
| "Play Tamil songs" | Plays the first YouTube result |
| "Call Amma" | Opens the dialer with the contact |
| "Set an alarm for 6:30 AM" / "Set a timer for 10 minutes" | Uses the Clock app |
| "What's the weather?" / "Will it rain tomorrow?" | Live weather |
| "Today's news in Tamil Nadu" / "Yesterday's news in India" | Reads headlines |
| "Remember my sister's birthday is March 12" | Saves a private note |
| "Explain how a rocket works" | Answered by the LLM |
| "Turn off AI" | Sends nothing to the cloud |

## Privacy and safety

- Wake-word listening runs fully **offline**; audio is not recorded or stored by Nova.
- Commands handled by rules never leave the phone. Only sentences the rules don't understand are sent to Gemini, together with recent conversation and the notes you asked Nova to remember.
- No secrets are in this repository. Your Gemini key is stored only in the app on your phone.
- Nova never calls or sends a message by itself: calls open the dialer and messages need a spoken "send it".
- Don't tell the assistant passwords, OTPs or other private information.

## Limitations

- Android does not let any app unlock a secured phone, so Nova can't unlock it.
- Control Center tiles are toggled by tapping them, so they flip the current state and depend on the tile names in your phone's language.
- The Accessibility Service is powerful, so install this app only from a source you trust. Google Play's policy treats assistants and automation tools as non-accessibility apps, which is why Nova is distributed through GitHub.
- The small offline wake-word model can misunderstand some accents; the wake words are configurable in `JarvisService.kt`.
- Tested on a vivo V2315 phone.

## Credits

[Vosk](https://alphacephei.com/vosk/) (Apache-2.0) · [Open-Meteo](https://open-meteo.com/) weather data · Google News headlines · Google Gemini. The interface is inspired by sci-fi HUD designs and uses no third-party artwork.

## License

MIT, see [LICENSE](LICENSE).

## Author

**Manoj** — B.Tech Artificial Intelligence and Data Science, Rajalakshmi Institute of Technology
GitHub: [@manoj240180-stack](https://github.com/manoj240180-stack)