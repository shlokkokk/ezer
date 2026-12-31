package com.shlok.ezer

import android.app.Application
import android.content.Context
import com.shlok.ezer.cap.web.SiteRegistry
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.ProjectEnvStore
import com.shlok.ezer.chat.ProjectStore
import com.shlok.ezer.chat.SharedDraftStore
import com.shlok.ezer.chat.WorkspaceResolver
import com.shlok.ezer.core.engine.model.UsageLedger
import com.shlok.ezer.core.engine.run.Outbox
import com.shlok.ezer.core.run.RunStore
import com.shlok.ezer.knowledge.FileRouteStore
import com.shlok.ezer.memory.MemoryRuntime
import com.shlok.ezer.platform.AppInfo
import com.shlok.ezer.record.DetailedTraces
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.settings.AppAccessStore
import com.shlok.ezer.settings.DeviceAccessSettings
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.KeystoreKeyCipher
import com.shlok.ezer.settings.PersonaStore
import com.shlok.ezer.settings.RecommendedTaskStore
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.task.FileChildRunStore
import com.shlok.ezer.task.FileFollowUpQueueStore
import com.shlok.ezer.task.FileOutboxStore
import com.shlok.ezer.task.FileRunStateStore
import com.shlok.ezer.core.engine.remote.Handovers
import com.shlok.ezer.task.FollowUpQueue
import com.shlok.ezer.task.RunRecovery
import com.shlok.ezer.voice.SpeechSettings
import dagger.Module
import dagger.Provides
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/**
 * Everything that owns a file on disk. Each must exist once: two objects on one file have two locks and
 * overwrite each other, so every one here is a `@Singleton` and is made on first use.
 */
@Module
@InstallIn(SingletonComponent::class)
internal object StoreModule {
    @Provides @Singleton fun appInfo(): AppInfo = appInfoOfThisBuild()

    // Chats and projects
    @Provides @Singleton fun conversations(app: Application) = ConversationStore(app)
    @Provides @Singleton fun projects(app: Application) = ProjectStore(app)
    @Provides @Singleton fun projectEnv(app: Application) =
        ProjectEnvStore(app.file(ProjectEnvStore.DIRECTORY), KeystoreKeyCipher(ProjectEnvStore.KEY_ALIAS))
    @Provides @Singleton fun workspaces(conversations: ConversationStore, projects: ProjectStore) = WorkspaceResolver(conversations, projects)
    @Provides @Singleton fun sharedDrafts(app: Application) = SharedDraftStore(app.file("shared-drafts"))

    // Runs
    @Provides @Singleton fun runRecords(app: Application) = RunRecordStore(app)
    @Provides @Singleton fun detailedTraces(app: Application, info: AppInfo) = DetailedTraces(app, info)
    @Provides @Singleton fun runStore(app: Application): RunStore = FileRunStateStore(app.file("runs-v3.json"))
    @Provides @Singleton fun childRuns(app: Application) = FileChildRunStore(app.file("children-v3.json"))
    @Provides @Singleton fun outbox(app: Application, runs: dagger.Lazy<RunStore>) =
        Outbox(FileOutboxStore(app.file("outbox-v3.json"), kept = { RunRecovery.receiptsToKeep(runs.get().all()) }))
    @Provides @Singleton fun followUps(app: Application, handovers: Handovers) = FollowUpQueue(FileFollowUpQueueStore(app.file("followups-v1.json")), handovers::held)
    @Provides @Singleton fun handovers(app: Application) = Handovers(app.file("external-desk/handover.json"))
    @Provides @Singleton fun recommendedTasks(app: Application) = RecommendedTaskStore(app.file(RecommendedTaskStore.FILE))
    @Provides @Singleton fun routes(app: Application) = FileRouteStore.create(app)
    @Provides @Singleton fun webSites(app: Application) = SiteRegistry(app.file("web"))

    // Settings
    @Provides @Singleton fun usage(app: Application) = UsageLedger(app.file("usage-v1.json"))
    @Provides @Singleton fun personas(app: Application) = PersonaStore(app.file("settings"))
    @Provides @Singleton fun appAccess(app: Application) = AppAccessStore(app.file("app-access.json"))
    @Provides @Singleton fun deviceAccess(app: Application) = DeviceAccessSettings(app.file("settings"), KeystoreKeyCipher("ezer-device-access"))
    @Provides @Singleton fun voiceSettings(app: Application) = VoiceSettings(app.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE))
    @Provides @Singleton fun speech(app: Application) = SpeechSettings.create(app)
    @Provides @Singleton fun memory(app: Application) = MemoryRuntime(app)

    private fun Application.file(name: String) = File(filesDir, name)
}

/** How [AppOwners] reads the stores. Asking for one makes it, so each is read when it is needed and not before. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppStores {
    fun appInfo(): AppInfo
    fun conversations(): ConversationStore
    fun projects(): ProjectStore
    fun projectEnv(): ProjectEnvStore
    fun workspaces(): WorkspaceResolver
    fun sharedDrafts(): SharedDraftStore
    fun runRecords(): RunRecordStore
    fun detailedTraces(): DetailedTraces
    fun runStore(): RunStore
    fun childRuns(): FileChildRunStore
    fun outbox(): Outbox
    fun followUps(): FollowUpQueue
    fun handovers(): Handovers
    fun recommendedTasks(): RecommendedTaskStore
    fun routes(): FileRouteStore
    fun webSites(): SiteRegistry
    fun usage(): UsageLedger
    fun personas(): PersonaStore
    fun appAccess(): AppAccessStore
    fun deviceAccess(): DeviceAccessSettings
    fun voiceSettings(): VoiceSettings
    fun speech(): SpeechSettings
    fun memory(): MemoryRuntime
}
