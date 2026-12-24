package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.core.model.oauth.AccountSignInException
import com.shlok.ezer.core.model.oauth.AccountSignInFailure
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.shlok.ezer.core.model.chatgpt.SignInFailure
import com.shlok.ezer.core.model.GroupStrategy
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.ListFailure
import com.shlok.ezer.core.model.ModelListResult
import com.shlok.ezer.settings.ModelOption
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.settings.RoleChoices
import com.shlok.ezer.settings.VoiceChoice
import com.shlok.ezer.settings.providerLabel
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.voice.SpeechOptions
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.settings

object ModelsCopy {
    val TITLE: String get() = S.settings.model
    val LEAD: String get() = S.settings.modelsLead
    val ROLES: String get() = S.settings.modelsRoles
    val PROVIDERS: String get() = S.settings.modelsProviders
    val ADD_PROVIDER: String get() = S.settings.modelsAddProvider
    val KEY_NOTE: String get() = S.settings.modelsKeyNote
    val UNSET: String get() = S.design.settingsNotSet
    val MAIN_ADD_FIRST: String get() = S.settings.modelsMainAddFirst
    val MAIN_PICK: String get() = S.settings.modelsMainPick
    val SAME_AS_MAIN: String get() = S.settings.modelsSameAsMain
    val MAIN_NOT_PICKED: String get() = S.settings.modelsMainNotPicked
    val OFF: String get() = S.design.modelsOff
    val OFF_NOTE: String get() = S.settings.modelsOffNote
    val VISION_SAME_NOTE: String get() = S.settings.modelsVisionSameNote
    val LIGHT_SAME_NOTE: String get() = S.settings.modelsLightSameNote
    val PICK_FROM: String get() = S.settings.modelsPickFrom
    val FILTER_HINT: String get() = S.settings.modelsFilterHint
    val NO_MATCH: String get() = S.settings.modelsNoMatch
    val MODEL_NAME: String get() = S.settings.modelsModelName
    val USE: String get() = S.settings.modelsUse
    val ROLE_EMPTY: String get() = S.settings.modelsRoleEmpty
    val PICKER_NOTE: String get() = S.settings.modelsPickerNote
    val LISTING: String get() = S.settings.modelsListing
    val CONNECTION: String get() = S.settings.modelsConnection
    val STATUS: String get() = S.settings.modelsStatus
    val CONNECTED: String get() = S.device.phoneConnected
    val LIST_FAILED: String get() = S.settings.modelsListFailed
    val KIND: String get() = S.settings.modelKind
    val BASE_URL: String get() = S.settings.modelsUrl
    const val API_KEY = "API Key"
    val CHANGE: String get() = S.settings.modelsChange
    val CHANGE_KEY: String get() = S.settings.modelsChangeKey
    val SAVE: String get() = S.design.save
    val MODELS: String get() = S.settings.modelsModels
    val MODELS_NOTE: String get() = S.settings.modelsModelsNote
    val NO_LIST_NOTE: String get() = S.settings.modelsNoListNote
    val UNTESTED_NOTE: String get() = S.settings.modelsUntestedNote
    val UNVERIFIED: String get() = S.settings.modelsUnverified
    val RETEST: String get() = S.settings.modelsRetest
    val SEES_IMAGES: String get() = S.settings.modelsSeesImages

