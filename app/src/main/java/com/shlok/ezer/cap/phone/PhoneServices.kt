package com.shlok.ezer.cap.phone

import android.content.Context
import com.shlok.ezer.cap.phone.setup.BuiltinShellManager
import com.shlok.ezer.cap.phone.setup.BuiltinShellRecovery
import com.shlok.ezer.cap.phone.setup.PairingCoordinator
import com.shlok.ezer.cap.phone.setup.PhoneSetupPrompt
import com.shlok.ezer.cap.phone.shell.BuiltinShellConnection
import com.shlok.ezer.cap.phone.shell.HelperHub
import com.shlok.ezer.cap.phone.shell.SharedShell
import com.shlok.ezer.cap.phone.setup.RecoveryAccess
import com.shlok.ezer.cap.phone.setup.recoveryAccessFactory
import com.shlok.ezer.core.device.shell.BuiltinShellControl

class PhoneServices(context: Context) {
    private val app = context.applicationContext

    
    val hub = HelperHub(app)

    
    val shellManager = BuiltinShellManager(app, hub) { recoverySettings.consent.value }

    
    val shellControl: BuiltinShellControl get() = shellManager.engine

    
    val recoverySettings: RecoveryAccess by lazy {
        val factory = recoveryAccessFactory
            ?: error("recoveryAccessFactory was not initialized in EzerApp.onCreate()")
        factory(app)
    }

    
    val recovery: BuiltinShellRecovery by lazy { BuiltinShellRecovery(app, shellManager.commandRunner, recoverySettings, shellControl) }

    
    val sharedShell = SharedShell { BuiltinShellConnection(hub) { shellManager.need() } }

    
    val pairing: PairingCoordinator by lazy { PairingCoordinator(app, shellControl) }

    
    val setupPrompt = PhoneSetupPrompt(app)

    
    interface Owner {
        val phone: PhoneServices
    }

    companion object {
        fun of(context: Context): PhoneServices = (context.applicationContext as? Owner)?.phone
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement PhoneServices.Owner to give the phone's shared services")
    }
}
