# Yuvomi for Android (unofficial)

A small, Google-free Android app for your self-hosted
[Yuvomi](https://github.com/ulsklyc/yuvomi) family planner – with push
notifications via [UnifiedPush](https://unifiedpush.org).

> Not affiliated with the Yuvomi project. You need your own Yuvomi server.

## Install

- **F-Droid repo (auto-updates):** add [littleopa.github.io/fdroid](https://littleopa.github.io/fdroid/) to
  F-Droid, Droid-ify or Neo Store – or use this address:
  `https://littleopa.github.io/fdroid/repo?fingerprint=4A4F42245D10ABD4287E8F18B1CDE91BBE98E6C4DB602CBBC9228F3D4C39AB50`
- **APK:** [latest release](https://github.com/littleopa/yuvomi-android/releases/latest)

## Features

- Enter your server address once, then Yuvomi runs full-screen like a native app
- **Notifications via UnifiedPush** – battery- and data-friendly, no Firebase SDK
  (the `full` build can fall back to Google push, see below)
- Asks once after the first sign-in whether to turn on notifications
- **10 home screen widgets:** events, agenda by day, today, week, month calendar, tasks,
  shopping list, meal plan, birthdays and reminders – tasks, shopping items and reminders
  can be ticked off right in the widget. Week and month have settings (shown calendars,
  light/dark, background opacity, list below, week hours) and a quick "new event" dialog. Widgets reuse the app's sign-in and only load
  when something can have changed (hourly, when you leave the app, after a push message,
  at midnight, or on the refresh button)
- Sign-in with password or SSO (OIDC, e.g. Home Assistant) stays in the app
- File upload and downloads, light/dark theme, English and German
- No trackers, no analytics, no Google libraries

## How push works

Yuvomi already sends standard Web Push (RFC 8030, encrypted per RFC 8291, VAPID).
Android's WebView has no Push API, so the app provides one:

```
Yuvomi web app ──PushManager.subscribe()──▶ bridge.js ──▶ UnifiedPush.register()
                                                               │
Yuvomi server ──Web Push (encrypted)──▶ UnifiedPush endpoint (ntfy / NextPush / …)
                                                               │
             distributor app on the phone ──▶ connector decrypts ──▶ Android notification
```

- [`bridge.js`](app/src/main/assets/bridge.js) is injected at document start
  (only on your server's origin) and implements `Notification`,
  `PushManager` and `registration.showNotification` on top of the native side.
- The subscription the server receives is a normal Web Push subscription
  (`endpoint`, `p256dh`, `auth`), so **no server change is needed**.
- The distributor keeps one shared connection for all apps; this app has no
  background service and never polls.

You need a distributor app, e.g. [ntfy](https://f-droid.org/packages/io.heckel.ntfy/),
[NextPush](https://f-droid.org/packages/org.unifiedpush.distributor.nextpush/)
(with your Nextcloud) or [Sunup](https://f-droid.org/packages/org.unifiedpush.distributor.sunup/).
Then enable notifications in Yuvomi's settings as you would in a browser.

The Yuvomi server only accepts public `https` push endpoints – a self-hosted ntfy
or Nextcloud must be reachable under a public https address.

## Two builds

| Build | Where | Push |
|---|---|---|
| `foss` | F-Droid, GitHub (`yuvomi-foss-*.apk`) | UnifiedPush only – needs a distributor app |
| `full` | GitHub (`yuvomi-*.apk`) | UnifiedPush, **falls back to Google FCM** when no distributor is installed |

The `full` build uses the
[embedded FCM distributor](https://codeberg.org/UnifiedPush/android-embedded_fcm_distributor):
no Firebase SDK and no Firebase project – it registers with Google Play
services directly and gets a Web Push endpoint on `fcm.googleapis.com`, the
same way Chrome does. Yuvomi signs its pushes with VAPID, so Google accepts
them as they are; content stays end-to-end encrypted. Without Google Play
services it behaves exactly like `foss`.

Both builds share the application id and signing key, so you can switch
between them without losing data.

## Changing the server

Long-press the app icon → **Change server**, or use the button on the
"No connection" screen.

## Build

```sh
./gradlew :app:assembleFossRelease   # F-Droid variant
./gradlew :app:assembleFullRelease   # with Google FCM fallback
```

Release signing is optional: set `KEYSTORE_PROPERTIES` to a properties file with
`storeFile`, `storePassword`, `keyAlias`, `keyPassword` (or put
`keystore.properties` in the project root). Without it the APK is unsigned
(F-Droid signs its own builds).

Tagged pushes (`v*`) build a signed APK on GitHub Actions and attach it to a
release; required secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
`KEY_PASSWORD`.

## License

MIT, see [LICENSE](LICENSE). The Yuvomi logo is © ulsklyc, MIT.
