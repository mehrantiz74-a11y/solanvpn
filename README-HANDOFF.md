# SolanVPN handoff — v2.0.13

This bundle is the ready-to-build SolanVPN project. It contains source only. It does **not** contain passwords, `.env`, databases, the release keystore, or `keystore.properties`.

Package: `com.solanvpn.app`  
Version: `2.0.13` (`versionCode` 15)  
Default API: `https://solan.mehransrv.ir`

The release app uses HTTPS only. Cleartext HTTP is disabled, including the old address `http://185.252.151.77`.

## Layout

```
android/     Native Android app (Kotlin, Jetpack Compose, Gradle)
backend/     FastAPI API, Persian admin panel, tests, deploy templates
README.md    Project overview
README-HANDOFF.md  This file
```

Important Android paths:

- `android/app/build.gradle.kts` — `versionCode` / `versionName`, signing, ABI flavors
- `android/app/src/main/java/com/solanvpn/app/` — app, VPN service, UI
- `android/app/src/main/res/` — icons, strings, adaptive launcher resources
- `android/app/libs/libv2ray.aar` — Xray core. If it is missing, Gradle downloads AndroidLibXrayLite `v26.12.11`
- `android/app/proguard-rules.pro` — release keep rules
- `android/gradlew` — wrapper

Important backend paths:

- `backend/app/` — API, account quota, admin routes
- `backend/app/templates/admin.html` — admin panel
- `backend/tests/` — pytest
- `backend/deploy/install.sh`, `backend/deploy/solanvpn.service`, `backend/deploy/nginx.conf`

## Build the signed arm64 release APK

Requirements: JDK 17+, Android SDK 35, and the **same** release keystore that signed the APK already installed on user phones.

```bash
cd android
./gradlew :app:assembleArm64Release
```

Output:

`android/app/build/outputs/apk/arm64/release/app-arm64-release.apk`

Verify:

```bash
apksigner verify --verbose android/app/build/outputs/apk/arm64/release/app-arm64-release.apk
aapt2 dump badging android/app/build/outputs/apk/arm64/release/app-arm64-release.apk
```

Expect `com.solanvpn.app`, `versionName='2.0.13'`, `versionCode='15'`, no `debuggable`, and native lib `arm64-v8a`.

Unit tests:

```bash
cd android
./gradlew testDebugUnitTest testReleaseUnitTest testArm64DebugUnitTest compileArm64DebugKotlin
cd ../backend
.venv/bin/pytest -q
```

## Release keystore — required for in-place updates

Phones that already have SolanVPN installed will accept an update only when the new APK is signed with the **same** release key as the installed app.

The handoff ZIP and text dump intentionally omit:

- `android/keystore/solanvpn-release.jks`
- `android/keystore.properties`
- `android/local.properties`

Restore those files from the owner’s private store before `assembleArm64Release`. Do not generate a new keystore for an update. A new key forces users to uninstall the old app first, which drops the local session.

`keystore.properties` points at the keystore path, alias, and passwords. Keep those values out of git, chat logs, and this handoff.

## Server

Production layout used by this project:

| Item | Path or name |
| --- | --- |
| Backend install | `/opt/solanvpn/backend` |
| Environment file | `/opt/solanvpn/backend/.env` (secrets stay on the server only) |
| systemd service | `solanvpn` |
| Reverse proxy | `nginx` |
| Published APK | `/var/www/solanvpn-dl/SolanVPN-universal.apk` |
| API base used by the app | `https://solan.mehransrv.ir` |

Fresh Ubuntu install from the backend tree:

```bash
sudo bash install.sh
```

That copies the backend to `/opt/solanvpn/backend`, installs the `solanvpn` unit, and enables nginx. Terminate TLS for `solan.mehransrv.ir` in front of that nginx site so the app can reach `https://solan.mehransrv.ir`. After copying a new backend, restart with `sudo systemctl restart solanvpn`.

Publish a verified APK:

```bash
sudo mkdir -p /var/www/solanvpn-dl
sudo cp SolanVPN-universal.apk /var/www/solanvpn-dl/SolanVPN-universal.apk
```

Point the app at the server with API base `https://solan.mehransrv.ir`. The URL is also editable in the app under Settings → عمومی.

Admin panel: `https://solan.mehransrv.ir/admin`

Change the admin password and secret on the server after install. Those values are not included here.

## What this handoff excludes

`.git/`, `.venv/`, `venv/`, `build/`, `.gradle/`, `.idea/`, `__pycache__/`, `.pytest_cache/`, `*.db`, `*.sqlite*`, `.env`, `*.jks`, `*.keystore`, `local.properties`, and `keystore.properties`.

## Firebase and signing key

Place `google-services.json` in `android/app/` before building. On the server, set `FCM_SERVICE_ACCOUNT_FILE` to the path of the Firebase Admin SDK service-account JSON file. The signing key and both Firebase configuration files are not stored in this repository.
