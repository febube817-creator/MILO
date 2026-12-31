# Milo — a floating AI assistant

A from-scratch Android floating-overlay assistant, built to match what
@dexter.copilot's TikToks showed (the inspiration for this project). This is
a **working skeleton**: it builds and runs, but you'll want to run through
"Suggested build order" below to make it feel as polished as the real thing.

## What's already in here

- **Floating cat overlay** that sits on top of every app, draggable anywhere
  on screen (`OverlayService.kt`, `overlay_cat.xml`). Currently an emoji 🐱
  placeholder — swap in real sprite art/animation when you have it.
- **Voice in** — a listening loop that restarts itself so it's always ready;
  it watches for the word "dexter" in what you say, then treats the rest as
  the command (`OverlayService.kt`). You can also just tap the cat to talk
  instead of relying on the wake word.
- **Voice out** — replies are spoken with Android's built-in TextToSpeech.
- **A reply bubble** above the cat showing what it heard and what it said,
  like Dexter's on-screen captions.
- **AI brain with automatic fallback** (`AiClient.kt`) — tries Groq first
  (fast, generous free tier), and if that fails or rate-limits, silently
  retries on OpenRouter's free models. You'll never see a raw "503" again.
- **Floating browser window** (`FloatingBrowserWindow.kt`, `overlay_browser.xml`) —
  a draggable, resizable, closable mini-browser that lives inside our own
  overlay permission. This is what "Dexter, open tiktok" actually opens:
  tiktok.com's mobile site in a floating window you can move and resize.
  Android does not let a regular app force a *different* installed app
  (the real TikTok app) into a floating window — that's an OS/manufacturer
  feature (Samsung's own "pop-up view", long-press an app in Recents), not
  something any third-party app, Dexter included, is allowed to trigger
  for another app. This floating browser is the reliable version of that
  idea that we can actually ship.
- **Command routing** (`CommandRouter.kt`):
  - "Dexter, open [site/app name]" → floats that site's mobile web version
    in the browser window above (known shortcuts: tiktok, youtube, x/twitter,
    instagram, reddit, gmail, whatsapp web — anything else falls back to a
    floating Google search for it)
  - "Dexter, text [name] [message]" → drafts an SMS to that contact
  - "Dexter, email [name] [subject] [body]" → drafts an email to that contact
  - "Dexter, turn on/off the light" → hook point for smart bulbs
  - anything else → sent to the AI brain for a natural spoken reply
- **Permission walkthrough screen** (`MainActivity.kt`) for the two things
  Android requires you to grant by hand: overlay permission and
  mic/SMS/contacts permission.

## What's deliberately stubbed or left out — and why

- **Smart lights** (`SmartHome.kt`) — every brand (Govee, Hue, Kasa...) has
  its own API and key, so this is a clearly marked stub for you to fill in
  once you pick a bulb brand.
- **OBS / stream control** — OBS doesn't run on Android, so this is skipped
  entirely for the phone build. If you ever want that back, it'd need a PC
  companion app that your phone talks to over the network.
- **True wake-word detection** — right now it restarts short recognition
  passes in a loop rather than listening continuously for free, since
  Android's built-in recognizer isn't built for always-on listening. For
  something snappier and more battery-friendly, swap in an offline engine
  like Picovoice Porcupine later.
- **Screen reading** (seeing what's on your screen, like reading a contact
  card) — this needs an Accessibility Service, which is a bigger chunk of
  code and a scarier permission prompt. Good next milestone once the basics
  feel solid.
- Real cat artwork/animation — placeholder emoji for now.

## Getting the app onto your phone (no computer needed)

Every push to `main` automatically builds this into an installable .apk via
GitHub Actions (`.github/workflows/build-apk.yml`), and publishes it as a
**Release** so it's a direct download — no unzipping required:

1. On your phone, open this repo on github.com and tap the **Releases**
   link on the right side of the repo page (or go to
   `github.com/<you>/milo/releases`).
2. Tap the latest release ("Milo — latest build") and download
   **milo-debug.apk**.
3. Open the downloaded file. Android will likely ask to allow installing
   from this source (your browser or Files app) — allow it once.
4. Tap Install.

A fresh build kicks off automatically a few minutes after any code change
is pushed — check the **Actions** tab on GitHub to watch its progress, and
the **Releases** tab once it's green to grab the new .apk.

## Setup

1. Open this folder in Android Studio (Giraffe or newer).
2. Get free API keys:
   - Groq: console.groq.com/keys
   - OpenRouter: openrouter.ai/keys
3. Paste them into `AiClient.kt` (`GROQ_API_KEY`, `OPENROUTER_API_KEY`).
4. Run on your Samsung. On first launch:
   - Tap "Allow display over other apps" → flips you to Android's settings
     screen → toggle it on for Dexter → back out.
   - Tap "Allow mic, SMS and contacts" → accept the three prompts.
   - Tap "Start Dexter" — the cat should appear floating on screen.
5. Say "Dexter, open YouTube" to test it end to end.

## Suggested build order from here

1. Get it running exactly as-is first — confirm the cat shows, voice in/out
   both work, and open/text/email commands fire.
2. Replace the emoji with real cat art (even a static PNG is a big visual
   upgrade over the emoji).
3. Pick a smart bulb brand and wire up `SmartHome.kt`.
4. Swap the listening loop for Porcupine wake-word detection.
5. Add an Accessibility Service for screen-reading features.
