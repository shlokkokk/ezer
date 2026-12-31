# Privacy

Ezer has no server of its own, no account and no usage statistics. It runs on your phone and talks directly to the services you choose. This page lists what leaves the phone, to whom, and when.

## What leaves the phone

| When | What is sent | To whom |
|---|---|---|
| You write or a task runs | Your message, the part of the chat that belongs to it, files you attach, and for a task what Ezer reads: screen text, screenshots, web pages, command output. Memories that fit the task go along | The model provider you set as main model, and its backups when it fails |
| A picture has to be looked at | The screenshot or photo and the question about it | Your vision model |
| Small jobs (chat names, notes, checks) | A short piece of the chat or the notification it is about | Your light model. Without one, the main model |
| You ask for a picture, a video, speech or a transcript | The description, the picture or the recording | The provider set for that job |
| Web search | The search words | The search service you chose. With none, a normal search page in the built-in browser |
| You talk to Ezer with an online voice | Your voice, and the text to read out | The voice service you chose. With offline listening nothing is sent. The phone's own speech recognition follows the rules of its maker |
| An AI phone call | The sound of the call, both sides | The call model you chose. A recording is only kept when you turn that on |
| Learning from notifications (off until you turn it on) | The notifications of the apps you allow, without login codes | Your light or main model |
| Telegram, Discord or Slack are linked | The answers and files of tasks started there, and the questions Ezer asks | That service |
| Ezer is linked to a computer or to another AI | What that program asks for within what you allowed | Your computer, your own gateway, or the program you paired |
| An MCP server or a plugin is on | What the tool needs for its job | That server or plugin |
| Ezer uses an app or a website for you | The same as if you did it by hand | That app or website |
| Update checks, offline voice packs, the mini app directory, skills you import | A normal download request, nothing about you | GitHub, and Hugging Face for a voice pack GitHub does not have |

Each provider has its own rules for what it keeps. Read them before you use Ezer for something confidential. A model on your own computer or network keeps everything at home: see [Models and sign-in](models.md).

## What never leaves on its own

- API keys and tokens go only to the service they belong to. The model never gets to see them.
- Passwords you type with "take over" are not read.
- Your screen lock stays on the phone, encrypted. It is used only to unlock when you allowed that.
- Login codes found on the screen or in a message are hidden from logs and memories.
- Ezer sends no crash reports by itself. "Send feedback" shows you the text first.

## What is kept on the phone

| What | How |
|---|---|
| API keys, tokens, the screen lock, linked accounts | Encrypted with a key from Android's secure key store |
| Memories, your profile, learned topics, call notes | Encrypted the same way |
| Chats, task records, screenshots of tasks, files in the workspace | In the private folder of the app. Other apps cannot read it, and it is as safe as the phone's own encryption. Keys and codes are taken out of task records |

When Android's own backup or phone transfer is on, chats and memories go with it. Keys, tokens, linked accounts, recordings and logs do not.

## How to see and delete it

- **Memory:** Settings › Assistant › Memory lists every entry. You can change or delete each one.
- **Chats:** hold a chat in the side bar to delete it. Its files and task records go with it.
- **Keys:** delete a provider under Settings › Models › Providers.
- **Everything:** uninstall the app, or clear its data in Android. Backups you exported yourself stay where you saved them.

## Permissions

Ezer asks Android for a permission when something needs it, and works without the ones you refuse. Settings › Safety and privacy › Permissions says what each is for. Settings › Safety and privacy › App access decides which apps it may open or read.
