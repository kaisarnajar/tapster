# MVP: tasks done end to end on a real phone

Phone: Samsung Galaxy A56 (SM-A566E), Android 17, 8 GB RAM.
Model: Gemma 4 E2B running on the phone (LiteRT-LM, GPU, JSON-constrained output). Cost: $0.

Each run starts on the home screen. It was started over adb with `evals/run_evals.py`, and the result was checked over adb, not by trusting the agent's "done".

| Task | Result | Steps | Time | Confirmations |
|---|---|---|---|---|
| Open the Clock app | pass | 2 | 19 s | none |
| Turn on Do Not Disturb | pass | 4 | 41 s | 2 (setting changes, approved) |
| Turn on the flashlight | pass | 3 | 36 s | 1 (setting change, approved) |
| Search YouTube for lofi music | pass | 5 | 45 s | none |

## What the agent did

**Open the Clock app**
1. `open Clock` (launches it directly)
2. `done`: "Opened the Clock app as requested."

**Turn on Do Not Disturb**
1. `tap "Settings"`
2. `tap` the Do Not Disturb switch. The bubble asked *change a setting?* and the change was approved.
3. `tap "Turn on"`. Approved again.
4. `done`. `settings get global zen_mode` returned `1`.

**Turn on the flashlight**
1. `open quick settings`
2. `tap "Torch"`. Asked and approved.
3. `done`. The camera service logged *Torch for camera id 0 turned on*.

**Search YouTube for lofi music**
1. `open YouTube`
2. `tap "Search"`
3. `tap` the search box, which held the suggestion "lofi music"
4. `tap "lofi music"`
5. `done`: results showing.

## Problems found on the device, and their fixes

- **Screen read too early.** Right after a tap, the next screen can read as empty. The agent now waits for the app to react, and looks again when nothing is readable.
- **Search rows that aren't text fields.** In Settings, "Search" is a row that opens a field when tapped. Typing into it now taps it first, then types into the field it opens.
- **Unnamed switches.** Samsung's switches have no label, only a view id. A switch now takes the title of the row it sits in, so it reads as `switch "Do not disturb" (off)`.
- **Long, cut-off replies.** Gemma wrote paragraph-long thoughts, which made it slow and sometimes cut off the JSON. Thoughts are now capped at one sentence by the schema, and a reply cut off mid-object is rescued if its action came through. One Clock run went from 290 s to 19 s.
- **Permission prompts.** Android hides its permission dialogs from accessibility services. The agent now recognises one and hands the phone back to you.
- **Repeating itself.** The same failing action could repeat 10 times, because a playing video kept changing the screen. Repeats are now counted by the action alone: a hint after 3, Back after 4, give up after 5.
- **Quick settings.** A new `quick_settings` action reaches flashlight, Wi-Fi, Bluetooth and Do Not Disturb in one step. The prompt also lists names that differ between phones: the flashlight is "Torch" on Samsung.
- **Opening the app it's already in.** That reset the app's screen; it's now skipped, and the model is told the app is already open.

Every run, with each screen, prompt and reply, can be replayed in the app under **History**.
