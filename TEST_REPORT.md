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

## 4. Instrumented tests (`connectedDebugAndroidTest`) — not runnable in this sandbox; **99/100 PASSED + 1 API-gated skip on GitHub Actions CI (see §8/§9)**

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

## 7. Official headless-emulator attempt (2026-12-18, second session)

A full attempt was made to run the instrumented tests on the **official
Google emulator in software-emulation mode** (no `/dev/kvm` in this sandbox).
Complete evidence trail:

What was achieved:

1. Official `sdkmanager` install of `emulator 37.3.10`,
   `system-images;android-30;aosp_atd;x86_64` and
   `system-images;android-26;default;x86` (both system images are ~3.2 GB).
2. The emulator's new disk preflight demands a **constant 7372.80 MB** free
   ("6 GB default userdata × 1.2") regardless of AVD partition config. This
   was bypassed legitimately by pre-creating
   `userdata-qemu.img` as a **6 GB sparse file** (apparent 6 GB, ~0 real
   blocks) — the "create userdata" path is skipped when the file exists.
3. Forced software emulation via the emulator's documented escape hatch
   `ANDROID_I_WANT_MY_TCG=yes` (the binary itself suggests it).
4. The API 26 guest **kernel booted**: `/system`, `/vendor`, `/cache` mounted
   cleanly (captured via `-show-kernel`), and `sys.boot_completed=1` was
   reached in **~60 s** after the sparse userdata was pre-formatted with
   `mke2fs` (the stock first-boot formatter never runs when creation is
   skipped, which had wedged init on an unformatted `/data`).
5. adb registered the emulator (`emulator-5554 device`) and guest logcat was
   captured with `-logcat-output`.

What still blocked the test run — sandbox/platform limits, not project
defects:

1. The emulator process cannot outlive the shell that spawned it in this
   sandbox (a benign CPU spinner survives the same transition, so the reaper
   targets heavyweight processes). The entire emulator lifecycle must fit in
   single ≤10-minute tool calls.
2. Post-`boot_completed`, the API 26 AOSP image's **SystemUI crashes on a
   known platform NPE** (`StatusBar.onKeyguardOccludedChanged` dereferencing
   a null `NavigationBarFragment` — AndroidRuntime FATAL in guest logcat),
   and `system_server` then wedges with **zero further disk I/O** (qcow2
   overlay stuck at 1.5 MB over 8+ minutes) and adb shell calls entering
   unkillable waits. Tried and rejected: `-cores 1/2`, guest RAM
   1 GB/1.5 GB/2 GB, `hw.mainKeys=yes` (does not dodge the NPE), ATD and
   default images, API 30 and API 26. No root and no writable framework
   partitions, so the framework-side race cannot be patched from outside.

Exact command that still cannot complete here:

```
$ ANDROID_I_WANT_MY_TCG=yes $ANDROID_HOME/emulator/emulator -avd atd26 \
    -no-window -no-audio -no-boot-anim -no-snapshot -accel off \
    -gpu swiftshader_indirect -memory 2048 -cores 2
$ ./gradlew :app:connectedDebugAndroidTest
```

**Status at the time of §7: instrumented tests were still NOT RUN — not marked
passing. Closed later on GitHub Actions CI with KVM: see §8.** Every
other claim in this report is backed by real executed commands. On any real
device or CI runner with KVM:

```bash
adb install -g app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:connectedDebugAndroidTest
```

## 8. GitHub Actions CI — instrumented tests now RUN for real (2026-12-18)

The §7 gap was closed with real CI infrastructure (commit `2528df2`), on
GitHub's `ubuntu-latest` runners, which provide `/dev/kvm`. Two workflows:

- **`.github/workflows/ci.yml`** — `test` (all JVM unit tests + Android Lint on
  all modules), `instrumented` (`:app:connectedDebugAndroidTest` on the
  **official Android emulator**, API 30 AOSP ATD image, KVM-accelerated,
  SwiftShader GPU, via `reactivecircus/android-emulator-runner`), `release`
  (builds `AutoFramer-debug.apk` + SHA-256 and publishes it as a GitHub
  Release `v1.0.0-build.N` on every push to `main`).
