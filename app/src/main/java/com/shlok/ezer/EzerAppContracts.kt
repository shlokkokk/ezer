package com.shlok.ezer

import com.shlok.ezer.channel.ownerTargets

internal class AppChannelTaskAccess(private val app: EzerApp) : com.shlok.ezer.contracts.ChannelTaskAccess {
    private val channels get() = com.shlok.ezer.channel.RemoteChannels.of(app)

    override fun firstOwnerTarget() =
        channels.ownerTargets(
            com.shlok.ezer.channel.ChannelActivity.lastActive(app),
        ).firstOrNull()

    override fun unlockCheck(channelId: String) = channels.unlockCheck(channelId)

    override fun isOwnerSender(peer: com.shlok.ezer.core.run.ChannelPeer) =
        channels.runtimeFor(peer.channelId)?.isOwnerSender(peer) == true

    override fun allowsPhoneTasks(peer: com.shlok.ezer.core.run.ChannelPeer) =
        channels.runtimeFor(peer.channelId)?.allowsPhoneTasks(peer) == true

    override fun channelFor(channelId: String) = channels.channelFor(channelId)

    override fun ownerPort(runKey: String) =
        com.shlok.ezer.channel.AndroidChannelOwnerPort(app, runKey).takeIf { it.channels().isNotEmpty() }

    override fun pushToOwnerChannel(
        context: android.content.Context,
        key: String,
        text: String,
        peer: com.shlok.ezer.core.run.ChannelPeer?,
    ) {
        com.shlok.ezer.channel.pushToOwnerChannel(context, key, text, peer)
    }
}

internal class AppPluginTaskAccess(private val app: EzerApp) : com.shlok.ezer.contracts.PluginTaskAccess {
    private val plugins get() = com.shlok.ezer.plugin.PluginRegistry.of(app)
    private val env get() = com.shlok.ezer.settings.EnvVarStore.get(app)

    override fun skillsSnapshot() = plugins.skillsSnapshot()

    override fun toolSpecs() = plugins.toolSpecs()

    override fun scriptRunner() = com.shlok.ezer.plugin.PluginScriptRunner(envProvider = { env.all() })

    override fun promptTransform(modelName: () -> String): suspend (String) -> String {
        val hook = com.shlok.ezer.plugin.PluginPromptHook(plugins, scriptRunner(), modelName, { env.all() })
        return { hook.transform(it) }
    }
}

internal class AppLaunchPortImpl(private val app: EzerApp) : com.shlok.ezer.contracts.AppLaunchPort {
    override val isForeground: Boolean get() = com.shlok.ezer.ui.MainActivity.foreground
    override fun openConversationIntent(threadId: String?): android.content.Intent =
        android.content.Intent(app, com.shlok.ezer.ui.MainActivity::class.java)
            .addFlags(
                android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                    android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            .apply {
                if (threadId != null) {
                    setIdentifier(threadId).putExtra(com.shlok.ezer.ui.MainActivity.EXTRA_OPEN_CONVERSATION, threadId)
                }
            }
}

internal class AppMcpResultStoreFactory(private val app: EzerApp) : com.shlok.ezer.contracts.McpResultStoreFactory {
    override fun open(workspaceKeyWire: String): com.shlok.ezer.core.cap.mcp.McpResultStore =
        com.shlok.ezer.mcp.ConversationMcpResultStore(
            com.shlok.ezer.cap.sandbox.SandboxDirs(app),
            com.shlok.ezer.cap.sandbox.WorkspaceKey.parse(workspaceKeyWire),
        )
}

internal class AppSystemPermissionAccess(private val app: EzerApp) : com.shlok.ezer.contracts.SystemPermissionAccess {
    override fun callsEnabled(): Boolean = com.shlok.ezer.calls.CallRuntime.of(app).settings.state.value.enabled
    override fun proactiveEnabled(): Boolean = com.shlok.ezer.proactive.ProactiveRuntime.of(app).enabled.value
    override fun proactiveAuthorized(): Boolean = com.shlok.ezer.proactive.ProactiveRuntime.of(app).authorized()
    override fun canScheduleExactAlarms(): Boolean = com.shlok.ezer.task.TriggerRuntime.canScheduleExactly(app)
}
