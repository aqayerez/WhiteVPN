# Aether integration — phase 1

This branch adds a reproducible bridge to the real `WhiteAestherMobile`
Android JNI library; it does not implement VPN-service integration.

- Upstream: `https://github.com/WhiteDNS/WhiteAestherMobile`
- Pinned commit: `092d568cd866f4225b6970e315bfbbe58b193bec`
- Actual JNI crate: `native/android-bridge` (`whiteaesther_core`)
- Engine crate: `native/aether/aether`
- Upstream toolchain: Rust `1.98.0`; native Android NDK and `cargo-ndk` 3.5.4 required.
- Supported target ABIs: `armeabi-v7a`, `arm64-v8a`, and `x86_64`, matching the pinned upstream `native/rust-toolchain.toml`. **x86 (`i686-linux-android`) is unsupported** by that pinned toolchain and is rejected by the build script; the app may still produce its ordinary x86 split without Aether.

Build the library without changing the normal APK:

```sh
./gradlew :app:buildAetherNative
```

To also package the generated JNI libraries into an app build, explicitly opt in:

```sh
./gradlew :app:assembleDebug -PwithAetherNative=true
```

Use `-PaetherAbis=arm64-v8a,x86_64` to narrow the build. The dedicated `.github/workflows/aether-integration.yml` CI job builds the JNI library and Firebase-free RezVpN debug APK with the opt-in enabled, then checks the expected packaged ABI entries. It creates no release artifact. The outputs are
written to `app/build/generated/aether/jniLibs`; the pinned source checkout is
kept under `app/build/aether-upstream`. The script verifies the exact commit
before building and uses upstream's locked Cargo dependency graph.

`AetherEngineAvailability.availableForVpn` intentionally remains `false`.
No Aether calls were added to `WhiteDnsVpnService`: connecting it safely still
requires a reviewed service/TUN/session adapter, correct socket protection,
stop/cancel and error propagation, preserved Android VPN consent, and real
on-device end-to-end tests. Do not enable it based solely on successful native
compilation.

The upstream engine is `AGPL-3.0-only`; upstream's full license and third-party
notices are copied into `app/src/main/assets/engine-licenses`. Any distribution
is blocked until the project's AGPL compliance obligations and source delivery
are reviewed. No release APK was created or distributed, and no protocol changes or VPN-service activation were made for this phase.
