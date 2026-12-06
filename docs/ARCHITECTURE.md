# Architecture

This document describes the current code structure and the path a file takes from capture to JPEG.

## High-level flow

```
BootReceiver / MainActivity (darkroom)
        │
        ▼
DngScanJob (JobScheduler, content trigger on MediaStore.Images)
        │  new image URI
        ▼
DngParseService (foreground IntentService, one job at a time)
        │
        ▼
DngParser.parseDocument ── TIFF/DNG tags ──► DngDocument
        │
        ├─ CFA ──────────────► legacy v5 renderer (2019 shaders)
        └─ LinearRaw ────────► rejected
        │
        ▼
Bitmap → JPEG q95 → EXIF copy → MediaScanner
```

The darkroom is an independent consumer of the same `DngDocument`: it decodes the file once, runs
the v5 demosaic/analysis/blur stages into a cached intermediate, and re-renders only the output stage
for look changes. The service and the preview never share a GL context.

The original RAW is not modified unless **Delete original** is enabled. The output folder defaults to
`DCIM/Processed` and is configurable.

## Components

| Component | Responsibility |
|---|---|
| `MainActivity` | Darkroom: preview, A/B compare, look controls, batch selection, queue dialog. |
| `SettingsActivity` | Hosts the preference fragment in the dark settings theme. |
| `ui/PreviewSession` | Owns the preview `HandlerThread`, the parsed `DngDocument` and its GL context; renders the edited and v5-reference bitmaps. |
| `ui/CompareView` | Draws the fit-centre preview with a draggable split and a full-frame reference peek. |
| `scheduler/BootReceiver` | Re-arms the scan job after boot. |
| `scheduler/DngScanJob` | Receives MediaStore changes, filters DNG candidates, starts the service. |
| `scheduler/DngParseService` | Single-threaded conversion worker with a foreground notification. |
| `parser/ByteReader` | Reads the content URI into memory and builds an `ExifInterface`. |
| `parser/TagParser`, `parser/TIFF`, `parser/TIFFTag` | Minimal TIFF/IFD reader. |
| `parser/DngParser` | Extracts sensor metadata and device overrides (`parseDocument`), renders the export, writes JPEG/EXIF. |
| `parser/DngDocument` | Parsed raw samples, embedded preview JPEG, orientation, sensor parameters, TIFF tags and the device profile shared by export and preview; builds the v5 process parameters. |
| `parser/OpcodeList` | Parses DNG opcode lists 1-3 (big-endian container) and applies gain, vignette, bad-pixel, line and table opcodes to the decoded samples. |
| `parser/LosslessJpeg` | Decodes SOF3 lossless JPEG blocks for `Compression = 7` DNGs. |
| `parser/UncompressedReader` | Expands uncompressed CFA strips (8/10/12/14/16-bit, packed as in TIFF 6.0) into the 16-bit pipeline buffer. |
| `parser/RawLevels` | Expands `BlackLevel`/`BlackLevelRepeatDim` to the CFA block and derives a neutral from `AsShotWhiteXY`. |
| `util/AtomicFile` | Writes JPEG output through a temporary sibling and renames it into place. |
| `legacy/RawConverter`, `legacy/GLCore`, `legacy/GLProgram` | Embedded upstream v5 (2019) CFA renderer, used for standard Bayer DNGs. |
| `legacy/Shaders`, `res/raw/legacy_*` | The six v5 fragment shaders and their loader. |
| `device/*` | Per-model sensor/process corrections. |

## CFA image pipeline (upstream v5)

Standard CFA DNGs are rendered by the embedded upstream v5 code under `legacy/`. It is a direct port
of the v5 `gl` package, `math/Histogram`, and the six `stage1_1` … `stage3_1` shaders, with the v5
Natural preset. The path is:

1. **PreProcess** — hot-pixel handling, black/white normalisation, optional G1/G2 balance.
   `legacy/GreenBalance` runs on the CPU before the pass: it accumulates flat Gr sites, derives the
   flatness limit from the green `NoiseProfile` (`range < 5σ`, gradient `< 3σ`), and turns a
   32x24 grid of `ln(Gr/Gb)` into `d = (a - 1) * 16` with `a = r^(-0.5 * strength)`. The map is an
   `GL_R16F` texture; the shader multiplies Gr by `a` and Gb by `1/a`, which preserves the mean
   green. Auto is the default and applies only when the median imbalance is 0.004–0.15 and the two
   sample halves agree; Off skips the estimator and keeps the v5 output byte-identical.