    val GROUPS: String get() = S.settings.modelsGroups
    val NEW_GROUP: String get() = S.settings.modelsGroupNew
    val GROUP_NAME: String get() = S.settings.modelsGroupName
    val GROUP_NAME_HINT: String get() = S.settings.modelsGroupNameHint
    val GROUP_STRATEGY: String get() = S.settings.modelsGroupStrategy
    val GROUP_STICKY: String get() = S.settings.modelsGroupSticky
    val GROUP_STICKY_NOTE: String get() = S.settings.modelsGroupStickyNote
    val GROUP_MEMBERS: String get() = S.settings.modelsGroupMembers
    val GROUP_NO_MEMBERS: String get() = S.settings.modelsGroupNoMembers
    val GROUP_ALL_MEMBERS_ADDED: String get() = S.settings.modelsGroupAllMembersAdded
    val GROUP_UP: String get() = S.settings.modelsGroupUp
    val GROUP_DOWN: String get() = S.settings.modelsGroupDown
    val GROUP_REMOVE: String get() = S.settings.modelsGroupRemove
    val GROUP_CONTEXT: String get() = S.settings.modelsGroupMemberContext
    val GROUP_ADD_MEMBER: String get() = S.settings.modelsGroupAddMember
    val GROUP_MAIN_NEEDS_TOOLS: String get() = S.settings.modelsGroupMainNeedsTools
    val GROUP_VISION_NEEDS_EYES: String get() = S.settings.modelsGroupVisionNeedsEyes
    val GROUP_PRIVACY: String get() = S.settings.modelsGroupPrivacy
    val GROUP_SAVE_FAILED: String get() = S.settings.modelsGroupSaveFailed
    val GROUP_DELETE: String get() = S.settings.modelsGroupDelete
    val GROUP_DELETE_BODY: String get() = S.settings.modelsGroupDeleteBody
    val CANCEL: String get() = S.design.cancel
    val ADD: String get() = S.settings.modelsGroupAdd
    val groupLead: String get() = S.settings.modelsGroupLead
    val groupEmpty: String get() = S.settings.modelsGroupEmpty
    val groupFooter: String get() = S.settings.modelsGroupFooter

    fun groupCount(n: Int): String = S.settings.modelsGroupMemberCount(count = n)
    fun groupDeleteTitle(name: String): String = S.settings.modelsGroupDeleteTitle(group = name)
    fun editGroup(name: String): String = S.settings.modelsGroupEdit(group = name)
    fun groupPriority(n: Int): String = S.settings.modelsGroupPriority(number = n)

    fun groupRoles(roles: RoleChoices, groupId: String): String {
        val used = ModelRole.entries.filter { roles.resolveGroup(it) == groupId }.map { roleLabel(it) }
        return if (used.isEmpty()) "" else S.settings.modelsGroupUsedBy(roles = used.joinToString(S.data.listSep))
    }

    fun strategyTitle(s: GroupStrategy): String = (when (s) {
        GroupStrategy.Failover -> S.settings.modelsGroupStrategyFailover
        GroupStrategy.Weighted -> S.settings.modelsGroupStrategyWeighted
        GroupStrategy.LeastLatency -> S.settings.modelsGroupStrategyLatency
        GroupStrategy.CostFirst -> S.settings.modelsGroupStrategyCost
    })

    fun strategyNote(s: GroupStrategy): String = (when (s) {
        GroupStrategy.Failover -> S.settings.modelsGroupStrategyFailoverNote
        GroupStrategy.Weighted -> S.settings.modelsGroupStrategyWeightedNote
        GroupStrategy.LeastLatency -> S.settings.modelsGroupStrategyLatencyNote
        GroupStrategy.CostFirst -> S.settings.modelsGroupStrategyCostNote
    })

    
    fun seesNote(o: ModelOption, usedForVision: Boolean): String = (when {
        o.visionByUser != null -> S.settings.modelsSeesNoteUser
        usedForVision -> S.settings.modelsSeesNoteVision
        o.visionKnown -> S.settings.modelsSeesNoteListed
        else -> S.settings.modelsSeesNoteUnconfirmed
    })

