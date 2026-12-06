<p align="center">
  <img src="docs/assets/banner.svg" alt="DNG Processor 26" width="100%">
</p>

<p align="center">
  <a href="https://github.com/INVSE/DNGProcessor26/actions/workflows/android.yml"><img src="https://github.com/INVSE/DNGProcessor26/actions/workflows/android.yml/badge.svg?branch=dev" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-LGPL--3.0-blue.svg" alt="License: LGPL-3.0"></a>
</p>

**Bayer CFA DNG in, JPEG q95 out, on the GPU.** One renderer: the upstream v5 pipeline. No network
permission, no telemetry, no fallback path.

DNG Processor 26 is a small Android application for developing Bayer CFA DNG files. It is not a
general-purpose RAW editor, and it does not try to become one. The scope is one conversion path,
verified against the official v5 APK, with the parser extended where the DNG container turned out to
be more interesting than the original code assumed.

| | |
|---|---|
| Platform | Android 7.0+ (API 24), OpenGL ES 3.0 |
| Input | Bayer CFA DNG — uncompressed or lossless JPEG |
| Output | JPEG q95, EXIF copied, original kept |
| Renderer | upstream v5, embedded under `legacy/` |
| Network | none; no `INTERNET` permission declared |
| License | LGPL-3.0 |

## Design constraints

**One renderer.** Every image goes through the official upstream v5 release (2019-03-26). It is the
only image path in the APK. The 2021 `StagePipeline` is deleted, not disabled — it produced a
brighter, flatter image, and keeping it as a fallback would have meant maintaining two colour
pipelines forever.

**Parity is measured, not assumed.** On the Sony SOG05 reference DNG the output is pixel-identical to
the official v5 APK: mean RGB `70.9 / 63.0 / 47.5`, `meanAbs = 0`, `max = 0`. That number is the
reason this fork exists in its current shape.

**Reject, don't substitute.** LinearRaw has no v5 renderer, so it is rejected with a `ParseException`
instead of being quietly routed somewhere else. Same for `SamplesPerPixel > 1` and other non-CFA
photometric interpretations. An explicit error is better than a plausible-looking wrong image.

**Offline by construction.** The app declares no `INTERNET` permission. There is no analytics SDK, no
crash reporter, no update check. The only thing it talks to is the file system.

## The pipeline

```text
DNG
 │
 ▼
TIFF / DNG parsing          DngParser → DngDocument
 │
 ▼
CFA validation              reject anything without a v5 path
 │
 ▼
PreProcess
 │
 ▼
GreenDemosaic
 │
 ▼
ToIntermediate
 │
 ▼
Analysis
 │
 ▼
Blur
 │
 ▼
v5 ToneMap
 │
 ▼
JPEG · quality 95           EXIF copied, atomic rename
```

Film emulation is optional and runs after the v5 tone map, on display-referred sRGB: Portra 400,
Velvia 50, HP5 Plus. Off by default. An optional filename tag appends the stock, e.g. `_Portra400`.

An optional **G1/G2 balance** stage (Settings → Pipeline) equalises the two green sites on sensors
whose halves differ. **Auto** is the default: it measures the per-file imbalance from flat areas and
calls the `NoiseProfile` noise model before applying anything, so a balanced sensor stays
pixel-identical to v5; **Off** forces that reference path. A built-in 32x24 map keeps the correction
smooth across the frame.

## Darkroom

The app opens into a darkroom rather than a settings list. Pick one or more DNGs — or open one from a
file manager — and the selected file is decoded once, then rendered through the same embedded v5
output stage at screen resolution. **Open** in the top bar (also in the overflow menu) replaces the
loaded file at any time.

- **A/B against the phone preview.** The left side is the JPEG preview embedded in the DNG — the
  image the phone's gallery shows — and the right side is the app's conversion. Drag the orange
  divider to compare, or use **A/B** / **Hold for default**. If a DNG has no embedded preview, the
  comparison controls are disabled. Pinch to zoom; the **1:1** chip maps one preview pixel to one
  screen pixel and drag pans the crop. **Fit** returns to the whole frame.
