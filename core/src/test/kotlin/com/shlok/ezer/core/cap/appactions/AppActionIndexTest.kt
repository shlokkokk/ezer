package com.shlok.ezer.core.cap.appactions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shape is the one `cmd app_function list-app-functions` prints on Android 17. The apps in it are made up. */
internal val SAMPLE = """
{
  "com.example.notes": [
    {
      "AppFunctionStaticMetadata-com.example.notes": {
        "functionId": ["com.example.notes.Notes#Notes_createNote"], "schemaCategory": ["notes"], "schemaName": ["createNote"], "schemaVersion": [1],
        "enabledByDefault": [true], "scope": ["global"], "description": ["Writes a new note."],
        "parameters": [
          {"name": ["note"], "isRequired": [true], "dataTypeMetadata": [{"dataTypeReference": ["com.example.Note"], "type": [11], "isNullable": [false]}]},
          {"name": ["folder"], "isRequired": [false], "dataTypeMetadata": [{"type": [8], "isNullable": [true], "enumValues": ["home", "work"]}]}
        ]
      },
      "AppFunctionRuntimeMetadata-com.example.notes": {"AppFunctionRuntimeMetadata-com.example.notes": {"functionId": ["x"]}}
    },
    {"AppFunctionStaticMetadata-com.example.notes": {"functionId": ["com.example.notes.Notes#Notes_findNotes"], "enabledByDefault": [true]}},
    {"AppFunctionStaticMetadata-com.example.notes": {"functionId": ["com.example.notes.Notes#Notes_deleteNotes"], "enabledByDefault": [true]}},
    {"AppFunctionStaticMetadata-com.example.notes": {"functionId": ["off"], "enabledByDefault": [false]}},
    {"AppFunctionStaticMetadata-com.example.notes": {"functionId": ["old"], "enabledByDefault": [true], "deprecation": [{"message": ["gone"]}]}},
    {
      "AppFunctionStaticMetadata-com.example.notes": {"functionId": ["getSwitchedOn"], "enabledByDefault": [false]},
      "AppFunctionRuntimeMetadata-com.example.notes": {"AppFunctionRuntimeMetadata-com.example.notes": {"enabled": [1]}}
    },
    {
      "AppFunctionStaticMetadata-com.example.notes": {"functionId": ["getSwitchedOff"], "enabledByDefault": [true]},
      "AppFunctionRuntimeMetadata-com.example.notes": {"AppFunctionRuntimeMetadata-com.example.notes": {"enabled": [2]}}
    },
    {"AppFunctionStaticMetadata-com.example.notes": "broken"},
    {"AppFunctionComponentMetadataDocument-com.example.notes": {"dataTypes": [
      {"name": ["com.example.Note"], "dataTypeMetadata": [{"type": [3], "isNullable": [true], "required": ["title", "times"], "properties": [
        {"name": ["title"], "dataTypeMetadata": [{"type": [8], "isNullable": [false]}]},
        {"name": ["times"], "dataTypeMetadata": [{"type": [10], "isNullable": [false], "itemType": [{"type": [6], "isNullable": [false]}]}]},
        {"name": ["parent"], "dataTypeMetadata": [{"dataTypeReference": ["com.example.Note"], "type": [11], "isNullable": [true]}]}
      ]}]}
    ]}}
  ],
  "com.example.chat": [
    {"AppFunctionStaticMetadata-com.example.chat": {"functionId": ["Chat#sendMessage"], "enabledByDefault": [true]}},
    {"AppFunctionStaticMetadata-com.example.chat": {"functionId": ["Chat#getThing"], "schemaName": ["sendMessage"], "enabledByDefault": [true]}}
  ],
  "not a package; rm": [
    {"AppFunctionStaticMetadata-not a package; rm": {"functionId": ["getX"], "enabledByDefault": [true]}}
  ]
}
"""

class AppActionIndexTest {
    private val index = AppActionIndex.parse("warning: something\n$SAMPLE\n")!!

