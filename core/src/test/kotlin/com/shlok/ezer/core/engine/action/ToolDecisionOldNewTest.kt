package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.Approval
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalPolicy
import com.shlok.ezer.core.engine.tool.ContractTool
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.tool.allCapabilitiesDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every real tool that works no button, with many calls, judged by the old table and by the new judge. */
class ToolDecisionOldNewTest {
    private val calls: Map<String, List<String>> = mapOf(
        "phone_system_command" to listOf("""{"command":"dumpsys battery"}""", """{"command":"pm uninstall com.x"}""", """{"command":"am start -a android.intent.action.CALL -d tel:1"}"""),
        "root_run_command" to listOf("""{"command":"ls /data"}""", """{"command":"rm /data/x"}"""),
        "schedule_task" to listOf("create", "list", "delete", "pause").map { """{"op":"$it"}""" },
        "sms_send" to listOf("""{"to":"10086","text":"hi"}"""),
        "phone_call_dial" to listOf("""{"number":"10086"}"""),
        "phone_action_run" to listOf("findAlarms", "createAlarm", "deleteAlarms", "sendMessage").map { """{"app":"a.b","action":"x#$it"}""" },
        "settings_set" to listOf("""{"key":"theme","value":"dark"}"""),
    )
    private val runs = listOf(RunProvenance(), RunProvenance(RunOrigin.Ui, Attendance.Unattended), RunProvenance(RunOrigin.Trigger, Attendance.Unattended),
        RunProvenance(RunOrigin.Channel, Attendance.Reachable), RunProvenance(RunOrigin.Mcp), RunProvenance(RunOrigin.Child, ownerParent = true), RunProvenance(groupChat = true))

    @Test fun `each tool is judged as before or stricter where that was wanted`() = runTest {
        val d = allCapabilitiesDispatcher()
        val stricter = sortedSetOf<String>()
        for (spec in d.definitions()) {
            val old = d.declared(spec.name)!!
            if (old.gateTarget != null) continue
            val new = ContractTool(old, d.ctx)
            val judge = StepJudge(Bench(new, shown = plainPage), ownPackage = null)
            for (text in calls[spec.name] ?: listOf("{}")) {
                val args = json(text)
                val judged = judge.judge(new, args, Aim(args, null))
                for (run in runs) for (mode in ApprovalMode.entries) {
                    // The words of a tool only counted in the modes that ask.
                    val words = if (run.ownerTask && ApprovalPolicy.modeOf(mode, run) <= ApprovalMode.Ask) old.askFirst(args) else null
                    val before = ApprovalPolicy.declared(old.approvalRisk(args), words)?.let { ApprovalPolicy.decide(it, run, mode) } ?: Approval.Allow
                    val now = ApprovalTable.decide(judged.stakes, run, mode)
                    if (before == now) continue
                    val where = "${spec.name} $text ${run.origin} ${run.attendance} group=${run.groupChat} $mode: $before, now $now"
                    assertTrue(where, before == Approval.Allow)
                    stricter += "${spec.name} ${if (ApprovalPolicy.modeOf(mode, run) == ApprovalMode.Preview) "preview" else "${run.origin}${if (run.groupChat) " group" else ""} $mode"} $now"
                }
            }
        }
        assertEquals(EXPECTED.trimIndent().trim(), stricter.joinToString("\n"))
    }

    /** A preview changes nothing on the phone and sends nothing. These did it all the same. */
    private companion object { const val EXPECTED = """
        channel_send_owner preview Preview
        miniapp_run preview Preview
        miniapp_save preview Preview
        miniapp_undo preview Preview
        phone_action_run preview Preview
        phone_add_calendar_event preview Preview
        phone_calendar_bulk_insert preview Preview
        phone_call_answer preview Preview
        phone_call_hangup preview Preview
        phone_call_takeover preview Preview
        phone_data_write preview Preview
        phone_set_alarm preview Preview
        phone_set_timer preview Preview
        phone_system_command preview Preview
        root_run_command preview Preview
        update_device_directory_description preview Preview
        video_save preview Preview
    """ }
}
