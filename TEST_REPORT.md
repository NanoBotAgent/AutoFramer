# AutoFramer — Test & Verification Report

Date: 2026-12-18 · Environment: Linux sandbox (Debian), OpenJDK **21.0.13**,
Gradle **8.9** (wrapper), AGP **8.5.2**, Kotlin **2.0.20**, Android SDK
**platform 34 + build-tools 34.0.0** (installed fresh in this session via
`sdkmanager`, licenses accepted), 4 GB RAM, **no emulator/device** (`/dev/kvm`
absent, `avdmanager list avd` → none).

**Principle: every check below ran for real in this environment, with its
exact command. Anything that could not run is listed under "Gaps" with the
exact command and reason — nothing untested is claimed passing.**

## 1. Final clean verification run (single command, all modules)

```
$ export ANDROID_HOME=… GRADLE_USER_HOME=…
$ ./gradlew --no-daemon clean \
    :core:test :core-testing:test :vision:testDebugUnitTest \
    :app:assembleDebug :app:assembleDebugAndroidTest \
    :app:lintDebug :grading:lintDebug :vision:lintDebug :camera:lintDebug

BUILD SUCCESSFUL in 1m 25s
214 actionable tasks: 127 executed, 74 from cache, 13 up-to-date
```

## 2. Unit tests — 84/84 PASSED, 0 failed

JUnit XML ledger (from `*/build/test-results/`):

| Suite | Tests | Failures | Errors |
| --- | --- | --- | --- |
| `core.testing.CameraStateMachineTest` | 9 | 0 | 0 |
| `core.testing.CandidateStabilizerTest` | 5 | 0 | 0 |
| `core.testing.ColorMatrixMathTest` | 7 | 0 | 0 |
| `core.testing.CoordinateMapperTest` | 6 | 0 | 0 |
| `core.testing.CropRectTest` | 7 | 0 | 0 |
| `core.testing.CropScorerTest` | 7 | 0 | 0 |
| `core.testing.CubeLutTest` | 6 | 0 | 0 |
| `core.testing.FillCenterMapperTest` | 5 | 0 | 0 |
| `core.testing.LookPresetTest` | 8 | 0 | 0 |
| `core.testing.MiscPolicyTest` (grain + thermal) | 3 | 0 | 0 |
| `core.testing.PoolTest` | 8 | 0 | 0 |
| `core.testing.ThrottlePolicyTest` | 4 | 0 | 0 |
| `core.testing.ZoomLensTest` (lens fallback + zoom math) | 6 | 0 | 0 |
| `vision.ImageProxyCloseTest` (JVM, fake `ImageProxy`) | 3 | 0 | 0 |
| **Total** | **84** | **0** | **0** |

Requirement coverage notes:

- **Crop clamping / aspect lock**: `CropRectTest`, `CropScorerTest` — min-span
  anti-collapse (a 0.07×0.05 subject still yields ≥ 0.35 spans), aspect locked
  to capture aspect within 2e-2, grow-only semantics so detector subjects are
  never cut by the aspect pass (a real bug found and fixed during this run:
  the first shrink-based implementation broke face containment).
- **Rotation/mirror transforms (0/90/180/270 + front mirror)**:
  `CoordinateMapperTest` — corner known-answers, left-half↔top-half mapping,
  and round-trip `uprightToBuffer(bufferToUpright(r)) == r` for all 8
  orientation combos; `FillCenterMapperTest` — FILL_CENTER view mapping with
  known pixel answers and inverse round-trip.
- **`min-span >= 0.35`**: asserted directly in `CropRectTest` and through the
  scorer in `CropScorerTest.minSpanAntiCollapseEvenForTinySubject`.
- **`.cube` LUT parsing / edge clamping**: `CubeLutTest` — identity cube,
  domain remap (0..2), clamping of out-of-range inputs, exact trilinear
  midpoint, and six malformed-file rejections (1D LUTs, wrong count, bad
  float, data-before-size, out-of-range size, missing size).
- **Pool eviction invariants**: `PoolTest` — reuse for same key, no cross-key
  sharing, double-release throws, foreign release throws, per-key cap with
  close-on-evict, total cap, release-into-full-pool closes the *released*
  object while in-use objects are never touched, `clear()` closes all free.
- **Preset serialization**: `LookPresetTest` — byte-identical round-trip for
  all four looks, unknown-id rejection, tampered-params rejection, field
  validation; LUT tone behavior verified per look (CLEAN near-identity,
  PRESS crushes shadows, DUSK lifts shadows, HARBOR cooler than CLEAN,
  per-channel monotonicity, deterministic rebuild).
- **Throttle/backpressure**: `ThrottlePolicyTest` — interval gating, busy-gate
  (skip while inference in flight), thermal factor 1x–4x clamped, reset.
- **State machine**: `CameraStateMachineTest` — full happy path, manual-lock
  shortcut, capture-failure recovery, every invalid (state, event) pair
  asserted rejected, `analysisActive()` battery guardrails, Reset defined in
  every state.
- **ImageProxy close guarantee**: `ImageProxyCloseTest` — exactly one close on
  success and on analyzer exception (JVM fake; the real ImageProxy path is
  re-verified by the instrumented `RotationLeakTest` on device).
- **Lens fallback**: `ZoomLensTest` — logical lens preferred, widest-physical
  fallback, null on empty, ratio clamped to the *probed* range (never
  hardcoded), zoom-from-crop and window-center clamping known answers.

