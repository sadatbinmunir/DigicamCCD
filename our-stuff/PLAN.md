# SilverCCD — Architectural Blueprint & Engineering Plan

> **Target Product:** **SilverCCD** — A 100% native Kotlin + Jetpack Compose + Camera2 + OpenGL ES 3.0 Android camera application emulating 2012 Sony Cyber-shot CCD compact cameras (**DSC-W650** & **DSC-W690**) fused with 2026 computational optics (**CyberFusion** portrait bokeh, depth-assisted Xenon flash falloff, non-destructive negative re-development, 720p BIONZ video, QR camera recipes, and contact-sheet workflows).
>
> **Design Philosophy:** Google official app ergonomics & tonal Material 3 dark/obsidian craft (inspired by Pixel Camera & Google Photos without copying them verbatim) paired with an authentic 2012 Cyber-shot OSD layer and a custom brushed-titanium/cobalt adaptive lens icon.

---

## 1. System Architecture & Data Flow

SilverCCD separates real-time 60fps viewfinder rendering, single-frame non-HDR Camera2 capture, ML segmentation, full-resolution offscreen EGL export, and Room persistence into deterministic, single-responsibility layers orchestrated through Kotlin Coroutines and `StateFlow`.

```mermaid
flowchart TB
    subgraph HW["Hardware & OS Capture Layer"]
        C2["Camera2 Controller<br/>(HandlerThread + Semaphore)<br/>HDR/Extensions Disabled"]
        MIC["AudioRecord<br/>(Mono 44.1kHz + BIONZ EQ)"]
        KEY["Hardware Keys<br/>(Volume Up/Down Stepped Zoom)"]
    end

    subgraph STREAMS["Camera2 Output Surfaces"]
        ST["SurfaceTexture<br/>(60fps OES Viewfinder)"]
        RAW["ImageReader<br/>RAW_SENSOR (10/12/14-bit Bayer)"]
        YUV["ImageReader<br/>YUV_420_888 (Non-RAW Fallback)"]
        PIP_ST["SurfaceTexture (Optional)<br/>Concurrent Front VGA PiP"]
    end

    subgraph ML["On-Device ML & Scene Layer"]
        ML_STREAM["Bundled SelfieSegmenter<br/>(STREAM_MODE Live Mask)"]
        ML_STILL["ML Kit SubjectSegmenter<br/>(Fallback: Selfie SINGLE_IMAGE)"]
        IAUTO["iAUTO Scene Heuristic<br/>(AF/AE/Face/Luma Telemetry)"]
    end

    subgraph GL["OpenGL ES 3.0 Multi-Pass Engine"]
        VF_GL["GLSurfaceView Renderer<br/>(60fps Viewfinder + 230k LCD Sim)"]
        VID_GL["MediaCodec Input Surface<br/>(1280x720 @ 30fps MP4 ~7.5Mbps)"]
        OFF_GL["Offscreen EGL 1x1 Pbuffer Worker<br/>(Full-Res FBO Ping-Pong Chain)"]
        FBO["FBO Shader Pipeline<br/>Input/Demosaic -> Depth Bokeh -> Threshold Bloom<br/>-> 3D LUT/Optics -> CCD Grain/NR -> PiP & Date Stamp"]
    end

    subgraph DATA["Persistence, Export & Sharing"]
        ROOM["Room DB<br/>(Negatives, Depth Masks, Recipes)"]
        VAULT["Internal Negative Vault<br/>(RAW16/YUV + Grayscale Mask + Thumbs)"]
        MEDIA["MediaStore + ExifInterface<br/>(DCIM/SilverCCD/DSC0XXXX.JPG<br/>Movies/SilverCCD/MAH0XXXX.MP4)"]
        TOOLS["ZXing QR Recipes &<br/>Canvas Contact Sheet / Carousel Exporter"]
    end

    subgraph UI["Jetpack Compose MVVM Layer"]
        VM["CameraViewModel / GalleryViewModel /<br/>DevelopViewModel (StateFlow)"]
        SCREENS["Compose UI<br/>Viewfinder OSD, Fn Menu, 100MSDCF Gallery,<br/>Re-Develop Editor, Contact Sheet, QR Studio"]
    end

    C2 --> ST
    C2 --> RAW
    C2 --> YUV
    C2 --> PIP_ST
    C2 --> IAUTO

    ST --> VF_GL
    ST --> VID_GL
    ST --> ML_STREAM
    PIP_ST --> VF_GL
    ML_STREAM --> VF_GL

    VF_GL --> FBO
    VID_GL --> FBO
    MIC --> VID_GL

    RAW --> OFF_GL
    YUV --> OFF_GL
    RAW --> ML_STILL
    YUV --> ML_STILL
    ML_STILL --> OFF_GL
    OFF_GL --> FBO

    OFF_GL --> MEDIA
    OFF_GL --> VAULT
    ML_STILL --> VAULT
    VAULT --> ROOM
    ROOM --> OFF_GL

    VM <--> C2
    VM <--> ROOM
    VM <--> TOOLS
    VM --> SCREENS
    KEY --> VM
    IAUTO --> VM
```

### Core Architectural Principles
1. **Zero Computational HDR Interference:** Camera2 explicitly disables scene modes, extended HDR modes, and vendor CameraX extensions so sensor highlights clip organically like a 2012 `1/2.3"` Super HAD CCD.
2. **Shared Shader Truth:** Live viewfinder (`GLSurfaceView`), `720p` video recording (`MediaCodec` EGL input surface), still capture export, and non-destructive gallery re-development all execute the **exact same GLSL shader contracts** (except viewfinder-only `230k-Dot LCD` simulation, which is omitted on saved exports).
3. **Non-Blocking Threading Topology:**
   - `Camera2Thread` (`HandlerThread`): Camera open/close, session lifecycle, AE/AF state machine, image capture requests.
   - `GLThread` (`GLSurfaceView` owned): Real-time 60fps OES rendering (`RENDERMODE_WHEN_DIRTY` driven by `OnFrameAvailableListener`).
   - `GlExportDispatcher` (single-threaded GL/EGL worker `Executor` + `Dispatchers.IO`): Isolated offscreen EGL pbuffer context for full-resolution still captures, Re-Develop exports, and imported gallery development so live viewfinder FPS never stalls.
   - `MlInferenceDispatcher` (`Dispatchers.Default` bounded single-frame queue): Throttled live segmentation (`~15-20 fps` async mask upload) and full-capture segmentation on `768px`-edge proxy bitmaps.

---

## 2. Dependencies & Android Manifest

### Toolchain & Build Target
- **AGP:** `9.0.1` (uses AGP 9.0 built-in Kotlin support — **do not** apply `org.jetbrains.kotlin.android`)
- **Gradle:** `9.1.0+` | **JDK:** `17`
- **Kotlin / Compose Compiler / KSP:** Kotlin `2.3.20`, `org.jetbrains.kotlin.plugin.compose`, KSP `2.3.6` (required for Room under AGP 9.0)
- **SDK Targets:** `compileSdk = 36`, `targetSdk = 36`, `minSdk = 26` (Android 8.0+ guarantees OpenGL ES 3.0, Camera2 Level-3/Limited stability, `OutputConfiguration` compatibility path, and clean `MediaCodec` H.264/AAC encoding; `OutputConfiguration.setPhysicalCameraId` guarded at `SDK_INT >= 28` and `getConcurrentCameraIds` guarded at `SDK_INT >= 30`).

