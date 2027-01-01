# LumdotIPTV

An IPTV app for Android TV and Android phones. It manages your own sources, guide, recordings and downloads, and hands playback to an external video player.

**[Download the latest APK](https://github.com/giddyargusfish/lumdotiptv/releases/latest)**

LumdotIPTV ships no channels or content. You add your own provider or playlist.

![Live TV on Android TV](docs/tv-live.png)

![Movies on a phone](docs/phone-movies.png)

## Features

- **Sources:** Xtream Codes, M3U (link, file or pasted text) and Stalker portal, with several profiles.
- **Live TV, movies and series:** categories, search, favorites, Recently Watched, Recently Added and watched marks.
- **Programme guide:** free built-in XMLTV sources matched by country and refreshed daily, your own XMLTV URL, or an imported XMLTV file. Catch-up where the provider offers it.
- **Events:** sports, awards, holiday specials, fashion shows, concerts and galas found in the guide, with the channels of yours that carry them. A "Starting soon" row shows the next hour, and events on favorite channels come first, marked with a heart.
- **Recordings and downloads:** scheduled recordings, movie, episode and catch-up downloads.
- **Parental lock:** hide channels, titles and categories behind a PIN.
- **Backup and restore** of profiles, favorites and settings.
- **Movie and series info** from TMDB, with your own API key.
- Settings > Update checks this repo's releases and installs the newest one on your channel: Stable, Pre-release or Major only.
- **External player:** there is no built-in player. Install one such as VLC.

The interface is in English.

## Requirements

- Android 6.0 (API 23) or newer, phone or Android TV.
- An external video player.
- Your own IPTV source.

## Install

1. Download the APK from the [latest release](https://github.com/giddyargusfish/lumdotiptv/releases/latest).
2. Open it on the device and allow installing from that source when Android asks.
3. Add a profile.

## Build

JDK 17 and the Android SDK (platform 35).

```
gradle :app:assembleDebug
gradle :app:testDebugUnitTest
```

Release signing reads a `keystore.properties` file that is never committed.

## Code layout

Under `app/src/main/java/tv/lumdot/iptv`:

| Folder | What it does |
|---|---|
| `source` | Xtream, M3U, Stalker and TMDB clients |
| `epg` | XMLTV parsing, guide database, channel matching, Events |
| `record` | Recordings and downloads |
| `play` | Hand-off to external players |
| `data` | Models, storage, networking |
| `ui` | Screens for TV and phone |

## Contributing

One topic branch and one pull request per change, reviewed before merge. Never commit keys, passwords, IPTV logins or playlist links. Only add code whose license is compatible with GPL-3.0, with its notice.

## License

GPL-3.0, see [LICENSE](LICENSE). Copyright (c) 2026 Giddy Argusfish.

This product uses the TMDB API but is not endorsed or certified by TMDB.
