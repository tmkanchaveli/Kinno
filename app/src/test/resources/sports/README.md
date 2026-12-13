# Recorded public ESPN payloads

These fixtures are factual responses from ESPN's unauthenticated public site API,
captured on 2026-11-16 in Asia/Tbilisi (2026-11-15 UTC). No credentials, provider
account, IPTV configuration, or private user data were used. The JSON response
bodies are saved unchanged as UTF-8. Tests use these local files without network
access; they do not claim that schedules or team membership remain current.

| Fixture | Source | Captured UTC | Bytes | SHA-256 |
| --- | --- | --- | ---: | --- |
| `espn-eng1-teams-20261116.json` | https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/teams | 2026-11-15T20:25:56Z | 24939 | `0746D7BA071771DE6796EA769B18D090366E5FBFFDA7418ACB6613533AAA4CF6` |
| `espn-eng1-scoreboard-20261116.json` | https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/scoreboard?dates=20261116 | 2026-11-15T20:25:56Z | 2503 | `8B854FABC74442B8E8E1807B0EFCDD3D92137E82A71D621A9A7FDD83654D9483` |

Both requests returned HTTP 200. The team response contains 20 clubs, including
Liverpool (`364`) and its default 500px badge. The exact-day scoreboard contains
an empty `events` array and genuine Premier League logo metadata. This records a
successful empty day, not a transport failure. It does not verify the separate
date-range endpoint behavior or the app's live display.
