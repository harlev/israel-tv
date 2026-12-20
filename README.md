# Israel TV

[עברית](README.he.md)

A small Android TV app for watching Israeli channels live: a full-screen player you flip through with
the remote. It plays the broadcasters' own free web streams. Made for a Chromecast with Google TV, it
runs on any Android TV (Android 8+).

| Channel | Source |
|---|---|
| 12 Keshet | mako's own web player, opened unseen; the stream it starts is played (up to 1080p) |
| 13 Reshet | Reshet's stream |
| 14 Now 14 | Now 14's stream (several servers, the next tried when one fails) |
| 99 Knesset | The Knesset channel's stream |
| Reshet 13 Reality | Reshet's stream |

Channels are listed in [`app/src/main/assets/channels.json`](app/src/main/assets/channels.json);
adding one is usually a few lines there (see [Adding a channel](#adding-a-channel)).

## Remote

- Up / down (or CH+ / CH-): next / previous channel
- Digits: a channel by number (1, 3 → 13)
- OK: the channel list (up / down, OK to watch)
- BACK: closes the list, or exits

On a phone or tablet: swipe up / down for the next / previous channel, tap for the channel list
(tap a channel to watch it).

It opens on the last channel watched. Other apps' sound (Spotify, ...) pauses while it plays.

## Install (no computer needed)

1. On the TV, open the app store (Google Play) and install **Downloader** (by AFTVnews).
2. Open Downloader, type `harlev.github.io/israel-tv` in its address bar, and press **Go**.
3. Press **Download the app**. The first time, the TV asks you to allow Downloader to install apps:
   allow it in Settings and go back.
4. Press **Install**, then **Open**. **Israel TV** is now in the TV's app list.

A new version installs the same way, over the old one. The app file is also on the
[releases page](https://github.com/harlev/israel-tv/releases/latest) (`IsraelTV.apk`), for
installing with adb or a file-sharing app.

## Build from source

You need JDK 17 and the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`).

```sh
./gradlew assembleDebug
adb connect <tv-ip>:5555          # Developer options → Wireless debugging on the TV
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

It shows up in the TV's app list as **Israel TV**.

## Releasing a version

Push a version tag; GitHub Actions builds, signs and publishes `IsraelTV.apk` as a release, and the
download page picks it up:

```sh
git tag v1.1
git push origin v1.1
```

The signing key is in the repo's Actions secrets (`SIGNING_KEYSTORE`, base64 of the keystore, and
`SIGNING_PASSWORD`). Every release must be signed with the same key, or Android won't install it over
the previous version.

## How it plays a channel

Each channel in `channels.json` is one of two kinds.

**Fixed streams** (`urls`): HLS playlist addresses (`.m3u8`), played with ExoPlayer. If one fails,
the next is tried; if all fail, the channel is retried every 15 seconds.

```json
{
  "number": "13",
  "name": "רשת 13",
  "urls": ["https://d2xg1g9o5vns8m.cloudfront.net/out/v1/66d4ac8748ce4a9298b4e40e48d1ae2f/index.m3u8"]
}
```

**A player page** (`page`): for broadcasters that hand out their stream only to their own player,
for example with a short-lived ticket in the address (mako, channel 12). The page is opened in a
WebView behind the video; the first `.m3u8` it requests is played instead, with the same headers and
cookies, and the page is closed. It's opened again on every tune, so the ticket is always fresh.

```json
{
  "number": "12",
  "name": "קשת 12",
  "page": "https://www.mako.co.il/player-embed-mako3/?vid=...&isLive=true&isAutoplay=true"
}
```

Fields: `number` (for the digit keys; may be empty), `name` (shown on screen), and either `urls` or
`page`. Any other field (like `comment`) is ignored.

## Adding a channel

1. **Find the stream the broadcaster's own site plays.** Open its live page in Chrome, open DevTools
   (⌥⌘I) → Network, type `m3u8` in the filter box, and start the video. The first `.m3u8` request is
   usually the master playlist, which lists every quality.
2. **Check that it plays without the page.** Copy it from DevTools and try it outside the browser:

   ```sh
   curl -A "Mozilla/5.0" "<the .m3u8 address>"    # should print #EXTM3U and a list of streams
   ```

   Or open it in VLC (Media → Open Network Stream).
3. **Add it** to `channels.json`:
   - It plays, and the address has no `token=`, `hdnea=`, `exp=` or similar → add it under `urls`.
     If the site uses several servers for the same stream (like 14's `n-121-5`, `n-121-6`, ...), list
     a few; the app falls back to the next one.
   - It needs the page's headers → the app sends a desktop Chrome user agent, which is usually
     enough. If the site also checks `Referer` or cookies, use `page` instead.
   - The address has a ticket that expires, or `curl` gets 403 → use `page`: the address of the
     broadcaster's player (an embed page with just the player is best; turn on autoplay if the
     player supports it, like mako's `isAutoplay=true`).
4. Build and install again.

When a channel won't play, `adb logcat -s IsraelTv` shows which address failed, and for `page`
channels which stream the page asked for.

### Not every stream will work

- **Geo-blocking.** Kan (11 and its other channels) streams only to viewers in Israel: outside it,
  its stream hosts don't resolve and its CDN answers 403. Keshet 12, Reshet 13, Now 14 and the
  Knesset channel played from the US when this was written. Some sites seem to play Kan anyway,
  through a third party's cache of its CDN; that only works while the cache happens to hold the
  current pieces, so it isn't included.
- **DRM** (Widevine) streams, as on paid services, won't play: the app only plays clear HLS.
- **Bot checks.** Some sites show a CAPTCHA to unusual browsers. The WebView usually passes, but if
  a `page` channel never starts, open its page in Chrome to see what it shows.
- Stream addresses change from time to time; when a channel stops, find its new one as above.

Please add only the broadcasters' own streams, not re-streams from third-party sites.

## Notes

- For channel 12, mako's player asks for at most 1.8 Mbps (Akamai's `b-in-range` parameter, so
  576p). The app drops that parameter, and the same stream offers up to 1080p.
- The streams and channels belong to their broadcasters. This project isn't affiliated with any of
  them; it only plays what their own websites play.

## License

[MIT](LICENSE)
