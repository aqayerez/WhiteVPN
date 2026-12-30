package com.whitedns.vpn

/**
 * Fail-closed gate for Aether selection in the app.
 *
 * The JNI and native TUN session adapter now exist, but this gate stays closed
 * until Aether profiles are wired into the encrypted profile catalog and service
 * factory, and the complete consent-to-stop lifecycle is verified on device.
 */
object AetherEngineAvailability {
    const val availableForVpn: Boolean = false
    const val reason: String =
        "Aether JNI is not yet connected to WhiteVPN's VPN service lifecycle."
}