2. **GreenDemosaic** — directional green interpolation over the corrected raw values.
3. **ToIntermediate** — red/blue reconstruction, white balance, sensor RGB → XYZ → xyY.
4. **Analysis** — low-resolution histogram and sigma.
5. **Blur** — single luminance blur for the legacy LCE uniform (off in every look).
6. **Output** — optional linear-light channel mix, hue saturation map, sRGB gamma, v5 tone map,
   optional film emulation, optional color grade. When the output is scaled, the filtered path
   renders the tone-mapped image at full size and applies a separable tent resample (X then Y) on
   display-referred sRGB; the legacy switch keeps the previous point/box path.

It has no exposure fusion, AHE or gain-map texture stage. Its output is pixel-identical to the official
v5 APK for the same DNG and device when film emulation is off. `legacy/Shaders` expands the shared
`#include film` from `import_film.glsl`, so the v5 output shader is the only film path. The optional
file-name tag (`_Portra400`, `_Velvia50`, `_HP5Plus`) is derived from the applied profile id in
`Preferences.filmFileTag`. This is the only image path; LinearRaw is rejected by the parser.

The 2021 `StagePipeline` (`pipeline/`, `gl/`, `colorspace/`, `math/`, its shaders and
`util/ShaderLoader`) was removed. It produced a noticeably flatter, brighter image than v5 and had no
renderer-independent use.

## Enhanced noise reduction (optional)

The v5 denoiser is still the default. With **Enhanced noise reduction** on, `RawConverter` renders the
same cached intermediate through `legacy_stage3_1_fs.glsl` compiled with `PIPE_ENH`, and the sensor
stage additionally runs two half-resolution passes (`legacy_stage1_2b_fs` builds green-relative
chroma, `legacy_stage1_2c_fs` pools it). The enhanced output stage differs from v5 in four places:

1. **Chroma pooling** — `(R-G, B-G)` is pooled with luma-guided weights at a radius that grows as the
   green SNR falls, then Wiener-compressed toward the pooled mean (`w = max(0, 1 - sigma^2/var)`).
   The result is blended back to the demosaiced chroma with an SNR mask, so daylight keeps its own
   colour and only noise-dominated pixels take the pooled value.
2. **Plus-average** — v5's edge-guided plus search runs only while `z / sigma_Y < 3`.
3. **Bounded luma mean** — the noise-scaled mean moves a pixel by at most `nrDevK * sigma_Y`
   (1.5 by default) and fades out above 3 sigma.
4. **Explicit shadow tone and shadow colour** — `y' = max(y - black, 0) * (1 - strength * exp(-y'/pivot))`
   sets the black floor without desaturating, and `g(L) = mix(gain, 1, smoothstep(3, 10, L*))` trims
   chroma in the deepest shadows only (`pref_nr_shadow_sat`, default 0.5).

`PIPE_ENH` compiles at `highp`; the v5 build stays `mediump`, which is a hard requirement (mediump
darkens midtones by up to 19 L). No colour is pulled toward a fixed point anywhere in the enhanced
path: the chroma target is the local mean, never D50 or grey.

## Look model

The darkroom distinguishes questions, not sliders. `params/Base` encodes the single spectral
response as one int: none, a film profile, or a channel mix. Because the family and the id share one
value, a look cannot select Portra and Aerochrome at the same time; the invalid combination is not
representable. `params/Punch` replaces the old Natural/Boosted preset and the separate LCE switch
with four steps that set `sharpenFactor` and `histFactor` together; LCE is off in every step. The
eight hue saturation values and the three color wheels remain independent layers with different
jobs: per-hue saturation trim and a final display-referred grade.

`params/Looks` stores complete snapshots for the strip: Natural, Portra daylight, Velvia landscape,
HP5, Aerochrome, IR B&W and Teal & Orange. Applying a look writes every user-facing field. The UI
finds the active look by comparing the current `EditSettings` with the snapshots, so editing any
control simply produces Custom; there is no stored "selected preset" that can drift from the values.
Aerochrome is a diagnostic false-colour look, not a neutral profile: its channel mix maps `R' = G`,
so a red object becomes green and a blue sky becomes magenta. That colour shift is the selected
look; **Natural** with the same matrices is the neutral reference.

