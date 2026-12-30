# Pinned Aether native tooling

RezVpN's native artifact comes from `WhiteDNS/WhiteAestherMobile` at
`092d568cd866f4225b6970e315bfbbe58b193bec` (the revision already used by
[`build-aether-native.sh`](../scripts/build-aether-native.sh)). The pinned
`native/android-bridge` crate builds `libwhiteaesther_core.so`; its JNI exports
are defined in upstream `native/android-bridge/src/lib.rs`.

## Artifact verifier

After building Aether with `./gradlew :app:buildAetherNative`, inspect all
three upstream-supported ABIs and the packaged JNI interface/dependencies:

```sh
python3 scripts/aether_native_deps.py
```

The verifier checks the ELF class, endianness, machine and shared-object type
for `armeabi-v7a`, `arm64-v8a`, and `x86_64`. It uses Android NDK
`llvm-readelf` when found (or host `readelf`); set `READELF=/path/to/llvm-readelf`
or pass `--readelf`. It requires the exact upstream JNI symbols used by the
current app bridge, `nativeVersion` and `validateConfig`, and rejects unresolved
non-platform `DT_NEEDED` dependencies. Any extra private dependency must be
present beside the Aether library in that ABI directory. Select a subset with
repeatable `--abi`, or another artifact root with `--base`.

The checker does not inspect configuration contents, invoke live endpoints,
start a tunnel, or certify end-to-end VPN behavior. RezVpN's app bridge remains
limited to version probing and local configuration validation; this check does
not activate it as a VPN engine.

Run its offline unit tests (no Android SDK, network, or compiled Aether
library required):

```sh
python3 -m unittest scripts/aether_native_deps_test.py -v
```

The pinned upstream also has `native/aether/aether/examples/diagnose_endpoint.rs`,
a live registration/enrollment and endpoint diagnostic. It explicitly gates
live work behind `--allow-live` and persists identity material; it is not
invoked by this verifier or CI, and should only be used in an explicitly
approved, controlled diagnostic environment. The upstream engine is
`AGPL-3.0-only`; existing attribution/license notices under
`app/src/main/assets/engine-licenses` remain applicable. No upstream source,
cryptographic implementation, release artifact, or VPN lifecycle behavior is
changed here.
