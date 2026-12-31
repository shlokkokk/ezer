package com.shlok.ezer.core.safety.gate

@Suppress("EnumEntryName")
enum class IrrevAction { send, pay, delete, order, submit, other }

enum class GateTarget { Tap, FileControl, Enter, Key, Swipe, Gesture, Interact }
