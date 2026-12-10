# MG4 Launcher (SWI69) — InfectedM fork

Independent fork of Ernesto Micco's MG4 Launcher SWI69. Upstream 0.4.5–0.7.0 was ported in 0.5.0 (except gestures/top panel/quick menu, still pending); nothing is merged automatically;
credits stay in the README ("Sobre este fork").

## How to reply
- Reply in Portuguese (pt-PT), plainly. If something is missing (a file, an APK to analyse, a tool), stop and ask.
- Code, comments, identifiers and diagnostic log keys are in **English**.
- User-visible strings go through `tools/i18n.py` (+ `tools/i18n_pl.py` for Polish), then `python3 tools/i18n.py`.
  Never hand-edit `app/res/values*/strings.xml`.

## Git and GitHub
- Ask before commit, push or release unless explicitly told to go ahead.
- Commit author: `InfectedM <6432694+InfectedM@users.noreply.github.com>`. Descriptive commit messages.
- Never delete old APKs in `releases/` or existing GitHub Releases.

## Secret / excluded files
- `tools/android.jar`, `tools/d8.jar`, `tools/apksig.jar`, `tools/*.apk` and any token are excluded from git
  (see `.gitignore`): never commit them, print them or write them into repository files.
- The fork never uploads logs anywhere: "Save log" only writes to the car (USB stick or `Download/MG4Launcher`).

## Every new version
- Bump `VERSION_CODE` and `VERSION_NAME` in `version.properties`.
- Add `news_vXYZ_*` strings and a `case "X.Y.Z"` in `MainActivity.newsFor`, otherwise the update popup shows a stale list.
- Update the README changelog (Portuguese, version numbers only, no dates), the download badge and install examples.
- Copy `build/MG4Launcher-<ver>.apk` to `releases/MG4Launcher-SWI69-<ver>.apk`, update `releases/latest.json`
  (`version`, `apk`, `size`, `notes`) and publish with `gh release create v<ver> <apk> --latest`.
  The in-car updater reads `releases/latest.json` from this fork.

## Related projects (reference)
Same author as the original launcher (Ernesto Micco), Italian code, no license file: use them as reference for how the
car works; rewrite in English, credit in the README, never bring their log upload (LogSend) or their own updaters.
- Original launcher: https://github.com/ernestomicco2026-cell/Mg4-Launcher-SWI69 (fork base; ported up to 0.7.0).
- MG4 Radio (`com.mg4.radio`): https://github.com/ernestomicco2026-cell/MG4-Radio — built in as package `radio`.
  Old shared folder (`preferiti.json`, `dab-elenco.json`, `loghi/`, see `svc/SharedMg4.java`) is untrusted input:
  imported once, validated.
- MG4 Energia (`com.mg4.energia`): https://github.com/ernestomicco2026-cell/MG4-Energy — built in as package `energy`.
  Other MG4 apps read Settings.Global `mg4_car_color` (`svc/CarColorShare.java`) and treat the launcher as the theme
  writer when `com.mg4.launcher` versionName ≥ 0.4.4 on SWI69.
- MG4 Clima: https://github.com/ernestomicco2026-cell/HVAC-Clima-MG4 — built in as package `climate` (0.4.12).

## Compatibility
- SWI69 (Color Radio MY23). Must stay compatible with the original HVAC app (`ICarHvacService`). The MG4 Clima screen is built in (package `climate`, from MG4 Clima 1.4.5, SWI69 only). The MG4 Energia screen (package `energy`, SWI69 only) and the MG4 Radio screen (package `radio`, over `svc/MediaClient`) are built in too. One accessibility service (`ClimateGuard`) replaces the original climate, Energy and radio apps (`EnergyGuard`, `RadioGuard`); the separate `com.mg4.clima`, `com.mg4.energia` and `com.mg4.radio` apps are uninstalled at start (`svc/OldApps`).
- Preference keys stored in SharedPreferences are persistent data: renaming one needs a one-time migration.

## Build
```bash
./build.sh
```
- Needs Java (JDK 17+), `python3`, `zip`, `unzip`, `curl`. Version comes from `version.properties`.
- Missing `tools/android.jar` / `tools/d8.jar` / `tools/apksig.jar` are downloaded from Google and SHA-256 checked.
- `tools/MG4Store.apk` is optional (bundled into the launcher only if present).
- Steps: aapt2 (resources) → javac (bytecode 8) → D8 → v1+v2 signing with `keys/platform.p12`.

## Testing
- Emulator AVD `MG4` (1920x720, API 28) with a stub `com.saicmotor.launcher` package so `Firmware.wrong()` passes.
- The emulator platform key differs from the car's: grant signature permissions with `adb shell pm grant`.