    fun unverifiedNote(models: List<String>) = S.settings.modelsUnverifiedNote(models = models.joinToString(S.data.listSep))
    val NOT_LISTED: String get() = S.settings.modelsNotListed
    val REFRESH: String get() = S.design.refresh
    val IN_USE: String get() = S.settings.modelsInUse
    val DELETE: String get() = S.settings.modelsDelete
    val DELETE_CONFIRM: String get() = S.platform.confirmDelete
    val CHATGPT_TITLE: String get() = S.settings.chatgptUsePlanTitle
    val CHATGPT_BODY: String get() = S.settings.chatgptUsePlanBody
    val CHATGPT_CONTINUE: String get() = S.settings.chatgptContinue
    val CHATGPT_WAITING: String get() = S.settings.chatgptWaiting
    val CHATGPT_WELCOME_TITLE: String get() = S.settings.chatgptWelcomeTitle
    val CHATGPT_GOT_IT: String get() = S.settings.chatgptGotIt
    val CHATGPT_ACCOUNT: String get() = S.settings.chatgptAccount
    val CHATGPT_SIGNED_IN: String get() = S.settings.chatgptSignedIn
    val CHATGPT_SIGNED_OUT: String get() = S.settings.chatgptSignedOut
    val CHATGPT_SIGN_OUT: String get() = S.settings.chatgptSignOut
    val CHATGPT_MANAGE_USAGE: String get() = S.settings.chatgptManageUsage
    val CHATGPT_PLAN_NOTE: String get() = S.settings.chatgptPlanNote
    val CHATGPT_REVOKE_UNCONFIRMED: String get() = S.settings.chatgptRevokeUnconfirmed

    
    fun chatGptFailure(reason: SignInFailure, code: String? = null): String = when (reason) {
        SignInFailure.Denied -> S.settings.chatgptFailDenied
        SignInFailure.StateMismatch, SignInFailure.ClientMismatch -> S.settings.chatgptFailMismatch
        SignInFailure.NoClientId -> S.settings.chatgptFailNoClient
        SignInFailure.TimedOut -> S.settings.chatgptFailTimedOut
        SignInFailure.Exchange -> S.settings.chatgptFailExchange(code = code?.takeIf { it.isNotBlank() } ?: "unknown")
        SignInFailure.CodeExpired -> S.settings.chatgptFailCodeExpired
        SignInFailure.Region -> S.settings.chatgptFailRegion
        SignInFailure.Blocked -> S.settings.chatgptFailBlocked
        SignInFailure.IdToken -> S.settings.chatgptFailIdToken
        SignInFailure.NoPlanScope -> S.settings.chatgptFailNoPlan
        SignInFailure.Network -> S.settings.chatgptFailNetwork
    }

    
    fun listFailure(r: ModelListResult.Failed): String {
        val reason = when (r.reason) {
            ListFailure.BadUrl -> S.settings.modelUrlScheme
            ListFailure.Auth -> S.settings.modelListFailAuth
            ListFailure.IllegalKey -> S.settings.modelKeyIllegalChars
            ListFailure.Quota -> S.settings.modelListFailQuota
            ListFailure.RateLimited -> S.settings.modelListFailRateLimited
            ListFailure.Network -> S.settings.modelListFailNetwork
            ListFailure.ProxyUnreachable -> S.settings.netProxyUnreachable
            ListFailure.ProxyAuth -> S.settings.netProxyAuthFailed
            ListFailure.NotSupported -> S.settings.modelListFailNotSupported
            ListFailure.Server -> S.settings.modelListFailServer
            ListFailure.BadResponse -> S.settings.modelListFailBadResponse
            else -> r.reason.text
        }
        return if (r.detail.isEmpty()) reason else "$reason(${r.detail})"
    }

