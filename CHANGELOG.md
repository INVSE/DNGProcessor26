# Changelog

All notable changes to this fork are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.0.0/). Versions are `26 v<MMDD>` with a
date-based, monotonically increasing `versionCode` (`YYMMDD`).

## [Unreleased]

### Added

- **Enhanced noise reduction** (`Enhanced noise reduction` switch, off by default). A second output
  stage renders through a soft-weighted pipeline: a green-noise model drives a half-resolution chroma
  filter, an edge-guided plus-average runs only where the signal is below its own noise, and a bounded
  luma mean removes remaining grain while preserving the local mean. On the reference frames the
  enhanced path matches the v5 denoiser on luma noise (synthetic rms 1.34 / 1.13 / 0.91 against v5's
  1.33 / 1.13 / 0.90 at k = 8 / 16 / 32) and reduces low-frequency colour error by 21-32 %.
- **Deep-shadow colour** (`pref_nr_shadow_sat`, default 0.5). An explicit gain on the signal,
  `g(L) = mix(gain, 1, smoothstep(3, 10, L*))`, applied after the denoiser. Midtones and highlights
  are untouched by construction; the default halves chroma below L* 3 to calm colour mottle in
  near-black areas. Setting it to 1.0 keeps the signal unmodified.
- **Explicit shadow tone** for the enhanced path: `y' = max(y - black, 0) * (1 - strength * exp(-y'/pivot))`
  with defaults 0.41 / 0.03 / 0.0005. It replaces the v5 desaturation crush as the black-floor
  mechanism, so the enhanced path no longer desaturates the shadows to reach the reference clip.

### Changed

- **Green balance accepted as a documented deviation.** The Gr/Gb imbalance is real and the estimator
  is accurate: a known-map test on the GRBG phase recovers a synthetic 0.95-1.05 radial map to 0.21 % sd
  in both flat and textured regions, and on real frames the two green lattices differ by ~9 % (Gb/Gr
  0.915-0.966 across four sky windows). The 20x crosshatch acceptance is not met: in the image domain the
  0.5 cyc/px amplitude falls 3.3x / 2.3x at 1:1 in true sky, because that energy is dominated by scene
  texture and demosaic structure rather than by the gain mismatch. Two metrics answer two questions -
  lattice equalisation is exact (ratio -> 1.000 by construction), rendered crosshatch attenuation is 3.3x -
  and the acceptance must name which one it uses.

- The enhanced output stage uses `highp` precision; the v5 build keeps `mediump`. Forcing the
  enhanced stage to `mediump` darkens midtones by up to 19 L, so the split is required, not cosmetic.
- The chroma filter reconstructs `(R-G, B-G)` from a half-resolution pool and blends back to the
  demosaiced value with an SNR mask, instead of replacing it. The previous substitution cost 45 % of
  daylight texture and up to 5 units of colour error; the blend restores texHF 1.01 and MTF 101 %
  while keeping the shadow chroma gain.

### Known limitations

- **Deep-shadow colour structure: cause proven, correction not shipped.** A lens-cap frame settles the
  mechanism. The sensor carries a per-channel black pedestal: at matched exposure (ISO 640, 0.1 s) G2 sits
  **+0.236 DN** above G1 with R and B ~0.17 DN below, and tile-mean drift is only **0.14-0.38 DN**, so the
  earlier "~2 DN tile drift" reading is withdrawn. The G1/G2 **ratio is stable to 0.16 %** across captures
  (0.8947 and 0.8961) while the **absolute pedestal is not** (frame mean 3.85 DN vs 2.01 DN), so fixed
  offset tables and calibration files are not viable.
- The correction was verified per frame: with the matched offsets, the night dark-quarter cast moves from
  b* -3.02 to **-0.81**, the LF chroma from 3.21 to **0.87** and dE16 to **1.41**. It cannot ship as-is: it
  degrades frames whose pedestal differs (day dE16 0.54 -> 1.21, ISO 64 0.18 -> 1.02), and it competes with
  the shadow tone curve for the same black floor - the reference clip (2.4-2.6 %) is reachable only with the
  curve effectively off, and b* stays at -0.88 there.
- Free estimation from the crop margins is refuted: `ActiveArea` covers the whole 4288x3216 array and the
  8-px margins carry scene light (day frame: top strip 1.7x the core), with the dark-frame margins sitting
  0.2-0.5 DN *above* the core rather than at zero.
