# Kinno TV benchmark helpers

These helpers require an already configured English test device, an installed exact Kinno
variant and an existing unlocked profile. They do not change locale, complete onboarding,
create/select a default profile, install addons, change visibility or generate profiles as a
side effect of preparation. Supply the existing profile explicitly with `kinnoProfileName`.

## Exact target and profile

The runner argument `androidx.benchmark.targetPackageName` is authoritative when supplied.
Otherwise each entry point requires its exact default: `app.nuviofork.tv.debug` for benchmarks,
`app.nuviofork.tv` for profile collection. Explicit installed store variants are supported.
A missing target, foreign Nuvio package or lookalike prefix fails before navigation. There is
no installed-package fallback. Method-rule namespaces remain `com.nuvio.tv`; do not rename
profile rules to the application id.

Current-device preparation accepts only the named visible profile, verifies its header, and
approaches the Home tab with directional keys. Center is sent solely to a verified profile
or Home header. The first CW card is checked against row/header geometry. Locked profiles,
missing/ambiguous names, unsupported layouts and unexpected foreground apps stop the run.
On a manual-profile launch, setup allows the existing 3s cover timeout to finish before
navigation. That untimed settling floor is not a Home-readiness latency measurement.

## Guard and navigation validation

`KinnoBenchmarkGuardsTest` contains pure target-policy tests. It does not initialize UiDevice,
launch the app, alter compilation, read accounts or drive controls.

`KinnoHomeJourneySmokeTest` is an explicitly selected navigation check. It prepares the named
profile and checks all three Home routes below. It is not a benchmark result.

Example runner arguments (use an existing test profile name):

```text
androidx.benchmark.targetPackageName=app.nuviofork.tv.debug
kinnoProfileName=<existing profile name>
class=com.nuvio.tv.baselineprofile.KinnoBenchmarkGuardsTest
```

Use `com.nuvio.tv.baselineprofile.KinnoHomeJourneySmokeTest` for the separate navigation check.
Run instrumentation only with exclusive device ownership. Do not run all generator/tests to
validate these guards: collection and compilation-mode tests have their own explicit scope.

## Qualified Home timing journeys

Protocol: `kinno-narrow-v2`, direct UiAutomation DPAD Down/Up injection with uptime
timestamps and checked success. The pause follows each completed tap. UiDevice 2.3.0 pressDPad helpers are deliberately avoided here because they wait for idle
before each key. There are no idle waits or hierarchy queries between measured Home keys;
one second of settling follows the complete sequence.

| Test method prefix | Inputs | Post-call pause | Expected endpoints |
| --- | --- | --- | --- |
| `homeCards` | 4 Right / 4 Left, three rounds | 250ms | First CW card to first CW card |
| `fastScroll` | 4 Right / 4 Left, three rounds | 40ms | First CW card to first CW card |
| `homeScroll` | 3 Down / 3 Up, two rounds | 250ms | First CW card to Browse network |

The normal/rapid horizontal methods require first-card focus. The row method requires the
verified Browse-network endpoint. Package/profile/scene/focus verification is outside the
measured capture: setup validates the preceding iteration before resetting Home, and the
last iteration is checked after `measureRepeated` returns. A failed verification fails the
test. Confirmed Home with no focused node uses bounded directional-only recovery before any
verified Home-tab activation. These sequences are rapid taps, not a physical held-remote test. Equal key totals do not make broad-six/manual-ADB/older drawer journeys equivalent;
start a new baseline for this helper version and record the injector and exact pattern.

The Home-header guard uses the exact focused, enabled, focusable control and its Home label
subtree within the header. It deliberately does not require accessibility `clickable=true`:
Compose marks already-selected tabs as not accessibility-clickable even though remote
activation remains available. Package, named profile, scene and CW endpoint checks still apply.

`NuvioFrameMetricsBenchmark` currently qualifies only those Home methods. Its old detail,
player and drawer methods fail before measurement until independently adapted. Existing
profile collection entry points are retained, but unsupported journeys report degradation;
do not describe their partial coverage as complete. Playback additionally requires explicit
`kinnoAllowPlayback=true`; current Home validation never activates content or playback.

The with-profile Home arm uses `CompilationMode.Partial(BaselineProfileMode.Require)` so a
missing packaged profile fails. The without-compilation arm uses `CompilationMode.None()`.
Both change compilation state and need a separately coordinated run. Use the existing
`FrameTimingMetric` P95/P99 deadline-overrun output plus CPU durations; full-AOT manual tests
remain a different compilation condition. TTID/profile-picker startup and profile-confirm
through usable Home are different spans. A production readiness marker remains separate work.

## Preserved artifacts and scope

No generated `baseline-prof.txt` or `startup-prof.txt` is rewritten by this change. Original
helper sources are archived in `artifacts/checkpoints/kinno-benchmark-guards-20261116` at the
workspace root. No production UI, semantics tags, glass, posters or Gradle configuration is
changed by this helper batch. Frame/latency improvements require separate measured evidence.