    val SIGN_IN_RUNNING: String get() = S.settings.signinRunning
    val SIGN_IN_USE_KEY: String get() = S.settings.signinUseKey
    val SIGN_IN_BUSY: String get() = S.settings.signinBusy

    
    fun providerName(p: Provider): String = providerLabel(p)
    val XAI_CODE_TITLE: String get() = S.settings.signinXaiCodeTitle
    val XAI_CODE_BODY: String get() = S.settings.signinXaiCodeBody
    val XAI_CODE_COPY_REOPEN: String get() = S.settings.signinXaiCodeCopyReopen
    val XAI_CODE_WAITING: String get() = S.settings.signinXaiCodeWaiting
    val XAI_403_NOTE: String get() = S.settings.signinXai403Note
    val XAI_403_LINK: String get() = S.settings.signinXai403Link
    val SET_MAIN: String get() = S.settings.signinSetMain
    val SET_MAIN_NOTE: String get() = S.settings.signinSetMainNote
    val SIGN_OUT_NOTE: String get() = S.settings.signinSignOutNote
    
    const val ACCOUNT_MANAGE_URL = "https://accounts.x.ai"

    fun codeValid(minutes: Int) = S.settings.signinXaiCodeValid(minutes = minutes)

    
    fun signInRowLine(kind: SignInKind) = when (kind) {
        SignInKind.ChatGpt -> S.settings.signinRowChatgpt
        SignInKind.Xai -> S.settings.signinRowXai
        SignInKind.OpenRouter -> S.settings.signinRowOpenrouter
    }

    fun signInTitle(kind: SignInKind) = when (kind) {
        SignInKind.ChatGpt -> CHATGPT_TITLE
        SignInKind.Xai -> S.settings.signinXaiTitle
        SignInKind.OpenRouter -> S.settings.signinOpenrouterTitle
    }

    fun signInBody(kind: SignInKind) = when (kind) {
        SignInKind.ChatGpt -> CHATGPT_BODY
        SignInKind.Xai -> S.settings.signinXaiBody
        SignInKind.OpenRouter -> S.settings.signinOpenrouterBody
    }

    
    fun signInRisk(kind: SignInKind): String? = if (kind == SignInKind.Xai) S.settings.signinXaiRisk else null

    
    fun signInInfo(kind: SignInKind): String? = when (kind) {
        SignInKind.ChatGpt -> null
        SignInKind.Xai -> S.settings.signinStoredNote
        SignInKind.OpenRouter -> S.settings.signinOpenrouterNote
    }

    fun signInStart(kind: SignInKind) = when (kind) {
        SignInKind.ChatGpt -> CHATGPT_CONTINUE
        SignInKind.Xai -> S.settings.signinContinue
        SignInKind.OpenRouter -> S.settings.signinOpenrouterAuthorize
    }

    fun signInWaiting(kind: SignInKind) = when (kind) {
        SignInKind.ChatGpt -> CHATGPT_WAITING
        SignInKind.Xai -> S.settings.signinXaiStarting
        SignInKind.OpenRouter -> S.settings.signinOpenrouterWaiting
    }

    fun accountManage(kind: SignInKind) = when (kind) {
        SignInKind.OpenRouter -> S.settings.signinOpenrouterManage
        else -> S.settings.accountManageXai
    }

    
    fun accountNote(kind: SignInKind, signedIn: Boolean) = when (kind) {
        SignInKind.OpenRouter -> (if (signedIn) S.settings.signinOpenrouterSignedInNote else S.settings.signinOpenrouterSignedOutNote)
        else -> (if (signedIn) S.settings.accountSignedInNoteXai else S.settings.accountSignedOutNote)
    }

    fun accountFailure(e: AccountSignInException): String = when (e.reason) {
        AccountSignInFailure.Denied -> S.settings.accountFailDenied
        AccountSignInFailure.Expired -> S.settings.accountFailExpired
        AccountSignInFailure.TimedOut -> S.settings.accountFailTimedOut
        AccountSignInFailure.Rejected -> S.settings.accountFailRejected(code = e.code ?: "unknown")
        AccountSignInFailure.NoSubscription -> S.settings.accountFailNoSub
        AccountSignInFailure.Network -> S.settings.accountFailNetwork
        AccountSignInFailure.BadIssuer -> S.settings.accountFailIssuer
    }

    
    data class RoleLine(
        val title: String, val subtitle: String, val isModel: Boolean = false, val unset: Boolean = false,
        
        val subtitleOk: Boolean = false,
    )

