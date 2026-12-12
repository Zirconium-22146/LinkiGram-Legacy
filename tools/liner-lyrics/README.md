# Liner-compatible lyrics parser

This standalone tool converts LRC, TTML, QRC, richsync, Musixmatch subtitles,
plain text and SRT into normalized lyric lines and word timings. The Android
player's Liner integration was removed in commit `16612b077`.

Run the offline parser tests from this directory:

```sh
pnpm install --frozen-lockfile
pnpm test
```

The test bundles the parser in memory. Run `pnpm run build` to produce the
standalone JavaScript bundle at `dist/engine.js`.