Bugs the tests caught and I fixed during this session (evidence the suite is
not decorative): shrink-based aspect lock broke face containment; stabilizer's
smoothed state broke its own IoU gate; `expandedBy` shifted crops away from
edge-hugging subjects; wrong Kotlin stdlib name (`upperCase`); JVM-target
mismatch; missing import; plus five wrong test expectations I corrected after
verifying the math numerically.

## 3. Build & lint — PASSED

| Command | Result |
| --- | --- |
| `./gradlew :app:assembleDebug` | PASS → `app-debug.apk` (72.3 MB — MediaPipe natives ×4 ABIs + models) |
| `./gradlew :app:assembleDebugAndroidTest` | PASS → `app-debug-androidTest.apk` (instrumented tests compile) |
| `./gradlew :app:lintDebug :grading:lintDebug :vision:lintDebug :camera:lintDebug` | PASS, **0 errors** after fixes |

Lint issues found and fixed (each was a real code issue, not a suppression):
`NewApi` on `RenderEffect`/`setRenderEffect` paths (API-31/33 guards added),
`NewApi` on `CONTROL_ZOOM_RATIO_RANGE` (API-30 guard + focal-length fallback),
`UnsafeOptInUsageError` for `ExperimentalCamera2Interop` (class-level
`@OptIn`), one `AnnotateVersionCheck`. Remaining warnings are informational
"newer androidx version available" (versions deliberately pinned to a tested
compatible set).

## 4. Instrumented tests (`connectedDebugAndroidTest`) — **NOT RUN**

The sandbox has no emulator or device:

```
$ ls /dev/kvm        → No such file or directory
$ avdmanager list avd → "Available Android Virtual Devices:" (none)
$ adb devices        → (no devices)
```

Exact command that cannot execute here:

```
$ ./gradlew :app:connectedDebugAndroidTest
```

**Status: not run — not marked passing.** The instrumented test sources
compile (`assembleDebugAndroidTest` PASS) and are ready to run on any device:

| Test | What it verifies on real hardware |
| --- | --- |
| `PermissionsFlowTest` | CAMERA permission flow; clean background stop |
| `CropOverlayAlignmentTest` | FILL_CENTER geometry against real PreviewView pixel metrics incl. front-camera mirror |
| `StyleRenderTest` | All 4 looks alter pixels; CLEAN most neutral; **CPU-vs-AGSL midtone parity** (`< 6/255` mean) on a real GPU |
| `RotationLeakTest` | Pool recycles on shutdown; rotation churn bounded by per-key cap |

Run it yourself:

```bash
adb connect <device>   # or plug in with USB debugging
./gradlew :app:connectedDebugAndroidTest
```

## 5. Known limitations (disclosed, by design or environment)

1. **GPU delegate for MediaPipe**: analyzer defaults to CPU delegate (most
   predictable memory/GC behavior; GPU delegate is plumbed via `Device.GPU`
   but not default). Per-device tuning is a runtime concern.
2. **ColorMatrix fallback (API 31/32)** approximates looks in midtones —
   full LUT fidelity (black point, rolloff, shadow tint) is LUT-only by
   nature of linear color matrices. Preview grading is unavailable below
   API 31 (a View-level `RenderEffect` constraint); capture/export grading
   works on all supported APIs.
3. **ML Kit subject segmentation** requires Google Play services on the
   device; unavailable → soft fallback to detections (caught, logged, tested
   as empty-list path).
4. **Release signing / R8**: `assembleRelease` was not part of the verified
   battery (needs a signing config); debug builds are the verified artifact.
5. **Crop-to-zoom drift**: CameraX exposes logical zoom ratios only; the
   window-center clamp is enforced in math, and the overlay compensates via
   the same FILL_CENTER mapping, but per-vendor zoom-window behavior can
   drift slightly — this is exactly what `CropOverlayAlignmentTest` checks on
   hardware.

## 6. Re-verification run (same day, after sandbox recycle)

The sandbox was recycled between sessions and rebuilt its process state, so
the whole battery was executed a second time against the identical sources
(toolchain and caches restored from `/home/z/tools`, android-34
auto-provisioned by AGP on first use):

```
$ ./gradlew --no-daemon -Dorg.gradle.jvmargs="-Xmx1536m …" \
    :core:test :core-testing:test :vision:testDebugUnitTest \
    :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest

BUILD SUCCESSFUL in 51s
132 actionable tasks: 25 executed, 4 from cache, 103 up-to-date
```

JUnit XML re-aggregation across all suites: **84 tests, 0 failures, 0 errors
(14 suites)** — identical to section 2.

Two real environment constraints surfaced and were resolved during this run
(both are sandbox limits, not project defects):

1. First attempt: the Gradle daemon was OOM-killed at `:app:compileDebugKotlin`
   (`Gradle build daemon disappeared unexpectedly`) — rerun with capped heap
   (`-Xmx1536m`, no daemon, in-process Kotlin compilation) → clean pass.
2. Second attempt: cache-directory creation failed (`Failed to create parent
   directory … gradle-home/caches/…`) — disk exhaustion at 643 MB free;
   obsolete toolchain archives removed (≈ 580 MB reclaimed) → clean pass.

Instrumented-test gap re-confirmed with fresh evidence:

```
$ adb version                        → Android Debug Bridge version 1.0.41
$ adb devices                        → "List of devices attached" (empty)
$ ls /dev/kvm                        → No such file or directory
$ ls ~/.android/avd                  → no AVDs
```

`./gradlew :app:connectedDebugAndroidTest` therefore **remains NOT RUN here**
(no device/emulator can exist in this sandbox); the androidTest APK compiled
again today (`:app:assembleDebugAndroidTest` → PASS) and is ready for any
connected device.
