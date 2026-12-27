# Sonos TV LockWidget (`de.cekay.sonostvwidget`)

Natives Android Lock-Screen-Widget & TV-Soundbar-Lautstärkeregler (Kotlin 2.0 + Jetpack Compose Material 3 + lokales Sonos UPnP/SOAP ohne Cloud-Zwang).

## Features für den Sperrbildschirm (ohne Entsperren / ohne PIN)

1. **4×2 Sperrbildschirm- & Startbildschirm-Widget (`SonosVolumeWidgetProvider`, `home_screen|keyguard`)**
   - Direkte Broadcast-Buttons **`🔇 Stumm`**, **`−5`**, **`−`**, **`+`**, **`+5`**, Live-Lautstärkebalken, Raum-/TV-Status und **`🎛️` Sofort-Slider** direkt auf dem Android 16 Sperrbildschirm (Hub Mode), Pixel Tablet, Samsung LockStar & Startbildschirm.
2. **2×1 Kompakt-Widget für Lock Screen & Samsung One UI AOD (`SonosCompactLockWidgetProvider`)**
   - Kompaktes Pill-Widget (`[ − ] 24% [ + ]`) inkl. Samsung One UI `lockAndAod` (`tiny|small`, `colorful|monotone`) Unterstützung.
3. **Universelle Sperrbildschirm-Steuerleiste (Android 8–16 auf allen Herstellern)**
   - Lautlose `VISIBILITY_PUBLIC` `RemoteViews`-Steuerkarte direkt auf dem Sperrbildschirm — funktioniert sofort auf jedem Android-Smartphone ohne Wischen.
4. **Handy-Lautstärketasten & Lock-Screen Media / Samsung Now Bar (`SonosMediaVolumeService`)**
   - Optionaler `MediaSession` + `VolumeProvider` Modus: Regelt die Sonos-TV-Lautstärke direkt über die **physischen Lautstärketasten am Smartphone** sowie über die Android Lock-Screen Media-Card / Samsung One UI 7/8 **Now Bar**.
5. **Quick-Settings-Kachel (`SonosVolumeTileService`) & Sofort-Overlay (`LockScreenOverlayActivity`, `showWhenLocked="true"`)**
   - Großer Touch-Slider, 4 Schnell-Presets (`Flüstern`, `Abend`, `Normal`, `Kino`), konfigurierbares **Maximal-Schutzlimit**, **🌙 Nachtmodus**, **🗣️ Sprachverbesserung** (kompatibel mit Playbar, Beam, Ray, Arc & Arc Ultra) und **📺 1-Tap TV-Ton-Umschaltung** (`x-sonos-htastream:<RINCON>:spdif`).

## Lokale Sonos-Erkennung im Heim-WLAN

- **3-Stufen Auto-Discovery**: UDP SSDP Multicast (`239.255.255.250:1900` mit Android `MulticastLock`) → `ZoneGroupTopology` XML-Analyse (blendet gebundene Subwoofer/Surrounds automatisch aus und markiert TV-Soundbars) → paralleler `/24` TCP-Port-`1400`-Fallback + manuelle IP-Eingabe + automatisches DHCP-IP-Healing über die `RINCON_...` UUID.

## Build & 1-Tap OTA Updates

```bash
./gradlew testDebugUnitTest assembleRelease --console=plain
python3 scripts/publish-ota.py "Release Notes"
```
