package com.shlok.ezer.chat.ui
import com.shlok.ezer.chat.ChatTarget
import com.shlok.ezer.chat.CurrentChat
import com.shlok.ezer.chat.DeleteBatch
import com.shlok.ezer.chat.DeleteImpact
import com.shlok.ezer.chat.Project
import com.shlok.ezer.chat.ProjectDeleteImpact
import com.shlok.ezer.chat.hasSaved
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class ChatConversationOps(private val vm: ChatViewModel, private val session: ChatSession) {
    private val _ui = session._ui
    private val _jump = session._jump
    private var jumpSerial by session::jumpSerial
    private val drafts = session.drafts
    private var draftStateChanged by session::draftStateChanged
    private val deviceImports = session.deviceImports
    private val _deleted = session._deleted
    private val deleting = session.deleting
    private var liveIndex by session::liveIndex
    private var lingerJob by session::lingerJob
    private var screenSeen by session::screenSeen
    private var pipClosed by session::pipClosed
    private val _deleteBatch = session._deleteBatch
    private val scope = vm.scope
    private val actions = vm.actions
    private val store = vm.store
    private val activeConversations = vm.activeConversations
    private val clock = vm.clock
    private val deletionImpact = vm.deletionImpact
    private val removeConversation = vm.removeConversation
    private val sharedDrafts = vm.sharedDrafts
    private val projectStore = vm.projectStore
    private val projectDeletionImpact = vm.projectDeletionImpact
    private val removeProject = vm.removeProject
    private val workspaceResolver = vm.workspaceResolver

    
    fun switchTo(requested: String) {
        val conversationId = store.shownConversation(requested)
        if (conversationId == _ui.value.conversationId) return
        if (_ui.value.conversationId == null) vm.clearUnnumberedMainChoice()
        vm.drafting.cancelPendingSharedDraft()
        session.keepDraft()
        lingerJob?.cancel()
        if (conversationId != _ui.value.conversationId) vm.live.parkLive()
        val past = session.saved(conversationId)
        liveIndex = -1
        _ui.update { session.restoreDraft(it.rebuildForConversation(conversationId = conversationId, exchanges = past, projectId = session.projectFor(conversationId))) }
        vm.refreshMainModel()
        session.markCurrent(CurrentChat.Open(conversationId))
        if (conversationId !in activeConversations.value) { vm.live.unpark(conversationId); actions.drainFollowUps(conversationId); return }
        vm.live.follow(conversationId, vm.live.unpark(conversationId))
    }

    
    fun openConversationAt(requested: String, target: ChatTarget) {
        val id = store.shownConversation(requested)
        if (_ui.value.conversationId != id) openConversation(id)
        if (_ui.value.conversationId == id) _jump.value = ChatJump(id, target, ++jumpSerial)
    }

    
    fun consumeJump(jump: ChatJump) {
        _jump.update { if (it == jump) null else it }
    }

    
    fun createProject(name: String): Result<Project>? = projectStore?.create(name)

    
    fun renameProject(projectId: String, name: String): Result<Project>? = projectStore?.rename(projectId, name)

    fun projectDeleteImpact(projectId: String): ProjectDeleteImpact = projectDeletionImpact(projectId)

    
    fun deleteProject(projectId: String) {
        val members = store.projectConversationIds(projectId, activeConversations.value)
        val draftMembers = drafts.value.filterValues { it.projectId == projectId }.keys
        val openMember = _ui.value.conversationId?.takeIf {
            _ui.value.projectId == projectId || store.projectId(it) == projectId
        }
        val targets = (members + draftMembers + listOfNotNull(openMember)).distinct().filter { deleting.add(it) }
        targets.forEach { id ->
            drafts.update { it - id }
            sharedDrafts?.clear(id)
            workspaceResolver?.setDraftProject(id, null)
            _deleted.update { it + id }
            if (id == _ui.value.conversationId) startOver(id) else vm.live.unpark(id)
        }
        if (_ui.value.conversationId == null && _ui.value.projectId == projectId) {
            _ui.update { it.copy(projectId = null) }
        }
        session.releaseUnusedLibraryCopies()
        scope.launch {
            try {
                removeProject(projectId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _deleted.update { it - targets.toSet() }
            } finally {
                deleting.removeAll(targets.toSet())
            }
        }
    }

    
    /** Opens the chat a notification or another app asked for. False when there is no such chat: the open one stays. */
    fun openRequested(requested: String): Boolean {
        val id = store.shownConversation(requested)
        val there = id == _ui.value.conversationId || id in activeConversations.value || id in drafts.value ||
            (id !in _deleted.value && store.hasSaved(id))
        if (there) openConversation(id)
        return there
    }

    fun openConversation(requested: String) {
        val id = store.shownConversation(requested)
        if (_ui.value.conversationId == id) return
        if (_ui.value.conversationId == null) vm.clearUnnumberedMainChoice()
        switchTo(id)
    }

    fun newConversation(projectId: String? = null) {
        if (_ui.value.conversationId == null) vm.clearUnnumberedMainChoice()
        val validProject = projectId?.takeIf { projectStore == null || projectStore.get(it) != null }
        vm.drafting.cancelPendingSharedDraft()
        session.keepDraft()
        lingerJob?.cancel()
        vm.live.parkLive()
        liveIndex = -1
        val fresh = store.newConversation()
        workspaceResolver?.setDraftProject(fresh, validProject)
        _ui.update { it.rebuildForConversation(conversationId = fresh, projectId = validProject) }
        vm.refreshMainModel()
        session.markCurrent(CurrentChat.Fresh)
    }

    
    fun currentRunning(): Boolean = _ui.value.conversationId?.let { it in activeConversations.value } == true

    
    fun deleteImpact(id: String): DeleteImpact = deletionImpact(id)

    
    fun deleteConversation(id: String) {
        deleteConversations(listOf(id), report = false)
    }

    fun clearDeleteBatch() {
        _deleteBatch.value = null
    }

    
    fun deleteConversations(ids: Collection<String>) {
        deleteConversations(ids, report = true)
    }

    private fun deleteConversations(ids: Collection<String>, report: Boolean) {
        val targets = ids.filter { deleting.add(it) }
        if (targets.isEmpty()) return
        targets.forEach { id ->
            drafts.update { it - id }
            sharedDrafts?.clear(id)
            _deleted.update { it + id }
            if (id == _ui.value.conversationId) startOver(id) else vm.live.unpark(id)
        }
        session.releaseUnusedLibraryCopies()
        if (report) _deleteBatch.value = DeleteBatch(targets.size, 0, 0)
        scope.launch {
            var done = 0
            var failed = 0
            targets.forEach { id ->
                try {
                    deviceImports[id]?.join()
                    removeConversation(id)
                } catch (e: CancellationException) {
                    val unfinished = targets.drop(done).toSet()
                    deleting.removeAll(unfinished)
                    _deleted.update { it - unfinished }
                    throw e
                } catch (_: Exception) {
                    failed++
                    _deleted.update { it - id }
                }
                deleting -= id
                done++
                if (report) _deleteBatch.value = DeleteBatch(targets.size, done, failed)
            }
        }
    }

    
    fun renameConversation(id: String, title: String) {
        if (id in _deleted.value) return
        runCatching { store.rename(id, title) }
    }

    
    fun setPinned(id: String, pinned: Boolean) {
        if (id in _deleted.value) return
        runCatching { store.setPinned(id, pinned, clock()) }
    }

    
    fun archiveConversation(id: String): Boolean {
        if (id in _deleted.value || id in deleting) return false
        if (id in activeConversations.value) return false
        val current = _ui.value.conversationId == id
        if (current && session.busy()) return false
        val ok = runCatching { store.setArchived(id, true, clock()) }.getOrDefault(false)
        if (ok && current) newConversation()
        return ok
    }

    
    fun unarchiveConversation(id: String) {
        if (id in _deleted.value) return
        runCatching { store.setArchived(id, false) }
    }

    
    fun unarchiveConversations(ids: Collection<String>) {
        ids.filter { it !in _deleted.value }.forEach { runCatching { store.setArchived(it, false) } }
    }

    
    fun archiveConversations(ids: Collection<String>): Int {
        val current = _ui.value.conversationId
        val savedIds = store.list(includeArchived = true).mapTo(mutableSetOf()) { it.id }
        return ids.count { id ->
            id in savedIds && id != current && id !in _deleted.value && id !in deleting && id !in activeConversations.value &&
                runCatching { store.setArchived(id, true, clock()) }.getOrDefault(false)
        }
    }

    
    private fun startOver(id: String) {
        draftStateChanged = true
        vm.drafting.cancelPendingSharedDraft()
        vm.drafting.discardSharedDraft()
        lingerJob?.cancel()
        vm.live.unpark(id)
        liveIndex = -1
        screenSeen = false
        pipClosed = false
        val fresh = store.newConversation()
        _ui.update { it.rebuildForConversation(conversationId = fresh) }
        vm.refreshMainModel()
        session.markCurrent(CurrentChat.Fresh)
    }
}
