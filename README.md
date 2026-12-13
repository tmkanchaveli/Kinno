<div align="center">
  <img src="assets/brand/kinno.svg" alt="Kinno" width="220" />
  <p>Movies, shows, Live TV and sports on Android TV and Google TV.</p>
  <p><a href="https://github.com/tmkanchaveli/Kinno/releases/latest/download/Kinno.apk"><strong>Download Kinno.apk</strong></a> · <a href="https://github.com/tmkanchaveli/Kinno/releases/latest">Release notes and SHA-256</a></p>
</div>

## Install with Downloader

1. Open [Downloader by AFTVnews](https://www.aftvnews.com/downloader/) on your TV.
2. Enter **`is.gd/kinnotv`** and press **Go**.
3. If Android asks for permission, allow Downloader to install apps. Select **Install**, then **Open**. You can turn this permission off again afterward.

The shortcut points to the [latest signed APK on GitHub](https://github.com/tmkanchaveli/Kinno/releases/latest/download/Kinno.apk). If the shortcut is unavailable, use that direct link.

The universal APK targets Android 7.0 or later and includes ARMv7, ARM64, x86 and x86-64 libraries. Device codec support varies. Use the same link to update in place. Settings → About also has a release QR code you can scan with a phone. Kinno uses its own app ID and signing certificate. Development builds and the original Nuvio app keep separate data.

## First run

<p align="center">
  <img src="assets/brand/choose-setup.png" width="49%" alt="Choose Essential for a ready-made Home screen or Advanced for custom layouts." />
  <img src="assets/brand/connect-source.png" width="49%" alt="Connect a source by phone or TV, or browse without adding one." />
</p>

- **Essential** opens a ready-made Home layout. Scan the setup QR code with a phone on the same trusted network or enter an add-on URL with your remote. Confirm phone changes on the TV. You can also go straight to browsing.
- **Advanced** lets you choose a layout, organize catalogs and adjust player settings.
- **Live TV** uses your playlist and optional XMLTV guide. Sports uses your guide to find matching events.

Kinno supplies no streaming subscription or channel package. The starter catalog and subtitle add-ons let you browse titles. To watch, connect a source you have permission to use. You can add sources later through Settings. Local profiles work without a cloud account. Services that require a developer client ID or a configured backend may be unavailable in this public build.

## Development

Kinno is an independent fork of [NuvioTV](https://github.com/NuvioMedia/NuvioTV) built with Kotlin, Compose for TV and Media3. It includes a remote-first interface, playback and subtitle controls, Live TV, a program guide and sports discovery.

[Build and sign](BUILDING-FORK.md) · [Privacy](PRIVACY.md) · [Source credits and licenses](THIRD_PARTY.md) · [GPL v3](LICENSE)

For bug reports, include the Kinno version, device, Android version, and steps to reproduce. Remove account information, add-on URLs, playlist links and pairing codes from screenshots or logs.
