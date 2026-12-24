package com.shlok.ezer.settings

import android.content.Context
import com.shlok.ezer.core.safety.gate.EarnedTrust
import java.io.File

/** Not part of a backup: another phone starts with asking. */
fun trust(context: Context): EarnedTrust = EarnedTrust(File(context.applicationContext.noBackupFilesDir, "approval/trust.json"))