- **Rectification inflates the measured pedestal.** Roughly half the dark-frame samples sit at exactly
  0 (zero fraction 48-59 %), and a rectified Gaussian would give mean/sigma = 0.399 against the measured
  0.60-0.70, so about 40 % of each channel mean is clipping rather than offset. The true offsets are
  +1.56-1.82 DN (first frame) and +0.64-0.84 DN (second), and G2 carries both the largest offset and the
  largest sigma (10-15 % above G1) - the green imbalance is offset *and* noise, not one of them. The applied
  correction results above stand; what changes is the estimator: a per-channel black point must be fitted
  from the histogram (percentile), not read as the mean, which is exactly what the disabled noise-fit
  helper attempts.
- **Shipping status: not shipped.** `pref_nr_shadow_sat = 0.5` remains the mitigation (night cast
  +0.67 / -1.86, clip 3.95 %, dE16 1.85). The pedestal correction is a documented future feature that needs
  per-frame sourcing - in-app dark capture, or a per-frame statistical estimator from near-black scene
  pixels, which is untested.
- Supporting note on the noise model: the DNG NoiseProfile is not a reliable sigma source. It over-predicts
  by 13 % in bright sky (15.3 vs 13.5 DN) and mis-predicts in the dark by +24 % and -26 % on the two dark
  frames (measured 5.55 and 3.28 DN), which is why `MEASURE_NOISE` stays false.
- Per-pixel identity between GPUs is not achievable. The same APK differs by up to 44 levels (night)
  and 78 (day) between an Adreno 660 phone and an emulator's software GL, on 89-96 % of pixels, while
  the metric battery agrees closely (dE16 0.05 night / 0.16 day, cast within 0.2, saturation
  0.997-1.000). Parity criteria are scoped to one device and one build; they are not cross-device
  guarantees.
- The enhanced path is not bit-identical to the v5 path with noise reduction off; the difference is
  a rendering-precision effect of the same order as the 3-LSB nuance already present between v5
  builds.


### Changed

- A rejected DNG now reports why: parser failures use a dedicated toast instead of the generic
  "Could not load", and LinearRaw files say that the renderer is CFA only.
- Fresh installs now default to Natural with noise reduction and the forward matrix on; local
  contrast, the gain map and film emulation stay off.

### Fixed

- Boolean preference defaults were compared against `1`, but Android stores a
  `true` bool resource as `-1`. On a clean install **Noise reduction** and **Local contrast** were
  therefore off while the settings UI showed them on. The defaults now load correctly, and the
  export is pixel-identical to the pre-darkroom build with both enabled.
- Film emulation was only wired into the LinearRaw `StagePipeline`; standard CFA DNGs rendered by
  the v5 path ignored the setting. The v5 output shader now includes the shared
  `import_film.glsl` and receives the `filmProfile` uniform, so background and manual conversions
  apply the selected look. With **Off** the shader returns the pixel unchanged, keeping the v5
  output identical.
- Narrow phones and enlarged system fonts no longer push the overflow menu off-screen: the
  **WATCHING** word is hidden below 380dp (the status dot stays) and mode chips switch to a compact
  single-line style. Top-bar actions and the **Color balance** header have 48dp tap targets, and the
  menu has an accessibility label.
- Opening a new DNG or a preview error now clears the previous preview instead of leaving the old
  image behind the spinner or error. Choosing a language in Settings closes the list and recreates
  the UI immediately.

### Added

- **G1/G2 green balance with an Auto mode.** Some sensors do not give the two green sites the same
  response; the v5 demosaic treats them as equal and leaves a 2-pixel crosshatch. Per file, the
  estimator accumulates locally flat Gr sites, derives flatness from the `NoiseProfile` instead of
  a fixed percentage, and builds a 32x24 map of `d = (a - 1) * 16`. Stage 1.1 applies `a` to Gr and
  `1/a` to Gb. Auto is the default and applies only above a measured imbalance; Off keeps the v5
  output byte-identical, and On forces full strength for debugging. On a synthetic flat field the
  2-row stripe metric fell from 7.39 to 0.00, and a balanced frame stays bit-identical with Auto and
  Off. Controls: **Settings → Pipeline → Green channel balance**.
