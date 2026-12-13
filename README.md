<p align="center">
  <img src="assets/brand/kinno-tv.svg" width="100%" alt="Kinno for Google TV and Android TV" />
</p>

<p align="center">
  <strong>Movies, series, live channels and sports on Google TV and Android TV.</strong><br />
  Bring your own sources. Browse with the remote. Keep a separate watch history for each profile.
</p>

<p align="center">
  <a href="https://github.com/tmkanchaveli/Kinno/releases/latest/download/Kinno.apk"><strong>Download Kinno.apk</strong></a> &nbsp; · &nbsp;
  <a href="https://github.com/tmkanchaveli/Kinno/releases/latest">Release notes</a> &nbsp; · &nbsp;
  <a href="https://github.com/tmkanchaveli/Kinno/releases/latest/download/Kinno.apk.sha256">SHA-256 checksum</a> &nbsp; · &nbsp;
  <a href="#setup-and-playback">Setup help</a>
</p>

## Install on your TV

1. Open [Downloader by AFTVnews](https://www.aftvnews.com/downloader/) on the TV.
2. Enter **`is.gd/kinnotv`** and select **Go**. The shortcut points to the [latest signed APK](https://github.com/tmkanchaveli/Kinno/releases/latest/download/Kinno.apk).
3. If Android asks, allow Downloader to install apps. Select **Install**, then **Open**. You can turn that permission off again afterward.

**Updating Kinno?** Install the latest signed APK over your existing release to keep local settings and profiles. You can also scan the release QR code in **Settings → About**. Uninstalling first can erase local data.

The universal APK supports Android 7.0 and later on ARMv7, ARM64, x86 and x86-64. Media format support depends on the device. The download links always point to the latest published release. The screenshots below show the development branch and can include newer features.

## Find something to watch

| Home | Live TV |
| --- | --- |
| [![Grid Home with a focused featured title and Go to details action](assets/screens/featured.png)](assets/screens/featured.png) | [![Programme guide with current time, selected programme and upcoming listings](assets/screens/guide.png)](assets/screens/guide.png) |
| Browse rows or a poster grid. Highlight a title and press **OK** for details. | See what’s on now and next. Move across time and down through your channels. |
| **Sports** | **Playback** |
| [![Sports interests and optional soccer leagues](assets/screens/sports.png)](assets/screens/sports.png) | [![Playback settings with the Player section expanded](assets/screens/playback.png)](assets/screens/playback.png) |
| Follow soccer, Formula 1 or UFC. Match fixtures against your own channel guide. | Choose a player, adjust subtitles and change audio tracks without leaving the video. |

The guide screenshot uses sample listings. Titles, artwork and programme data depend on your providers. **Kinno does not include a streaming subscription or a channel package.** Only connect sources you have permission to use.

## Setup and playback

<p align="center">
  <img src="assets/brand/choose-setup.png" width="49%" alt="Choose Essential or Advanced setup" />
  <img src="assets/brand/connect-source.png" width="49%" alt="Connect a source by phone or TV, or continue browsing" />
</p>

Choose **Essential** for a ready-made Home screen or **Advanced** to arrange catalogues, change layouts and fine-tune playback. You can switch modes later in Settings.

- **Movies and series** — Add a playback source using a provider’s add-on link. Type it on the TV or scan the setup code with a phone on the same trusted network. Review changes on the TV before confirming.
- **Live TV** — Open **Live TV → Add source** for a playlist or provider portal. If your playlist has no programme data, add the provider’s XMLTV guide.
- **Sports** — Choose your interests or browse all sports. A fixture needs matching guide data to show a channel. Selecting an upcoming listing tunes the current channel.
- **Profiles** — Local profiles work without a cloud account. Some optional integrations require a configured backend or developer credentials and may be unavailable in public builds.

<details>
<summary><strong>I can browse titles but can’t play one</strong></summary>

The starter catalogue supplies metadata. A subtitle add-on supplies captions. Neither provides video. Choose **Set up playback** on the title or open **Settings → Content &amp; Discovery → Addons** in Advanced mode. Add a playback source that supports the title. If a source is already connected, check that it is enabled and has a stream for the selected episode.

</details>

<details>
<summary><strong>My channels are missing or the guide is empty</strong></summary>

Check the source is enabled, select **All channels**, and clear any active filter. If channels play but listings are blank, check that the programme guide matches the channel identifiers in the playlist. Refresh the source after correcting it.

</details>

<details>
<summary><strong>How do I switch subtitles or audio?</strong></summary>

Open playback controls and choose **CC**. Select a subtitle language or **Off**. Use **Audio** in the same panel to change soundtracks. Available tracks vary by stream.

</details>

## Project

Kinno is an independent Android TV project built with Kotlin, Jetpack Compose and Media3. It derives from [NuvioTV](https://github.com/NuvioMedia/NuvioTV). The [source credits](THIRD_PARTY.md) list upstream revisions, bundled software and licensing details.

| For viewers | For contributors |
| --- | --- |
| [Release history](https://github.com/tmkanchaveli/Kinno/releases) · [Privacy](PRIVACY.md) | [Build and sign](BUILDING-FORK.md) · [Contributing](CONTRIBUTING.md) |
| [Report a bug](https://github.com/tmkanchaveli/Kinno/issues/new?template=kinno_bug.yml) · [Suggest an improvement](https://github.com/tmkanchaveli/Kinno/issues/new?template=kinno_request.yml) | [Security reporting](SECURITY.md) · [Brand artwork](assets/brand/) · [GPL v3](LICENSE) |

Keep account details, playlist URLs, pairing codes and personal viewing history out of public reports.
