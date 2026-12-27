# Reza VPN Android redesign

This repository is a fork of WhiteDNS/WhiteVPN, licensed under GPL-3.0-only. The goal is to retain upstream VPN, proxy, subscription, routing, diagnostics, localization and Android TV capabilities while redesigning the Android interface in a new minimal style inspired by Android 17 and Material 3. The existing app remains the upstream design until the redesign is implemented and verified.

## Requirements

- Preserve existing functionality and accessibility, including Persian and English, RTL, system light/dark themes, Android TV support and background VPN behavior.
- Keep upstream copyright notices, third-party notices and the GPL-3.0-only license.
- Verify features with automated tests and actual Android devices before claiming parity.
- Official upstream builds may include a private subscription URL injected through a secret. Fork builds do not inherit that secret; the public built-in subscription remains available as documented upstream.
- Cloudflare WARP with MASQUE was a prior project goal; it is not established as supported by this fork and requires a separate implementation and testing.
- Never commit keys, subscription URLs intended to be private, or other secrets.