## Darkroom preview

`PreviewSession` parses the URI into a `DngDocument` on a `HandlerThread` named `dng-darkroom`. It
creates a preview bitmap whose long edge is clamped to 1440–2048 px, then runs the normal v5
`RawConverter` stages. Demosaic, analysis and blur are cached in the GL intermediate; every look
change calls `RawConverter.renderOutput()` with new `ProcessParams` and reads the result into the
preview bitmap. The saturation and histogram textures are reused/deleted between passes, so a
slider drag does not leak GPU textures.

The output shader has a `renderScale` uniform. Export passes `1,1` and keeps the original integer
`gl_FragCoord + outOffset` path. The preview passes `cropSize / previewSize`; with the default
filtered setting `RawConverter` renders the tone-mapped image at full size into an RGBA8 FBO, then
runs a separable tent resample (X into a `previewWidth x cropHeight` buffer, Y into the block FBO).
The legacy switch keeps the previous point/box path. The preview is therefore a look preview, but
the resample no longer aliases the residual 2-pixel green pattern into a coarse grid. Export remains
full-resolution and is pixel-identical to the pre-preview build on the same DNG.

`DngParser.extractPreview()` copies the IFD0 YCbCr JPEG preview out of the file before the SubIFD
merge drops the preview layout; `PreviewSession` decodes it with `BitmapFactory`, scales it to the
raw crop aspect and uses it as the **Default** side of the compare view. This is the image the
phone's gallery shows for a DNG. DNGs without an embedded preview leave the comparison disabled.
Both preview bitmaps are rotated by `DngDocument.orientation` before they reach the view, so a
portrait DNG does not show sideways.

The output shader has a final grade stage after `filmEmulate`. Three `ColorWheelView`s write hue,
saturation and light into `EditSettings`; `DngDocument.buildProcess` copies them into
`legacy/params/ProcessParams`; `GLProgram.setColorWheels` converts each wheel to a unit-luma RGB
tint plus an additive lift. Neutral wheels set `colorGradeEnabled = 0`, so the stage is a no-op and
export parity is preserved. Because the grade runs after film, it can also tint an HP5 or other
black-and-white look. The color panel's **Sliders** mode exposes the original eight per-hue
saturation values as a manual trim on top of the selected base; the base and the grade stay
separate layers, persisted and applied in export and background conversions.

Before the saturation map the output shader applies an optional row-major 3x3 channel mix to linear
sRGB (`channelMix`, `channelMixEnabled`). `params/ChannelMix` holds the presets and
`DngDocument.buildProcess` resolves the selected id into `legacy/params/ProcessParams`. **Aerochrome**
maps green foliage into red and blue sky into cyan; **IR color** is a milder false-colour mapping;
**IR B&W** collapses the image with a red/green-weighted, blue-negative luma so foliage is bright and
sky is black. Every row sums to one, so neutrals survive the mix, and negative results clamp to zero.
This is the shared base for future film spectral responses; **Off** uploads the identity matrix and
keeps the v5 output pixel-identical.

While a document is open, the preview holds full-resolution FP16 intermediates in addition to the
preview bitmaps; this is why the app keeps `largeHeap`. Closing or replacing the document releases
the converter and drops the raw sample array.

## DNG coverage

The parser reads the following tags:

- Image dimensions, compression, strip offsets/counts, and tile offsets/counts with their grid size.
- CFA pattern and black/white levels.
- Calibration illuminants, camera calibration matrices, colour matrices, forward matrices.
- `AsShotNeutral`, `NoiseProfile` (parsed), `DefaultCropOrigin/Size`.
- `OpcodeList1/2/3`: gain maps, radial vignette, bad-pixel constant and lists, per-row/column deltas and scales, `MapTable` and `MapPolynomial`. `WarpRectilinear` is parsed and used only when it is the identity; fisheye, `TrimBounds` and `WarpRectilinear2` are parsed and skipped.
- `Model`, plus EXIF fields such as focal length, aperture, exposure time, and ISO.

Known limitations:

