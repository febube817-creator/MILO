package com.milo.app

import android.content.Context

/**
 * Placeholder for smart-light / smart-home control, like Dexter's
 * "turn on the light" trick in the TikTok clips.
 *
 * Real smart bulbs (Govee, Philips Hue, TP-Link Kasa, etc.) each have their
 * own cloud API + API key. Pick your brand, then:
 *   1. Get an API key from that brand's developer portal.
 *   2. Call their REST endpoint here instead of the stub below.
 *
 * Example shape (Govee):
 *   POST https://developer-api.govee.com/v1/devices/control
 *   header: "Govee-API-Key: <your key>"
 *   body: { "device": "...", "model": "...", "cmd": { "name": "turn", "value": "on" } }
 */
object SmartHome {
    fun setLights(context: Context, turnOn: Boolean) {
        // TODO: replace with a real API call once you've picked a smart bulb brand.
        // Left unimplemented on purpose so it never crashes your build.
    }
}
