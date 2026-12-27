package com.shlok.ezer.proactive

import com.shlok.ezer.core.engine.proactive.ContactDrop
import com.shlok.ezer.core.engine.proactive.ContactPoolData
import com.shlok.ezer.core.engine.proactive.DigestData
import com.shlok.ezer.core.engine.proactive.LearnDrop
import com.shlok.ezer.core.engine.proactive.LearnTuning
import com.shlok.ezer.core.engine.proactive.NoticeEntry
import com.shlok.ezer.core.engine.proactive.NoticeJournal
import com.shlok.ezer.core.engine.proactive.NoticeJournalData
import com.shlok.ezer.core.engine.proactive.ObservedContact
import com.shlok.ezer.core.engine.proactive.TopicPoolData

enum class LearnStatus {
    Off,
    
    Paused,
    NoModel,
    NeedsConsent,
    Locked,
    
    Busy,
    BudgetUsedUp,
    
    StoreUnavailable,
    
    Waiting,
    Sending,
    Idle,
}

data class LearnFeed(
    val captured: Int = 0,
    val distilled: Int = 0,
    val batches: Int = 0,
    val failed: Int = 0,
    val accepted: Int = 0,
    val dropped: Map<LearnDrop, Int> = emptyMap(),
    val contactsAccepted: Int = 0,
    val contactDropped: Map<ContactDrop, Int> = emptyMap(),
) {
    val droppedTotal: Int get() = dropped.values.sum()
    val contactDroppedTotal: Int get() = contactDropped.values.sum()
}

data class ContactsView(val contacts: List<ObservedContact> = emptyList(), val blocked: Int = 0)

data class LearnState(
    val status: LearnStatus = LearnStatus.Off,
    val buffered: Int = 0,
    val pending: Int = 0,
    val lastDistilledAtMs: Long? = null,
    val feed: Map<String, LearnFeed> = emptyMap(),
    
    val journal: Int = 0,
    
    val journalApps: Set<String> = emptySet(),
)

sealed interface RawNotices {
    
    data class Found(val entries: List<NoticeEntry>) : RawNotices
    
    data object Off : RawNotices
    
    data object Unavailable : RawNotices
}

interface TopicPoolStore {
    fun load(): TopicPoolData
    fun save(data: TopicPoolData)
    
    fun dropBroken()
    
    fun wipe()
}

interface ContactPoolStore {
    fun load(): ContactPoolData
    fun save(data: ContactPoolData)
    
    fun dropBroken()
    
    fun wipe()
}

interface NoticeJournalStore {
    fun load(): NoticeJournalData?
    fun save(data: NoticeJournalData)
    
    fun wipe()
}

interface DigestStore {
    fun load(): DigestData
    fun save(data: DigestData)
    
    fun wipe()
}

interface LearnPurges {
    
    var topicPurges: Set<String>
    
    var contactPurges: Set<String>

    
    fun addToTopicsAndContacts(mark: String) {
        contactPurges = contactPurges - mark + mark
        topicPurges = topicPurges - mark + mark
    }
    
    var digestPurges: Set<String>
    
    var journalPurges: Set<String>
}