    fun roleName(role: ModelRole) = when (role) {
        ModelRole.Main -> S.settings.roleMain
        ModelRole.Vision -> S.settings.roleVision
        ModelRole.Light -> S.settings.roleLight
    }

    
    fun roleWhat(role: ModelRole) = when (role) {
        ModelRole.Main -> S.settings.roleMainWhat
        ModelRole.Vision -> S.settings.roleVisionWhat
        ModelRole.Light -> S.settings.roleLightWhat
    }

    fun roleLabel(role: ModelRole) = roleName(role)

    
    fun roleHint(role: ModelRole) = when (role) {
        ModelRole.Main -> S.settings.roleMainHint
        ModelRole.Vision -> S.settings.roleVisionHint
        ModelRole.Light -> S.settings.roleLightHint
    }

    
    val SPEECH_ICON: ImageVector get() = EzerIcons.Mic

    fun speechLine(ui: ModelSetupUi): RoleLine {
        val s = SpeechOptions.summary(ui.speech, ui.systemSpeech, ui.providers)
        val unset = s.title == UNSET
        return RoleLine(s.title, s.sub.orEmpty(), isModel = !unset && (ui.speech is SpeechChoice.Provider || ui.speech is SpeechChoice.FunAsr || ui.speech is SpeechChoice.Bailian), unset = unset, subtitleOk = s.subOk)
    }

    
    val FALLBACK_ICON: ImageVector get() = EzerIcons.Refresh
    val FALLBACK_CLEAR: String get() = S.settings.mainFallbackClear

    fun fallbackLabel(role: ModelRole, slot: Int) = "${roleName(role)} ${S.settings.mainFallbackName(number = slot + 1)} · ${S.settings.mainFallbackWhat}"

    fun fallbackLabel(slot: Int) = fallbackLabel(ModelRole.Main, slot)

    fun fallbackLine(ui: ModelSetupUi, role: ModelRole, slot: Int): RoleLine {
        val cfg = ui.roles.fallbacks(role).getOrNull(slot)?.let { id -> ui.configs.firstOrNull { it.id == id } }
        return if (cfg != null) RoleLine(cfg.model, ui.providerOf(cfg)?.let(::providerName) ?: cfg.name, isModel = true)
        else RoleLine(UNSET, S.settings.mainFallbackPick, unset = true)
    }

    fun fallbackLine(ui: ModelSetupUi, slot: Int): RoleLine = fallbackLine(ui, ModelRole.Main, slot)

    
    val VOICE_ICON: ImageVector get() = EzerIcons.Sound

    fun voiceLine(providers: List<Provider>, choice: VoiceChoice?): RoleLine {
        if (choice != null) {
            val provider = providers.firstOrNull { it.id == choice.providerId }
            if (provider != null) return RoleLine(choice.model, providerName(provider), isModel = true)
        }
        return RoleLine(UNSET, S.settings.roleVoiceWhat, unset = true)
    }

    
    val IMAGE_ICON: ImageVector get() = EzerIcons.Photo

    
    fun mediaModelValue(model: String?): String = if (model.isNullOrBlank()) UNSET else model

    
    val VIDEO_ICON: ImageVector get() = EzerIcons.Camera