- **Filtered preview resampling.** When the preview renders below the intermediate resolution, the
  output now goes through a full-size tone-map pass and two separable tent passes (X, then Y) on
  display-referred sRGB instead of point or box sampling. The kernel half-width is
  `max(scale, 1)` source pixels. **Settings → Pipeline → Preview resampling** can switch back to
  the legacy path; the full-size export is 1:1 and unchanged.
- **Channel mixer.** A linear-light 3x3 mix runs before the saturation map and exposes
  **Aerochrome**, **IR color** and **IR B&W** presets for the darkroom and background conversions.
  Aerochrome turns foliage red and the sky cyan; the infrared presets approximate a B&W IR filter
  pack and a milder false-colour film. The matrix rows preserve neutrals, and **Off** keeps the v5
  output pixel-identical.
- **Darkroom screen.** The app now opens into a single darkroom instead of a settings list: the
  loaded DNG is rendered through the v5 output stage at screen resolution, with a strip of complete
  looks, one base switch, three-way color balance and a punch macro. Look changes re-render only
  the v5 output stage from a cached intermediate; a look change takes 40–80 ms on the test
  emulator, while the first preview of a 12 MP DNG takes a few seconds.
- **Color balance wheels.** Shadows, midtones and highlights each get a hue/saturation wheel and a
  light slider. The grade is applied after film emulation, so it also tints black-and-white looks.
  Values are stored in preferences and used by background conversions.
- **Preview zoom.** Pinch the live preview to zoom. The **1:1** chip maps one preview pixel to one
  screen pixel and a one-finger drag pans the crop; **Fit** returns to the whole frame.
- **Open stays available.** A permanent **Open** action in the top bar (also in the overflow menu)
  replaces the loaded DNG without restarting the app.
- **Live A/B against the phone's DNG preview.** The left side is the JPEG preview embedded in the
  DNG — the image the phone's gallery shows — and the right side is the app's conversion. Drag the
  orange divider, use **A/B** to toggle the split, or hold **Hold for default** to see the reference
  full-frame. DNGs without an embedded preview disable the comparison controls.
- **Batch selection and queue.** The picker accepts several DNGs; **Process** applies the current
  look to all of them. The overflow menu shows the in-session queue with per-file state and error
  text.
- **First-run explanation.** Storage access is requested from the empty state with a short
  explanation instead of a bare system dialog at launch. Opening a DNG from a file manager is
  supported through `ACTION_VIEW`.
- **Delete-original confirmation.** Enabling **Delete original** now warns that successfully
  processed DNGs will be removed and requires confirmation.
- **Settings → Pipeline → Film name in file name**: when enabled and a film profile is selected,
  the output JPEG gets the stock tag before the extension, e.g.
  `IMG_0001_DNGP_Portra400.jpg`. The tag comes from the applied profile, so **Off** adds nothing.

### Changed

- **One answer per control.** The darkroom no longer stacks a film profile, a channel mixer and a
  separate post-processing preset. **Base** is a single exclusive choice — none, a film, or a
  channel mix — and **Punch** folds the old Natural/Boosted preset and the LCE switch into one
  Off/Soft/Standard/Strong macro. LCE is off in every step. Selecting a look writes all parameters;
  touching any control clears the look selection and leaves a Custom state. Legacy preferences
  migrate on load: a channel mix wins over a film profile when both were set, Natural maps to
  Standard and Boosted to Strong.
- `MainActivity` is the darkroom; advanced options moved to `SettingsActivity` with a dark Material
  theme. The old settings-first launch, its light `Theme.Material.Settings` chrome and the
  `MainActivity.recreate()` finish/start workaround are gone.
- `DngParser` is split into `parseDocument()` and the export renderer. `DngDocument` keeps the raw
  samples, embedded preview JPEG, orientation, sensor parameters and TIFF tags, so the preview and
  the export share one parse path and one set of device corrections.
- The v5 output shader takes a `renderScale` uniform. Export passes `1,1` and keeps the original
  integer sampling path; the preview samples the cached intermediate at screen resolution. The
  export remains pixel-identical to the pre-preview build on the same DNG (mean absolute difference
  0, max 0).
- The **About** text no longer talks about upstream releases or internal renderer versions; it
  describes what the app does, that it stays offline, and which DNGs it accepts.