### Version Catalog (`gradle/libs.versions.toml`)

```toml
[versions]
agp = "9.0.1"
kotlin = "2.3.20"
ksp = "2.3.6"
composeBom = "2026.03.01"
activityCompose = "1.13.0"
lifecycle = "2.10.0"
navigationCompose = "2.8.6"
coroutines = "1.10.2"
serializationJson = "1.7.3"
room = "2.8.5"
exifinterface = "1.4.2"
mlkitSubjectSegmentation = "16.0.0-beta1"
mlkitSelfieSegmentation = "16.0.0-beta6"
playServicesBase = "18.5.0"
zxingCore = "3.5.3"
coilCompose = "2.7.0"
coreKtx = "1.16.0"
junit = "4.13.2"
androidxTestExt = "1.2.1"
espresso = "3.6.1"

[libraries]
# Core & Coroutines
androidx-core-ktx = { group = "androidx.core", name = "core-ktx", version.ref = "coreKtx" }
kotlinx-coroutines-android = { group = "org.jetbrains.kotlinx", name = "kotlinx-coroutines-android", version.ref = "coroutines" }
kotlinx-coroutines-play-services = { group = "org.jetbrains.kotlinx", name = "kotlinx-coroutines-play-services", version.ref = "coroutines" }
kotlinx-serialization-json = { group = "org.jetbrains.kotlinx", name = "kotlinx-serialization-json", version.ref = "serializationJson" }

# Compose & Navigation
androidx-compose-bom = { group = "androidx.compose", name = "compose-bom", version.ref = "composeBom" }
androidx-compose-ui = { group = "androidx.compose.ui", name = "ui" }
androidx-compose-ui-graphics = { group = "androidx.compose.ui", name = "ui-graphics" }
androidx-compose-ui-tooling = { group = "androidx.compose.ui", name = "ui-tooling" }
androidx-compose-ui-tooling-preview = { group = "androidx.compose.ui", name = "ui-tooling-preview" }
androidx-compose-material3 = { group = "androidx.compose.material3", name = "material3" }
androidx-compose-material-icons-extended = { group = "androidx.compose.material", name = "material-icons-extended" }
androidx-activity-compose = { group = "androidx.activity", name = "activity-compose", version.ref = "activityCompose" }
androidx-lifecycle-runtime-compose = { group = "androidx.lifecycle", name = "lifecycle-runtime-compose", version.ref = "lifecycle" }
androidx-lifecycle-viewmodel-compose = { group = "androidx.lifecycle", name = "lifecycle-viewmodel-compose", version.ref = "lifecycle" }
androidx-navigation-compose = { group = "androidx.navigation", name = "navigation-compose", version.ref = "navigationCompose" }

# Room (KSP)
androidx-room-runtime = { group = "androidx.room", name = "room-runtime", version.ref = "room" }
androidx-room-ktx = { group = "androidx.room", name = "room-ktx", version.ref = "room" }
androidx-room-compiler = { group = "androidx.room", name = "room-compiler", version.ref = "room" }

# Imaging, ML Kit, Metadata & QR
androidx-exifinterface = { group = "androidx.exifinterface", name = "exifinterface", version.ref = "exifinterface" }
mlkit-subject-segmentation = { group = "com.google.android.gms", name = "play-services-mlkit-subject-segmentation", version.ref = "mlkitSubjectSegmentation" }
mlkit-selfie-segmentation = { group = "com.google.mlkit", name = "segmentation-selfie", version.ref = "mlkitSelfieSegmentation" }
play-services-base = { group = "com.google.android.gms", name = "play-services-base", version.ref = "playServicesBase" }
zxing-core = { group = "com.google.zxing", name = "core", version.ref = "zxingCore" }
coil-compose = { group = "io.coil-kt", name = "coil-compose", version.ref = "coilCompose" }

# Testing
junit = { group = "junit", name = "junit", version.ref = "junit" }
androidx-junit = { group = "androidx.test.ext", name = "junit", version.ref = "androidxTestExt" }
androidx-espresso-core = { group = "androidx.test.espresso", name = "espresso-core", version.ref = "espresso" }
androidx-compose-ui-test-junit4 = { group = "androidx.compose.ui", name = "ui-test-junit4" }
androidx-compose-ui-test-manifest = { group = "androidx.compose.ui", name = "ui-test-manifest" }

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
compose-compiler = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
ksp = { id = "com.google.devtools.ksp", version.ref = "ksp" }
androidx-room = { id = "androidx.room", version.ref = "room" }
```

### App `build.gradle.kts` Highlights
- `plugins`: `android-application`, `compose-compiler`, `kotlin-serialization`, `ksp`, `androidx-room`.
- `room { schemaDirectory("$projectDir/schemas") }`.
- `buildFeatures { compose = true; buildConfig = true }`.
- `androidResources { noCompress += listOf("glsl", "cube", "bin") }`.

### `AndroidManifest.xml` Configuration
- **Permissions:**
  - `android.permission.CAMERA`
  - `android.permission.RECORD_AUDIO` (requested lazily when entering `720p VIDEO` mode or recording)
  - `android.permission.WRITE_EXTERNAL_STORAGE` (`android:maxSdkVersion="28"` for API 26–28 `MediaStore` writes; API 29+ uses scoped `MediaStore` without storage permissions)
  - `android.permission.READ_MEDIA_IMAGES` (`minSdk` 33+) & `READ_EXTERNAL_STORAGE` (`maxSdkVersion="32"`): optional only if scanning `DCIM/SilverCCD` outside app-owned MediaStore entries; gallery import uses zero-permission `PickVisualMedia`.
- **Hardware Features:**
  - `<uses-feature android:name="android.hardware.camera.any" android:required="true" />`
  - `<uses-feature android:name="android.hardware.camera.autofocus" android:required="false" />`
  - `<uses-feature android:name="android.hardware.camera.flash" android:required="false" />`
  - `<uses-feature android:glEsVersion="0x00030000" android:required="true" />`
- **Application Metadata & Providers:**
  - `<meta-data android:name="com.google.mlkit.vision.DEPENDENCIES" android:value="subject_segment" />`
  - `FileProvider` (`${applicationId}.fileprovider`) exposing `cacheDir/exports/` for sharing Contact Sheets, IG Carousels, and Recipe QR cards.
  - `MainActivity`: `android:screenOrientation="portrait"` (keeps authentic compact camera handling while sensor orientation rotation matrices handle physical orientation metadata & UI icon rotation cleanly), `android:windowSoftInputMode="adjustResize"`.

---

## 3. Project Package & Directory Structure

Feature-first architecture under `app/src/main/java/com/silverccd/camera/`:

```text
app/
├── src/main/
│   ├── AndroidManifest.xml
│   ├── res/
│   │   ├── drawable/
│   │   │   ├── ic_launcher_background.xml      # Obsidian-to-cobalt radial aperture backdrop
│   │   │   ├── ic_launcher_foreground.xml      # Brushed-titanium W690 body + multi-ring lens + xenon spark
│   │   │   └── ic_launcher_monochrome.xml      # Android 13+ themed monochrome vector mark
│   │   ├── mipmap-anydpi-v26/
│   │   │   ├── ic_launcher.xml
│   │   │   └── ic_launcher_round.xml
│   │   ├── raw/
│   │   │   ├── pass_vertex.vert
│   │   │   ├── pass_input_demosaic.frag        # OES / RAW16 Bayer / YUV420 / RGBA -> Linear + Xenon falloff
│   │   │   ├── pass_bokeh.frag                 # Depth-guided disc/hexagonal bokeh + edge feathering
│   │   │   ├── pass_bloom_extract.frag         # Highlight threshold + 4-point starburst streaks
│   │   │   ├── pass_gaussian_blur.frag         # Separable 9-tap Gaussian blur (H/V)
│   │   │   ├── pass_lut_optics.frag            # Bloom screen, 25mm optics, 3D LUT, Split Flash WB, Picture Effects, LCD Sim
│   │   │   ├── pass_ccd_grain_nr.frag          # ISO CCD luma/chroma noise + BIONZ bilateral NR
│   │   │   ├── pass_pip_datestamp.frag         # Dual-cam VGA PiP + glowing amber 7-segment date stamp
│   │   │   ├── lut_w650_daylight.png           # 32x32x32 3D LUT (1024x32 strip)
│   │   │   ├── lut_w690_daylight.png           # Punchier contrast 3D LUT
│   │   │   ├── lut_flash_split.png             # Cool-foreground / warm-background flash LUT
│   │   │   └── lut_toy_camera.png              # Warm/cyan vintage shift LUT
│   │   ├── values/
│   │   │   ├── themes.xml
│   │   │   └── strings.xml
│   │   └── xml/
│   │       └── file_paths.xml
│   └── java/com/silverccd/camera/
│       ├── SilverCCDApp.kt                   # Application class + AppContainer init
│       ├── MainActivity.kt                     # Compose host, permission gates, onKeyDown Volume zoom hook
│       ├── di/
│       │   └── AppContainer.kt                 # Manual deterministic dependency container
│       ├── domain/model/
│       │   ├── CameraModelSpec.kt              # DSC_W650 (1x-5x) vs DSC_W690 (1x-10x) specs
│       │   ├── CaptureMode.kt                  # DAYLIGHT, FLASH, CYBERFUSION, VIDEO_720P
│       │   ├── DevelopParameters.kt            # Serializable shader/optics/date parameters + presets
│       │   ├── PictureEffect.kt                # STANDARD, VIVID, TOY_CAMERA, PARTIAL_COLOR_*
│       │   ├── LensAccessory.kt                # NONE, WIDE_FISHEYE, STARBURST_4PT, FLASH_GEL_*
│       │   ├── ImageSizePreset.kt              # M16_4_3, M10_4_3, M5_4_3, VGA_4_3, M12_16_9
│       │   ├── SceneDetectionType.kt           # PORTRAIT, BACKLIGHT, NIGHT, LANDSCAPE, MACRO, AUTO
│       │   └── RawCaptureMetadata.kt           # Bayer CFA, black/white levels, WB gains, CCM
│       ├── camera/
│       │   ├── CameraCapabilityScanner.kt      # Logical/physical ID discovery, RAW/YUV/Flash/Concurrent checks
│       │   ├── Camera2Controller.kt            # HandlerThread state machine, AE/AF lock, capture pipeline
│       │   ├── OrientationHelper.kt            # Sensor orientation, display rotation, upright pixel matrix
│       │   └── SceneHeuristicAnalyzer.kt       # Real-time iAUTO badge inference from TotalCaptureResult & ML face
│       ├── gl/
│       │   ├── EglCore.kt                      # EGL14 shared/offscreen context + 1x1 Pbuffer + Codec Surface
│       │   ├── GlShaderProgram.kt              # GLES3 shader compilation, uniform caching, error diagnostics
│       │   ├── GlFrameBufferPool.kt            # Ping-pong RGBA16F/RGBA8 FBOs + quarter-res bloom FBOs + VRAM guard
│       │   ├── Lut3dLoader.kt                  # Uploads 1024x32 PNG strips into GL_TEXTURE_3D (32^3)
│       │   ├── DateStampAtlasGenerator.kt      # Procedural glowing 7-segment/pixel-rounded amber glyph atlas
│       │   ├── CyberShaderPipeline.kt          # Executes the multi-pass contract for Viewfinder, Video & Export
│       │   ├── ViewfinderGlView.kt             # GLSurfaceView subclass + lifecycle & tap-focus bridge
│       │   └── OffscreenDevelopEngine.kt       # Isolated EGL pbuffer full-res export (RAW/YUV/Bitmap)
│       ├── ml/
│       │   ├── SegmentationEngine.kt           # SubjectSegmenter (primary) + SelfieSegmenter (stream/fallback)
│       │   └── MaskTextureHelper.kt            # Resizes/normalizes FloatBuffer/ByteBuffer to GL_R8 mask & PNG
│       ├── video/
│       │   ├── Video720pRecorder.kt            # MediaCodec H.264 7.5Mbps + AAC + MediaMuxer + GL input Surface
│       │   └── MonoMicEqProcessor.kt           # AudioRecord 44.1kHz mono + 2012 compact mic bandpass/limiter EQ
│       ├── audio/
│       │   └── SilverCCDSoundEngine.kt         # Procedural WAV synth + SoundPool (startup whir, zoom tick, AF chirp, shutter)
│       ├── data/
│       │   ├── db/
│       │   │   ├── SilverCCDDatabase.kt      # Room database v1
│       │   │   ├── CaptureNegativeEntity.kt
│       │   │   ├── CameraRecipeEntity.kt
│       │   │   ├── NegativeDao.kt
│       │   │   └── RecipeDao.kt
│       │   ├── storage/
│       │   │   ├── NegativeVaultManager.kt     # Internal raw16/yuv/mask/thumb storage + LRU budget guard
│       │   │   └── MediaStoreExporter.kt       # Atomic DCIM/SilverCCD & Movies/SilverCCD export + ExifInterface
│       │   ├── export/
│       │   │   ├── ContactSheetExporter.kt     # Memory Stick Pro Duo, 2012 OS Grid, Seamless IG Carousel split
│       │   │   └── RecipeQrCodec.kt            # ZXing QR encode/decode + compact JSON schema v1
│       │   └── repository/
│       │       ├── CameraRepository.kt
│       │       └── GalleryDevelopRepository.kt
│       └── ui/
│           ├── theme/
│           │   ├── Color.kt                    # SilverCCD Tonal Dark (Google-inspired) + Cyber-shot OSD tokens
│           │   ├── Type.kt                     # Clean sans + tabular monospace telemetry typography
│           │   └── Theme.kt
│           ├── navigation/
│           │   └── SilverCCDNavHost.kt
│           ├── viewfinder/
│           │   ├── ViewfinderViewModel.kt
│           │   ├── ViewfinderScreen.kt         # Live GLSurfaceView + OSD HUD + Mode dial + Shutter
│           │   ├── SilverCCDOsdOverlay.kt      # iAUTO, battery, W[||||]T zoom bar, animated AF brackets
│           │   └── FnQuickMenuSheet.kt         # Picture Effects, Date Stamp, Clip-On Lens, LCD Sim, PiP
│           ├── gallery/
│           │   ├── GalleryViewModel.kt
│           │   └── MemoryStickGalleryScreen.kt # 100MSDCF grid, filter chips, PickVisualMedia import, multi-select
│           ├── develop/
│           │   ├── ReDevelopViewModel.kt
│           │   └── ReDevelopScreen.kt          # Non-destructive negative editor + live GL preview + Save/QR
│           └── studio/
│               ├── ContactSheetScreen.kt       # 4/6/9-shot Photo Dump & IG Carousel builder
│               └── RecipeQrScreen.kt           # Recipe QR generator & live Camera2/Image QR scanner
```