- **Color balance.** The color panel is collapsed by default. Open it to choose **Wheels** — three
  large Capture One-style wheels for shadows, midtones and highlights, one per row, each with hue,
  saturation and a separate light slider — or **Sliders**, the original eight per-hue saturation
  controls. The grade is applied after film emulation, so it also tints black-and-white looks. All
  values are persisted and used by background conversions.
- **Looks.** A strip of complete looks — Natural, Portra day, Velvia land, HP5, Aerochrome, IR B&W,
  Teal & Orange — writes every parameter at once. Editing any control clears the selection and
  leaves a Custom state. Looks re-render only the output stage from the cached
  demosaic/analysis/blur intermediate. On the emulator with host GPU a look change takes 40–80 ms;
  the first preview of a 12 MP DNG takes a few seconds.
- **Base and Punch.** **Base** is one exclusive choice — none, a film, or a channel mix — so two
  spectral responses cannot stack. **Punch** folds the old Natural/Boosted preset and the LCE
  switch into one Off/Soft/Standard/Strong macro; LCE stays off. The eight per-hue sliders remain
  under **Color balance → Sliders** for manual work.
- **Channel mixer.** **Aerochrome**, **IR color** and **IR B&W** presets apply a 3x3 linear-light
  mix before saturation, so foliage, sky and neutrals can be re-mapped the way a false-colour or
  infrared film does. The stage is a base for further film responses; **Off** is a no-op.
- **Batch.** The picker accepts several files; **Process** applies the current look to all of them.
  The overflow menu shows the in-session queue and the last error.
- **Full-quality export.** The preview is a screen-resolution look preview. **Process** runs the same
  pipeline at full resolution. On the test DNG the export is pixel-identical to a build without the
  preview (mean absolute difference 0, max 0).

Output folder, EXIF-affecting options and **Delete original** live in the overflow menu. Enabling
**Delete original** asks for confirmation first.

Fresh installs start with background processing, the `_DNGP` suffix and durable writes on; **Delete
original** off; Natural mode, noise reduction and the forward matrix on; local contrast, the gain map
and film emulation off.

## DNG support

| Feature | Status |
|---|---|
| Uncompressed CFA | 8 / 10 / 12 / 14 / 16-bit, strip-based |
| Lossless JPEG (`Compression = 7`) | SOF3 strips and tiles, multi-component interleave |
| Packed samples | TIFF 6.0 MSB-first, byte-aligned row starts |
| Opcode lists 1–3 | gain, vignette, bad pixels, row/column delta and scale, map table, map polynomial |
| EXIF | preserved |
| Byte order | little-endian (`II`) only |
| Non-identity warp, fisheye, `TrimBounds` | parsed, skipped, logged |
| LinearRaw, `SamplesPerPixel > 1`, non-CFA photometric | rejected |
| BigTIFF | not supported |

The parser is the part that grew the most. Lossless JPEG decoding for strips and tiles, packed 12-bit
uncompressed samples, and opcode lists 1–3 are all in `parser/`, covered by JVM tests and by real
camera files where possible.

## Developer tooling

The repository carries tools that are deliberately **not** shipped in the Android app. They are
development instruments, and they are documented as such.

### `dng-check` — a DNG/TIFF structure checker in Haskell

Most Android DNG readers are validated by "it opened on my phone". That is not a test. `dng-check`
walks a DNG the way a strict TIFF/DNG reader must and reports structural defects and metadata
combinations the current pipeline cannot handle. It is the spec oracle for the parser.

It does not decode pixels. It checks the container: header, IFD graph, value ranges, required DNG
tags, CFA/black-level rules, strip/tile layout, opcode lists, and app-specific limitations. Output is
available as a human report, one JSON object, or a canonical tag dump that can be diffed against
`DngParser`.

```bash
# build in Docker, no host GHC required
docker run --rm --user "$(id -u):$(id -g)" -e HOME=/tmp \
  -v "$PWD/tools/dng-check":/src -w /src haskell:9.4.7-slim \
  ghc -O2 -optl-s -outputdir /tmp/build -o dng-check dng-check.hs

./dng-check photo.dng              # report
./dng-check --json photo.dng       # machine-readable
./dng-check --strict photos/*.dng  # warnings become exit 1
```

Exit codes: `0` clean, `1` warnings under `--strict`, `2` structural errors or unreadable file.
CI builds it with GHC 9.4.7 and runs a 16-case synthetic fixture suite in a separate job. See
[`tools/dng-check/README.md`](tools/dng-check/README.md).