- The **Color balance** section is collapsed behind a header and expands on tap. Wheels are one per
  row at 190dp; a **Sliders** mode keeps the original eight per-hue saturation controls. Type and
  touch targets were increased across the darkroom. **Look** moved below **Color balance**, before
  **Detail**.
- Fresh-install defaults are background processing on, **Delete original** off, `_DNGP` suffix on,
  durable writes on, Natural mode, noise reduction on and local contrast off. **Reset look** now
  leaves local contrast off as well.

### Removed

- The 2021 `StagePipeline` and everything that existed only for it: `pipeline/`, `gl/`, `colorspace/`,
  `math/`, `util/ShaderLoader`, the `stage*.glsl` shaders and their `import_*` helpers. It produced a
  brighter, flatter image than v5 and is no longer compiled into the APK.
- LinearRaw support: `LinearRawReader`, its parser branches, per-channel level handling and tests.
  LinearRaw has no v5 renderer and is now rejected with a clear parser error instead of falling back
  to the 2021 path.
- **Exposure fusion** and **AHE** settings, which only the 2021 pipeline consumed.
- The per-hue **Saturation map** page in Settings and its reset action. The same eight sliders now
  live in the darkroom's **Sliders** mode.
- The non-working **Donate** entry in Settings.

## [26 v1203] - 2026-12-03

### Fixed

- Restored the **upstream v5 release (2019-03-26)** image path for standard CFA DNGs. The v5 `gl`
  classes, shaders and tone map are embedded under `legacy/` and selected by `DngParser`; on the same
  Sony SOG05 DNG the output is pixel-identical to the official v5 APK (mean absolute difference 0,
  max 0). The v5 path uses its Natural preset (sharpen 0.3, histogram 0.25) and saturation limit 0.95.
- LinearRaw continues to use the newer `StagePipeline` (`29a188b` architecture) with a pass-through
  sensor-RGB → xyY conversion. The two paths are selected by photometric interpretation.
- Restored the upstream **Exposure fusion** default (**on**) for the LinearRaw `StagePipeline`. The
  fork had changed it to **off**, which flattened the tone curve and lifted shadows.
- Removed the fork-only Sony SOG05 neutral correction. It shifted red and blue by small amounts and
  broke 1:1 colour parity with upstream; the SOG05 now uses the generic device profile.

### Added

- Film emulation in the LinearRaw tone-mapping pass: **Off**, **Kodak Portra 400**, **Fuji Velvia 50**
  and **Ilford HP5 Plus**. The profiles are original GLSL approximations of the film stocks (warm soft
  colour, saturated slide contrast, and panchromatic black and white with fine grain), applied to the
  display-referred sRGB image before dithering. They can be selected under
  **Settings → Pipeline → Film emulation** and add no extra render pass. The v5 CFA renderer has no
  film-emulation hook.

## [26.1] - 2026-12-03

### Fixed

- A flat or fully black image no longer produces a `NaN` auto-gamma value and an all-`NaN` histogram;
  the gamma fit falls back to `1` when it has no usable samples, so the tone curve stays finite.
- Uncompressed CFA data may now be packed 12-bit as defined by TIFF 6.0: two samples per three bytes,
  most significant bits first, each row starting on a byte boundary. The reader unpacks a row at a
  time, supports `LinearizationTable` on top of it, and keeps 8 and 16-bit paths unchanged.
- EXIF is now written before the JPEG reaches external storage: the encoder writes to a private cache
  file, metadata is added there, and only then is the finished file copied atomically to the output
  folder. This fixes empty EXIF on Android 13 devices where `ExifInterface` could not reopen the
  external file. Date/time original, make, model, software, orientation, focal length, aperture,
  exposure time, ISO, flash, metering, white balance and GPS are copied when present.
- Sony Xperia SOG05 renders midtone yellows slightly cooler to match a neutral raw conversion of the
  same DNG. The correction is limited to the camera neutral axis and does not change the tone curve.
- Uncompressed CFA data is no longer assumed to be 16-bit. 8-bit samples are expanded through
  `LinearizationTable` strip by strip, which fixes cameras such as the Leica M8 (8-bit samples, 16 rows
  per strip) that previously produced a half-filled buffer and a white/black image.