---

## 4. OpenGL ES 3.0 Multi-Pass Shader Contract

### Common Vertex Shader (`pass_vertex.vert`)
- Attributes: `layout(location = 0) in vec2 aPosition`, `layout(location = 1) in vec2 aTexCoord`.
- Uniforms: `uniform mat4 uMvpMatrix;`, `uniform mat4 uTexMatrix;`.
- Passes `out vec2 vTexCoord` (transformed by `uTexMatrix` for OES/orientation alignment).

### Multi-Pass Execution Order & Exact Contracts

| Pass | Shader | Active When | Inputs & Texture Units | Target FBO | Exact Uniforms |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **0** | `pass_input_demosaic.frag` | Always | `uInputKind` (`0=OES`, `1=RAW16`, `2=YUV420`, `3=RGBA8`)<br>`T0`: `uOesTex` (`samplerExternalOES`)<br>`T1`: `uRawTex` (`usampler2D`, `GL_R16UI`, `GL_NEAREST`)<br>`T2/3/4`: `uYTex`, `uUTex`, `uVTex`<br>`T5`: `uRgbaTex`<br>`T6`: `uMaskTex` (`GL_R8`) | `fboA` (`RGBA16F` or `RGBA8` fallback) | `uInputKind`, `uResolution`, `uSourceSize`, `uZoomCropScale`, `uTeleSoftness`, `uCfaPattern` (`0..3`), `uBlackLevel` (`vec4`), `uWhiteLevel` (`float`), `uWbGains` (`vec3`), `uColorMatrix` (`mat3`), `uHighlightShoulder` (`0.72`), `uShadowCrush`, `uFlashMode` (`int`), `uFlashFalloffStrength`, `uHasMask` (`int`) |
| **1** | `pass_bokeh.frag` | `uBokehRadius > 0.001` (`CYBERFUSION` or Re-Develop) | `T0`: `fboA.tex`<br>`T1`: `uMaskTex` | `fboB` | `uTexelSize` (`vec2`), `uBokehRadius` (`float`, `0..28px` scaled to resolution), `uMaskFeather` (`float`), `uBokehBlades` (`int`, `6` hex), `uBokehSpecularBoost` (`float`) |
| **2A** | `pass_bloom_extract.frag` | `uBloomIntensity > 0.0` or Starburst active | `T0`: `fboCurrent.tex` | `fboBloomA` (`1/4` res) | `uBloomThreshold` (`0.85`), `uStarburstEnabled` (`int`), `uStarburstIntensity`, `uTexelSize` |
| **2B/C** | `pass_gaussian_blur.frag` | `uBloomIntensity > 0.0` | `T0`: `fboBloomA` → `fboBloomB` → `fboBloomA` | `fboBloomA` (`1/4` res) | `uDirection` (`vec2(1,0)` then `vec2(0,1)`), `uTexelSize`, `uBlurRadius` |
| **3** | `pass_lut_optics.frag` | Always | `T0`: `fboCurrent.tex`<br>`T1`: `fboBloomA.tex`<br>`T2`: `uLut3dTex` (`sampler3D` `32x32x32`)<br>`T3`: `uMaskTex` | `fboNext` | `uBloomIntensity` (`0.18`), `uBarrelDistortion` (`float`), `uFisheyeStrength`, `uCaStrength` (`vec2` R/B edge fringing), `uVignetteStrength`, `uFlashMode`, `uFlashForegroundKelvin` (`6000.0`), `uFlashBgWarmth`, `uFlashGelColor` (`vec3`), `uFlashGelMix`, `uPictureEffect` (`0=Std, 1=Vivid, 2=Toy, 3=PartR, 4=PartB, 5=PartY`), `uLutMix`, `uContrastBoost`, `uIsLcdPreview` (`int`), `uLcdScanlineStrength` |
| **4** | `pass_ccd_grain_nr.frag` | Always | `T0`: `fboNext.tex` | `fboFinal` | `uResolution`, `uTexelSize`, `uIsoValue` (`float`), `uGrainAmount`, `uShadowGrainBoost` (active `< 0.35` luma in `FLASH`), `uNrStrength`, `uSeed` (`float`, frame/shot hash) |
| **5** | `pass_pip_datestamp.frag` | PiP or Date Stamp enabled, or final screen blit | `T0`: `fboFinal.tex`<br>`T1`: `uPipTex` (optional `OES` or `RGBA8`)<br>`T2`: `uDateAtlasTex` (`RGBA8` glowing 7-seg atlas) | Screen (`0`) or Pbuffer (`0`) | `uPipEnabled` (`int`), `uPipRect` (`vec4` normalized), `uDateMode` (`0=OFF, 1=DATE, 2=DATETIME`), `uDateChars[18]` (`int`), `uDateColor` (`vec3(1.0, 0.56, 0.12)`), `uDateGlowIntensity`, `uResolution` |

### Critical Shader & Hardware Notes
1. **RAW16 Bayer Demosaicing (`GL_R16UI`):**
   - `GL_R16UI` textures **must** use `GL_NEAREST` min/mag filters in GLES 3.0 and be sampled via `texelFetch(uRawTex, ivec2(px), 0)`.
   - Row padding in `Image.Plane.rowStride` (often wider than `width * 2`) is handled cleanly by setting `glPixelStorei(GL_UNPACK_ROW_LENGTH, rowStride / 2)` before `glTexImage2D` (and resetting to `0` afterwards).
   - Malvar-He-Cutler 5x5 edge-aware Bayer demosaicing runs in Pass 0, followed by black-level subtraction, `uWbGains` multiplication, `uColorMatrix` conversion to linear sRGB, and the 1/2.3" CCD highlight shoulder curve (`smoothstep` roll-off compressing `> 0.72` sharply to `1.0`).
2. **CyberFusion Depth-Guided Bokeh Safety:**
   - Pass 1 runs **before** Bloom & LUT (`Pass 2` & `Pass 3`) so blurred out-of-focus background highlights trigger `pass_bloom_extract` and render as glowing 2010s bokeh orbs.
   - Foreground bleed guard: background sample weights multiply by `(1.0 - smoothstep(0.35, 0.75, sampleMask))` so crisp subject hair/shoulders do not smear over the background, while subtle edge feathering keeps transitions natural.
