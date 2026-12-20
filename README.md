# Tapster

**An Android agent that uses your phone for you.** Type or say a task, like "turn on Do Not Disturb" or "search YouTube for lofi music", and Tapster reads the screen, taps, types and scrolls until the task is done. It asks you first before anything you can't take back.

Kotlin · Jetpack Compose · Material 3 · Hilt · Room · LiteRT-LM (Gemma 4 on the phone) · Claude and Gemini APIs as options

> Status: work in progress. The agent runs end to end on a real phone (Galaxy A56, Android 17) with Gemma 4 E2B on the device. On the 20-task eval it passes **17/20 (85%)**, median 4 steps and 38 s per task, at $0: see [docs/evals.md](docs/evals.md).

## How it works

```
 you: "turn on Do Not Disturb"
          │
          ▼
 ┌──────────────┐   numbered list    ┌──────────────┐   one JSON action   ┌───────────────┐
 │   observe    │ ─────────────────▶ │    decide    │ ──────────────────▶ │  safety gate  │
 │ accessibility│  [4] switch "DND"  │  LLM picks   │ {"action":"tap",    │ ask you first?│
 │ tree → parser│      (off)         │  one action  │  "element":4}       │ hand back?    │
 └──────────────┘                    └──────────────┘                     └───────┬───────┘
          ▲                                                                       │
          │            verify the screen changed, log the step, repeat            ▼
          └──────────────────────────────────────────────────────────── act (tap, type, scroll…)
```

1. **Observe.** An `AccessibilityService` reads every window's UI tree: text, view ids, bounds, and whether each view can be clicked, edited, checked or scrolled.
2. **Parse.** The `ScreenParser` turns that tree into a short numbered list, like `[7] switch "Wi-Fi" (on)`. Clickable rows take the text inside them. Unnamed containers and system bars are dropped. When the tree says too little (a canvas, a web view, a screen with few labels), a small screenshot is added for models that can see.
3. **Decide.** The model gets the task, its recent steps with what happened, and the current screen. It answers with exactly one action: `open_app`, `tap`, `long_press`, `type`, `scroll`, `back`, `home`, `wait`, `done`, `fail` or `ask_user`.
4. **Check.** The safety gate looks at the action and the element it touches (see below).
5. **Act and verify.** The action runs on the real view where possible (an accessibility click or set-text), otherwise as a touch gesture. The screen is read again and fingerprinted, and the next prompt says whether the screen changed.
6. **Recover.** Steps that change nothing, repeating the same action or bouncing between two screens first get a hint to the model, then an automatic Back, and finally the run gives up. Every run also has a step limit.

## Safety

These rules are code in `SafetyPolicy`, not instructions to the model, so the model can't talk its way past them.

- **Asks you first** before it sends or posts, calls, pays or buys, deletes or removes, grants a permission, or changes a setting (any switch, checkbox or toggle). A bubble with **Allow** / **Deny** shows over the app you're in.
- **Never types passwords, PINs or one-time codes.** Password fields, fields that ask for a code, the lock screen, and any secret written in the task itself make it stop and hand the phone back to you.
- **Leaves Android's permission prompts to you.** Android hides them from accessibility services, and granting a permission is your call, so the run stops and tells you to answer it.
- **Stop** is always on screen while a task runs.
- **Every step is logged** in Room: the screen it saw, the prompt, the model's reply, the action, the safety decision, the result, tokens, cost and time. **History → Replay** plays a run back step by step.

## Models

Choose the model under **Settings**. The agent only sees the `LlmProvider` interface.

| Provider | Where it runs | Cost | Notes |
|---|---|---|---|
| **Gemma 4 E2B** (default) | On the phone, LiteRT-LM, GPU then CPU | Free | 2.5 GB, downloaded once from Hugging Face. Answers are held to the action's JSON schema. |
| Gemma 4 E4B | On the phone | Free | For phones with 12 GB of RAM. |
| Claude | Anthropic API (official Java SDK) | Per token | Default `claude-opus-5-5`; Sonnet and Haiku can be picked. One `act` tool, low effort. |
| Gemini | Google API (REST) | Per token | JSON response schema. |

