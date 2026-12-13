# Kinno TV credits and source references

Kinno is an independent Android TV fork distributed under the [GNU GPL v3](LICENSE). Kinno changes the TV interface, navigation, playback controls, captions, source setup and release packaging. Original copyright notices remain with their respective authors.

## Application sources

All three source snapshots carry the same GPL v3 license text.

| Project | Revision | Contribution |
| --- | --- | --- |
| NuvioMedia / NuvioTV 1.1.0 | [`12d96bced9821bdf4bc233039ffb1ccd1795e55b`](https://github.com/NuvioMedia/NuvioTV/tree/12d96bced9821bdf4bc233039ffb1ccd1795e55b) | Android TV application, playback stack and bundled libraries |
| luqmanfadlli / NuvioMobile-Enhanced | [`30da4fe36902b014416bede9d0c7e986d28cfb06`](https://github.com/luqmanfadlli/NuvioMobile-Enhanced/tree/30da4fe36902b014416bede9d0c7e986d28cfb06) | Live TV and programme guide reference |
| ysosrs123 / NuvioTV-Fork (Arc) | [`2d30534d8aca2db93006dd36aade00e8c43b567e`](https://github.com/ysosrs123/NuvioTV-Fork/tree/2d30534d8aca2db93006dd36aade00e8c43b567e) | [WeTrakr and Floppy integration](TRACKER_PORT.md) |

## Playback and extensions

The [bundled AARs](app/libs/) come from the [NuvioTV snapshot](https://github.com/NuvioMedia/NuvioTV/tree/12d96bced9821bdf4bc233039ffb1ccd1795e55b/app/libs). Two match the SHA-256 digests of published release assets.

| Component | Source and notices | SHA-256 |
| --- | --- | --- |
| [Nuvio Engine 0.1.6](https://github.com/NuvioMedia/nuvio-engine/releases/tag/v0.1.6) | [Source](https://github.com/NuvioMedia/nuvio-engine/tree/v0.1.6) · [GPL v3](https://github.com/NuvioMedia/nuvio-engine/blob/v0.1.6/LICENSE) | `66b049a3625bfdc39c3b5d25a0af9bbc127c530512617e9f57cd988c019d33d6` |
| [nuvio-libass 0.0.13](https://github.com/NuvioMedia/nuvio-libass/releases/tag/v0.0.13) | [Source](https://github.com/NuvioMedia/nuvio-libass/tree/v0.0.13) · [Credits for libass-android, Plezy and native libass](https://github.com/NuvioMedia/nuvio-libass/blob/v0.0.13/ATTRIBUTION.md) | `4d3a51b7fd4bdf94399bbcf7cc1ee9b231a0f0b72725772d9f5efe0ff717c029` |

The remaining local Media3, decoder, NextLib and QuickJS binaries have no verified match to an exact source revision. The project links below identify their upstream code. Individual components retain their own licenses.

- [AndroidX Media3](https://github.com/androidx/media/tree/1.8.0) (Apache 2.0), [FFmpeg](https://ffmpeg.org/download.html) and [NextLib](https://github.com/anilbeesetti/nextlib) (GPL v3). See the [decoder build notes](app/libs/README.md) and [optional FFmpeg downmix module credits](ffmpeg-decoder-downmix/NOTICE.md) for Media3 and Kodi.
- [QuickJS Kotlin 1.0.5](https://github.com/dokar3/quickjs-kt/tree/v1.0.5) (Apache 2.0) and [CloudStream 4.7.0](https://github.com/recloudstream/cloudstream/tree/v4.7.0) (GPL v3).
- [mpv Android library 0.1.12](https://github.com/abdallahmehiz/mpv-android/tree/v0.1.12) (MIT wrapper), [mpv](https://github.com/mpv-player/mpv) and optional [libdovi 3.3.2](https://github.com/quietvoid/dovi_tool/tree/libdovi-3.3.2) (MIT).
- [Android VAD 2.0.10](https://github.com/gkonovalov/android-vad/tree/2.0.10) with [MIT](app/src/main/assets/licenses/android-vad.txt) and [WebRTC BSD](app/src/main/assets/licenses/webrtc-vad.txt) notices.

The [app build](app/build.gradle.kts) and [version catalog](gradle/libs.versions.toml) list additional dependencies and build variants.

## Fonts and data

DM Sans, Inter and Open Sans use the [SIL Open Font License 1.1](app/src/main/assets/licenses/fonts.txt). The app’s Licenses & Attribution screen credits the data providers. The [ESPN test fixtures](app/src/test/resources/sports/README.md) record their public sources and capture dates.
