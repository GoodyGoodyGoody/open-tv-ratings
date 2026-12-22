# Open TV ratings: the rulebook

[How to contribute](CONTRIBUTING.md)

Free, public TV ratings that anyone can check and any app can add to. The
results are at <https://broadcastatlas.com/ratings>, in the public domain (CC0).

**It is open.** If you make a player, an IPTV app or a media server, your
viewers can count today. No sign-up, no account, nothing for your users to set
up. Pick one:

| You make | Use |
|---|---|
| A web app | [The two-line script](#web-apps) |
| An Android, Google TV or Fire TV app | [One Java file](#android-and-android-tv) |
| Something on Jellyfin | [The ratings plugin](#jellyfin) |
| Anything else | [The report API](#anything-else-the-report-api) |

## The rules

1. **Only real playback counts.** Whole minutes in which the channel is really
   playing. Paused, buffering, muted or ended never counts.
2. **Only anonymous totals.** A report says "this app, this hour, this channel,
   20 minutes". Never send a user ID, device ID, account, IP address or stream
   address.
3. **Viewers can say no.** Tell your users that you count, and give them a
   switch such as "Don't count my viewing in the public TV ratings". When it is
   on, count nothing and send nothing, not even what was waiting. Keep the
   choice until they change it.
4. **Once an hour is enough.** Report a finished hour, at most one report an hour.
5. **Wait when asked.** On a 429 or 503 reply, wait as long as `Retry-After` says.
   Never retry in a loop.
6. **Never make up minutes.** No estimates and no test traffic with a real key:
   use a [test key](#try-it-without-counting).

The script, the Java file and the plugin follow rules 1, 2, 4 and 5 for you. The
switch in rule 3 is yours to show; they do the rest when it is flipped.

## Channel IDs

The `tvg-id` in Broadcast Atlas playlists works as it is, for radio stations
and television channels alike. Send any of these:

- the channel's **iptv-org ID**, `Name.cc` or `Name.cc@Feed`, such as
  `DW.de@English` (`iptv_org_id` in the [public API](https://broadcastatlas.com/developers#developers));
- the **Broadcast Atlas UUID** carried as `tvg-id` in our playlists when there
  is no iptv-org ID with a feed, such as
  `3f2a1b4c-5d6e-4f8a-9b0c-1d2e3f4a5b6c` (either letter case works);
- the channel's **Broadcast Atlas slug**, the last part of its page address
  (`id` in the public API).

An iptv-org ID without `@Feed` means the channel's main feed, which can be a
different service: `DW.de` is DW Arabic, `DW.de@English` is DW in English. Use
the ID exactly as our playlist or API gives it.

The same identifiers work in `GET /api/v1/channels/{id}` and
`GET /api/v1/channels/{id}/schedule`. Playlist and guide IDs have not changed;
playlists already downloaded work too.

Only channels in our public catalog count. Entries for unknown, hidden or
non-public channels are dropped: we keep how many there were, never which.
A UUID from another playlist may not belong to Broadcast Atlas and will be
dropped. A UUID-shaped identifier is looked up as a UUID, never as a slug.
If you send a UUID and a slug for the same channel, their minutes are added
together and must still fit within the report's period. Do not send a stream
address, user ID or device ID.

## Web apps

Add these two lines:

<!-- example: web -->
```html
<script src="https://broadcastatlas.com/sdk/broadcast-atlas-1.0.0.js" integrity="sha384-PdmHnuz0TO9XGcy/sRxKGpK5H1JitjGLdgP15kcqRajC64zBklkHdKZauvivYqTd" crossorigin="anonymous"></script>
<script>BroadcastAtlas.start({ app: { name: "MyPlayer", version: "1.0" } });</script>
```

Then say what plays:

<!-- example: web-calls -->
```js
BroadcastAtlas.watching("DW.de@English", video); // a channel starts playing (its iptv-org ID; the video element is optional)
BroadcastAtlas.stopped();                        // it stops, pauses or the viewer leaves it
BroadcastAtlas.optOut();                         // your "Don't count my viewing" switch (optIn() undoes it)
```

Given the video element, it follows play, pause and buffering by itself. It does
not watch the volume: call `stopped()` when your player is muted. Browsers that
send Do Not Track or Global Privacy Control are never counted. More, with a whole
example page: <https://broadcastatlas.com/developers/apps#count-viewers>.

## Android and Android TV

One plain Java file, for Java and Kotlin apps on phones, Google TV and Fire TV,
Android 6 (API 23) and up. No dependencies; it needs only the internet permission.
**Reports need Android 7.1.1 or newer.** Android 6 and 7.0 lack the root certificate
our site uses, so there the file runs but its reports never arrive.

1. Copy [`BroadcastAtlas.java`](android/src/com/broadcastatlas/ratings/BroadcastAtlas.java)
   into `app/src/main/java/com/broadcastatlas/ratings/`. If you play with Media3
   (ExoPlayer), add
   [`BroadcastAtlasMedia3.java`](android/src/com/broadcastatlas/ratings/BroadcastAtlasMedia3.java)
   beside it.
2. Start it once:

   <!-- example: android-start -->
   ```java
   BroadcastAtlas.start(this, "MyPlayer", "1.0"); // once, in your Application's or Activity's onCreate
   ```
3. Say what plays. With Media3, one line follows the player by itself, volume included:

   <!-- example: android-media3 -->
   ```java
   BroadcastAtlasMedia3.watching("DW.de@English", player); // each time a channel is tuned
   ```

   With any other player:

   <!-- example: android-calls -->
   ```java
   BroadcastAtlas.watching("DW.de@English"); // picture and sound are really playing
   BroadcastAtlas.stopped();                 // paused, buffering, muted, ended, or the viewer left
   BroadcastAtlas.optOut();                  // your "Don't count my viewing" switch (optIn() undoes it)
   ```

`optedOut()` tells your switch which way to stand. Without a connection, minutes
wait up to 48 hours while your app stays open. They are held in memory only, so
closing the app loses what wasn't sent. The file stores only our key and the
opt-out, and never throws into your app.

**On F-Droid?** Keep counting off until the viewer turns it on: call `optOut()` the first time your app starts, and `optIn()` when they say yes. Otherwise F-Droid may label your app "Tracking" and hide it.

Call `BroadcastAtlas.optOut();` just after `start()`, before reporting any playback, on that first start only.

To try it, add `true` when you start it. Reports then go out every five minutes, are
stored as tests and never count; `adb logcat -s BroadcastAtlas` shows each one:

<!-- example: android-test -->
```java
BroadcastAtlas.start(this, "MyPlayer", "1.0", true);
```

[`android/example`](android/example) is a tiny app that plays one test stream in
test mode, with the opt-out switch. Open that folder in Android Studio, or run
`gradle assembleDebug` in it (Gradle 8.14.3). `android/test.sh` runs the counter's
own tests with plain Java.

## Jellyfin

Install the Broadcast Atlas Ratings plugin from the plugin repository
`https://broadcastatlas.com/jellyfin/manifest.json`. Step by step:
<https://broadcastatlas.com/jellyfin>. Installing it is the opt-in; its settings
turn it off.

## Anything else: the report API

`POST https://broadcastatlas.com/api/v1/report` with JSON: a finished period and the whole
minutes watched on each channel. Try it now with a test key (Linux; needs `curl`):

<!-- example: report -->
```sh
KEY=$(curl -s -X POST "https://broadcastatlas.com/api/v1/report/key?test=1" \
  -H "Content-Type: application/json" -d '{"app":{"name":"MyPlayer"}}' | sed 's/.*"key":"\([^"]*\)".*/\1/')
curl -s -X POST https://broadcastatlas.com/api/v1/report \
  -H "Content-Type: application/json" \
  -d '{"key":"'"$KEY"'","app":{"name":"MyPlayer","version":"1.0"},"period":{"start":"'"$(date -u -d '1 hour ago' +%Y-%m-%dT%H:00:00Z)"'","end":"'"$(date -u +%Y-%m-%dT%H:00:00Z)"'"},"entries":[{"channel":"DW.de@English","minutes":5}]}'
```

The reply says what happened. `dropped` counts entries for channels we don't list,
`held_minutes` wait for a review, and `accepted_minutes` is always 0 for a test key:

<!-- example: reply -->
```json
{"key":"bar_…","report_id":"8f6c2a1e-…","test":true,"dropped":0,"accepted_minutes":0,"held_minutes":0,"rejected_minutes":0,"replaced":false}
```

**Going live.** Ask for the key without `?test=1`, or leave `key` out of your first
report: the reply carries a new one. Save it on the device and send it every time.

**One key per device.** Each copy of your app asks for its own key. If your users
share one, their reports replace each other and most of their minutes are lost.

**Sending again is safe.** A report with the same key, start and end replaces the
earlier one and never adds to it. A period that overlaps another one is refused.

| Reply | Do this |
|---|---|
| 200 | Done. |
| 400, 409, 413, 415 | The `message` says what is wrong. Fix it; don't resend it as it is. |
| 401 | The key is unknown. Forget it and get a new one. |
| 403 | The key is blocked. Stop reporting. |
| 429, 503 | Wait as long as `Retry-After` says, then send the same report. |

All the fields: <https://broadcastatlas.com/api/v1/openapi.json>.

## Limits

| Limit | Value |
|---|---|
| Report starts within the last | 48 hours |
| Longest period | 24 hours |
| Channels in one report | 100 |
| Size of one report | 32 KiB |
| Minutes per key, one channel, one UTC day | 1,440 |
| Minutes per key, all channels, one UTC day | 4,320 |
| Minutes per network, one UTC day | 21,600 |
| New keys per network, one UTC day | 5 |
| Requests per network, one minute | 30 |
| Reports are kept for | 30 days |

A network is one IPv4 address or one IPv6 /64.

## Try it without counting

A key from `https://broadcastatlas.com/api/v1/report/key?test=1` is a test key: its
reports are checked and stored like any other but never count. The script
(`test: true`), the Java file (`true` when you start it) and the Jellyfin plugin
(its test mode) use one for you.

## How reported minutes are shown

Minutes from partner apps are part of the totals and are always shown apart, as
"reported by partner apps", with the split by app in the API and the daily files.

Within the limits, minutes count at once, also for a new key. Reports from hosting,
crawler or data-centre networks wait for a review first. Minutes that turn out to be
made up are taken out again, and a blocked key loses all of its minutes.

## Privacy

- A report holds the app's name and version, a period, minutes per channel and a
  random key. The key says nothing about the device or its user.
- Reports store no IP address. The network's address is used to apply the limits and
  is kept with a report only as a keyed hash that changes every day. Ordinary web
  server logs keep request addresses for a limited time for security.
- Reports are deleted after 30 days. What stays is each channel's daily total:
  minutes, how many keys, and minutes per app name.

**Why no IP or stream address?** We see the network address when a report arrives
and use it only for the limits and to stop cheating. A stream address can contain
someone's password, and the channel ID already tells us what was watched.

The full text: <https://broadcastatlas.com/privacy#partner-apps>.

## Use the results

The ratings are public domain, with no credit needed:
[the API](https://broadcastatlas.com/api/v1/ratings?period=week) and
[a file for every day](https://broadcastatlas.com/data/ratings/daily/index.json).

## Questions and ideas

Open an issue here, or write to info@broadcastatlas.com. The code in this
repository is CC0: copy it, change it, no credit needed.
