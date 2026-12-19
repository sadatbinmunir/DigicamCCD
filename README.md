# SilverCCD

> **Preserving the light, flaws, and soul of 2008–2012 pocket CCD cameras before the hardware disappears.**

SilverCCD is a native Android camera application built with **Kotlin**, **Jetpack Compose**, **Camera2**, **OpenGL ES 3.0**, **Room**, and **ML Kit**. It emulates classic Sony Cyber-shot CCD compact cameras (**DSC-W650**, **DSC-W690**, **DSC-T99**, and **DSC-HX9V**) and pairs them with modern, opt-in computational tools like depth-assisted bokeh, 3D wigglegrams, multi-frame low-light stacking, and non-destructive negative re-development.

---

## Why SilverCCD Exists

Between roughly 2008 and 2012, pocket digital cameras built around tiny `1/2.3"` **Super HAD CCD** sensors produced a visual signature that modern smartphone photography deliberately engineers away:

- Cyan-leaning cobalt skies and crisp, punchy contrast straight out of camera
- Organic highlight clipping instead of flattened multi-frame HDR
- Harsh, honest Xenon strobe falloff against warm, grainy rooms
- Tiny glowing amber 7-segment date stamps burned into the corner
- Subtle barrel distortion, corner purple fringing, vertical CCD charge smear, and tactile mechanical chirps

That era of photography is genuinely fragile. Real digicams are aging out of existence — proprietary batteries swell and stop holding charge, CCD sensors develop purple rot or dead pixels, telescoping lens gears jam, Memory Stick PRO Duo cards and Mini-USB cables get lost, and replacement parts disappear. Prices rise while working units shrink every year.

**SilverCCD exists so that style of photograph isn't lost to time.** Instead of slapping a flat JPEG filter over an already over-processed smartphone photo, it bypasses smartphone HDR at the Camera2 layer and recreates the entire optical, sensor, strobe, sound, and playback pipeline on hardware people already carry every day.

---

## How It Works

SilverCCD separates real-time viewfinder rendering, non-HDR single-frame capture, on-device ML analysis, isolated offscreen GPU export, and non-destructive negative storage into clean, deterministic layers.

```mermaid
flowchart TB
    subgraph HW["Hardware & Capture Layer"]
        C2["Camera2Controller<br/>(HandlerThread + Mutex)<br/>Anti-HDR Baseline"]
        MIC["MonoMicEqProcessor<br/>(44.1 kHz Mono + Retro Mic EQ)"]
        KEYS["Hardware Keys<br/>(Volume Zoom + KEYCODE_CAMERA)"]
        SENS["Accelerometer<br/>(Horizon Spirit Level)"]
    end

    subgraph ML["On-Device ML & Scene Layer"]
        SEG["SegmentationEngine<br/>(ML Kit Subject / Selfie Mask)"]
        FACE["FaceAnalysisEngine<br/>(ML Kit Face Tracking & Smile)"]
        IAUTO["SceneHeuristicAnalyzer<br/>(iAUTO Scene Badges)"]
    end

    subgraph GL["Shared OpenGL ES 3.0 Pipeline"]
        VF["ViewfinderGlView<br/>(60 fps OES + 230k LCD Sim)"]
        VID["Video720pRecorder<br/>(H.264/AAC MP4 + Live PiP/Bokeh)"]
        OFF["OffscreenDevelopEngine<br/>(1x1 Pbuffer + Ping-Pong FBOs)"]
        PASS["Multi-Pass GLSL Chain<br/>Demosaic -> Bokeh/Tilt-Shift -> Bloom/Smear<br/>-> 3D LUT/Optics -> Grain/NR -> PiP & Date Stamp"]
    end

    subgraph DATA["Vault, Studio & Export"]
        ROOM["Room DB + Negative Vault<br/>(RAW16 / YUV + Mask + PiP + Thumbs)"]
        EXPORT["MediaStore + ExifInterface<br/>(DCIM/CyberShot & Movies/CyberShot)"]
        STUDIO["ContactSheetExporter • Stereo3dExporter<br/>LowLightStacker • SweepPanoramaStitcher<br/>RecipeQrCodec (ZXing)"]
    end

    C2 --> VF
    C2 --> VID
    C2 --> OFF
    C2 --> SEG
    C2 --> FACE
    C2 --> IAUTO
    SEG --> VF
    SEG --> OFF
    VF --> PASS
    VID --> PASS
    MIC --> VID
    OFF --> PASS
    OFF --> EXPORT
    OFF --> ROOM
    ROOM --> OFF
    ROOM --> STUDIO
    STUDIO --> EXPORT
    KEYS --> VF
    SENS --> VF
```

### Core Engineering Principles