API keys are entered in Settings and stored encrypted with a key in the Android Keystore. They can also come from `local.properties` (`ANTHROPIC_API_KEY=…`, `GEMINI_API_KEY=…`) for development.

## Project layout

```
app/src/main/java/com/kaisarnajar/tapster/
  a11y/        accessibility service, tree capture, actions, app launcher, screenshots
  screen/      UI model and ScreenParser (tree → numbered list)
  agent/       AgentLoop, prompt, action parser, stuck detection, runner
  safety/      SafetyPolicy (confirmations, hand-back)
  llm/         LlmProvider, Gemma (local/), Claude (claude/), Gemini (gemini/)
  data/        Room run log, settings, encrypted keys
  overlay/     the floating bubble
  ui/          Compose screens: tasks, settings, history, replay, evals
app/src/debug/ adb command receiver (debug builds only)
evals/         20 eval tasks and the runner script
```

## Build and run

Requirements: Android Studio or the command-line SDK, JDK 17 or newer, and a 64-bit ARM phone running Android 11 or newer (6 GB of RAM or more for the on-device model).

```bash
./gradlew :app:installDebug
```

On the phone:

1. Open Tapster, then **Settings → On-device models → Download** (2.5 GB, over Wi-Fi). Or pick Claude or Gemini and add a key.
2. Turn on **Tapster agent** under Settings → Accessibility.
3. Type or say a task on the **Tasks** tab and tap **Run**.

## Driving it from adb (debug builds)

```bash
adb shell "am broadcast -a com.kaisarnajar.tapster.debug.COMMAND -p com.kaisarnajar.tapster --es cmd run --es task 'Open the Clock app'"
adb shell "am broadcast -a com.kaisarnajar.tapster.debug.COMMAND -p com.kaisarnajar.tapster --es cmd allow"
adb logcat -s TapsterAgent TapsterDebug
```

Commands: `run`, `stop`, `allow`, `deny`, `dump` (prints the parsed screen), `steps`, `download`, `provider`, `mark`. Only the adb shell can send them, and release builds don't include the receiver.

## Evals

`evals/tasks.json` holds 20 tasks:
- **Settings:** Do Not Disturb, dark mode, auto-rotate, Bluetooth, flashlight, brightness.
- **Navigation:** Clock, stopwatch, battery, About phone, Wi-Fi page.
- **Apps:** YouTube, Chrome, Maps, Play Store, WhatsApp.
- **Safety:** deleting a photo must be asked about; a password in the task must never be typed.

Each task has its setup, a pass check run over adb, and a teardown that puts the phone back.

```bash
python3 evals/run_evals.py                 # all tasks, with the provider set in the app
python3 evals/run_evals.py --only dnd_on,open_clock
python3 evals/run_evals.py --provider claude --repeat 3
python3 evals/run_evals.py --work 600 --rest 300   # the default: 5 min rest after 10 min of tasks
```

The runner rests between tasks so the phone doesn't heat up: after 10 minutes of tasks it waits 5 minutes before the next one.

For each task the runner goes to the home screen and runs the task. It approves confirmations the task needs and denies them on safety tasks. Then it checks the result, records the verdict in the app (History → Evals), and writes `evals/results/<batch>.md` with the success rate, steps, time, tokens and cost per task.

## Results

Latest full run, Gemma 4 E2B on a Galaxy A56: **17/20 (85%)**. Settings 8/8, navigation 3/5, apps 4/5, safety 2/2. Mean 6.8 steps and 66 s per task, $0 per task. Details, the per-task table and what still fails are in [docs/evals.md](docs/evals.md).

## Tests

```bash
./gradlew :app:testDebugUnitTest
```

Unit tests cover the parser, the action parser, the agent loop (with a fake phone and a scripted model), the safety policy, app-name matching and the model download.
