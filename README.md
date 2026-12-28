# Lauschig

Lauschig is a native, offline-first Android client for [Audiobookshelf](https://www.audiobookshelf.org/).
It is built for listening: your library and downloaded books open instantly, playback never waits for the
network, and listening progress is synced with the server whenever a connection is available.

## Screenshots

<table>
  <tr>
    <td align="center" valign="top"><img src="docs/screenshots/start.png" width="260" alt="Start screen with the continue card for Winnetou III, a row of titles in progress and this week's listening time (dark theme, Night blue)"><br>Continue where you left off</td>
    <td align="center" valign="top"><img src="docs/screenshots/detail.png" width="260" alt="Detail page of Die Schatzinsel with duration, year, tags, a continue button and a round download button"><br>Everything about a title at a glance</td>
    <td align="center" valign="top"><img src="docs/screenshots/player.png" width="260" alt="Player for Winnetou III in the warm Fireside dark tone, with the chapter banner, two timestamps and tiles for speed, sleep timer and sound"><br>Player in the warm Fireside tone</td>
  </tr>
  <tr>
    <td align="center" valign="top"><img src="docs/screenshots/statistics.png" width="260" alt="Statistics for the year with one month selected and its listening time shown in a tooltip"><br>Listening statistics by week, month and year</td>
    <td align="center" valign="top"><img src="docs/screenshots/achievements.png" width="260" alt="Achievements grid with levels for streaks, hours listened and finished books"><br>Achievements for streaks, hours and finished books</td>
    <td align="center" valign="top"><img src="docs/screenshots/year-in-review.png" width="260" alt="Year in review slide with the five most listened titles of the year"><br>Your year in review</td>
  </tr>
</table>

![Tablet in landscape: the library's finished titles on the left, the details of Nussknacker und Mausekönig on the right](docs/screenshots/tablet-library.png)

On tablets, the library and a title's details sit side by side.

The screenshots use a demo library of public-domain books with covers made for it.

## Why

Existing clients tend to block on the server at startup or lose progress when offline. Lauschig treats the
local database as the source of truth and uses the network only in the background.

## Status

Version 0.9.0, in daily use on our own devices; not on Google Play yet (a closed test is planned). Test builds are on the
[Releases](https://github.com/Detair/lauschig/releases) page as signed APKs. What works:

- Offline first: library, downloads, progress and listening sessions live on the device and sync in the background.
- Browsing by series, authors, narrators, genres, tags and collections; podcasts; search; single sign-on (OIDC).
- Player with chapters, per-title speed and volume boost, sleep timer, bookmarks, listening history and a queue;
  books and folders that exist only on the device.
- Android Auto, voice search, a home-screen widget, links from the Audiobookshelf web app, phone and tablet layouts.
- Listening statistics, achievements and a year in review, computed on the device.
- New in 0.4.0 (Phase 6): adjustable skip steps, a new player layout, a hint tone (chime) before the sleep timer fades
  out, night compression, a warm night palette ("Fireside"), chapter search, faster search and library, and a cover
  cache.
- New in 0.5.0: several profiles on one device, optional protection with the device lock or an app PIN, and a short
  introduction on first start.
- Chromecast and Google TV: send a server title from the player, control it from the app, the notification and the lock
  screen, and take it back. Uses Google's proprietary Cast framework; without Google Play services the app plays as before.
- Downloads on an SD card, optional automatic deletion of heard downloads (per account, off by default), and a
  diagnostic log you can share – with passwords, tokens and server addresses masked.
- New in 0.6.0: a signed-in device shows its server addresses as a QR code and a new device scans it during setup.
  The code holds the addresses only, never an account ([format](docs/server-qr-code.md)).
- Own servers with a self-signed certificate: "Accept certificate errors" in the sign-in form switches the certificate
  check off for that account's https addresses (`host:port`) that need it and nothing else: each is checked strictly
  first, and one with a valid certificate stays checked, as do other hosts, redirects and third-party images. Off by default; the form warns while it is on, the connection status page shows it, and neither
  the server QR code nor the TV handover carries it ([spec](docs/superpowers/specs/2026-11-28-adresse-tls-logbuch-design.md), German).
- New in 0.7.0: a first test version for Google TV and Android TV, with its own interface for the remote: typed
  setup, "Who is listening?" with an optional PIN, start page, library, search and a player with chapters, speed,
  sleep timer and "screen off". It has only run in the emulator so far; testers find a checklist in the
  [tester guide](docs/tester-anleitung.md) (German).
- New in 0.8.0: set up a TV with the phone. The TV shows a QR code, the phone scans it and hands the TV a sign-in of
  its own, encrypted and only over the local network, and the TV asks before it uses it. Your password goes only to
  your server, never to the TV ([how it works](docs/tv-einrichtung-mit-dem-handy.md), German). Checked on two
  emulators, not yet on real devices.
- New in 0.9.0: a listening log with everything you heard, on this device and on others, and a way back to the start
  of an entry; the sign-in form takes http or https as a choice and shows an example address; and an account with a
  local and a public address is re-checked while online, so the app moves to the other address when one fails or
  comes back. These have run in tests and partly on one tablet, not yet in daily use.
- Next version: pull down on the start page, the library and Discover to sync; the first load of a library, a failed
  load and "nothing here" look different, with a retry where one helps; filters, open menus and expanded search results
  survive turning the device; a voice request without a match opens the search with your words; and the hint about
  another device names the title and never starts playback by itself. Covered by automated tests, not yet tried on real
  devices.
- Next version, on the TV: "Who is listening?" comes again after 15 minutes away without playback when a profile has a
  PIN, and the play key waits for the answer; "Now playing" in the side rail leads back to the player; the end of a book
  offers the next volume; and pages say when the server is missing and what became of "Try again". Covered by automated
  tests, not yet tried on a real TV.
- Next version: "Change server address" when your server has moved or got another address. The account stays the same, with
  its downloads, listening progress and changes not uploaded yet; the app first checks that your server answers there.
  Covered by automated tests, not yet tried on real devices.

The design spec and the phase plans (mostly German) live in [`docs/superpowers/specs/`](docs/superpowers/specs/) and [`docs/superpowers/plans/`](docs/superpowers/plans/).

## Tech

Kotlin, Jetpack Compose, Hilt, Room, Media3, WorkManager. Android 9+ (minSdk 28).

Modules: `:app` (UI, playback, sync, downloads), `:core:database` (Room entities, DAOs and the exported schemas),
`:core:model` (plain Kotlin keys every layer shares) and `:abs-api` (the Audiobookshelf API).

How the parts work together: [architecture](docs/architektur.md) (German, with diagrams). All documentation: [index](docs/README.md).

## Build

```sh
./gradlew :app:assembleDebug testDebugUnitTest :abs-api:test :core:model:test lint
```

## Release build

```sh
./gradlew :app:bundleRelease
```

Signing is read from the environment (or Gradle properties): `LAUSCHIG_KEYSTORE`, `LAUSCHIG_KEYSTORE_PASSWORD`,
`LAUSCHIG_KEY_ALIAS`, `LAUSCHIG_KEY_PASSWORD`. Without them the bundle is built **unsigned** and a warning is printed.
Never commit a keystore. Pushing a tag `v*` on `main` runs `.github/workflows/release.yml`: it first runs the same
tests, lint and builds as every pull request, then builds the signed AAB and APK from the secrets of the GitHub
environment `release` (`LAUSCHIG_KEYSTORE_BASE64` plus the three values above), which only tags `v*` may use.
Uploading to Play is manual. CI uses environment variables only (no Gradle properties files).

## Baseline profile and startup benchmark

The `:baselineprofile` module needs a connected physical device (USB debugging on, ideally the phone you use):

```sh
# Generate and apply the baseline profile (writes app/src/release/generated/baselineProfiles/)
./gradlew :app:generateBaselineProfile

# Macrobenchmark: cold start offline (target < 800 ms, recorded, never fails the run).
# Sign in and sync once, then switch the phone to airplane mode and run:
./gradlew :baselineprofile:connectedBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=io.wolftown.lauschig.baselineprofile.StartupBenchmark
```

Journeys (startup, library scroll) live in `baselineprofile/src/main/kotlin/`. Compile check without a device:
`./gradlew :baselineprofile:assemble`.

## License

GPL-3.0-or-later. See [LICENSE](LICENSE). The rights holder's additional permission to link with Google's Cast framework is in
[NOTICE](NOTICE).
