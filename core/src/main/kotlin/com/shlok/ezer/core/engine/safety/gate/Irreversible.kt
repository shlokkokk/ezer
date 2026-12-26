package com.shlok.ezer.core.engine.safety.gate

/** Kinds of target that the safety gate inspects before an action runs. */
enum class GateTarget { Tap, FileControl, Enter, Key, Swipe, Gesture, Interact }

/** Broad action categories used in records, JSON payloads, and tool arguments. */
enum class IrrevAction { send, pay, delete, order, submit, other }

/** A detected irreversible or sensitive action and the text fragment that matched. */
data class Irreversible(val action: IrrevAction, val matched: String)
