package com.shlok.ezer.memory

import com.shlok.ezer.core.engine.skills.SkillFetch
import com.shlok.ezer.core.engine.net.NetProxy
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object SkillSources {
    val fetch: SkillFetch by lazy {
        SkillFetch(NetProxy.shared.client(OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)))
    }
}
