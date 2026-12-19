# Twitch emote provider fixtures

Raw HTTP response bodies captured from the third-party emote providers, used by
`TwitchEmotesTest.captured provider responses parse with the production catalog`
to check the production parsers against real payloads instead of hand-written JSON.

Captured 2026-12-19 from these public endpoints (room `71092938`):

| File | Endpoint |
|---|---|
| `7tv.io-global` | `https://7tv.io/v3/emote-sets/global` |
| `7tv.io-71092938` | `https://7tv.io/v3/users/twitch/71092938` |
| `api.betterttv.net-global` | `https://api.betterttv.net/3/cached/emotes/global` |
| `api.betterttv.net-71092938` | `https://api.betterttv.net/3/cached/users/twitch/71092938` |
| `api.frankerfacez.com-global` | `https://api.frankerfacez.com/v1/set/global` |
| `api.frankerfacez.com-71092938` | `https://api.frankerfacez.com/v1/room/id/71092938` |

File names must stay `<global endpoint domain>-<global|roomId>`; the test derives them
from `EmoteProvider.global`. To refresh, re-download each endpoint to its file name.
`TWITCH_EMOTE_FIXTURES` overrides this directory; if a file is missing the test skips,
which fails `python3 tools/check_test_skips.py`.