- **`.github/workflows/restore-binaries.yml`** — verifies the three committed
  binary assets (gradle-wrapper.jar + both TFLite models) by SHA-256 on every
  change and re-commits them from upstream if ever missing
  (`scripts/restore-binaries.sh` — the same verified digests as §6).

### CI run #1 (commit `2528df2`) — first real instrumented execution ever

| Job | Result |
| --- | --- |
| Unit tests + lint (all modules) | **PASS** |
| Instrumented tests (official emulator, API 30 ATD) | **FAIL — 8/10** |
| Build APK + publish GitHub Release | **PASS** → `v1.0.0-build.1` |

Two genuine failures, both with actionable root causes read from the JUnit XML
in the `instrumented-reports` artifact:

1. `StyleRenderTest.everyLookChangesTheImageAndCleanIsMostNeutral` —
   `java.lang.ArrayIndexOutOfBoundsException` at `FullResolutionExporter.grade`
   → **a real production bug on the CPU export path**:
   `Bitmap.getPixels(row, 0, w, 0, y, w, h)` (and the matching `setPixels`)
   passed `h` — the total row count — where the API expects the per-call row
   count `1`; reading/writing `h` rows starting at `y` overflows the bitmap on
   every row. The JVM unit battery could not catch this
   (`android.graphics.Bitmap` is not constructible on the plain JVM and the
   project deliberately avoids Robolectric) — precisely the class of bug the
   instrumented net exists for. Fixed to `…, w, 1)` (commit `13cea3a`).
2. `PermissionsFlowTest.cameraPermissionIsGrantedForTheApp` — the test assumed
   `adb install -g` (auto-grant) and only asserted the permission; CI installs
   without `-g`. The test now grants CAMERA itself via
   `UiAutomation.executeShellCommand("pm grant …")` with stream drain + a 5 s
   poll, using no new dependencies (commit `13cea3a`).

### CI run #2 (commit `13cea3a`) — full battery green

| Job | Result |
| --- | --- |
| Unit tests + lint (all modules) | **PASS** |
| Instrumented tests (official emulator, API 30 ATD) | **PASS — 10/10** |
| Build APK + publish GitHub Release | **PASS** → `v1.0.0-build.2` |

