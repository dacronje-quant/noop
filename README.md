# NOOP

A personal, offline-by-default companion for WHOOP 4.0 and WHOOP 5.0/MG. NOOP runs in English on Android phones, iPhone, and Mac. It connects directly to the strap over Bluetooth and computes recovery, strain, HRV, and sleep on the device. Each installation keeps its data in local SQLite storage.

## Build and install

| Device | Minimum OS | Build |
| --- | --- | --- |
| Android phone | Android 8 (API 26) | From `android/`, run `./gradlew assembleFullDebug` or `.\gradlew.bat assembleFullDebug` on Windows. The APK lands under `android/app/build/outputs/apk/full/debug/`. |
| iPhone | iOS 17 | Generate the Xcode project and run the `NOOPiOS` scheme on a signed device. See the [iPhone guide](docs/IOS.md). |
| Mac | macOS 13 | With Xcode and XcodeGen installed, run `xcodegen generate`, open `Strand.xcodeproj`, and run the `Strand` scheme. It builds `NOOP.app`. |

Use the [build guide](docs/BUILD.md) for toolchain setup. For Bluetooth testing, use a physical device and strap. Pair a WHOOP from **More → Devices → Add device**. Use **Data Sources** to import existing history and **Raw Data Collector** to capture sensor data.

## Data and privacy

Recovery, strain, sleep, sensor capture, and the bundled **What's New** history work locally. The personal build has no automatic or manual release lookup. Build and install a newer revision when needed.

NOOP has no account, operated server, or telemetry. The optional AI Coach uses a provider you configure. Android's optional self-hosted export sends data one way to an endpoint you own. Review the [privacy and security guide](docs/PRIVACY_SECURITY.md) for what each feature sends.

## Scope and credits

The supported app targets are Android phone, iPhone, and Mac. Apple Health can still supply health data recorded by an Apple Watch. Legacy Oura records can be read from existing databases, but the app does not pair with Oura rings or import new Oura data.

This personal build is based on [NOOP by ryanbr](https://github.com/ryanbr/noop). See [Attribution](ATTRIBUTION.md) for the contributors and protocol work it builds on, the [license](LICENSE) for terms, and the [disclaimer](DISCLAIMER.md) for health and warranty information. NOOP provides personal wellness estimates for compatible hardware and is independent of WHOOP.

See [AGENTS.md](AGENTS.md) for repository layout, build checks, and cross-platform rules.
