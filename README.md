# Verse

A private, lightweight web browser for Android TV and Google TV (about 60 KB), plus **Verse Remote**, a phone app to drive it.

## Privacy and protection

- **Ad, tracker and malware blocking,** built in, with uBlock Origin–style matching against:
  - EasyList and EasyPrivacy
  - uBlock Origin's filters, privacy, quick-fixes and badware lists
  - Peter Lowe's list
  - URLhaus malware hosts and a phishing host list
  - EasyList Cookie (cookie banners)

  Lists download on the TV and refresh every 4 days. Ad slots and cookie banners are hidden too.
- **YouTube:** ad data is stripped from the player before YouTube's own scripts run, and any ad that still starts is skipped. This is best effort, since YouTube changes often; for a dedicated YouTube app, use SmartTube.
- **Malicious-redirect shield:**
  - Pages can't send you to another site on their own, only when you click.
  - Known malware, phishing and scam sites are blocked outright.
  - `intent:` and app-store hijacks, automatic downloads and pop-ups you didn't click are refused.
  - Alert loops and "are you sure you want to leave?" traps don't work.
- **Cookies:** third-party cookies are blocked by default, or you can block all. Cookies and site data are cleared when you exit (on by default).
- **Do Not Track and Global Privacy Control** are sent with every page.
- **No telemetry:** WebView metrics are opted out, and Google Safe Browsing is off because it reports the sites you visit. Verse uses its own malware lists instead. Location, camera, microphone and notification requests are always denied.
- **Shields per site:** see what was blocked, and turn Shields off only for a site you trust.

## Using it on a TV

- **Pointer:** the arrows move it (it speeds up while you hold), OK clicks, and pushing against the top or bottom of the page scrolls.
- **Menu**, or holding Up at the top of the page, goes to the toolbar: back, forward, reload, home, address bar, Shields, tabs and settings.
- **Settings:** search engine (DuckDuckGo by default, or Brave Search, Startpage, Mojeek or Google), desktop or mobile sites, text size, pointer speed, accent color, and all the privacy options above.

## Verse Remote (phone or tablet)

- **Controls:** type addresses and searches on your phone, plus back, forward, reload, home, the Shields toggle, new tab, a tab list, a touchpad for the pointer, and typing into page fields.
- **Connection:** it uses the TV's debugging connection (ADB) over your local network or your phone's hotspot. It installs or updates Verse on the TV by itself.
- **Security:** Verse's control port listens only on the TV's loopback interface. Each session needs a fresh random token, which only the ADB shell can hand to Verse, so other apps on the TV can't control it.

### Setup

1. On the TV, go to **Settings → Device Preferences → About** and click **Build** 7 times.
2. In **Developer options**, turn on **USB debugging** (and **Network debugging** if your TV lists it).
3. Open Verse Remote, pick your TV, and accept **"Allow USB debugging?"** on the TV once. Tick **Always allow**.

## Build

The build doesn't use Gradle. It needs JDK 11+ and an Android SDK with `build-tools;34.0.0` and `platforms;android-35`.

```
./build.ps1
```

This builds `build/Verse.apk` (TV) and `build/VerseRemote.apk` (phone, with Verse bundled). Set `SIGNING_KEYSTORE` and `SIGNING_PASS` to sign with your own key. Otherwise the build creates a throwaway debug key.

## Credits

The filter lists belong to their maintainers (EasyList, uBlock Origin, Peter Lowe, abuse.ch URLhaus, malware-filter). They're downloaded at runtime, not bundled. Icons are [Material Icons](https://fonts.google.com/icons) (Apache 2.0).