- DNG metadata that is valid but incomplete no longer aborts a conversion. A single `BlackLevel` value
  or `BlackLevelRepeatDim` block is expanded to the four CFA positions, a missing `WhiteLevel` falls
  back to `BitsPerSample`, `ColorMatrix2`/`CalibrationIlluminant2` default to the first illuminant,
  unknown illuminant codes use `ColorMatrix1` without interpolation, `AsShotWhiteXY` is accepted when
  `AsShotNeutral` is absent, and `DefaultCropOrigin`/`DefaultCropSize` default to the `ActiveArea`.
- JPEG output is written atomically through a temporary file in the output directory and renamed into
  place only after the encoder succeeds. A failed or aborted write deletes the temporary file, throws
  instead of being swallowed, and never leaves a partial JPEG at the final path. The decoded bitmap is
  recycled on all paths.
- The sensor-linearisation shader clamps its normalised output to `[0,1]` and uses `highp` only when the
  fragment shader reports `GL_FRAGMENT_PRECISION_HIGH`, with a `mediump` fallback.
- Texture framebuffers are created once per texture and deleted when the texture is destroyed instead of
  being allocated on every draw. Large `byte[]` texture uploads use a single reused buffer and bounded
  row batches.

### Changed

- The fork is now named **DNG Processor 26** in the launcher and versioned `<year>.<release>`
  (`versionName` `26.1`, `versionCode` 7). The application ID is unchanged, so an existing install
  upgrades in place and keeps its settings.
- Conversion latency is lower: shader programs are linked once instead of on every `useProgram` call,
  uniform and vertex-attribute locations are cached per program, and the block loop now sets up the
  vertex array once and flushes once per stage instead of calling `glFlush` plus a 1x1
  `glReadPixels` after every 48-row block. On the emulator a 12 MP DNG dropped from 1.77 s to about
  1.3 s; the output JPEG bytes are unchanged.
- Lossless JPEG entropy data is read in 64-bit chunks when the next eight bytes contain no `0xFF`
  stuffing byte, reducing bit-reader overhead. Decoded samples are unchanged.
- The disk flush before the atomic JPEG rename is now the **Durable writes** setting, enabled by
  default. Turning it off can save up to ~200 ms per conversion, but a sudden power loss may lose
  the last written file.

### Added

- Uncompressed 10- and 14-bit packed samples are decoded with the TIFF 6.0 bit layout (a continuous
  most-significant-bits-first stream, byte-aligned rows, padding bits discarded), so files from
  cameras that pack 10- or 14-bit CFA data no longer fail with an unsupported-bit-depth error.
- LinearRaw DNGs (`PhotometricInterpretation` 34892, three samples per pixel) now convert. The parser
  reads interleaved camera-native RGB from strips or tiles, uncompressed or lossless JPEG, normalises
  each channel against its own black and white level, and the pipeline skips green interpolation and
  demosaic; the colour matrices are unchanged. Opcode lists are not applied to LinearRaw because their
  black-level geometry is CFA-based, and the skip is logged. CMYK and packed LinearRaw are rejected
  with an explicit parse error.
- JVM unit tests for output filename normalisation, TIFF tag access, CFA pattern mapping, byte order,
  48-row block division, convolution edge handling, histogram/gamma behaviour, and post-processing
  presets. Instrumentation tests cover output-directory creation and name normalisation through
  `Path.processedPath` plus language persistence and context wrapping.
- DNG opcode lists 1-3 are parsed with their real container layout: big-endian, a uint32 count and
  16-byte opcode headers, independent of the TIFF byte order. `parser/OpcodeList` understands
  GainMap, FixVignetteRadial, FixBadPixelsConstant/List, DeltaPerRow/Column, ScalePerRow/Column,
  MapTable, MapPolynomial and WarpRectilinear, with strict bounds checks. Gain maps and vignette are
  applied on the decoded samples instead of through a float16 texture built from four `OpcodeList2`
  entries, so a single-plane map works too. A malformed or unsupported list is logged and skipped, so a
  DNG that converted before still converts. `parser/OpParser` is removed. Covered by 14 JVM tests.
- Green-guided 5x5 bilateral denoise in linear sensor RGB: flat areas are averaged for both luma and
  chroma, while real edges keep the original green and only get median chroma cleanup.
- Thresholded unsharp mask on luma after tone mapping restores microcontrast after denoising without
  shifting colour or amplifying flat noise.
