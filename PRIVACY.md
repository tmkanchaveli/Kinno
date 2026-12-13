# Kinno TV privacy

This notice covers the public Android TV build published by the Kinno project on GitHub. Other builds and connected services may handle data differently.

## On the TV

Local profiles, viewing progress, saved titles, settings, search history and configured sources can be stored on your device. Android app backup is disabled. Clearing the app’s storage removes local settings and profiles and may permanently remove unsynced history. It does not remove records already held by other services.

## Network requests

Kinno retrieves catalog entries, metadata, artwork, subtitles and other data over the network. The starter services include Cinemeta and OpenSubtitles. Browsing Home can contact public list and metadata services even before a playback source is added. Requests can reveal your IP address, title identifiers, searches or selected content to the relevant service.

Your add-ons, playlists, guide providers and media servers receive requests for the features you use. Links can contain access credentials. Only add sources you trust. Some local servers and sources use unencrypted HTTP. External players receive playback information when you open a stream with them. If you enable peer-to-peer playback, peers can see your IP address.

The public build has no preconfigured account backend, Sentry reporting destination or playback reporting URL. If you connect an account, custom backend or tracker, that service may receive profile, library or playback information according to the features you enable. Review the service’s privacy and deletion options separately.

## Phone controls and permissions

The phone setup QR code opens a temporary web page served by your TV on the local network. Use it only on a trusted network. Review proposed changes on the TV and close the pairing screen when finished. The release and privacy codes in About just contain public GitHub links.

Voice search can use the Android speech recognition service and microphone with your permission. Your device and recognition provider determine how voice data is handled. TV integration can display recommendations or program information outside the app.

## Questions

For general privacy questions use [the Kinno project](https://github.com/tmkanchaveli/Kinno). Issues are public. Never post credentials, private links, QR codes or unredacted logs.