- Uncompressed (`Compression` 1) and lossless JPEG (`Compression` 7, SOF3) strips or tiles are
  supported. Uncompressed samples may be 8, 10, 12, 14 or 16-bit; packed samples use the TIFF 6.0
  most-significant-bits-first layout with a byte-aligned row start. A lossless JPEG block may
  interleave several components per JPEG pixel; the decoded samples are a flat row-major stream
  wrapped at the block row width. Only Bayer CFA data has a renderer: LinearRaw
  (`PhotometricInterpretation` 34892), `SamplesPerPixel` > 1 and other photometric interpretations
  are rejected up front. Other compression values are rejected. `ActiveArea` sets the default crop and
  `BlackLevelRepeatDim` is expanded, but `DefaultScale` is not interpreted. A non-identity
  `WarpRectilinear`, fisheye, `TrimBounds` and `WarpRectilinear2` are skipped with a log entry rather
  than applied. Opcode values are evaluated against the decoded samples, so for a file with a
  `LinearizationTable` OpcodeList1 runs after the table expansion instead of before it.
- Only little-endian (`II`) TIFF files are accepted.

These are parser limitations, not camera-specific bugs. Improvements should include tests and real sample
files.

## Threading and lifecycle

- `DngScanJob.onStartJob` runs on the JobScheduler thread and starts `DngParseService`.
- `DngParseService` is an `IntentService`, so conversions are serialised on one worker thread.
- The export GL context is owned by `GLCore` for the duration of one conversion.
- The darkroom GL context is owned by `PreviewSession` and lives on its own `HandlerThread`; close
  and document switches are posted to that thread, so no GL call runs on the UI thread.
- A foreground notification reports progress; the notification channel is created by `MainActivity`.
- The app declares `largeHeap` because the pipeline holds several full-resolution FP16 textures.

## Colour and device profiles

`legacy/RawConverter` builds a sensor → XYZ matrix from the DNG colour matrices and calibration
illuminants, interpolating between the two reference illuminants. `DeviceMap` applies optional per-model
overrides for colour matrices, saturation, and gain maps. The generic profile is used when the model is
not listed.

## Output

`DngParser` encodes the bitmap at quality 95 into a private cache JPEG first, writes EXIF there, and
then copies the finished file to the output path through `util/AtomicFile`. Working in the cache keeps
`ExifInterface` independent of external-storage read permissions and avoids reopening the final file.
`AtomicFile` still writes a temporary sibling and renames over the final path only after the copy
returns true; a failed encode, metadata write, or copy deletes the temporary file and throws, so the
final path never contains a partial JPEG. EXIF includes orientation, date/time original, make/model,
software, resolution, focal length, aperture, exposure time, ISO, flash, metering, white balance, lens
and GPS when the DNG carries them. Output naming is handled by `util/Path`.

Memory: the full DNG file buffer is released after the TIFF tags and raw samples are copied out, and
the raw array is dropped after its one-time texture upload. The original file bytes are not needed by
the pipeline, and `ExifInterface` keeps its parsed metadata independently, which keeps the peak below
the sum of the file, raw array, bitmap, and GL textures.

## Resources and localization

Display text is resolved from resources, never from literals in code or persisted values:

- `values/strings.xml` — default (English) UI text, including notification and error messages.
- `values/strings_prefs.xml` — SharedPreferences keys. Every entry is `translatable="false"`, because
  `GlobalPreferences.apply` reads keys with `Resources.getString`; a localized key would silently point
  at a different preference.
- `values/config.xml` — functional defaults such as the output path and the post-processing enum value;
  these are `translatable="false"` as well. `post_processing_preset_names` stays untranslated as an
  array but references translatable strings, so the list itself is localized while its values are not.
- `values-ru/strings.xml` — Russian UI text.

`util/LocaleHelper` stores the selected language (`system`, `en`, `ru`) under a non-translatable
preference key and wraps the base context with `createConfigurationContext`. `MainActivity` and
`DngParseService` override `attachBaseContext` and call it, so the settings UI and the foreground
notification use the same locale. The picker is a `ListPreference` in `preferences.xml`; changing it
persists the value, refreshes the notification channel name, and recreates the activity. No global
`Locale.setDefault` override is used, so number and date parsing keep the platform defaults.
