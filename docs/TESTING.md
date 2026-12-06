# Testing

Three layers are used: JVM unit tests for pure parsing/output code, a standalone TIFF/DNG container
checker, and a manual device smoke test for the OpenGL pipeline. CI builds the APK, runs the JVM unit
tests, and builds and tests `dng-check` on every push to `dev` and every pull request.

## JVM unit tests

```bash
./gradlew testDebugUnitTest
```

Covered:

- `util/OutputNameTest` — `.dng`/`.jpg` extension rules, the `_DNGP` suffix, null/empty names, path
  separators from provider names, non-ASCII names, and preserving an existing JPEG name.
- `util/AtomicFileTest` — temporary-file write, replacement of an existing target, missing directory,
  writer failure, rename collision, and preservation of the previous output.
- `parser/TIFFTagTest` — byte/undef and unsigned integer arrays, double arrays, string rendering,
  numeric-list truncation, and missing-tag exceptions.
- `parser/CFAPatternTest` — all four Bayer layouts plus unknown, wrong-length, and null patterns.
- `parser/ByteReaderTest` — little- and big-endian buffer wrapping without copying.
- `parser/UncompressedReaderTest` — 8/16-bit rows, strip coverage, short strips, and the
  `LinearizationTable` path.
- `parser/Packed12Test` — packed 12-bit rows: even and odd widths, several strips, a linearisation
  table, and truncated strips.
- `parser/PackedWideBitsTest` — packed 10- and 14-bit rows: roundtrip against an independent packer,
  odd widths, single-sample rows, several strips, boundary values, row padding, and short data.
- `parser/RawLevelsTest` — `BlackLevel` expansion for `BlackLevelRepeatDim`, crop resolution, and the
  `AsShotWhiteXY` neutral.
- `params/ProcessParamsTest` — neutral defaults and the film-profile ids shared with the shader.
- `legacy/GreenBalanceTest` — the `pxType` table for all four Bayer layouts, GBRG/RGGB imbalance
  detection with the expected `d` map, a balanced sensor returning `SMALL`, rejection of a
  non-Bayer CFA and of texture-only frames, and forced mode on a sub-threshold imbalance.
- `parser/LosslessJpegTest` — SOF3 lossless JPEG decoding: 8/12/16-bit samples, predictors 1–7, byte
  stuffing, point transforms, restart markers inside rows and on row boundaries, interleaved
  multi-component scans, `SSSS = 16`, 12-bit edge values, truncated/invalid streams. Includes a real
  256x256 tile from a Pixel 4a `Compression = 7` DNG (see `THIRD_PARTY.md`).

`./gradlew testDebugUnitTest` currently runs 118 tests.

## Device instrumentation tests

```bash
./gradlew assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/DNGProcessor-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell pm grant amirz.dngprocessor android.permission.WRITE_EXTERNAL_STORAGE
adb shell am instrument -w amirz.dngprocessor.test/android.support.test.runner.AndroidJUnitRunner
```

Covered: `Path.processedPath` directory creation, `.DNG` → `.jpg` naming, the suffix preference,
preserving an existing `.jpg` name; and `LocaleHelper` language persistence/fallback plus
`wrap()` locale configuration. Six device tests. They write only under
`DNGProcessorTest-<timestamp>` and delete it afterwards.

## dng-check (dev only)

`tools/dng-check/` contains a small Haskell program that validates the TIFF/DNG container against the
specification. It is the independent oracle for parser work: the app's own reader cannot be used to
decide whether a file is malformed. It does not decode pixels and is **not shipped in the APK**; the
app keeps its offline, dependency-free runtime.

It checks byte order, the IFD graph, entry types and offsets, truncated files, strip/tile layout,
compression codes, required DNG tags, colour-matrix/white-balance presence, CFA and black-level rules,
active area and crop ranges, and opcode lists (always big-endian, even in a little-endian TIFF). The
`APP-*` codes flag valid DNG features the app parser does not handle, such as LinearRaw or
non-LJPEG tiles.

Build and test with Docker, so no host GHC is required:

```bash
cd tools/dng-check
make build    # or the docker run from the tool's README
make test
```

Usage:

```bash
./dng-check photo.dng                 # human-readable report
./dng-check --json photo.dng          # one JSON object per file
./dng-check --summary photo.dng       # canonical tag dump, for diffing
./dng-check --strict photos/*.dng     # warnings make the exit code 1
```

Exit codes are `0` clean, `1` warnings under `--strict`, and `2` structural errors or an unreadable
file. The fixture suite (`test/gen_fixtures.py` plus `test/run-tests.sh`) writes synthetic little- and
big-endian DNGs and asserts both exit codes and issue codes. See `tools/dng-check/README.md` for the
full check list and limits.

## Device smoke test

Requirements: a debug build, `adb`, and a DNG with `Compression = 7` (lossless JPEG) or an
uncompressed 16-bit DNG.

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/DNGProcessor-debug.apk
adb push sample.dng /data/local/tmp/sample.dng
adb shell "cat /data/local/tmp/sample.dng | run-as amirz.dngprocessor sh -c 'cat > files/sample.dng'"
adb shell run-as amirz.dngprocessor /system/bin/am start-foreground-service --user 0 \
  -n amirz.dngprocessor/.scheduler.DngParseService \
  -d file:///data/user/0/amirz.dngprocessor/files/sample.dng
