package com.shlok.ezer.contracts

object SettingsFocusKey {

    const val OPERATING_PACE = "operating_pace"
    const val ACCESSIBILITY = "accessibility"
    const val SHIZUKU = "shizuku"
    const val WIRELESS = "wireless_debugging"
    const val APPROVAL = "approval"
    const val SPLASH_SKIP = "splash_skip"
    const val PHONE_CONTROL_PAUSED = "phone_control_paused"
    const val LOCK_SCREEN_TASKS = "lock_screen_tasks"
    const val LOCK_SCREEN_CREDENTIAL = "lock_screen_credential"
    const val SCREEN_OFF_BATTERY = "screen_off_battery"
    const val SCREEN_OFF_ALARM = "screen_off_alarm"
    const val PERM_NOTIFICATIONS = "perm_notifications"
    const val PERM_NOTIFICATION_ACCESS = "perm_notification_access"
    const val PERM_PHONE = "perm_phone"
    const val PERM_CONTACTS = "perm_contacts"

    const val APPEARANCE = "appearance"
    const val ACCENT_COLOR = "accent_color"
    const val BACKGROUND_SKIN = "background_skin"
    const val CUSTOM_LOGO = "custom_logo"
    const val TOUCH_FEEDBACK = "touch_feedback"
    const val HOME_TITLES = "home_titles"
    const val APP_LANGUAGE = "app_language"

    const val CAPSULE_IDLE_OPACITY = "capsule_idle_opacity"
    const val CAPSULE_CARD_SIZE = "capsule_card_size"
    const val CAPSULE_HIDE_AT_EDGE = "capsule_hide_at_edge"
    const val CAPSULE_HIDE_FULLSCREEN = "capsule_hide_fullscreen"
    const val CAPSULE_QUICK_SETTINGS = "capsule_quick_settings"
    const val CAPSULE_HOLD_TO_TALK = "capsule_hold_to_talk"

    const val SANDBOX_NETWORK = "sandbox_network"
    const val SANDBOX_USAGE = "sandbox_usage"
    const val SANDBOX_RESET = "sandbox_reset"

    val ALL: Set<String> = setOf(
        LOCK_SCREEN_TASKS,
        LOCK_SCREEN_CREDENTIAL,
        SCREEN_OFF_BATTERY,
        SCREEN_OFF_ALARM,
        PERM_NOTIFICATIONS,
        PERM_NOTIFICATION_ACCESS,
        PERM_PHONE,
        PERM_CONTACTS,
        OPERATING_PACE,
        ACCESSIBILITY,
        SHIZUKU,
        WIRELESS,
        APPROVAL,
        SPLASH_SKIP,
        PHONE_CONTROL_PAUSED,
        APPEARANCE,
        ACCENT_COLOR,
        BACKGROUND_SKIN,
        CUSTOM_LOGO,
        TOUCH_FEEDBACK,
        HOME_TITLES,
        APP_LANGUAGE,
        CAPSULE_IDLE_OPACITY,
        CAPSULE_CARD_SIZE,
        CAPSULE_HIDE_AT_EDGE,
        CAPSULE_HIDE_FULLSCREEN,
        CAPSULE_QUICK_SETTINGS,
        CAPSULE_HOLD_TO_TALK,
        SANDBOX_NETWORK,
        SANDBOX_USAGE,
        SANDBOX_RESET,
    )
}