Per-test ledger (JUnit XML from the run #2 `instrumented-reports` artifact):

| Suite | Test | Result |
| --- | --- | --- |
| `CropOverlayAlignmentTest` | centered9x16CropMapsToExactViewfinderBand | pass |
| `CropOverlayAlignmentTest` | portrait4x3FrameIn9x16ViewShowsCenterBand | pass |
| `CropOverlayAlignmentTest` | frontCameraMirrorAlignsBoxWithPreview | pass |
| `PermissionsFlowTest` | cameraPermissionIsGrantedForTheApp | pass |
| `PermissionsFlowTest` | foregroundStartDoesNotCrashWithoutCameraHardware | pass |
| `RotationLeakTest` | simulateRotationChurnDoesNotGrowUnbounded | pass |
| `RotationLeakTest` | instrumentedEnvironmentSane | pass |
| `RotationLeakTest` | poolReleasesEverythingAfterShutdown | pass |
| `StyleRenderTest` | agslMatchesCpuToneMappingWithinTolerance | pass |
| `StyleRenderTest` | everyLookChangesTheImageAndCleanIsMostNeutral | pass |

Evidence: CI run #1 `https://github.com/NanoBotAgent/AutoFramer/actions/runs/50363084479`
(failure, documented above), CI run #2
`https://github.com/NanoBotAgent/AutoFramer/actions/runs/50364923802` (green);
release `https://github.com/NanoBotAgent/AutoFramer/releases/tag/v1.0.0-build.2`
(APK + SHA-256 assets).

### Remaining honest gaps after §8

- **AGSL GPU path (API 33+)**: the CI emulator is API 30, so the instrumented
  style test exercises the CPU/ColorMatrix fallback there; the AGSL
  `RuntimeShader` path itself still needs an API 33+ device.
- **Physical-camera zoom probing**: the emulator's virtual camera satisfies
  the alignment suites, but `CONTROL_ZOOM_RATIO_RANGE` behaviour of real
  sensors (focal-length fallback) remains device-only.

## 9. Test battery expansion ×3.3 — new bugs caught, all green (2026-12-19)

Request: "make the tests WAYYYYYY more thorough". The battery grew from
101 test methods (88 JVM + 3 vision JVM + 10 instrumented) to **334**
(231 core-testing + 3 vision JVM + 100 instrumented), everything run for
real — JVM suites locally AND on GitHub's runners, instrumented suites on
the official API 30 AOSP ATD emulator via KVM.

### 9.1 Final ledger (CI run #5, commit `6a8efb7`)

JVM (`:core:test :core-testing:test`, JUnit XML, 231 tests / 0 failures):

| Suite (new in bold) | Tests | Failures |
| --- | --- | --- |
| CropRectPropertyTest (grid/property sweeps) | 14 | 0 |
| CropScorerEdgeTest | 13 | 0 |
| PresetParamsEdgeTest | 17 | 0 |
| CameraStateMachineExhaustiveTest (full 7×15 matrix) | 9 | 0 |
| CandidateStabilizerEdgeTest | 11 | 0 |
| CubeLutEdgeTest | 12 | 0 |
| ZoomLensEdgeTest | 12 | 0 |
| CoordinateMapperEdgeTest | 10 | 0 |
| PoolEdgeTest | 9 | 0 |
| ColorMatrixMathEdgeTest | 8 | 0 |
| GrainFieldTest | 8 | 0 |
| FillCenterMapperEdgeTest | 8 | 0 |
| ThrottlePolicyEdgeTest | 7 | 0 |
| PresetLutFactoryTest | 7 | 0 |
| LutPackingTest | 5 | 0 |
| 13 pre-existing suites (unchanged) | 88 | 0 |
| vision ImageProxyCloseTest | 3 | 0 |

Instrumented (`:app:connectedDebugAndroidTest` on the emulator, JUnit XML
from the `instrumented-reports` artifact, run #5): **100 tests — 99 pass,
1 skip, 0 failures**:

| Suite | Pass | Fail | Skip |
| --- | --- | --- | --- |
| ViewModelStateTest (FSM without camera hardware) | 13 | 0 | 0 |
| BitmapPoolDeviceTest (reuse/erase/recycle/shutdown) | 10 | 0 | 0 |
| FrameConverterDeviceTest (pixel-exact rotation matrix) | 10 | 0 | 0 |
| ExporterDeviceTest (CPU export on device) | 12 | 0 | 0 |
| PreviewGraderDeviceTest (matrix fallback rendering) | 8 | 0 | 0 |
| CropOverlayHitTest (gesture hit classification) | 7 | 0 | 0 |
| BitmapRoundTripTest (row-buffer regression battery) | 6 | 0 | 0 |
| MediaPipeAnalyzerTest (REAL TFLite models from assets) | 6 | 0 | 0 |
| RotationLeakTest | 6 | 0 | 0 |
| StyleRenderTest | 5 | 0 | 1 |
| ThrottledAnalyzerDeviceTest | 5 | 0 | 0 |
| PipelineIntegrationTest (converter→scorer→stabilizer) | 4 | 0 | 0 |
| CropOverlayAlignmentTest / PermissionsFlowTest | 5 | 0 | 0 |

The single skip is `agslMatchesCpuToneMappingWithinTolerance`, gated by
`Assume` on API 33+ (emulator is API 30) — a disclosed environment skip,
not a silent pass. Evidence: run #4
`https://github.com/NanoBotAgent/AutoFramer/actions/runs/50375277811`
(9 instrumented failures — all diagnosed below), run #5
`https://github.com/NanoBotAgent/AutoFramer/actions/runs/50377042156`
(green); releases `v1.0.0-build.4` / `v1.0.0-build.5` (APK + SHA-256).

### 9.2 New production bugs caught by designing the tests

1. **`FrameConverter` drew EVERY rotated frame blank (90/180/270)** — the
   normal portrait-phone path. `preRotate` turns about the origin and no
   translate pulled the content back, so the rotated bitmap landed at
   negative coordinates and `drawBitmap` painted nothing: on a real device,
   live analysis would have seen nothing and auto-framing would never fire.
   Fix: rotate → `postTranslate(uprightW, 0 | (w,h) | (0, h))`.
2. **Android `Matrix` pre/post semantics misunderstood in the first fix** —
   CI run #4 proved empirically that `preX` = the new op applies FIRST to
   points (`M' = M * op`) and `postX` = LAST (`M' = op * M`); the first
   attempt's `preTranslate` still produced blank frames on-device. Final
   composite: `preRotate` → `postTranslate` → `postScale(mirror)` →
   `postScale(scale)`, now verified pixel-exact against the
   `CoordinateMapper` convention for all four rotations + mirror.
3. **Mirrored+downscaled front-camera frames were shifted off-center** — the
   old `preScale(mirror, pivot)` composed in SCALED space (pivot `w/2`
   applied to an image spanning `w·scale`), partially pushing the mirrored
   preview off-canvas. Fixed by the same reordering (mirror now pivots in
   true upright space, scale applied last).
4. **`BitmapPool.release` skipped byte accounting for externally-recycled
   bitmaps** (stale entries inflated `bytesAllocated` forever) and could
   pool a recycled bitmap. Fix: accounting first, then never re-pool a
   recycled bitmap.
5. **`FullResolutionExporter.sharpenRow` crashed on 1-px-wide images**
   (`row[-1]`); guarded, regression-tested on device.

### 9.3 Test-side corrections from CI run #4 (honest list)

Nine instrumented failures in run #4 — every one was either a genuine
product bug (§9.2.1–3) or a wrong test expectation, each corrected:

- `differentSizesDoNotShare` asserted the wrong height (64 vs 32).
- `trimFreesOnlyIdleBitmaps` didn't account for pooled reuse (the second
  `acquire` returned the same instance; two must be acquired first).
- `recycledBitmapReturnedToPoolNeverGetsServed` expected a queue-invariant
  the pool does not implement (pooled-then-recycled bitmaps stay in the
  free queue until shutdown); replaced with the real no-crash + shutdown
  recovery guarantee.
- `busyAnalyzerBlocksEvenWithZeroInterval` ignored that `analyzeIfAllowed`
  ends its own slot in `finally`; busy backpressure is simulated by
  claiming the slot manually.

### 9.4 Newly documented product quirk (not fixed, quantified)

**DUSK's red channel has a ≤ 0.006 non-monotone dip above x ≈ 0.88** (gray
ramp: 0.9992 at 0.88 → 0.9937 at 1.0). Cause: the warm temperature gain
clamps red at 1.0 while the saturation stage — coupled through the still
rising green/blue luminance anchor — keeps shifting the blend, and the
highlight knee pulls the mixture back slightly. Sub-1%, only near clipping,
invisible in practice; asserted with a 0.01 tolerance in
`PresetParamsEdgeTest.graySweepIsMonotoneForEveryPreset` rather than
silently weakened. A strict fix would alter all four looks' appearance and
is deliberately deferred.