3. **Offscreen EGL Pbuffer & FBO VRAM Budget Management:**
   - A `16M` (`4608x3456`) `RGBA16F` FBO consumes `~127.4 MB`. Allocating 4 full-res float FBOs simultaneously would OOM 4GB–6GB devices.
   - **Mitigation Contract:**
     - Create an offscreen `1x1` EGL Pbuffer (`EGL14.eglCreatePbufferSurface`) so the default window surface uses near-zero VRAM.
     - Query `GL_MAX_TEXTURE_SIZE`, `GL_MAX_RENDERBUFFER_SIZE`, and `EXT_color_buffer_float` (fallback to `GL_RGBA8` if float render targets are unsupported).
     - Allocate **strictly 2 full-res ping-pong FBOs** (`fboA`, `fboB`) + **2 quarter-res bloom FBOs** (`1/4` width x `1/4` height, `~8 MB` total).
     - Check `ActivityManager.MemoryInfo` (`lowMemory` or `availMem < 600 MB`): if constrained, cap internal processing intermediate to `10M` (`3648x2736`) or run `pass_bokeh` at `1/2` resolution with bilinear composite over sharp foreground (`uMaskTex`).
     - Release full-res offscreen FBO textures via `glDeleteTextures`/`glDeleteFramebuffers` after idle timeout (`10s`) or on `onTrimMemory`.
     - Read back via `glReadPixels` in horizontal strips (`e.g. 512-row bands` if needed to reduce transient heap peak) or single direct `ByteBuffer` into `Bitmap` → `ExifInterface`-tagged JPEG.

---

## 5. Camera2 Controller & Device Compatibility Matrix

### Hardware Edge-Case Strategy Matrix

| Hardware Capability | Detection Check | Primary Path | Graceful Fallback Path |
| :--- | :--- | :--- | :--- |
| **Bayer RAW Support** | `REQUEST_AVAILABLE_CAPABILITIES_RAW` + `getOutputSizes(ImageFormat.RAW_SENSOR)` non-empty | Single-frame `RAW_SENSOR` capture + `TotalCaptureResult` black/white/WB/CCM → GPU Bayer demosaic | Single-frame un-enhanced `YUV_420_888` (`CONTROL_SCENE_MODE_DISABLED`, `NOISE_REDUCTION_MODE_MINIMAL`, `EDGE_MODE_OFF`) → GPU BT.601/709 + highlight shoulder curve |
| **Physical Telephoto (`CyberFusion`)** | `LOGICAL_MULTI_CAMERA` + `getPhysicalCameraIds()` + 35mm eq. `45mm–85mm` | (1) Direct physical ID if listed & openable; (2) Logical camera session with `OutputConfiguration.setPhysicalCameraId(teleId)` (API 28+); (3) Logical `CONTROL_ZOOM_RATIO` (`2.0x–3.0x`) | Smooth `1.7x` main-sensor center crop (`SCALER_CROP_REGION` / UV zoom) + face/eye AF lock |
| **Hardware Flash Unit** | `CameraCharacteristics.FLASH_INFO_AVAILABLE` | `FLASH` mode AE pre-capture + `-1.7 EV` + `1/60s–1/125s` lock + `FLASH_MODE_SINGLE` | Software Xenon center-falloff boost + UI indicator ("Virtual Flash") |
| **Concurrent Dual-Camera (PiP)** | `CameraManager.getConcurrentCameraIds()` (API 30+) containing `{backId, frontId}` | Simultaneous back + front `VGA` (`640x480`) capture sessions composited live & on capture | Sequential Reaction Mode: captures main back frame, flashes "Look at front cam!", opens front `VGA` for quick `1.2s` reaction frame & composites PiP |
| **ML Kit Subject Segmentation** | `ModuleInstall.getClient(context).areModulesAvailable(SubjectSegmentation.getClient(...))` | Unbundled Play Services `SubjectSegmenter` (segments people, pets, products, arbitrary subjects) | Bundled `SelfieSegmenter` (`STREAM_MODE` for live preview, `SINGLE_IMAGE_MODE` for offline/emulator fallback) |

### Anti-HDR Camera2 Request Baseline
Every repeating preview and still capture `CaptureRequest.Builder` enforces:
- `CONTROL_MODE = CONTROL_MODE_AUTO`
- `CONTROL_SCENE_MODE = CONTROL_SCENE_MODE_DISABLED`
- `CONTROL_EXTENDED_SCENE_MODE = CONTROL_EXTENDED_SCENE_MODE_DISABLED` (API 30+)
- `CONTROL_AE_MODE = CONTROL_AE_MODE_ON` (never `ON_AUTO_FLASH` or vendor night/HDR)
- `EDGE_MODE = EDGE_MODE_OFF` (prevents crispy smartphone oversharpening halos)
- `NOISE_REDUCTION_MODE = NOISE_REDUCTION_MODE_OFF` (or `MINIMAL` if required by session template)
- **Do NOT** use `CameraExtensionCharacteristics` (`EXTENSION_HDR`, `EXTENSION_NIGHT`, `EXTENSION_BOKEH`).

### `FLASH` Pre-Capture State Machine (`-1.7 EV` + Fast Shutter)
```text
IDLE_PREVIEW
  └─[Shutter Pressed in FLASH Mode]─> PRE_AF_LOCK
        (Trigger CONTROL_AF_TRIGGER_START; wait for FOCUSED_LOCKED / NOT_FOCUSED_LOCKED or 900ms timeout)
        └─> PRE_AE_METERING_MINUS_1_7_EV
              (Set CONTROL_AE_EXPOSURE_COMPENSATION = round(-1.7 / aeStepFloat), clamp to aeCompRange;
               Trigger CONTROL_AE_PRECAPTURE_TRIGGER_START; wait for CONVERGED / FLASH_REQUIRED or 1200ms timeout)
              └─> LOCK_AE_FAST_SHUTTER
                    (Read last TotalCaptureResult exposureTime; if > 1/60s (16_666_666 ns), switch to
                     CONTROL_AE_MODE_OFF for single capture with SENSOR_EXPOSURE_TIME = clamp(exposureTime, 1/125s, 1/60s)
                     and SENSOR_SENSITIVITY = clamped ISO <= 1600, else keep CONTROL_AE_LOCK = true)
                    └─> SINGLE_FRAME_FLASH_CAPTURE
                          (Set FLASH_MODE = FLASH_MODE_SINGLE, target RAW_SENSOR or YUV_420_888 ImageReader)
                          └─> RESTORE_PREVIEW (Unlock AE/AF, reset EV to mode default: +0.3 EV Daylight / 0.0 CyberFusion)
```

### Sensor Orientation, Rotation & `GLSurfaceView` Lifecycle
1. **Upright Pixel Baking Formula:**
   - Compute `deviceRotationDegrees` from `OrientationEventListener` (snapped to `0, 90, 180, 270` even when UI is locked portrait!).
   - Back camera capture rotation: `(sensorOrientation - deviceRotationDegrees + 360) % 360`.
   - Front camera capture rotation (PiP): `(sensorOrientation + deviceRotationDegrees) % 360` + horizontal mirror flag (`LENS_FACING_FRONT`).
   - Pass exact `captureRotationDegrees` into `OffscreenDevelopEngine` (`uMvpMatrix` rotation) so the **GPU outputs physically upright pixels** and `ExifInterface.TAG_ORIENTATION` is written as `ORIENTATION_NORMAL` (`1`). That guarantees the burned-in orange date stamp is always cleanly oriented in the bottom-right corner regardless of portrait/landscape shooting!
