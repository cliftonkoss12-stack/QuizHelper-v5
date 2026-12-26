# Quiz Helper v5

Android app: take photos of pages of quiz questions, get all answers from Gemini (and optionally other providers), and hear them through your headphones. Use only in practice or events where AI and phone use are allowed.

Build: push to GitHub, open the Actions tab, run "Build APK", download the `quiz-helper-apk` artifact and install `app-debug.apk`. If an older build is already installed and the new one will not install, uninstall the old one first.

## Controls (during a round)
Volume Up: tap = capture a page (repeat for more pages), hold 1.2 s = clear the batch.
Volume Down: tap = send all pages; once answered, tap = repeat the current answer; double tap = previous answer; hold 0.8 s = next answer.
On-screen buttons stay available, including "Retry saved photo" (re-sends the whole batch).

## Feedback
Quiet beeps go only to the connected headphones (captured, ready, failed). Vibration is optional and off by default.

## Photos and size
One page, or a batch up to about 8 MB, is sent as the original JPEG. A bigger batch is shrunk in steps (2400, 1800, 1400 px) until it fits under about 11 MB, because Gemini accepts about 20 MB per request. Untick "Shrink large batches to fit" to always send originals.

## Waiting time
"Wait per attempt" (default 30 s, 10 to 90) is how long each try may take; big batches get extra time. A timeout or a wrong model name moves to the backup model straight away; temporary errors (429, 5xx) get two tries per model.

## Providers
Gemini has an editable main model and backup (gemini-2.5-flash, gemini-2.5-flash-lite) and a small thinking budget. Enabled providers run in parallel; if another answers first, the app waits up to 2.5 s for Gemini and prefers it. The status line shows who answered. Errors include the provider's reason.

## Reading
Answers are read one by one. "Read answers twice" is a setting (off by default).

## Notes
API keys are kept only for the session; other settings are saved locally. Photos stay in private app storage during the round and are removed on reset or round end. AI answers can be wrong: check them. Not built with Gradle or tested on a device by the author of this package; the Kotlin source was type-checked with Kotlin 1.9.24 and 2.0.21 against the Android 34 SDK and stand-ins for CameraX/AndroidX.