### Reference renderer

`tools/reference/` holds a Docker image with LibRaw's `dcraw_emu` and ImageMagick. `render.sh`
produces linear 16-bit and sRGB TIFF references for a DNG; `diff.py` compares linear-light PPMs with
PSNR, max error and CIEDE2000. It is a comparison harness for colour work, not part of the build.

### Tests

95 JVM tests (`./gradlew testDebugUnitTest`) cover the parser, the lossless JPEG decoder, atomic
output and related logic, including a real Pixel 4a lossless-JPEG tile. Image-quality regressions are
still checked by hand against the v5 APK and a reference DNG.

## Build

| Requirement | Version |
|---|---|
| JDK | 11 |
| Android SDK platform | 28 |
| Build tools | 29.0.2 |
| Gradle / AGP | 6.1.1 / 4.0.1 |

```bash
git clone https://github.com/INVSE/DNGProcessor26.git
cd DNGProcessor26

export ANDROID_HOME=/path/to/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties

chmod +x gradlew
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

APK: `app/build/outputs/apk/debug/DNGProcessor-debug.apk`. Release builds are unsigned.

CI installs SDK packages under JDK 17 (current `sdkmanager` refuses JDK 11), then switches to JDK 11
for Gradle 6.1.1 / AGP 4.0.1. It runs the debug build, the JVM tests and the separate `dng-check` job.

## Install

1. Take the APK from [Releases](https://github.com/INVSE/DNGProcessor26/releases/latest).
2. Uninstall the official v5 / F-Droid build first — different signing key. The fork APK is signed
   with the project debug key; it is a test build, not a store artifact.
3. Grant storage access and choose an output folder.

Application ID: `amirz.dngprocessor`.

## Known limitations

- Little-endian TIFF/DNG only. Uncompressed CFA is strip-based. LinearRaw, BigTIFF and
  `SamplesPerPixel > 1` are rejected. `DefaultScale` is not interpreted.
- Sample-space opcode lists are applied. Non-identity warp, fisheye and `TrimBounds` are skipped.
- The scanner marks a file as seen before conversion; a failed conversion is not retried
  automatically. Use **Select manually**.
- The v5 renderer holds several full-resolution FP16 textures and uses `largeHeap`. Very large images
  can still hit `OutOfMemoryError`.
- Legacy shared storage with `WRITE_EXTERNAL_STORAGE`; scoped storage for API 29+ is not adapted.
- v5 output is often darker than the OEM JPEG. That is the chosen renderer, not a bug.
- No automated image-quality gate. Shader or colour changes still need a real device and a real DNG.

These are documented rather than hidden behind fallback behaviour.

## Project layout

```text
app/
  src/main/java/            parser, v5 renderer, app
  src/main/res/raw/         v5 shaders and the film include
  src/main/res/xml/         preference screen
  src/test/                 JVM unit tests
  src/androidTest/          device instrumentation tests
docs/                       architecture, testing notes, README assets
tools/dng-check/            Haskell TIFF/DNG checker — developer tool, not shipped
tools/reference/            Docker reference renderer and image-diff metrics — not shipped
.github/                    CI, issue templates, PR template
```

## Upstream and lineage

DNG Processor 26 is a maintenance and development fork of
[amirzaidi/DNGProcessor](https://github.com/amirzaidi/DNGProcessor).

- Upstream `dev` at `29a188b` (2021-04-18); its 2021 pipeline is not used here.
- F-Droid version `5`, built from the `v5` tag (2019-03-26), is the rendering reference.
- The fork adds the filename normalisation, lossless JPEG and opcode support, atomic output, the
  darkroom, documentation and CI. Upstream rendering code and third-party components keep their
  respective licences and attributions.

## Contributing

See [`CONTRIBUTING.md`](CONTRIBUTING.md) and [`docs/TESTING.md`](docs/TESTING.md). A useful bug report
has the device model, Android version, app version, reproduction steps, `adb logcat` from
`DngParseService` / `DngParser` / `DngScanJob` — and, ideally, the DNG that failed.

## License

[LGPL-3.0](LICENSE). Third-party notices are in [`THIRD_PARTY.md`](THIRD_PARTY.md).
