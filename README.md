# AutoFramer

[![CI](https://github.com/NanoBotAgent/AutoFramer/actions/workflows/ci.yml/badge.svg)](https://github.com/NanoBotAgent/AutoFramer/actions/workflows/ci.yml)

**A free, offline, Android-first auto-framing camera app.** AutoFramer watches
the wide viewfinder for the strongest sub-picture (faces, people, salient
objects — fully on-device), locks a yellow crop box onto it, zooms/captures to
that frame, and grades the shot with one of four deterministic looks —
**CLEAN, HARBOR, DUSK, PRESS** — through a GPU-first pipeline. No accounts, no
network calls, no paid SDKs.

## Verified status

Everything below was **actually executed** — locally on Linux (JDK 21, Gradle
8.9, Android SDK 34, AGP 8.5.2) and, since CI was added, on GitHub Actions
runners (which TEST_REPORT §8 documents run by run):

| Check | Result |
| --- | --- |
| `./gradlew :core:test :core-testing:test` | **234/234 pass** (pure JVM — 231 `core-testing` + 3 vision) |
| `./gradlew :app:assembleDebug` | **BUILD SUCCESSFUL** → `app-debug.apk` |
| `./gradlew :app:assembleDebugAndroidTest` | **BUILD SUCCESSFUL** (instrumented tests compile) |
| `./gradlew :app:lintDebug :grading:lintDebug :vision:lintDebug :camera:lintDebug` | **0 errors** |
| `:app:connectedDebugAndroidTest` | **99/100 pass + 1 API-gated skip on GitHub Actions CI** — official Android emulator (API 30 AOSP ATD, KVM). CI history caught real bugs each step: run #1 found a `getPixels`/`setPixels` row-overflow and an install-flag assumption (fixed `13cea3a`); the expanded battery (run #4) found that every rotated analysis frame was drawn blank — the normal portrait-phone path — plus a shifted mirrored preview, a pool accounting leak, and a 1-px export crash (all fixed `6a8efb7`). Full run history in `TEST_REPORT.md` §8/§9. |

Full details, exact commands, and the honest gap list: **[TEST_REPORT.md](TEST_REPORT.md)**.

## Build

Requirements: JDK 17+, Android SDK (platform 34). The Gradle wrapper downloads
Gradle 8.9 automatically.

```bash
# debug APK (this is what was verified)
./gradlew :app:assembleDebug
adb install -g app/build/outputs/apk/debug/app-debug.apk

# minified release (needs signing config added; unsigned output builds fine)
./gradlew :app:assembleRelease
```

The three binary assets — `gradle/wrapper/gradle-wrapper.jar` (Gradle v8.9.0)
and the two MediaPipe models (`efficientdet_lite0.tflite`, 13.8 MB + BlazeFace,
230 KB, free Apache-2.0 Google models) — are **committed to this repository
byte-exact** (git blob SHAs verified against the locally built artifacts). A
fresh clone needs no downloads. If a binary is ever missing or corrupted, one
command restores and digest-verifies it:

```bash
./scripts/restore-binaries.sh
```

CI runs the same check on every build, and
[.github/workflows/restore-binaries.yml](.github/workflows/restore-binaries.yml)
automatically re-commits a restored binary if one ever goes missing.

## Continuous integration

[.github/workflows/ci.yml](.github/workflows/ci.yml) runs on every push to
`main` and every pull request:

| Job | What it does |
| --- | --- |
| `test` | Every JVM unit test (`:core`, `:core-testing`, plus `testDebugUnitTest` of every Android module) and Android Lint on all modules |
| `instrumented` | `:app:connectedDebugAndroidTest` on the **official Android emulator** (API 30 AOSP ATD image, KVM-accelerated): 100 tests across 15 suites — ViewModel FSM, bitmap-pool lifecycle, pixel-exact frame-converter rotations, full-res exporter, MediaPipe detector contract on the real TFLite models, MediaStore round trip, pipeline integration, overlay hit-testing, style rendering, leaks, permissions |
| `release` | Builds `AutoFramer-debug.apk`, uploads it as a workflow artifact, and publishes it as a GitHub Release (`v1.0.0-build.N`) with a SHA-256 checksum |

The `instrumented` job is the same battery that could not run in the original
verification sandbox (no `/dev/kvm` — see `TEST_REPORT.md` §7); on GitHub's
KVM runners it executes for real. Every expansion of the battery has caught
real bugs: CI #1 found a `getPixels`/`setPixels` row-overflow and an
install-flag assumption (fixed `13cea3a`); the 10×-expanded battery (CI #4)
found that **every rotated analysis frame was drawn blank** — the normal
portrait-phone path — plus a shifted mirrored preview, a pool byte-accounting
leak, and a 1-px-wide export crash (all fixed `6a8efb7`). Since CI run #5 the
job is **green: 99 pass, 1 disclosed API-33-gated skip, 0 failures** (full
history in `TEST_REPORT.md` §8/§9). Every push to `main` also publishes the
APK as a release (`v1.0.0-build.N`, with SHA-256), e.g.
[v1.0.0-build.5](https://github.com/NanoBotAgent/AutoFramer/releases/tag/v1.0.0-build.5).

`TEST_REPORT.md` §7 remains as the honest record of how far the sandbox's
software-only emulator got (kernel boot, `sys.boot_completed`) and exactly why
it stopped; the CI job is the closure of that gap.

## Test

```bash
# One-stop: verify/restore the three binary assets (SHA-256 checked)
./scripts/restore-binaries.sh

# Pure JVM unit tests (crop math, rotation/mirror transforms, min-span clamps,
# LUT parsing + trilinear sampler, pool eviction invariants, preset
# serialization, throttle/backpressure, state machine, lens fallback)
./gradlew :core:test :core-testing:test

# JVM unit tests of the Android modules (ImageProxy close guarantee)
./gradlew :vision:testDebugUnitTest

# Static analysis (all modules)
./gradlew :app:lintDebug :grading:lintDebug :vision:lintDebug :camera:lintDebug

# Instrumented tests (device/emulator required)
adb connect <device>
./gradlew :app:connectedDebugAndroidTest
```

## Architecture

```
:app          Compose UI, state-machine wiring, MediaStore export
:camera       CameraX lifecycle binding, real zoom probing (Camera2
              CONTROL_ZOOM_RATIO_RANGE → focal-length fallback), capture
:vision       MediaPipe Tasks (BlazeFace + EfficientDet-Lite0), ML Kit subject
              segmentation (freeze-frame), throttled analyzer, BitmapPool,
              RGBA→upright-pooled-bitmap converter, ImageProxy close guarantee
:grading      AGSL RuntimeShader (API 33+) with packed 2D LUT texture,
              RenderEffect/ColorMatrix fallback (API 31+), full-resolution
              non-destructive exporter (trilinear LUT + grain + unsharp)
:core         Pure Kotlin: CropRect math, CoordinateMapper (0/90/180/270+mirror),
              FILL_CENTER view mapping, CropScorer (union+margin+thirds+
              face-tightness+edge-hug), .cube parser + trilinear sampler,
              look presets + LUT factory + color-matrix math, bounded Pool,
              throttle policy, state machine, zoom math, grain hash
:core-testing Pure JVM unit tests for everything above (no Robolectric)
```

### The frame loop (why it never drops or leaks)

1. `ImageAnalysis` = `OUTPUT_IMAGE_FORMAT_RGBA_8888` + `KEEP_ONLY_LATEST` on a
   dedicated executor (priority −1).
2. Every frame enters `ImageProxy.useFrame { ... }` — **closed exactly once**
   on success, on analyzer exception, always (unit-tested with a fake proxy;
   instrumented re-check on device).
3. Frames are converted into **pooled** upright bitmaps (rotation+mirror via
   pre-concatenated `Matrix`, max side 384). No Bitmap allocation in the loop
   beyond the pool.
4. Live detection is throttled to ~3.5 fps with a busy-gate (backpressure: a
   new frame is skipped while the previous inference runs — nothing queues).
5. Thermal governor (PowerManager) scales the interval 1x→4x, drops the GPU
   preview effect at SEVERE, and pauses analysis at CRITICAL.
6. When the crop is locked, analysis stops entirely (battery guardrail).

### Auto-framing decision (deterministic, unit-tested)

Union of confident subjects (FACE 1.0 / PERSON 0.8 / SEGMENT 0.6 / OBJECT 0.5
weights) + 10% breathing margin → grow-only aspect lock (capture aspect) +
min-span clamp (≥ 0.35 of frame, anti-collapse) → candidate set scored by
containment (45%) + rule-of-thirds alignment (35%) + size preference (15%) −
face-tightness (−0.12 each) − edge-hug (−0.20·touched/4). A stabilizer
promotes the candidate after 3 consecutive frames with IoU ≥ 0.55 and score ≥
0.5, smoothing output motion. Identical inputs always produce identical crops.

### The four looks

| Look | Character | Params (all serialized & round-trip tested) |
| --- | --- | --- |
| CLEAN | neutral-crisp, natural WB | contrast .06, sat .02, rolloff .15 |
| HARBOR | cool coastal, cyan-slate highlights | temp −.12, sat −.06, lift .04 |
| DUSK | warm-violet midtones, lifted shadows | temp +.14, tint +.06, lift .18 |
| PRESS | punchy editorial, crushed black, grain | contrast .22, blackPoint .05, grain .30, sharpen .55 |

GPU path (API 33+) and CPU path share one LUT factory — same tone mapping on
preview and export; the instrumented test asserts CPU-vs-AGSL midtone parity.
ColorMatrix fallback (API 31+) is derived from the same params by pure matrix
math. `.cube` 3D LUTs parse strictly (domain remap, trilinear sampling, edge
clamping) for custom looks.

## Privacy

Everything — detection, segmentation, grading — runs on-device. The app
contains no networking code, no analytics, no ads. Exports are new files in
`Pictures/AutoFramer` via scoped storage; the original capture is never
modified.