1. **Anti-HDR Camera2 Baseline:** Every repeating preview and still capture request disables scene modes (`CONTROL_SCENE_MODE_DISABLED`), extended scene modes (`CONTROL_EXTENDED_SCENE_MODE_DISABLED`), edge oversharpening (`EDGE_MODE_OFF`), and aggressive noise reduction — so highlights clip organically like a small-sensor CCD rather than turning into flat smartphone HDR.
2. **One Shared GLSL Shader Contract:** The live viewfinder (`ViewfinderGlView`), MP4 video recorder (`Video720pRecorder`), full-resolution capture export, and non-destructive `ReDevelopScreen` all execute the same `CyberShaderPipeline` multi-pass contract (only the viewfinder-exclusive `230k-Dot LCD` scanline simulation is omitted on saved exports).
3. **Six-Pass Optical Shader Chain:**
   - **Pass 0 (`pass_input_demosaic.frag`):** Unified input for OES preview, `RAW_SENSOR` 16-bit Bayer demosaicing (`GL_R16UI` + black/white levels + WB gains + CCM), `YUV_420_888` fallback, or RGBA bitmaps — followed by the `1/2.3"` CCD highlight shoulder curve, shadow crush, telephoto softness, and depth-assisted Xenon strobe falloff.
   - **Pass 1 (`pass_bokeh.frag`):** Depth-guided 6-blade hexagonal bokeh for `CYBERFUSION` portraits (with foreground bleed guard), plus horizontal tilt-shift focus band mode for `MINIATURE`.
   - **Pass 2 (`pass_bloom_extract.frag` + `pass_gaussian_blur.frag`):** Quarter-resolution highlight bloom, optional 4-point starburst streaks, and **Super HAD CCD vertical charge smear** (20-tap vertical column bleed with magenta-white tint on clipped specular highlights).
   - **Pass 3 (`pass_lut_optics.frag`):** 25mm barrel distortion, lateral purple/magenta corner chromatic aberration, screen-blended bloom/smear, split-temperature flash WB + flash gels, `32×32×32` 3D BIONZ LUT lookup, 10 Picture Effects, corner vignetting, and optional `230k-Dot LCD` preview simulation.
   - **Pass 4 (`pass_ccd_grain_nr.frag`):** Fast 3×3 bilateral NR paired with ISO-scaled luminance and chroma CCD noise (boosted in deep shadows under flash).
   - **Pass 5 (`pass_pip_datestamp.frag`):** Dual-camera VGA PiP overlay and procedural glowing amber 7-segment date/time stamp baked upright in the corner.
4. **Non-Destructive Negative Vault:** Every shot stores its raw `RAW16` or lossless `YUV` buffer (or stitched PNG), segmentation confidence mask, optional PiP frame, and fast thumbnail inside app-private storage (`filesDir/silverccd/`) indexed by Room, while exporting clean watermark-free JPEGs (`DCIM/CyberShot/`) and MP4s (`Movies/CyberShot/`) with vintage camera EXIF metadata.

---

## Features

### Camera Bodies & 3D LUT Profiles
| Body | Range | Wide Eq. | Character |
| :--- | :--- | :--- | :--- |
| **DSC-W650** | `1x–5x` | `25mm` | Warm cyan-leaning skies, peach skin tones |
| **DSC-W690** | `1x–10x` | `25mm` | Punchier contrast, crisp blues, subtle `>6x` tele softness |
| **DSC-T99** | `1x–4x` | `25mm` | Cooler Carl Zeiss Vario-Tessar contrast, deep obsidian blacks |
| **DSC-HX9V** | `1x–16x` | `24mm` | Warm golden-hour travel-zoom look with rich cobalt skies |

### Capture Modes
- **DAYLIGHT (`iAUTO`)** — Automatic scene heuristics (`PORTRAIT`, `MACRO`, `NIGHT`, `LANDSCAPE`, `AUTO`) with `+0.3 EV` CCD highlight lift.
- **FLASH** — `-1.7 EV` pre-capture metering, fast shutter lock (`1/80s`–`1/60s`) to kill ambient spill, hardware strobe trigger, and depth-assisted split-temperature Xenon falloff.
- **CYBERFUSION (`FUSION`)** — Telephoto/crop framing paired with ML Kit subject/selfie segmentation and glowing 6-blade depth bokeh.
- **PRO M/P** — Program AE or full manual stepped ISO (`80`–`3200`) and shutter speed (`1/2000s`–`1/4s`).
- **iSWEEP (`PANO`)** — Multi-frame horizontal Sweep Panorama with SAD overlap alignment and cosine-feathered blending (`SweepPanoramaStitcher`).
- **TWILIGHT (`NIGHT`)** — 4-frame handheld burst aligned and averaged via `LowLightStacker` to reduce shake blur while preserving deep CCD shadows and grain without HDR tone-mapping.
- **VIDEO (`720p HD` / `480p VGA '08` / `240p Retro '05`)** — Shared GLSL MP4 recording with live CyberFusion bokeh & Dual-Cam PiP baked into video frames, retro mono condenser mic EQ/crunch, continuous torch, `MediaCodecList` encoder capability fallback (`240p → 480p → 720p`), and **Snap Still During Video**.

