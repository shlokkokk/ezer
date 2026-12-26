package com.shlok.ezer.core.engine.memory

import kotlinx.serialization.Serializable

@Serializable
data class TaskMemoryStep(
    val atMs: Long,
    val label: String,
    val detail: String,
)

@Serializable
data class TaskMemory(
    val id: String,
    val goal: String,
    val conclusion: String,
    val apps: List<String>,
    val sites: List<String>,
    val createdAt: Long,
    val steps: List<TaskMemoryStep>,
)
