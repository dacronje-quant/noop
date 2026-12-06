# Build NOOP for iPhone

NOOP runs in English on iPhone with iOS 17 or later. Use Xcode with the iOS 26 SDK to compile the `NOOPiOS` scheme, and use a physical iPhone to test Bluetooth, HealthKit, background recording, and Live Activities.

## Generate and sign the project

1. Install Xcode and XcodeGen on a Mac.
2. Keep the existing bundle identifier if replacing your own NOOP build. To build under a new identifier, copy `Config/BundleIdSecrets.example.xcconfig` to the gitignored `Config/BundleIdSecrets.xcconfig` and set `BUNDLE_ID_PREFIX`. The generated app and widget use the same prefix and App Group.
3. From the repository root, run `xcodegen generate`, then open `Strand.xcodeproj`.
4. In **Signing & Capabilities**, select your Apple development team for `NOOPiOS` and `NOOPiOSWidgets`. The team and profiles must provision the capabilities used by those targets, including their shared App Group.
5. Connect your iPhone, enable Developer Mode if prompted, select it as the destination for `NOOPiOS`, and choose **Run**.

The development signing profiles determine when a build needs re-signing. Reinstall a newly signed build under the same bundle identifier to keep the existing app container. Export a backup before uninstalling or changing identifiers.

## Pair and verify

- Open **More → Devices → Add device** and pair a WHOOP 4.0 or 5.0/MG. Keep the first history sync in the foreground and check that sleep and recovery appear afterward.
- To use Apple Health, enable the relevant data source or export in NOOP and grant the requested permissions on the iPhone. The Apple Health integration can read data recorded by an Apple Watch.
- Start a Raw Data Collector session, lock the iPhone, and confirm the session has new samples when you return. The recording indicator and iPhone Live Activity are separate from the BLE connection itself.
- The Home and Lock Screen widgets and the Live Activity renderer ship in `NOOPiOSWidgets` and read their snapshots from the shared App Group.

## Code and CI

`StrandiOS/` contains the iPhone app and tab shell. `StrandiOSShared/` and `StrandiOSWidgets/` hold the shared widget models and extension. The iPhone app also compiles eligible sources under `Strand/` and the shared Swift packages.

After adding or removing app files, regenerate the project. Verify both Apple targets when shared Swift code changes. [App build](../.github/workflows/app-build.yml) compiles the iPhone app for Simulator and builds and tests the Mac app. Simulator coverage checks compilation. Pairing and background BLE require a physical device.