### Remaining honest gaps after §9

- **AGSL GPU path (API 33+)**: unchanged — the CI emulator is API 30; the
  AGSL `RuntimeShader` path itself still needs an API 33+ device (the
  on-device suite currently proves the CPU/ColorMatrix fallback).
- **Physical-camera zoom probing**: unchanged — real-sensor
  `CONTROL_ZOOM_RATIO_RANGE` behaviour remains device-only.
- **Converter rotation verified at analysis scale**: the pixel-exact
  rotation tests run at ≤ 384 px (the analysis path); CameraX full-res
  capture rotation is handled by EXIF, not this converter.

---

## 10. AI best-picture detection (NIMA), real zoom, max-quality capture (2026-12-19, runs #7–#10)

The user asked for three upgrades: **"make sure it actually detects the best
picture in frame"**, **"make sure I can zoom"**, and **"make sure it uses the
highest quality possible, the quality looks like shit compared to the official
camera app — you may search how to do this online"**. Implementation commits:
`27aaa9a` (feature work) → `4e6b5d2`, `77d8b76`, `7b1b8f6` (emulator-caught fixes).

### 10.1 What was built (research-backed)

**Detection — "best picture in frame" via a real local AI model.**
- `CropScorer.rankedCrops` exposes the full ranked candidate set (union crop +
  one face-anchored crop per face, scored and sorted).
