package com.whitedns.vpn

/**
 * Fail-closed gate for the unfinished Aether-to-WhiteVPN service adapter.
 *
 * The pinned native JNI library can be built and optionally packaged, but the
 * WhiteVPN service lifecycle, TUN routing, socket protection, cancellation,
 * and user-consent paths have not been integrated or verified. Do not switch
 * this to true until those paths have end-to-end tests on device.
 */
object AetherEngineAvailability {
    const val availableForVpn: Boolean = false
    const val reason: String =
        "Aether JNI is not yet connected to WhiteVPN's VPN service lifecycle."
}