2. **`GLSurfaceView` Choice & Lifecycle Synchronization:**
   - Use **`GLSurfaceView`** (inside Compose `AndroidView`) over `TextureView`: direct hardware-composited `SurfaceView` layer avoids an extra GPU copy, gives tighter frame pacing for 60fps viewfinder + `MediaCodec` surface sharing, and uses `RENDERMODE_WHEN_DIRTY`.
   - **Lifecycle Contract:**
     - `LifecycleEventObserver` calls `glSurfaceView.onResume()` / `glSurfaceView.onPause()` strictly in sync with `ON_RESUME` / `ON_PAUSE`.
     - `SurfaceTexture` is created inside `Renderer.onSurfaceCreated()` and surfaced to `Camera2Controller` via a `Channel`/callback; when `ON_PAUSE` fires, `Camera2Controller.closeCamera()` acquires a `Mutex`/`Semaphore(1)` and waits for inflight capture requests to drain before releasing `SurfaceTexture`.
     - All uniform state updates copy immutable `RenderSnapshot` objects via `glSurfaceView.queueEvent { ... }` — zero shared mutable state across threads.

---

## 6. Room Database & Non-Destructive Negative Schema

### Room Entities & DAOs (`SilverCCDDatabase`, version 1)

#### 1. `CaptureNegativeEntity` (`tableName = "capture_negatives"`)
| Column | Type | Purpose |
| :--- | :--- | :--- |
| `id` | `String` (`@PrimaryKey`) | UUID v4 identifying negative + sidecar files |
| `displayName` | `String` | DCF filename (`DSC00001.JPG`, `DSC00002_EDIT.JPG`) |
| `mediaStoreUri` | `String` | Public `content://media/external/images/media/...` URI |
| `negativePath` | `String` | Relative path inside `filesDir/silverccd/negatives/` |
| `negativeFormat` | `String` | `RAW16_BIN` \| `YUV_LOSSLESS` \| `IMPORTED_PNG` |
| `rawMetadataJson` | `String?` | Serialized `RawCaptureMetadata` (black/white levels, WB, CCM, CFA) |
| `depthMaskPath` | `String?` | Relative path to `8-bit` lossless grayscale mask PNG (`masks/<id>_mask.png`) |
| `pipFramePath` | `String?` | Optional path to front camera `VGA` reaction JPEG (`pip/<id>_pip.jpg`) |
| `thumbnailPath` | `String` | Fast `360x270` JPEG preview for `100MSDCF` gallery scrolling |
| `cameraModel` | `String` | `DSC_W650` \| `DSC_W690` |
| `captureMode` | `String` | `DAYLIGHT` \| `FLASH` \| `CYBERFUSION` |
| `developParamsJson` | `String` | Serialized `DevelopParameters` (mode, effect, lens, sliders, bokeh, date stamp) |
| `width` / `height` | `Int` | Full upright export dimensions (e.g., `4608` x `3456`) |
| `iso` | `Int` | Captured ISO sensitivity |
| `shutterSpeedNs` | `Long` | Exposure duration in nanoseconds |
| `focalLengthMm` | `Float` | 35mm-equivalent focal length (`25.0f..250.0f`) |
| `isImported` | `Boolean` | `true` if imported via `PickVisualMedia` |
| `createdAtEpochMs` | `Long` | Capture/import timestamp |

#### 2. `CameraRecipeEntity` (`tableName = "camera_recipes"`)
| Column | Type | Purpose |
| :--- | :--- | :--- |
| `id` | `String` (`@PrimaryKey`) | UUID or built-in slug (`preset_w650_summer`, etc.) |
| `name` | `String` | User/built-in preset name (`2012 Beach Flash`, `Neon W690`) |
| `author` | `String` | Creator handle or `"Sony BIONZ"` |
| `isBuiltIn` | `Boolean` | Prevents accidental deletion of factory presets |
| `recipeParamsJson` | `String` | Serialized `DevelopParameters` (bloom, shadowCrush, flashCoolness, grain, vignette, lut, effect, lens) |
| `schemaVersion` | `Int` | `1` (forward-compatible QR import parser) |
| `createdAtEpochMs` | `Long` | Creation epoch |

### File Storage Layout & MediaStore Contract
```text
context.filesDir/silverccd/
├── negatives/<uuid>.raw16   (or .yuv / .png)
├── masks/<uuid>_mask.png    (768px-max-edge grayscale confidence mask, ~200 KB)
├── pip/<uuid>_pip.jpg       (640x480 optional front frame)
└── thumbs/<uuid>_thumb.jpg  (360x270 gallery thumbnail)

Public MediaStore Outputs (Zero Watermark):
├── DCIM/SilverCCD/DSC0XXXX.JPG     (Stills, Re-Develops, Contact Sheets, Carousel Slices)
└── Movies/SilverCCD/MAH0XXXX.MP4   (1280x720 @ 30fps BIONZ Video)
```
- **EXIF Injection (`ExifInterface`):** Every saved JPEG receives `TAG_MAKE = "SONY"`, `TAG_MODEL = "DSC-W650"` or `"DSC-W690"`, `TAG_FOCAL_LENGTH`, `TAG_FOCAL_LENGTH_IN_35MM_FILM`, `TAG_PHOTOGRAPHIC_SENSITIVITY`, `TAG_EXPOSURE_TIME`, `TAG_F_NUMBER` (`2.6`–`6.3` stepped by zoom), `TAG_DATETIME_ORIGINAL`, `TAG_IMAGE_WIDTH`, `TAG_IMAGE_LENGTH`, and `TAG_ORIENTATION = ORIENTATION_NORMAL`.
- **Vault Budget Management:** Tracks total bytes in `silverccd/negatives/` (default soft cap `2.0 GB` with warning banner & 1-tap "Purge Oldest Negatives while Keeping Public JPEGs").

---

## 7. Jetpack Compose UI/UX Blueprints

### App Color Scheme (Google Official App Ergonomics + 2012 Cyber-shot Tonal Identity)
Inspired by the clean tonal layering, pill chips, and high-legibility dark surfaces of Google Photos / Pixel Camera — without copying Google's exact `#1A73E8`/`#8AB4F8` blue — paired with authentic 2012 Sony Cyber-shot telemetry hues:
- **App Surfaces (Obsidian & Carbon Tonal Elevation):**
  - `SurfaceVoid = #0B0D11` (Viewfinder & full-bleed canvas)
  - `SurfaceContainerLow = #13161D` (Bottom sheets, gallery background)
  - `SurfaceContainer = #1B202A` (Cards, recipe pills, `Fn` menu panel)
  - `SurfaceContainerHigh = #252B38` (Active toggles, elevated chips)
  - `OnSurfacePrimary = #F1F4F9` | `OnSurfaceSecondary = #A3AEBF`