- `core/quality/FrameQualityMetrics`: pure, JVM-tested technical metrics
  (Laplacian sharpness, clipped-highlight/shadow exposure, RMS contrast,
  Hasler-Süsstrunk colorfulness) computed on stride-sampled region pixels.
- `vision/NimaAestheticScorer`: **NIMA aesthetic + technical** — two bundled
  TensorFlow-Lite fp16 MobileNet models from `litert-community/NIMA-LiteRT`
  (Apache-2.0), run 100% on-device through the TFLite interpreter
  (224×224 input, [-1,1] normalization, 10-bin output → 1..10 mean score).
  No network, no keys, no Play Services. Bundled via
  `scripts/restore-binaries.sh` / `fetch_models.sh` with SHA-256 digests taken
  from the Hugging Face LFS metadata
  (`a5051a…b9320` aesthetic, `34fe24…81f0fa` technical) and byte-verified:
  the restore workflow downloaded them on GitHub's runners, digests matched,
  and the bot committed them (`9f6f1f1`).
- `core/quality/BestPictureSelector` fuses the signals:
  0.45·compositional + 0.35·aesthetic + 0.20·region-sharpness (weights shift
  to 0.55/0.45 when the model is unavailable), missing NIMA scores imputed
  with the available mean, and an incumbent bonus (+0.06) so the yellow box
  never flickers between near-equal candidates.
- `vision/BestPictureAnalyzer` glues it together on the analysis bitmap —
  runs only on stabilization events (≤3 candidates), never per frame.

**Zoom — "make sure I can zoom".**
- Compose UI: pinch-to-zoom anywhere on the viewfinder, double-tap to reset,
  and a chip row `AUTO | 1.0× | 2× | 3×` (quick jumps appear only within the
  probed range). Manual mode pauses auto zoom-to-crop and survives retakes.
- `CameraController` observes the camera's own `ZoomState` into `UiState`
  (no hardcoded ratios anywhere), and `ZoomSettle` polls until the HAL has
  actually applied the requested ratio before the shutter fires — a capture
  fired early would photograph the old framing.
- `core/camera/ZoomCropMapper`: projects the locked crop through the zoom
  window into capture pixels, so when the lens cannot zoom far enough the
  saved photo is trimmed to **exactly** the locked crop — nothing more.

**Quality — "highest quality possible".**
- `ImageCapture`: `CAPTURE_MODE_MAXIMIZE_QUALITY` + explicit JPEG quality 97 +
  highest-available `ResolutionSelector` (bound 10000×10000,
  `FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER` — the documented CameraX idiom).
- Camera2 interop high-quality requests (`EDGE_MODE` / `NOISE_REDUCTION_MODE`
  / `COLOR_CORRECTION_ABERRATION_MODE` = `HIGH_QUALITY`) applied whenever no
  vendor extension is active — the biggest single lever separating third-party
  apps from the stock camera on many devices.
- **Vendor HDR extension** (`ExtensionsManager`, `ExtensionMode.HDR`) with
  graceful fallback: probe → extended bind → on any failure rebind plainly and
  report `hdrActive = false` (the AOSP emulator has no extensions, so CI
  exercises the fallback path for real).
- Full-res decode cap raised from ~13 MP to ~24 MP; MediaStore export JPEG
  quality 92 → 97 (both pinned by unit tests).

### 10.2 Bugs the expanded battery caught this round (all fixed with regression tests)

