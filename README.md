# LumdotIPTV

An IPTV player for Android TV and Android phones (Kotlin, Android Views), package `tv.lumdot.iptv`. Supports Xtream Codes, M3U and Stalker sources, an XMLTV programme guide with built-in free guide sources, recordings and downloads, Events, and hand-off to external video players. Licensed under GPL-3.0 (see `LICENSE`). Copyright (c) 2026 Giddy Argusfish.

## Build

Requires JDK 17 and the Android SDK.

```
gradle :app:assembleDebug
```

Release signing reads `keystore.properties`, which is never committed.

## Working on it

- `main` is the trunk. Never commit to `main` directly: one topic branch and one pull request per change, reviewed by another team member before merge.
- No signing keys, passwords, IPTV logins or playlist links in the repo.
- Only add code whose licence is compatible with GPL-3.0, with its notice.
