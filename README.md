<p align="center"><img src="docs/icon.png" width="96" alt="AndroHome icon"></p>
<h1 align="center">AndroHome</h1>
<p align="center">A fully customizable Android launcher with a dynamic, magnifying dock, a dynamic island and themes that follow your wallpaper.</p>

> **AndroHome used to be called AndroForge.** It's the same app: installed copies update as usual and keep their settings. The repo and the download files still use the old name for now, so older versions can find the update.

## Install

Needs Android 8.0 or newer.

Download the newest `AndroForge-v*.apk` from [Releases](https://github.com/LibexiL/AndroForge/releases),
install it, then press Home and pick AndroHome (or use *Set default* in its settings).

## Features

**Dynamic dock**
- Magnifies under your finger like macOS — slide along it and let go to launch
- Recently used apps slide in after your pinned apps (marked with an accent dot)
- Tints itself from your wallpaper, with an accent glow
- Styles: Floating, Glass, Bar, Minimal · adjustable size, opacity, corner radius, labels, bounce
- Holds folders too — drop an app onto a dock icon to make one

**Home screen**
- Multiple pages, adjustable grid (3–8 columns, 3–10 rows), icon size, labels
- Drag & drop everything; drop an app on another to make a folder; hold at the edge to flip pages
- Widgets: add, resize, move, remove
- Folders with grid or stack previews, custom names and colors
- Widget stacks: several widgets in one spot, swipe up or down to flip
- Live backgrounds: Aurora, Gradient flow, Music pulse, Bubbles, Starfield
- Notification dots in your accent color
- Lock layout to prevent accidental changes

**Icons**
- Shapes: squircle, circle, rounded, square, teardrop, hexagon, or system
- ADW/Nova icon pack support, plus per-app icon and label overrides, or a photo as an icon
- Tinted and monochrome icons that match your palette

**App drawer**
- Swipe up, instant search (press Go to launch the top hit), suggested apps, web search fallback
- Type math (`15% of 80`) or conversions (`5 km to mi`) for instant answers
- Contacts and settings show up as you type
- Hide apps in a fingerprint-locked Private folder, adjust columns and background opacity
- App shortcuts in long-press menus (once AndroHome is your default launcher)

**Gestures** — swipe up, swipe down, double-tap, two-finger swipes, pinch and shake can each open the drawer, search,
notifications, quick settings, any app or the power menu, lock the screen, take a screenshot, toggle the flashlight or play/pause.

**WetPaint palettes** — the same palette format as [WetPaint](https://github.com/LibexiL/ThemeForge):
8 built-in themes, a palette generated from your wallpaper, import/export of WetPaint `.json` theme files,
and the WetPaint community themes one tap away. Widgets, dock and island all draw with it.

**AndroHome widgets** (long-press home → Widgets → AndroHome), each customizable live like a WetPaint panel —
background (solid, gradient, frosted, outline, none), opacity, radius, border, breathing glow, glow with the bass,
highlight color, title, font and text size:
- **Clock** — ring with sweeping seconds, digital, stacked or analog
- **Now playing** — album art (square or spinning record), seekable progress, controls, visualizer behind
- **Music visualizer** — cava-style bars, mirrored bars, LED blocks, wave, mirrored wave, radial ring, dot columns; palette gradient or any color, falling peaks
- **Weather** — animated icons, forecast, your location or any city (Open-Meteo, no account needed)
- **System gauges** — battery, memory and storage as arc gauges or bars

**Dynamic island & custom status bar** — a pill around your front camera that grows into album art + visualizer
while music plays (tap to expand a full player), animates when you plug in, and peeks new notifications.
Optionally covers the system status bar with your own: clock (seconds, 12/24h), date, notification icons, network,
battery style, palette colors. Drawn with an accessibility overlay (the only way an app can draw over the status bar
without root); turn on *AndroHome system features* in Accessibility.

**Theme** — accent from the palette, wallpaper, Material You, or a custom color. Follow-wallpaper mode re-colors everything when
you change it, and a night theme can switch on from sunset to sunrise.

**Backup** — export/import your whole layout as JSON, or back it up to a private GitHub Gist.

## Updates

Every push to `main` builds a signed APK and publishes it as a GitHub Release. The launcher checks
the latest release (on open, and every few hours in the background), shows the changelog, and
installs the update in-app. On Android 12+, once the first update has gone through, later updates
install without a confirmation prompt.

### One-time setup (repo owner)

Add two repository secrets under **Settings → Secrets and variables → Actions**:

| Secret | Value |
| --- | --- |
| `ANDROFORGE_KEYSTORE` | base64 of the release keystore |
| `ANDROFORGE_KEYSTORE_PASSWORD` | the keystore password (alias is `androforge`) |

Without them, CI still builds (to catch errors) but doesn't publish releases.

The quickest way to set them (on Linux, using the `ANDROFORGE-SECRETS.txt` and `.jks` from setup):

```bash
base64 -w0 ~/Downloads/androforge-release.jks | gh secret set ANDROFORGE_KEYSTORE -R LibexiL/AndroForge
sed -n 's/^Value: //p' ~/Downloads/ANDROFORGE-SECRETS.txt | head -n1 | tr -d '\r\n' | gh secret set ANDROFORGE_KEYSTORE_PASSWORD -R LibexiL/AndroForge
```
**Keep the keystore safe** — updates only install over a build signed with the same key.

## Building locally

Requires JDK 17 and the Android SDK (API 35).

```bash
gradle wrapper --gradle-version 8.14.3   # once, if you want ./gradlew
./gradlew :app:assembleDebug
```

## CI logs

The workflow pushes its latest build log to the `ci-logs` branch, which makes failed builds easy to inspect.

## More apps
- [BexHub](https://github.com/LibexiL/ForgeHub): install and update the Windows apps
- [RadarForge](https://github.com/LibexiL/RadarForge): weather radar for Windows and Linux
- [RadarForge for Android](https://github.com/LibexiL/RadarForge-Android): weather radar on your phone
- [SPC Helper](https://github.com/LibexiL/SPCForge): storm outlooks and watches
- [TremorTracker](https://github.com/LibexiL/QuakeForge): earthquake alerts
- [StarGazer](https://github.com/LibexiL/StarForge): what's worth seeing in the sky
- [WetPaint](https://github.com/LibexiL/ThemeForge): one palette for your desktop

## License

MIT, see [LICENSE](LICENSE).