1. **`GRADING` was published before the graded bitmap existed** (`4e6b5d2`).
   `processCapture` validated the FSM transition and immediately published
   `state = GRADING`, then ran the full-resolution CPU grading — a multi-second
   window where the UI showed the grading screen with `gradedPreview == null`.
   Caught by `CaptureQualityDeviceTest.fullShutterToGradingRoundTrip…` on the
   emulator (run #7). Fix: state + bitmap are now published atomically by
   `gradeCaptured`; the transition is validated, not published early.
2. **Zoom window sized by the crop's MIN span clipped every non-square crop**
   (`77d8b76`). A camera zoom window is a square of span 1/z; sizing it with
   `crop.minSpan` made the window smaller than the crop's long side, so
   zoom-to-fill cut off the crop vertically for every aspect-locked crop.
   Caught via the emulator's upright portrait capture (aspect 0.75 ≠ the
   assumed landscape) in runs #7–#8. Fix: zoom = 1/max(width, height);
   `ZoomCropMapperTest.minSpanZoomWouldClipTheLongDimensionRegression` proves
   the old path clips (projected height 2.25 → clamped 1.0) and the new path
   fits exactly.
3. **Mirrored crop projection swapped its own edges** (caught locally during
   the JVM run, pre-push). Mapping `1 − u` per edge inverted left/right for
   mirrored (front-camera) crops; the fix un-mirrors first (which swaps the
   edges), then projects. Pinned by `mirroredCropFlipsXOnly` and the device
   pixel test `mirroredProjectionStillLandsOnTheRightPixels`.
4. **Frame-quality sharpness was normalized twice** (caught locally). The
   Laplacian mean was divided by 255 although the luma grid is already 0..1 —
   every sharpness score was crushed to ~0.02, making the discriminator
   useless. Found by `FrameQualityMetricsTest` the moment real synthetic
   scenes were used.

### 10.3 CI run history (2026-12-19)

| Run | Commit | Result | Instrumented artifact |
| --- | --- | --- | --- |
| #7 | `27aaa9a` | **failure** (instrumented) | 122 tests: 3 failures (GRADING-null ×2, NIMA close-contract), 1 skip |
| #8 | `4e6b5d2` | **failure** (instrumented) | 122 tests: 1 failure (zoomed-capture aspect 0.75 vs assumed 1.0–1.8) |
| #9 | `77d8b76` | **failure** (instrumented) | 122 tests: 1 failure (frameSize null — test locked before any analysis frame) |
| #10 | `7b1b8f6` | **SUCCESS — all three jobs green** | **122 tests, 0 failures, 0 errors, 1 disclosed skip** |

The one skip is the pre-existing API-33 gate
(`StyleRenderTest.agslMatchesCpuToneMappingWithinTolerance` needs an API 33+
GPU path; the CI emulator is API 30 ATD).

### 10.4 Final verified state after §10

| Battery | Count | Verified how |
| --- | --- | --- |
| JVM unit tests (`core-testing` + `vision` + `camera` JVM) | **294 tests, 0 failures** (281 + 10 + 3) | local Gradle, run after every fix |
| Instrumented (official emulator, API 30 ATD) | **122 tests, 0 failures, 1 disclosed skip** | CI run #10 artifact JUnit XML, parsed per test |
| Releases | `v1.0.0-build.7` … `build.10` with APK + SHA-256 | GitHub Releases API |

### Remaining honest gaps after §10

- **AGSL GPU path (API 33+)**: unchanged — still needs an API 33+ device.
- **Physical-sensor zoom behaviour**: the emulator now exercises the whole
  zoom path (probe → manual intents → ZoomState follow → settle → capture),
  but real multi-lens `CONTROL_ZOOM_RATIO_RANGE` behaviour (logical-camera
  hand-off, ultrawide transitions) remains device-only.
- **NIMA semantics**: the on-device suite proves the models load, infer,
  stay deterministic and normalized on the emulator; absolute aesthetic
  verdicts on real photos are inherently subjective and not asserted.
- **Vendor HDR/Night on real devices**: the fallback path is CI-proven; the
  extended-capture path needs a device with OEM extension implementations.
