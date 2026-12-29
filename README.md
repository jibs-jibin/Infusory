# Atlas 3D

A Kotlin viewer for the five supplied GLBs. One Activity hosts Android Views on API 24 and above. All assets are local.

## Run

Open the project root in Android Studio with SDK 36 and a compatible Gradle JDK (tested with JBR 25). Run the app configuration or use `gradlew.bat installDebug` on Windows. The included Gradle wrapper uses 9.5.0. Debug and release builds use different signing keys. Uninstall an existing differently signed build before switching.

Tap **Add model**, choose a model and repeat. Drag a card to move it or pinch to resize. Tap **↻** to switch that card to rotation and zoom. The green control switches back. **Aa** toggles labels and **×** closes the card. Enlarge a card before inspecting dense labels.

## Design and trade-offs

- **MainActivity.kt** owns the canvas and input. Each card keeps independent mode and pose state. Pointer splitting is disabled so a second finger over another card stays with the first gesture.
- **Renderer.kt** uses Android OpenGL ES 2.0 and EGL for broad hardware support and control over draw frequency. One GL thread, context and shader program serve separate TextureViews. Idle cards keep their last buffers. Dragging moves the View. Changes to pose or viewport request a draw, coalescing queued updates. Closing a card queues buffer, texture and surface cleanup on the rendering thread.
- **Model.kt** reads packed GLB buffers and recursively composes node transforms. Each extras.prop string is paired with its node's world origin. The Canvas overlay uses the same orthographic projection as the mesh each rendered frame. It skips offscreen anchors. Base color textures are downsampled to approximately 512 pixels per side or smaller and CPU bitmaps are recycled.

## Measurements

Android 14 API 34 x86_64 emulator, 2 GB RAM, 720 × 1440, SwiftShader. Signed release, five models, microscope labels on. Reset `adb shell dumpsys gfxinfo dev.atlas.viewer reset`, rotate the microscope for 1.7 seconds and drag the lungs for 1.2 seconds. Read `adb shell dumpsys gfxinfo dev.atlas.viewer` and `adb shell dumpsys meminfo dev.atlas.viewer`.

| UI frames | Median | p95 | p99 | Janky frames | Process PSS |
| --- | --- | --- | --- | --- | --- |
| 177 | 14 ms | 26 ms | 53 ms | 3 (1.69%) | 55.5 MiB |

This short run measures Android UI timing. The emulator did not report separate graphics memory. Sustained 30 fps for model rendering remains unverified on physical hardware. The debug instrumentation test passed movement, resizing, rotation, zoom, sibling isolation, switching modes and removal. Run it with `gradlew.bat installDebug installDebugAndroidTest` then `adb shell am instrument -w dev.atlas.viewer.test/dev.atlas.GestureTest`.

## Limits and next steps

The loader supports the supplied static meshes with float attributes and unsigned short indices. Simple directional lighting, approximate transparency and reduced texture resolution trade visual fidelity for cost. Small labels may be crowded. The solar system includes “Bronchial tree” in its source metadata, displayed verbatim. Overlapping cards can cover controls. Each duplicate uses separate GPU storage and a large load can delay other GL work. Next priorities are a sustained Perfetto trace on a 2–3 GB handset, repeated open/close memory checks, shared model buffers and improved label placement.
