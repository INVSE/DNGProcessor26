# Enhanced NR: kC/kY sweep (2026-12)

Branch `feature/nr-enhanced`, based on `3d57712` (NoiseProfile-driven thresholds).
Frames: `20241127_164822` (4272x3200, dark/high-ISO sample) and `sony_nr` (4016x3008,
high ISO). Emulator API 36, Natural look, NR on, enhanced NR on.

`nrK = (kC, kY)` are the soft-weight widths in noise sigma units:
`dC = |Δxy| / sigma_xy / kC`, `dY = |ΔY| / sigma_Y / kY`.

## Results

Fixed thresholds for the two frames: dark chroma residual = mean |Cb/Cr − 3x3 mean|
over Y <= 12 (sample) or Y <= 25 (Sony); edge = mean gradient over Y >= 35/60.

| kC | kY | sample dark chroma | sample edge | Sony dark chroma | Sony edge |
|----:|----:|-------------------:|------------:|-----------------:|----------:|
| 1.25 | 1.25 | 1.420 | 16.906 | 0.2826 | 3.939 |
| 1.75 | 0.75 | 1.394 | 17.169 | 0.2651 | 3.934 |
| **1.75** | **1.25** | **1.143** | **16.853** | **0.2663** | **3.940** |
| 1.75 | 2.00 | 1.012 | 16.235 | 0.2731 | 3.943 |
| 2.50 | 1.25 | 0.935 | 16.816 | 0.2567 | 3.941 |
| 3.50 | 1.25 | 0.828 | 16.784 | 0.2532 | 3.941 |

Mean luma stays within 0.01 across the sweep. `kY = 2.0` lowers the dark-frame chroma
number but costs ~3.6% of edge gradient there and does not help Sony. `kC` above 2.5
gives diminishing returns (about 12% on the dark frame, 1.4% on Sony).

Brightened 8x crops of both shadow regions were checked: `kC = 2.5` removes visible
blue/purple speckle without colour bleed on the black/orange edge; `kC = 3.5` is a
little smoother but leaves less margin for intentional low-contrast colour.

## Decision

Defaults: `kC = 2.5`, `kY = 1.25`.

The knob is exposed as hidden preferences `pref_nr_kc` / `pref_nr_ky` (no UI) so a later
sweep does not need a rebuild. Defaults live in `values/config.xml` and the Java fields.

Caveat: a 3x3 chroma residual rewards any smoothing. The decision also used the edge
metric and visual crops; it is a local-filter optimum, not a claim that the low-frequency
chroma clouds are gone. That remains the guided-filter step.

## Before merge

- `pref_nr_kc` / `pref_nr_ky` are development-only knobs with no UI. Either drop them
  before merging to `dev`, or keep them documented as hidden settings. Values are clamped
  to [0.5, 5.0] so a stale XML cannot leave a wild threshold behind.
- Fresh installs have no such keys: `Preferences.editSettings()` falls back to the explicit
  defaults `kC = 2.5`, `kY = 1.25` in `values/config.xml`, `EditSettings` and
  `legacy/params/ProcessParams`.
- Any test install that was used for a sweep should have those keys removed (or be reset)
  so the delivered build starts from the documented pair.
