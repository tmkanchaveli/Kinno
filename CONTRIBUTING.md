# Contributing to Kinno

Kinno is built for people using a remote across the room. A short sequence of button presses is often the best way to explain a problem.

## Report a problem

[Search existing issues](https://github.com/tmkanchaveli/Kinno/issues) first. If you find a match, add any new details there. Otherwise, [report a bug](https://github.com/tmkanchaveli/Kinno/issues/new?template=kinno_bug.yml) or [suggest an improvement](https://github.com/tmkanchaveli/Kinno/issues/new?template=kinno_request.yml).

Include the Kinno version from **Settings → About**, your device and Android version, and what you expected to happen. For a focus issue, describe where the highlight started and where it landed. For example, “In Grid, I pressed Up from the first poster. I expected the featured title to light up, but I couldn’t tell what OK would open.”

Issues and pull requests are public. Remove account details, viewing history, QR codes, pairing codes, source URLs and credentials from any examples or images. Share only the relevant, redacted lines from logs. For suspected vulnerabilities, follow the [security reporting guide](SECURITY.md).

## Send a change

1. Start a branch from `main`. Follow the [build instructions](BUILDING-FORK.md) for a public build without personal service settings.
2. Keep the change focused on one viewer problem. Add a regression test when practical. Preserve [source credits and licenses](THIRD_PARTY.md) when adapting code or artwork.
3. Check the affected flow on a TV or emulator. For navigation, test the directional pad, OK and Back, including the return to the original item. For layout changes, check long titles and enlarged text.
4. Open a pull request against `main`. Explain what changed, include the checks you ran and mention any gaps. For visible changes, add matching before and after screenshots using a test profile.
