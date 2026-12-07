# RatsKey V2 Engine

A fresh Kotlin implementation of the RatsKey concurrent-finger Android keyboard. The original
TwistedRail/RatsKey checkout at commit `3c0e0c3` is the behavioral reference, not the application
architecture. The new application has its own package, settings, dictionaries and cache, and can
be installed beside RatsKey without replacing it.

## Build and install

Requires JDK 17 and Android SDK platform 35. Gradle 8.9 and Kotlin 2.1.21 are pinned in the build.

All variants build from this same checkout:

| Variant | Gradle command | Application ID |
| --- | --- | --- |
| Debug | `./gradlew :app:assembleDebug` | `com.ratskey.v2engine.debug` |
| Diagnostics | `./gradlew :app:assembleDiagnostic` | `com.ratskey.v2engine.diagnostic` |
| Release | `./gradlew :app:assembleRelease` | `com.ratskey.v2engine` |

Use `tools/build-variant.sh debug`, `tools/build-variant.sh diagnostic`, or
`tools/build-variant.sh release` for unit tests, lint, packaging and APK identity/isolation checks.
Pass an optional output directory as the second argument for a verified APK and SHA-256 checksum.
A release APK is unsigned unless a production signing configuration is supplied; signing and publishing
are separate steps. Debug and diagnostic packages can coexist with the release app.

Android instrumentation targets debug by default. To build the diagnostic instrumentation alongside
the diagnostic APK, use `./gradlew -PandroidTestBuildType=diagnostic :app:assembleDiagnostic :app:assembleDiagnosticAndroidTest`.
The normal test command remains `./gradlew :engine:test :app:testDebugUnitTest`.

The diagnostic recorder, UI, resources and exporter exist only in `app/src/diagnostic/`.
Other variants compile inert shared hooks from `app/src/nonDiagnostic/` and have no diagnostic screen,
capture, export or experimental geometry control. The diagnostic APK defaults to capture off; use
**System & Privacy → Private diagnostics** to start, stop and export a bounded aggregate summary.
Diagnostic metrics contain no automatically recorded text or raw keystrokes. The optional synthetic test-results form exports only examples explicitly saved by the tester. Keep exported ZIPs and extracted files
in the local `diagnostic-exports/` directory, which is ignored by Git. Do not add captures to issues,
releases or source control. No Internet permission is needed by any variant.

APK outputs are under `app/build/outputs/apk/<variant>/`.

The local `local.properties` points to the installed SDK on this laptop. On another machine,
set `ANDROID_HOME` or create a local SDK path. Open the project root in Android Studio.

Install the APK, open **RatsKey V2 Engine**, enable the input method, then select it. The setup
screen contains a normal test field and a dummy password field. Minimum Android API is 23;
the app targets API 35.

## What is implemented

- Concurrent multi-finger gesture capture, historical motion samples, landmark detection,
  trajectory-neighbor distances, original recursive matching and empirical scoring.
- The original frequency ordering, normalization tables, prefix combinations,
  double-tap splitting, case processing, typed-word correction and personal-dictionary offset.
- One- and two-finger recognition, ranked selectable candidates, manual key input,
  symbol/number/phone pages, Shift, delete, spacebar cursor navigation, language switching.
- English, Arabic, German, Spanish, French and Italian ranked dictionaries imported byte-for-byte.
  Hungarian uses a 49,216-word ranked lexicon derived from FrequencyWords (CC BY-SA 4.0); see the bundled dictionary notice.
- Arabic long-press alternates and diacritics, QWERTY/QWERTZ/Dvorak layout overrides,
  language-specific default layouts and locale-specific accent choices across Latin layout overrides.
- Literal password and PIN mode, no suggestions or learning for password fields,
  no network permission, respect for editors requesting no personalized learning.
- Offline emoji search, Unicode search by name/code point/Alt code/LaTeX, and text emotes.
- Custom multiline emotes up to 4,096 UTF-16 code units: paste or type exact text, preview
  the original artwork with two-axis scrolling, and long-press to copy, edit, delete, or use a
  built-in emote as a template.
- Separate Kotlin theme profiles with presets, custom colors and vertical/horizontal gradients.

## Profile backup and sharing

Open **Settings → System & Privacy → Import / export profile**. Select all sections for a
device migration, or select individual sections (and individual custom themes) to share
only those items. The app uses Android's document chooser to save or open a versioned, readable JSON
`.ratskeyprofile.json` file. There is no automatic upload or network access.

Only the JSON format is accepted; the previous experimental binary format is not imported.
Imports are validated before confirmation. Custom themes keep their reset baselines and
name conflicts preserve both versions. Custom emotes, app-owned personal dictionary words
and learned rankings merge without replacing unrelated entries; selected keyboard settings
restore their values. Include the active custom theme in the backup to restore that selection;
a settings-only file will not activate an unrelated custom theme by name. A profile never includes diagnostic captures, live editor history,
caches or other apps' system dictionary entries.

Profile files are **not encrypted** and may contain personal words or custom emotes.
Share only the sections you intend to share, and keep private backups out of source control.

## Architecture