    @Test fun onlyWhatIsSwitchedOnAndNotOnItsWayOut() {
        assertEquals(listOf("com.example.chat", "com.example.notes"), index.apps)
        assertEquals(listOf("createNote", "findNotes", "deleteNotes", "getSwitchedOn"), index.of("com.example.notes").map { it.name })
    }

    @Test fun parametersAreReadWithTheirTypes() {
        val (note, folder) = index.of("com.example.notes").first().parameters!!
        assertTrue(note.type, note.type.startsWith("{title: text, times: [whole number], parent?: {title: text"))
        assertTrue("A type that holds itself ends somewhere", note.type.length < 1_500)
        assertEquals(true to "home|work", !folder.required to folder.type)
        assertNull("Not described is not the same as none", index.of("com.example.notes")[1].parameters)
    }

    @Test fun anythingElseIsNoList() {
        for (s in listOf("", "cmd: Can't find service: app_function", "{ broken", "Unknown command}{")) assertNull(s, AppActionIndex.parse(s))
        assertTrue(AppActionIndex.parse("{}")!!.isEmpty())
    }

    @Test fun theStricterNameCounts() {
        assertEquals(AppActionKind.Person, index.find("com.example.chat", "Chat#getThing")!!.kind)
    }

    @Test fun whatAnActionDoes() {
        val expected = mapOf(
            AppActionKind.Reads to listOf("a.b#X_findAlarms", "getPersons", "listMacros", "a#PhoneFunctions_findCallRecords", "isSystemUpToDate", "getPLinkUrl", "getPaymentMethods"),
            AppActionKind.Shows to listOf("a#showCallRecord", "openHelpService", "launchFitDataScreen", "navigateTo"),
            AppActionKind.Changes to listOf("a#createAlarm", "updateTask", "setDeviceStateItem", "startStopwatch", "createAndShowMessageDraft", "adjustNumericDeviceStateItemByPercentage", "createMessageDraft"),
            AppActionKind.Final to listOf("a#deleteAlarms", "runMacro", "draftMessage", "castMyScreen", "getAndDeleteNotes", "findOrCreateNote", "checkIn", "do", "", "42", "listenToMe", "erkunden"),
            AppActionKind.Person to listOf("a.SendMessageAppFunction#sendMessage", "replyMessage", "forwardMessage", "a#PhoneFunctions_makeCall", "CallAppFunctions_acceptCall",
                "rejectCall", "shareViaQuickShare", "createAndSendMessage", "saveOrShareNote", "payBill", "placeOrder", "callBack",
                "createPost", "addPayment", "createOrder", "updateStatus", "createMessage", "startCall", "setUpTransfer"),
        )
        for ((kind, ids) in expected) for (id in ids) assertEquals(id, kind, AppActionKind.of(id))
    }

    @Test fun whatTheAnswerSaysAboutWhatHappened() {
        fun of(exit: Int?, s: String) = AppActionAnswer.of(exit, s)
        assertEquals(AppActionAnswer.Done("{}"), of(0, "{}\n"))
        val quoted = """{"text":"Error executing app function was the title (code 1001)"}"""
        assertEquals("Only the phone's own line counts", AppActionAnswer.Done(quoted), of(0, quoted))
        val missing = "Error executing app function: android.app.appfunctions.AppFunctionException: Parameter [findAlarmsParams] cannot be null (code 1001). See logcat for more details."
        for (exit in listOf(0, 1)) assertEquals(AppActionAnswer.NotDone(missing, 1001), of(exit, missing))
        assertTrue((of(1, "Error executing app function: x (code 1003)") as AppActionAnswer.NotDone).gone)
        for (s in listOf("Error executing app function: x (code 2000)", "Error executing app function: x (code 3000)", "Error executing app function: timeout", "", "Killed (code 1001)")) {
            assertTrue(s, of(1, s) is AppActionAnswer.Unsure)
        }
        assertTrue("The connection broke", of(null, "") is AppActionAnswer.Unsure)
        assertTrue(of(20, "cmd: Can't find service: app_function") is AppActionAnswer.NotDone)
    }
}