- **Brand & Interactive Accents:**
  - `PrimaryCyberCobalt = #7CB4FF` (dark theme interactive) / `#2563EB` (tonal fill) / `OnPrimaryContainer = #DCEBFF` — crisp Sony Cyber-shot cobalt-blue spirit adapted to M3 tonal accessibility.
  - `SecondaryIceCyan = #5CE1E6` — `CYBERFUSION` badge, active bokeh depth ring, GL telemetry.
  - `TertiaryXenonAmber = #FF9B26` — Burned-in 2012 LCD date stamp, Xenon flash charge indicator, `W690` badge.
  - `StatusBionzEmerald = #34D399` — AF focus lock brackets, battery bars, `iAUTO` detection chip.
- **Typography:** Clean geometric sans (Roboto/Google Sans-aligned M3 scale) for modern settings & sheets; crisp **tabular monospace (`FontFeatureSettings = "tnum"`)** for ISO, shutter speed, `16M`, zoom steps, and `100MSDCF` counters.

### App Logo / Adaptive Icon Concept
- **Visual Metaphor:** A sleek, iconic pocket compact camera seen straight-on, merging brushed 2012 hardware minimalism with Google's bold layered flat-vector craft:
  - **Background Layer (`ic_launcher_background.xml`):** Radial obsidian-to-midnight-cobalt gradient (`#0D1117` → `#162647`) etched with subtle concentric 10%-opacity aperture ring ticks.
  - **Foreground Layer (`ic_launcher_foreground.xml`):**
    1. Rounded anodized brushed-silver/graphite camera chassis (`36dp` inset safe zone) with a subtle chamfered top grip bar.
    2. Protruding multi-ring telescoping lens barrel offset slightly toward center-left: outer chrome ring, middle black `SONY / ZEISS`-inspired barrel ring, and deep **cobalt-cyan multi-coated glass core** (`#1D4ED8` → `#38BDF8`) featuring a curved glass specular arc and a 6-blade iris aperture silhouette (`CyberFusion` homage).
    3. Top-right **Xenon Flash Pill** glowing with a warm `#FF9B26` → `#FFF7ED` horizontal specular core + tiny crimson self-timer indicator dot.
  - **Monochrome Layer (`ic_launcher_monochrome.xml`):** Crisp single-tone cutout of the chassis, lens aperture, and flash pill for Android 13+ Material You themed icons.

### Screen Blueprints

#### 1. `ViewfinderScreen` (Primary Camera Experience)
```text
┌──────────────────────────────────────────────────────────┐
│ [W650|W690]  [16M 4:3]  [iAUTO: Portrait]   [████░] 84   │  <- 2012 Cyber-shot Top OSD
│ [FUSION] [GEL:OFF] [DATE:'12]              [LCD:230k]    │
├──────────────────────────────────────────────────────────┤
│                                                          │
│                                            ┌──────────┐  │
│                                            │  PiP VGA │  │  <- Optional Dual-Cam PiP
│                      ┌──────────┐          └──────────┘  │
│                      │  [    ]  │  <- Animated Green     │
│                      │  [    ]  │     AF Brackets +      │
│                      └──────────┘     Tap-Focus EV Bar   │
│                                                          │
│             W [|||||------] T  3.0x (75mm)               │  <- Stepped Zoom Bar
├──────────────────────────────────────────────────────────┤
│ [Fn]       (DAYLIGHT)  (FLASH)  [FUSION]  (720p REC)     │  <- Google-Style Mode Carousel
│                                                          │
│ [Thumb]              ((  SHUTTER  ))          [Switch/⚡] │  <- 100MSDCF Gallery + Lens/Flash
└──────────────────────────────────────────────────────────┘
```
- **Hardware Integration:** `MainActivity.onKeyDown` intercepts `KEYCODE_VOLUME_UP` / `KEYCODE_VOLUME_DOWN` while `ViewfinderScreen` is active to step optical/digital zoom smoothly with Sony stepper ticks (`SoundPool`) and haptics.

#### 2. `FnQuickMenuSheet` (Expandable Classic Sony Rail + M3 Tonal Cards)
- Left/Top quick tabs:
  - **Model:** `DSC-W650 (1x–5x, Warm)` vs `DSC-W690 (1x–10x, Punchy)`
  - **Picture Effect:** `Standard`, `Vivid`, `Toy Camera`, `Partial Color (Red / Blue / Yellow)`
  - **Image Size:** `16M (4:3)`, `10M (4:3)`, `5M (4:3)`, `VGA`, `12M (16:9)`
  - **Write Date:** `OFF` / `DATE` / `DATE & TIME` + **Custom Year Wheel** (default `2012` or current year)
  - **Clip-On Lens:** `None`, `Wide Fisheye`, `4-Point Starburst`, `Flash Gel (Amber / Rose / Cyan)`
  - **Hardware & Simulation:** `230k-Dot 3.0" LCD` toggle, `Dual-Cam PiP` toggle, `Sound & Haptics` toggle, `Camera Recipes & QR`.

#### 3. `MemoryStickGalleryScreen` (`100MSDCF` Playback & Import)
- Header styled after Google Photos tonal app bar fused with a `Memory Stick PRO Duo` pill (`100MSDCF • 42 Negatives • 312 MB`).
- Filter chips: `All`, `W650`, `W690`, `CyberFusion`, `Flash`, `720p Video`, `Imported`.
- Bottom/Floating controls:
  - **Import Photo** (`PickVisualMedia`) to develop any phone gallery image through the BIONZ GLSL pipeline.
  - **Multi-Select Action Bar** (`4`, `6`, or `9` shots selected) → **"Build Photo Dump / Contact Sheet"**.
- Full-screen pager detail view:
  - Displays exported photo + authentic 2012 telemetry footer (`SONY DSC-W690 • 75mm • f/3.5 • 1/125s • ISO 400`).
  - Primary Google-style tonal pill button: **"Re-Develop Negative"** (opens `ReDevelopScreen`).

#### 4. `ReDevelopScreen` (Non-Destructive Negative Lab)
- Top 60%: Real-time GPU-rendered preview of the saved `RAW16`/`YUV` negative + cached `depthMaskPath` (runs `CyberShaderPipeline` on `GLSurfaceView` or live FBO preview surface at interactive 60fps when dragging sliders!).
- Bottom 40%: Scrollable M3 tonal control deck:
  - **Capture Mode Switch:** `Daylight` ↔ `Flash` ↔ `CyberFusion`
  - **Camera Body:** `DSC-W650` ↔ `DSC-W690`
  - **CyberFusion Bokeh Radius** slider (`0..28px`)
  - **Fine-Tune Sliders:** `Highlight Bloom`, `Shadow Crush`, `Flash Coolness`, `CCD Grain`, `Vignette`
  - **Effects & Date Stamp:** Picture Effect, Clip-On Lens, Date Stamp toggle & Year selector
  - Actions: **"Export Copy to DCIM/SilverCCD"**, **"Overwrite Export"**, **"Save as QR Recipe"**.