```
Android MotionEvent                    Native input method / InputConnection
       |                                          ^
GestureKeyboardView (Canvas)                      |
       |                                          |
MultiTouchSession -> TraceBuilder       TypingSession / RecognitionCache
       |                                          ^
       v                                          |
GestureTrace -> GestureMatcher <- RankedLexicon --+
                       |                          |
                 ProbabilityModel           WordRecognitionEngine
```

### :engine (Kotlin/JVM, no Android dependency)

| Source | Responsibility |
|---|---|
| `KeyboardGeometry.kt` | Coordinate correction, hit testing and distance geometry |
| `MultiTouchSession.kt` | Independent pointer IDs, timestamps, batches and discontinuities |
| `TraceBuilder.kt` | Sample acquisition, key transitions, landmarks and neighborhood tables |
| `GestureTrace.kt` | Completed trace and key models |
| `GestureMatcher.kt` | Recursive interleaving search and per-candidate scoring |
| `ProbabilityModel.kt` | Exact original single-precision probability tables |
| `CharacterMapping.kt` | Original Latin and custom language token maps |
| `RankedLexicon.kt` | Frequency-ordered packed token storage |
| `WordRecognitionEngine.kt` | Dictionary scan, ranking, correction, prefixes and output |

### :app (Kotlin/Android)

- `layout/`: data-driven layout parsing and positioned keys.
- `ui/`: custom View/Canvas input surface, setup screen, offline symbol picker.
- `ime/`: editor policy, lifecycle, direct input operations, synchronous recognition and
  composing/commit behavior. No `Keyboard` or `KeyboardView` production dependencies.
- `data/`: dictionaries, symbols and theme persistence.

The app does not directly access the scorer's internal working buffers. Dictionary IO and
personal dictionary persistence run off-thread and publish ready snapshots. Recognition
and editor mutations execute directly on the input thread: no recognition-result queue or
worker-to-main callback. Ordinary overlapping taps are delivered upon their own release;
a later qualifying swipe may replace their composition using the original trace once.
Version 0.1.2 also retains unfinished-word traces and pending word boundaries across verified
same-editor restarts; completed swipe paths remain visible until the next touch. The scorer
and dictionary ranking are unchanged.

## Editing gestures (0.1.3)

On a normal alphabetic keyboard, swipe left or right starting on Backspace to delete the
word at the cursor. A stationary Backspace hold deletes the previous word. A plain tap
still deletes one character. Password and other literal fields do not use word deletion.

Hold period to reveal the directional punctuation preview, then slide and release:

| Direction | Character |
| --- | --- |
| Left | `,` |
| Up-left | `'` |
| Up | `?` |
| Up-right | `"` |
| Right | `!` |
| Stationary | `.` |

A quick directional flick also works without waiting for the preview. Arabic comma and
question mark are localized. The shortcuts start on function keys and are excluded when
multiple fingers overlap, keeping the word-recognition engine unchanged.

## Spacebar trackpad (0.1.4)

Hold space to activate cursor control, then drag over the keyboard surface and release.
The IME updates the editor's selection directly, rather than sending DPAD events. On
Android 14+ compatible editors, cursor coordinates and visible text bounds enable spatial
navigation across rendered lines. Otherwise a bounded, grapheme-aware text snapshot supports
horizontal and explicit-newline vertical movement. No DPAD fallback; unsupported editors
stay in place. Password fields do not activate trackpad text snapshots. Ordinary space taps
remain unchanged. Movement uses system haptic feedback; physical device feel is unverified.
The snapshot and visible bounds limit navigation in very long/scrolled fields.

## Secondary keys and feedback

Hold a letter to choose an alternate character. Corner hints show the first available
alternate, including Arabic marks and accented Latin letters. Shift changes the picker
case; explicitly selected accents are retained during typed-word autocorrection.
Sound and vibration are independent options in Typing preferences, disabled by default.

While holding space to enter cursor control, use the same finger or a second finger to
move the cursor. Double-tap and hold with the second finger to select text; release it
to stop extending the selection. Repeat to extend the same range while the anchor finger
remains down. After final release an 80 ms grace period permits recontact. Holding at
an edge repeats grapheme movement within the available text snapshot. Older editors
still use explicit-newline vertical navigation. Password fields do not activate trackpad mode.

## Verification

The Kotlin engine has regression tests against the original Java behavioral reference.
Android unit tests cover editor policies and interaction logic; the instrumentation tests
exercise actual multi-pointer input, editing gestures, cursor navigation and symbol insertion.
Run the unit tests and build with the Gradle command above. Device tests require a dedicated
Android emulator configured with the debug IME.

## Remaining work

The recognition core is a behavioral port, not a new predictive model. The reimplemented
Android interaction layer has not been exhaustively proven equivalent to the original
for every app, gesture shortcut, layout, locale or editor transition. The older keyboard
has advanced interaction shortcuts, emoji variant handling and a richer appearance editor
that are not all reproduced in this first V2 version. Physical-device ergonomics, IME
accessibility virtual keys, performance on low-end phones and install/upgrade testing
remain important before replacing the original keyboard.

The project carries the original notices and bundled data licenses. Verify inherited
code and data provenance before publishing a distribution.