### Picture Effects & Clip-On Virtual Optics
- **10 Picture Effects:** Standard, Vivid, Toy Camera, Partial Color (Red / Blue / Yellow), Rich-Tone Monochrome, Soft High-Key, Miniature (tilt-shift), and Pop Poster.
- **Clip-On Accessories:** Wide Fisheye, 4-Point Starburst, and Flash Gels (Amber / Rose / Cyan).
- **CCD Vertical Smear:** Adjustable vertical highlight charge-bleed slider across the live viewfinder (`Fn`) and Re-Develop Lab.

### Shooting Controls, Selfies & System Integration
- **Front Selfie Toggle + Screen-Flash Gel:** Switches to the front sensor with proper horizontal mirroring, separate rear/front zoom memory, and a brightness-boosted full-screen flash gel pulse (white, amber, rose, or cyan).
- **Real-Time Dual-Cam Concurrent PiP:** Streams live front-camera video into the corner overlay on devices supporting `getConcurrentCameraIds()`, with sequential reaction capture fallback otherwise.
- **Self-Timer (`2s` / `10s`)** with accelerating Sony beep cadence, pulsing OSD LED, and brief torch blink.
- **Face-Tracking AF & Smile Shutter:** Bundled ML Kit Face Detection draws multi-face tracking brackets, prioritizes primary face AE/AF metering, and auto-captures on big smiles.
- **Burst & Bracketing:** `Single`, `Burst 4x`, and `EV Bracket ±1`.
- **Tactile Gestures & Hardware Keys:** Pinch-to-zoom, vertical drag EV trim, Volume Up/Down stepped zoom, `KEYCODE_CAMERA` hardware/Bluetooth shutter support, and synthesized startup whir / zoom tick / AF two-tone chirp / mechanical shutter audio (`CyberShotSoundEngine`).
- **Framing Tools & Diagnostics:** Rule-of-Thirds grid, accelerometer **Horizon Spirit Level**, persistent settings with **`MR1` / `MR2` Memory Recall slots**, and a **Hardware Diagnostics Card** (`Fn` menu) showing Camera2 capabilities, RAW/tele/PiP status, `GL_RENDERER`, and `MAX_TEXTURE_SIZE`.
- **Android Integration:** `STILL_IMAGE_CAMERA` intent filter plus 4 long-press App Shortcuts (*Flash Night*, *CyberFusion Portrait*, *Selfie Gel*, *240p Retro Cam*).

### `100MSDCF` Gallery, Re-Develop Lab & Creative Studio
- **Memory Stick PRO Duo Gallery (`100MSDCF`):** Filter by camera body (`W650`, `W690`, `T99`, `HX9V`), mode (`CyberFusion`, `Flash`, `iSweep`), or `Imported`; import existing photos via zero-permission `PickVisualMedia`.
- **Negative Vault Cleanup UI:** Tracks vault usage against a `2.0 GB` soft cap and offers 1-tap purging of older raw negatives/masks while keeping public `DCIM/CyberShot` JPEGs and thumbnails intact.
- **Non-Destructive Re-Develop Lab:** Re-develop captured negatives across camera bodies, modes, bokeh, smear, grain, effects, lenses, and custom date-stamp years — complete with **press-and-hold Before/After compare** and a toggleable **64-bin Luminance Histogram & Highlight Clipping %** overlay.
- **Batch Apply Recipe:** Select 2+ photos in `100MSDCF` and apply any saved look across the whole set.
- **3D Exports:** Generate **Red/Cyan 3D Anaglyph** JPEGs and dependency-free **looping GIF89a 3D Wigglegrams** (`AnimatedGifEncoder` + `Stereo3dExporter`) using stored depth masks.
- **Photo Dump & Print Studio (`ContactSheetExporter`):**
  - Memory Stick PRO Duo Contact Sheet
  - 2012 Retro OS Explorer Grid
  - Seamless `1080×1350` IG Carousel Split
  - **Back-of-Camera Cyber-shot LCD Frame** (single hero photo inside a brushed-titanium camera body)
  - **4-Cut Photo Booth Strip** (`720×2160`)
  - **Thermal Receipt Printer** (`960×1800+` monochrome print + camera telemetry receipt + barcode)
