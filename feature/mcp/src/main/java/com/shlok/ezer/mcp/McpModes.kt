package com.shlok.ezer.mcp

import com.shlok.ezer.settings.McpSettings
import com.shlok.ezer.settings.McpUsbSettings
import com.shlok.ezer.settings.RelaySettings

object McpModes {
    
    const val ACTION_USB_ON = "com.shlok.ezer.mcp.USB_ON"
    
    const val ACTION_USB_OFF = "com.shlok.ezer.mcp.USB_OFF"
    
    const val ACTION_TURN_OFF = "com.shlok.ezer.mcp.TURN_OFF"

    enum class Listen { Off, LoopbackOnly, PrivateNetworks }

    fun listen(network: Boolean, usb: Boolean): Listen = when {
        network -> Listen.PrivateNetworks
        usb -> Listen.LoopbackOnly
        else -> Listen.Off
    }

    
    fun apply(action: String?, network: McpSettings, usb: McpUsbSettings, relay: RelaySettings? = null,
        tailscale: com.shlok.ezer.settings.TailscaleSettings? = null) {
        when (action) {
            ACTION_USB_ON -> usb.enable()
            ACTION_USB_OFF -> usb.disable()
            ACTION_TURN_OFF -> {
                try { network.setEnabled(false) }
                finally { try { usb.disable() } finally { try { relay?.setEnabled(false) } finally { if (tailscale?.config?.value?.on == true) tailscale.setEnabled(false) } } }
            }
        }
    }
}
