# Additional tracker port

The Android TV fork ports WeTrakr and Floppy from [ysosrs123/NuvioTV-Fork, Arc4](https://github.com/ysosrs123/NuvioTV-Fork/tree/2d30534d8aca2db93006dd36aade00e8c43b567e), commit `2d30534d8aca2db93006dd36aade00e8c43b567e`. The source remains under the repository GPL-3.0 license. The official TV baseline is `12d96bced9821bdf4bc233039ffb1ccd1795e55b`. Existing player, navigation, profile storage and account controls remain the integration points.

## Included behavior

- WeTrakr device authorization, per-profile encrypted credentials, watched/library/progress sync, scrobbling, source selection, manual refresh, quota/status feedback, history window and explicitly confirmed local history/library import.
- Floppy device authorization or user-supplied app token against the user's server, per-profile encrypted credentials, scrobbling and manual watched/unwatched writes. Floppy is intentionally absent from the library/progress source selectors because it has no reader.
- Existing Android Keystore-backed protected preferences are retained. No credential migration or production account login was performed.
- `WETRAKR_CLIENT_ID` is supplied by the fork owner through the build configuration and defaults empty. The account dialog explains unavailable setup; no donor client ID is used. Floppy requires no static client ID.
- New providers use `NuvioForkTV` network identity. Both use device authorization, so these additions require no deep-link navigation.

## Integration safeguards

The shared tracker dispatch rejects channel metadata and opaque `livetv:` identities. The player also rejects live timeline playback before scrobbling/progress persistence, and the repository independently rejects channel writes and completed-history updates. Existing movie/episode behavior remains eligible.

Floppy's paused play is completed with a STOP when leaving the player; seek STOP/START pairs are ordered per provider. Duration is captured before asynchronous terminal events. Standalone connected history writers participate even without a progress reader. WeTrakr read-only watched-list membership does not count as a saved-library item.

The fork adds active-profile/readiness guards for Floppy, clears its local duplicate ledger when changing account/server or deleting a profile, and guards late ledger writes against changed credentials. Public plaintext HTTP authentication is rejected; explicitly addressed local servers retain HTTP support. WeTrakr import plans are scoped to the originating account and omit live-channel entries.

## Verification boundary

The combined TV checkpoint compiled, assembled the FullDebug APK and passed 229 tests across 37 suites with zero failures (`build-logs/tv-integration-build-3.log`, root workspace). This includes the provider, shared tracking dispatch, player scrobble/watch-progress and tracking settings suites. Provider tests use synthetic credentials, faked persistence or HTTP engines; they do not demonstrate successful authorization against real services. No physical TV remote, real tracker account, playback scrobble, or self-hosted Floppy server has been tested during this port. WeTrakr recommendations have donor service source but are not exposed as a new recommendation selector in this initial integration.