- **QR Camera Recipes (`RecipeQrCodec`):** Encode/share looks as collectible ZXing QR recipe cards, import from gallery images, or scan directly off another phone's screen with the built-in **Live Camera2 QR Scanner**.

---

## Project Structure

```text
digicamAPP/
├── README.md
├── .gitignore
├── our-stuff/
│   └── PLAN.md                           # Original architecture & engineering blueprint
└── SilverCCD/                            # Android Studio / Gradle project
    ├── gradle/libs.versions.toml
    └── app/src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── res/
        │   │   ├── raw/                  # GLSL ES 3.00 vertex & fragment shaders
        │   │   ├── drawable/             # Adaptive vector icon layers
        │   │   ├── xml/                  # file_paths.xml & shortcuts.xml
        │   │   └── values/
        │   └── java/com/silverccd/camera/
        │       ├── audio/                # Procedural WAV synth + SoundPool + haptics
        │       ├── camera/               # Camera2 controller, scanner, orientation, iAUTO
        │       ├── data/
        │       │   ├── db/               # Room entities, DAOs, database
        │       │   ├── export/           # Contact sheets, 3D/GIF, LowLight, Panorama, QR
        │       │   ├── repository/       # Capture & gallery/re-develop repositories
        │       │   └── storage/          # Negative vault, MediaStore EXIF, prefs/MR slots
        │       ├── di/                   # Manual AppContainer DI
        │       ├── domain/model/         # Bodies, modes, effects, lenses, DevelopParameters
        │       ├── gl/                   # EGL, shaders, FBO pool, 3D LUTs, pipeline, offscreen
        │       ├── ml/                   # ML Kit segmentation & face/smile detection
        │       ├── ui/                   # Viewfinder, Gallery, Re-Develop, Studio, Theme
        │       └── video/                # MediaCodec MP4 recorder & retro mono mic EQ
        └── test/                         # JVM unit tests (18 tests)
```

---

## Build, Test & Requirements

### Requirements
- **JDK:** 17
- **Android Studio / Gradle:** Gradle `9.3.1`, AGP `9.0.1`, Kotlin `2.3.20`, KSP `2.3.6`
- **Android SDK:** `compileSdk = 36`, `targetSdk = 36`, `minSdk = 26` (Android 8.0+, OpenGL ES 3.0 required)

### Commands (PowerShell on Windows)
```powershell
cd SilverCCD
.\gradlew.bat testDebugUnitTest assembleDebug lintDebug
```

ABI splits are enabled (`arm64-v8a`, `armeabi-v7a`, plus universal APK) under `SilverCCD/app/build/outputs/apk/`:
- `debug/app-arm64-v8a-debug.apk` — recommended lean phone debug build (~44 MB)
- `debug/app-universal-debug.apk` — universal debug build (~96 MB)
- `release/app-arm64-v8a-release-unsigned.apk` — R8-minified unsigned release build (~24.5 MB)

To produce a signed release APK or `.aab`, configure a release keystore in Gradle signing configs (never commit `.jks`/`.keystore` files to Git).

---

## Verification Status

- **JVM Unit Tests (`testDebugUnitTest`):** `18/18` passing (`0` failures, `0` errors, `0` skipped) across `FinalizationPackTest`, `NewFeaturesTest`, `OrientationHelperTest`, `RecipeAndDateStampTest`, and `SignaturePackTest`.
- **Android Lint (`lintDebug`):** `0` errors (`213` warnings, mostly `UseKtx` style and dependency-update notices, plus 2 `StaticFieldLeak` notes in `ViewfinderViewModel.kt`).
- **Release R8 (`assembleRelease`):** Verified unsigned end-to-end (`minifyReleaseWithR8`, `lintVitalRelease`, `packageRelease`), with `kotlinx.serialization` models and serializers preserved in `mapping.txt`.
- **Physical Device Testing:** Camera2 capture (`RAW16` vs. `YUV` fallback), OpenGL ES 3.0 shaders, ML Kit inference, and `MediaCodec` recording across OEMs should be tested directly on physical Android hardware. Use the built-in **Hardware Diagnostics Card** in `Fn` to share device capability reports.

---

## Disclaimer

SilverCCD is an independent camera preservation and tribute project built for education, photography, and nostalgia. It is **not** affiliated with, sponsored by, or endorsed by Sony Corporation. Product names and model references (`Cyber-shot`, `DSC-W650`, `DSC-W690`, `DSC-T99`, `DSC-HX9V`, `Memory Stick PRO Duo`, `BIONZ`) are used descriptively to reference the historical camera aesthetics being emulated.
