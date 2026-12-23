package com.shlok.ezer.cap.phone.shell

import android.content.Context
import androidx.annotation.Keep
import com.shlok.ezer.BuildConfig

/** Shizuku creates this class by name inside its privileged process, so the name and both constructors must stay. */
@Keep
class ShizukuShellUserService : ShizukuShell {
    @Keep constructor(context: Context) : super(context, BuildConfig.APPLICATION_ID)

    @Keep constructor() : super(BuildConfig.APPLICATION_ID)
}
