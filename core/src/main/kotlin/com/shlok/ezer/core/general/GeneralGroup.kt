package com.shlok.ezer.core.general

import com.shlok.ezer.core.tool.AgentTool

internal object GeneralGroup {
    val tools: List<AgentTool> = listOf(
        Wait, ViewPastScreens, ViewUserScreen, AskUser, RequestConfirmation, AskForList, HandToUser, HandleObstacle, EndNotDone,
        KnowledgeSearch, KnowledgeRead, SkillSearch, SkillRead, SkillSave, SkillImportTool, MemorySearch, MemorySave, MemoryEdit, ProfileEdit, HistoryRead, NoticesRead, WebSearchTool, WebFetchTool, ScheduleTask, SpawnAgent,
        TaskMemorySearch, TaskMemoryTimeline, TaskMemoryStepRead,
        com.shlok.ezer.core.engine.self.SettingsList, com.shlok.ezer.core.engine.self.SettingsSet,
    ) + com.shlok.ezer.core.engine.self.SelfGroup.tools
}