    fun roleIcon(role: ModelRole): ImageVector = when (role) {
        ModelRole.Main -> EzerIcons.Spark
        ModelRole.Vision -> EzerIcons.Eye
        ModelRole.Light -> EzerIcons.Leaf
    }

    
    fun roleLine(ui: ModelSetupUi, role: ModelRole): RoleLine {
        fun modelLine(cfg: ProviderConfig) = RoleLine(cfg.model, ui.providerOf(cfg)?.let(::providerName) ?: cfg.name, isModel = true)
        val main = ui.configFor(ModelRole.Main)
        return when (val choice = ui.roles[role]) {
            null -> RoleLine(UNSET, if (ui.providers.isEmpty()) MAIN_ADD_FIRST else MAIN_PICK, unset = true)
            RoleChoice.SameAsMain -> RoleLine(SAME_AS_MAIN, main?.model ?: MAIN_NOT_PICKED)
            RoleChoice.Off -> RoleLine(OFF, OFF_NOTE)
            is RoleChoice.Model -> ui.configs.firstOrNull { it.id == choice.configId }?.let(::modelLine)
                ?: RoleLine(UNSET, MAIN_PICK, unset = true)
            is RoleChoice.Group -> ui.groups.firstOrNull { it.id == choice.groupId }?.let { g ->
                RoleLine(g.name, ModelsCopy.groupCount(g.enabledMembers.size), isModel = false)
            } ?: RoleLine(UNSET, MAIN_PICK, unset = true)
        }
    }

    fun choiceTitle(choice: RoleChoice) = if (choice == RoleChoice.Off) OFF else SAME_AS_MAIN

    fun choiceNote(role: ModelRole, choice: RoleChoice) = when {
        choice == RoleChoice.Off -> OFF_NOTE
        role == ModelRole.Vision -> VISION_SAME_NOTE
        else -> LIGHT_SAME_NOTE
    }

    fun roleNames(roles: List<ModelRole>) = roles.joinToString(S.data.listSep) { roleName(it) }

    fun deleteTitle(name: String) = S.settings.modelsDeleteTitle(provider = name)

    
    fun deleteBody(roles: List<ModelRole>, voiceModels: List<VoiceModelRef> = emptyList()) =
        S.settings.modelsDeleteBody +
            if (roles.isEmpty()) S.settings.modelsDeleteUnused else S.settings.modelsDeleteUsed(roles = roleNames(roles)) +
            if (voiceModels.isEmpty()) "" else S.settings.modelsDeleteVoice(models = voiceModelNames(voiceModels))

    private fun voiceModelNames(refs: List<VoiceModelRef>) =
        refs.map { it.modelId }.distinct().joinToString(S.data.listSep)

    fun more(n: Int) = S.settings.modelsMore(count = n)

    fun viewAll(n: Int) = S.settings.modelsViewAll(count = n)

    fun allModelsTitle(name: String) = S.settings.modelsAllTitle(provider = name)

    fun allModelsNote(n: Int) = S.settings.modelsAllNote(count = n)

    fun useAsSubtitle(name: String) = S.settings.modelsUseAs(model = name)

    fun kindLabel(kind: ProviderConfig.Kind) = when (kind) {
        ProviderConfig.Kind.OpenAiCompat -> S.settings.modelsOpenaiCompat
        ProviderConfig.Kind.Anthropic -> "Anthropic"
        ProviderConfig.Kind.Gemini -> "Gemini"
        ProviderConfig.Kind.OpenAiResponses -> "OpenAI Responses"
        ProviderConfig.Kind.ChatGpt -> "ChatGPT"
        ProviderConfig.Kind.Xai -> "xAI Responses"
    }

    fun shortUrl(url: String) = url.removePrefix("https://").removePrefix("http://")

    
    fun modelCount(p: Provider): String? {
        val models = p.models
        return when {
            models == null -> null
            models.isEmpty() -> S.settings.modelsNoList
            else -> S.settings.modelsCount(count = models.count { it.usable })
        }
    }

    
    fun providerLine(p: Provider, state: ListState?, roles: List<ModelRole>): String =
        if (state is ListState.Failed) LIST_FAILED
        else listOfNotNull(CONNECTED, modelCount(p), roles.takeIf { it.isNotEmpty() }?.let { S.settings.modelsUsedBy(roles = roleNames(it)) }).joinToString(" · ")
}
