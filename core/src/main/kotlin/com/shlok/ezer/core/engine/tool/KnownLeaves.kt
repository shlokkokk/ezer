package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.engine.tool.Leaves.Nothing
import com.shlok.ezer.core.engine.tool.Leaves.Outside
import com.shlok.ezer.core.engine.tool.Leaves.Phone
import com.shlok.ezer.core.engine.tool.Leaves.Screen
import com.shlok.ezer.core.engine.tool.Leaves.Task

/**
 * What the built-in tools leave behind, for those that do not say it themselves yet. A tool that is not here is [Leaves.Undeclared] and
 * is held back in a preview, so a forgotten one is noticed by nothing worse than a note.
 */
object KnownLeaves {
    fun of(name: String): Leaves = table[name] ?: Leaves.Undeclared

    val names: Set<String> get() = table.keys

    private val table: Map<String, Leaves> = buildMap {
        fun all(leaves: Leaves, names: String) = names.split(' ', '\n').filter { it.isNotBlank() }.forEach { check(put(it, leaves) == null) { it } }
        all(Nothing, """
            wait view_past_screens view_user_screen knowledge_search knowledge_read skill_search skill_read memory_search history_read notices_read
            web_search web_fetch task_memory_search task_memory_timeline task_memory_step settings_list ezer_status ezer_sites ezer_user_page
            phone_observe phone_list_elements phone_screenshot phone_describe phone_find_visually phone_query phone_extract phone_wait phone_event phone_list_apps
            web_observe web_list_elements web_screenshot web_describe web_find_visually web_read_page web_evaluate_js web_run_site_command web_downloads
            web_capture web_wait_for read_file list_files search_files view_image job_status job_output speak audio_transcribe video_frames video_info
            miniapp_open miniapp_query phone_call_state phone_data_read phone_actions_find list_device_files search_device_files
        """)
        all(Task, """
            ask_user request_confirmation ask_for_list hand_to_user handle_obstacle end_not_done spawn_agent
            ezer_open_screen ezer_open_file ezer_open_in_browser ezer_search_in_browser
            run_command run_bundled_script write_file edit_file share_file job_stop audio_generate image_generate image_edit video_generate
            copy_media_to_workspace copy_device_file
        """)
        // The button or key is judged each time. Containers of steps only pass theirs on.
        all(Screen, """
            phone_tap phone_scroll phone_swipe phone_type_text phone_clear_text phone_back phone_press_key phone_diagnose phone_set_wheel
            phone_find phone_collect phone_dialog phone_run do_each do_steps
            phone_launch_app phone_take_user_app phone_present_to_user phone_app_after_task phone_share_text phone_share_audio phone_share_image
            phone_share_video phone_open_link phone_show_alarms
            web_tap web_scroll web_swipe web_type_text web_clear_text web_back web_press_key web_diagnose web_navigate web_tabs web_site_mode
            web_script web_interact web_keep_open
        """)
        // A free gesture is here because nobody can say which button it hits.
        all(Phone, """
            skill_save skill_import memory_save memory_edit profile_edit schedule_task settings_set ezer_notify ezer_copy
            ezer_login_site ezer_confirm_login ezer_favorites phone_gesture phone_system_command phone_set_alarm phone_set_timer
            phone_add_calendar_event phone_calendar_bulk_insert audio_save image_save video_save miniapp_run miniapp_undo miniapp_save root_run_command
            phone_data_write update_device_directory_description
        """)
        all(Outside, "web_upload phone_call_dial phone_call_answer phone_call_hangup phone_call_takeover sms_send phone_action_run channel_send_owner")
    }
}