adb logcat -s DngParseService DngParser AndroidRuntime
```

The debug build accepts this because the service is started as the app UID; the service itself is not
exported. A release build has to go through the normal MediaStore scan flow.

Expected result: `DCIM/Processed/sample.jpg` exists, is a valid JPEG at the `DefaultCropSize`
dimensions, and `DngParser` logs the four v5 render steps plus the save. `adb logcat | grep -E 'GL_INVALID|
GL_OUT_OF_MEMORY'` should be empty. Run the same file twice and compare the output: the pipeline is
deterministic for identical input.

Note for emulators: a software GL implementation may return a black image even though every shader
compiles and every stage runs. Use a hardware-accelerated emulator (`-gpu host`) when validating image
content; a black JPEG from `-gpu swiftshader_indirect` is an emulator limitation, not a parser result.

## Darkroom preview and A/B

Use a hardware-accelerated emulator or a physical device. The preview thread logs its timings under
the `PreviewSession` tag.

On a clean install, Settings should show background processing on, **Delete original** off, the
`_DNGP` suffix on, durable writes on, the forward matrix on and the gain map off; the darkroom should
show Natural, noise reduction on and local contrast off.

1. Install and open a DNG:

   ```bash
   adb install -r -g app/build/outputs/apk/debug/DNGProcessor-debug.apk
   adb shell am start -a android.intent.action.VIEW \
     -d content://media/external/images/media/<id> -t image/x-adobe-dng -f 1 \
     -n amirz.dngprocessor/.MainActivity
   ```

2. Wait for `PreviewSession: first preview in … ms`. On a 12 MP DNG the first preview takes a few
   seconds (decode dominates); later look renders should log `look render in … ms` in the 40–80 ms
   range on the test emulator.
3. Drag the orange divider. The left side is the JPEG preview embedded in the DNG (what the phone
   gallery shows); the right side is the app's conversion. Some difference is expected: the phone
   preview is camera-processed, the right side is the app's tone map.
4. Select **HP5 Plus**. The right half turns black and white while the left stays colour. Select
   **Off** again and confirm the seam disappears.
5. Tap **1:1**. The preview crops to native preview pixels and the chip changes to **Fit**. Drag the
   image to pan the crop; tap **Fit** to return to the whole frame. Pinch should zoom smoothly and
   reset the chip to **1:1**.
6. Open **Color balance**, choose **Wheels**, drag the **Highlights** wheel to a warm hue at the rim
   and move its light slider left. The bright areas on the right should warm up and lose some
   brightness. Drag the wheel back to the centre and the light slider to `+0.00`; the effect must
   disappear. The persisted values can be checked with
   `run-as amirz.dngprocessor cat shared_prefs/amirz.dngprocessor.xml`.
7. Choose **Sliders** and drag **Red** to `2.00`; the right half warms up. Switch back to **Wheels**
   and confirm the wheel values are unchanged.
8. Press **Process**. `DngParseService` logs the four v5 steps and writes
   `DCIM/Processed/<name>.jpg`. The notification and the top status show the conversion.

### Export parity

The preview changed the renderer plumbing, so the export needs a pixel check against a build without
it:

1. Build the `dev` commit before the darkroom work and install it. Reset the app data so the look is
   the default Natural/Off.
2. Convert the same DNG (`run-as … am start-foreground-service`, as above) and pull the JPEG.
3. Install the darkroom build, reset the look to Off/Natural with all three wheels centred, light
   `+0.00` and the eight per-hue sliders at `1.00`, convert again, pull.
4. Compare decoded pixels, not file hashes: EXIF rational offsets and thumbnail data can differ
   between runs, while the scan data must be identical. A small Java `ImageIO` comparison is enough;
   the expected result is `changed=0 maxdiff=0`.

## Noise-fit unit test

`parser/NoiseFitTest` (in `app/src/test/java/amirz/dngprocessor/legacy/`) builds a synthetic raw frame
with known shot/read coefficients and checks that the calibration recovers them, that bad arguments are
rejected, and that the output is never negative. It also pins the two bugs found while writing it: the
scan must visit all four CFA phases, and a median-based sigma misreads scene texture as noise.

## Hold-out frames

The enhanced NR was fitted on `20241127_164822`, `20261011_142913` and `20251110_081150`. Three frames
are kept out of that set for verification: `20260917_154935`, `20261007_114754` and
`20261011_095749` (different sensor). They are rendered against an NR-off reference of the same frame
and checked with the metric battery in `tools/` (bias, clip, dE16, dark-quarter cast, saturation ratio,
texture HF, edge MTF).

## Rule-liveness guard

`tools/liveness-guard.sh <worktree> <baseline-night.jpg>` compiles each gated NR mechanism out
(plus-average, chroma pass, luma rule) in throwaway copies of the tree, builds them, and instructs the
operator to render one noise-dominated frame and compare hashes. A rule whose removal leaves the output
byte-identical is reported as inert and the check fails. It exists because a probe-gated rule once sat
dead while every report claimed it worked; it must be run for any build that touches the enhanced path.
Nothing from the guard ships in the APK.