- Clipped colour channels are reconstructed from the green highlight level and the white-balance
  ratios, and linear sRGB highlights are compressed by a hue-preserving soft knee instead of being
  clamped before the tone curve.
- Hamilton-Adams green interpolation with colour-difference red/blue reconstruction replaces the
  ratio-bilinear demosaic. An edge-aware 3x3 median on `R-G`/`B-G` suppresses isolated false colour at
  hard edges without changing flat chroma.
- Lossless JPEG decoding for CFA DNG `Compression = 7` data, for both strip- and tile-based images.
  Supports 8/12/16-bit samples, all seven T.81 predictors, byte stuffing, point transforms, restart
  intervals (including markers inside a row), and multi-component JPEG interleave (for example the
  Pixel 4a encodes a 256x256 tile as 128x256 with two components). Malformed or unsupported compressed
  data now fails with an explicit parse error instead of producing a corrupt image.
- `util/AtomicFile` with JVM unit tests for successful writes, missing directories, writer failure, and
  rename collisions.
- `docs/TESTING.md` with the JVM test commands and a repeatable device smoke-test procedure.
- `tools/dng-check`, a dev-only Haskell checker for TIFF/DNG structure and metadata. It validates the
  IFD graph, strip/tile layout, required tags, colour matrices, white balance, black levels, active
  area, crop, and opcode lists, and flags valid DNG features the app parser does not support. Not
  shipped in the APK.
- Russian localization (`values-ru`) for the settings screen, notification, and transient error
  messages. User-visible text that was hardcoded in `NotifHandler` and `DngParseService` now comes from
  string resources with positional format arguments.
- In-app language picker (System default / English / Russian) under **Other**. The choice is applied
  through `LocaleHelper` in `attachBaseContext` for `MainActivity` and `DngParseService`; the settings
  screen and notification text update without an app restart.

### Changed

- Reduced conversion peak memory without changing output pixels: the full DNG byte buffer is released
  after the TIFF tags and raw samples have been copied out, the raw array is dropped after its texture
  upload, and the final bitmap is filled one 48-row block at a time instead of through a second
  full-image `int[]`. On a synthetic 12 MP uncompressed DNG in the Pixel 7 emulator, peak PSS fell from
  about 171 MB to about 103 MB (Java heap 108 MB → 38 MB) and the output JPEG was byte-identical.
- Exposure fusion is off by default. The direct tone-mapped render has less shadow lift, less chroma
  noise and a more neutral colour balance; the setting remains available under **Post processing**.
- Refreshed `README.md` after a review of upstream issues, forks, and F-Droid: corrected the API level
  wording (requires API 24, targets API 28), documented the maintenance-fork status, listed the settings
  that exist, and expanded known limitations (parser coverage, silent write errors, retry behaviour,
  memory, and the disabled noise-reduction stages).
- Preference keys, enum values, the default output path, and the donation URL are marked
  `translatable="false"` so localization cannot change persisted setting keys or functional values.
- CI now runs the JVM unit tests and a separate `dng-check` job (GHC 9.4.7, synthetic fixtures) in
  addition to the debug APK build.

## [5-fork.1] - 2026-12-02

### Fixed

- Output files no longer keep a `.DNG` extension when the source filename uses uppercase or mixed-case
  `.DNG`. The written file is always a JPEG (`.jpg`, or `_DNGP.jpg` when the suffix option is enabled).
- RAW detection is now case-insensitive, so uppercase `.DNG` files are recognised by the background
  scanner.
- Provider-supplied output names are sanitised to prevent path separators from escaping the configured
  output directory.
- Null or empty display names fall back to a safe base name instead of crashing during output path
  construction.

### Changed

- Fork version bumped to `5-fork.1` (`versionCode` 6).
- Gradle wrapper is tracked as executable so `./gradlew` works after checkout.

### Added

- README with project overview, build instructions, pipeline summary, and known limitations.
- `docs/ARCHITECTURE.md` with component and pipeline notes.
- `CONTRIBUTING.md`, `SECURITY.md`, and `THIRD_PARTY.md`.
- GitHub Actions Android build workflow.
- Issue templates and pull-request template.

### Baseline

- Forked from `amirzaidi/DNGProcessor` at upstream `dev` commit `29a188b` ("Add launcher web icon",
  2021-04-18).