#### 5. `ContactSheetScreen` & `RecipeQrScreen`
- **Contact Sheet Builder:** Accepts `4`, `6`, or `9` selected photos; live canvas preview switching between:
  1. **Memory Stick Pro Duo Contact Sheet:** Dark brushed-graphite frame, perforated filmstrip border, `100MSDCF` index numbers, EXIF micro-captions under each frame.
  2. **2012 Retro OS Folder Grid:** Early-2010s glossy window chrome (`100MSDCF — My Pictures`), beveled thumbnails, retro status bar.
  3. **Seamless IG Carousel Split:** Composes a wide multi-photo panoramic spread (`N × 1080 × 1350`) with overlapping Polaroid/Contact margins and slices it into sequential swipeable `1080x1350` JPEGs in `DCIM/SilverCCD`.
- **QR Camera Recipes:** Encodes `DevelopParameters` into compact JSON v1 (`silverccd://r/v1/...`) rendered via `ZXing` `QRCodeWriter` onto a collectible Cyber-shot recipe card; includes live Camera2/Gallery QR importer via `ZXing` `MultiFormatReader`.

---

## 8. Phased Implementation Roadmap (Phases 1–5)

Each phase ends with concrete compilation and functional verification gates before advancing.

### Phase 1 — Project Scaffold, Theme, App Icon & Real-Time Camera2 + OpenGL ES 3.0 Viewfinder
- **Deliverables:**
  - `gradle/libs.versions.toml`, `build.gradle.kts`, `AndroidManifest.xml`, adaptive vector app icon (`ic_launcher_*`), M3 Google-inspired dark color scheme & typography.
  - `CameraCapabilityScanner`, `Camera2Controller` (strict anti-HDR baseline + `GLSurfaceView` `SurfaceTexture` binding + `Mutex`/lifecycle safety + `OrientationHelper`).
  - `EglCore`, `GlShaderProgram`, `ViewfinderGlView`, and basic `pass_input_demosaic.frag` (OES preview) + stepped `W [||||] T` zoom (`Volume Up/Down` + touch slider) + `SilverCCDSoundEngine` + haptics.
  - Minimal `ViewfinderScreen` with top Cyber-shot HUD and bottom mode/shutter skeleton.
- **Verification Gate:** `./gradlew assembleDebug` passes with zero errors; launches on device/emulator, requests camera permission cleanly, renders 60fps live viewfinder, responds to Volume keys zoom & tap-to-focus brackets.

### Phase 2 — Full Multi-Pass GLSL Shaders, Three Modes (`DAYLIGHT`, `FLASH`, `CYBERFUSION`) & Full-Res Export
- **Deliverables:**
  - All 6 GLSL fragment shaders (`pass_input_demosaic`, `pass_bokeh`, `pass_bloom_extract`, `pass_gaussian_blur`, `pass_lut_optics`, `pass_ccd_grain_nr`, `pass_pip_datestamp`) + 3D LUT generator/assets (`Lut3dLoader`) + `DateStampAtlasGenerator`.
  - `Camera2Controller` single-frame capture paths: `RAW_SENSOR` (`DNG`/Bayer buffer + metadata) and `YUV_420_888` fallback; `FLASH` pre-capture `-1.7 EV` + `1/60s–1/125s` lock state machine; `CYBERFUSION` physical telephoto ID / `OutputConfiguration.setPhysicalCameraId` / `1.7x` crop fallback.
  - `SegmentationEngine` (ML Kit Subject Segmentation + bundled Selfie Segmentation live/offline fallback) + `MaskTextureHelper`.
  - `OffscreenDevelopEngine` (1x1 EGL pbuffer + 2 ping-pong FBOs + quarter-res bloom FBOs + VRAM cap guards) + `MediaStoreExporter` (`DCIM/SilverCCD/DSC0XXXX.JPG` + full Sony `ExifInterface`).
- **Verification Gate:** `./gradlew assembleDebug testDebugUnitTest`; verify `DAYLIGHT` sky halation, `FLASH` strobe falloff + grain, and `CYBERFUSION` foreground cutout + bokeh bloom in exported `DCIM/SilverCCD` JPEGs with verified Sony EXIF tags.

### Phase 3 — Authentic Cyber-shot UX, Picture Effects, Clip-On Lenses, Dual-Cam PiP & 720p MP4 Video
- **Deliverables:**
  - `DSC-W650` vs `DSC-W690` model switching (color/contrast curves, `1x–5x` vs `1x–10x`, `>6x` tele softness), `FnQuickMenuSheet`, `iAUTO` dynamic scene inference (`SceneHeuristicAnalyzer`), `230k-Dot 3.0" LCD` preview shader mode, Picture Effects (`Vivid`, `Toy Camera`, `Partial Color R/B/Y`), Clip-On Lenses (`Wide Fisheye`, `4-Point Starburst`, `Flash Gels`).
  - Dual-Camera PiP (`getConcurrentCameraIds()` concurrent stream + Sequential Reaction fallback).
  - `Video720pRecorder` (`MediaCodec` H.264 `1280x720 @ 30fps ~7.5 Mbps` via OpenGL ES input `Surface` + `MonoMicEqProcessor` + `Movies/SilverCCD/MAH0XXXX.MP4`, continuous torch & stepped zoom during recording).
- **Verification Gate:** Record and play back `MAH0XXXX.MP4` with live BIONZ shader + EQ audio; test all `Fn` presets, date stamp custom year burn-in, and PiP corner composite.

### Phase 4 — Room Negative Vault, `100MSDCF` Gallery, Non-Destructive Re-Develop & Photo Import
- **Deliverables:**
  - Room `SilverCCDDatabase`, `NegativeVaultManager` (storing `raw16`/`yuv` negatives + `8-bit` mask PNGs + `360x270` thumbnails + 2GB LRU budget guard).
  - `MemoryStickGalleryScreen` (`100MSDCF` grid, model/mode filters, EXIF sheet, `PickVisualMedia` import flow).
  - `ReDevelopScreen` powered by `OffscreenDevelopEngine` / interactive GL preview allowing non-destructive mode switching (`Daylight` ↔ `Flash` ↔ `CyberFusion`), bokeh slider, recipe tweaks, and date stamp year edits.
- **Verification Gate:** Capture in `Daylight`, open `100MSDCF`, tap **Re-Develop**, convert non-destructively to `CyberFusion` with updated `2012` orange date stamp, export new JPEG, and verify Room + storage persistence across app restarts.

### Phase 5 — Photo Dump Contact Sheet / Carousel Exporter, QR Camera Recipes & Verification Suite
- **Deliverables:**
  - `ContactSheetExporter` + `ContactSheetScreen` (`4/6/9` photo Memory Stick Pro Duo Contact Sheet, 2012 Retro OS Folder Grid, and multi-slice `1080x1350` IG Carousel split).
  - `RecipeQrCodec` + `RecipeQrScreen` (ZXing QR generation onto Cyber-shot recipe card + live Camera2/Image QR scanner + preset CRUD in Room).
  - Unit tests (`DevelopParameters` serialization, QR round-trip, rotation/orientation math, `iAUTO` heuristic, EV step math, Room DAO instrumented tests) + UI smoke pass.
- **Verification Gate:** Full `./gradlew assembleDebug testDebugUnitTest lintDebug` clean pass; end-to-end verification of Contact Sheet export and Recipe QR encode/decode round-trip.
