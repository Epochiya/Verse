# Verse

A private, lightweight web browser for **Android TV and Google TV** (about 60 KB). Control it from your phone with **[Synced](https://github.com/Epochiya/Synced)**.

> **Verse.apk is the TV app.** Install it on the TV, not your phone. For phone control, install Synced on the phone.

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

- **TV remote:** the arrows move between links and buttons and scroll the page. Menu, or Up at the top of a page, goes to the toolbar: back, forward, reload, home, address bar, Shields, tabs and settings. There's no on-screen cursor.
- **Full-screen video:** the full-screen button in YouTube and other players fills the whole TV, with no toolbar or status bar. Back returns to the page and the video keeps playing.
- **Synced on your phone:** it controls Verse fully.
  - The **Browser** tab has the address and search bar, back, forward, reload, home, new tab, the tab list (switch or close), the Shields toggle, and answers to Verse's redirect, pop-up and download warnings.
  - The **Touchpad** tab gives you a real pointer and a scroll wheel inside Verse.
  - The keyboard button types into page fields.

  Synced can also install Verse on the TV for you.
- **Settings:** search engine (DuckDuckGo by default, or Brave Search, Startpage, Mojeek or Google), desktop or mobile sites, text size, accent color, and all the privacy options above.

**How Synced connects:** Verse's control port listens only on the TV's loopback interface. Each Synced session hands Verse a fresh random token through ADB, which only the ADB shell can do, so other apps on the TV can't control it.

## Build

The build doesn't use Gradle. It needs JDK 11+ and an Android SDK with `build-tools;34.0.0` and `platforms;android-35`.

```
./build.ps1
```

This builds `build/Verse.apk`. Set `SIGNING_KEYSTORE` and `SIGNING_PASS` to sign with your own key. Otherwise the build creates a throwaway debug key.

## Credits

The filter lists belong to their maintainers (EasyList, uBlock Origin, Peter Lowe, abuse.ch URLhaus, malware-filter). They're downloaded at runtime, not bundled. Icons are [Material Icons](https://fonts.google.com/icons) (Apache 2.0).
