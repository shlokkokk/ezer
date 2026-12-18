# Phone folders

Under Settings › Phone control › Folder access, tap "Add folder" and use the system picker to grant a folder on internal storage, an SD card or a cloud drive. Ezer can browse and search its subfolders and import regular files into the current workspace. Tap a folder to see its location, edit or clear its description, re-select it or remove the grant. Copies already imported into a workspace stay usable after the grant is removed.

Each folder's "Allow writing" follows the system grant by default. When it is off, the folder and its subfolders can only be browsed, searched, read and imported through that grant; Ezer cannot create, edit or export text files there. Re-selecting the same grant keeps the read-only setting. When the system allows writing, you can turn it back on at any time.

"Read files in Downloads" is off by default. When on, the built-in helper reads only regular files saved directly in Download. To reach subfolders such as Download/Telegram, grant them separately with the system picker. While the helper is disconnected Download is unavailable, and it comes back after reconnecting. System-granted folders always use their own persistent grants. On upgrade, hand-typed paths and descriptions from older versions are ignored; folders added that way must be added again with the system picker, and "Read files in Downloads" stays off.

The main task on the phone, the owner's private chats and scheduled tasks can use phone files. Group chats, MCP and sub-tasks cannot. On devices without the Linux sandbox, tasks can still browse and import through the Download entry when it is on.

## File tools

- `list_device_files` lists the available roots when the path is omitted or `/folders` is passed. Folders with the same name are distinguished by location or provider, and later calls use the returned `/folders/…` identifiers. Pass a folder identifier to list its direct children, and use `nextCursor` to page.
- `update_device_directory_description` changes the description shared with the settings page. An empty string clears it. Descriptions only help locate files.
- `search_device_files` searches one folder with `path`, several with `paths`, and local folders when omitted. Providers such as cloud drives must be named explicitly. All folders share one time, entry and result budget, and the result lists searched, skipped and failed folders and why output was truncated.
- `copy_device_file` copies a regular file unchanged into `/workspace/inbox/` in the current workspace and returns the actual file name and byte count. File size is capped by the attachment setting, and duplicate names get a number. Virtual documents must first be exported to a regular file by their provider.
- `read_file` accepts `/folders/…` identifiers from granted folders, reads text in byte pages and returns the SHA-256 of the whole file.
- `write_file` can create, replace or append text. Creating takes no version; an existing file requires the `expectedSha256` returned by the last read, and nothing is written if the versions differ.
- `share_file` saves a text file produced in the workspace to the location given by `folderPath`; an existing target also requires `expectedSha256`. Without `folderPath` the file is handed to the user as usual.

Scripts work on the `/workspace/…` copies returned by an import. To read and write text in place in a granted folder, pass the `/folders/…` identifiers returned by the listing to the file tools. Each in-place read or write is limited to 1 MiB of text.

## Implementation and limits

Grants come from Android persistent URI permissions and are verified on every use. UI actions, writes and revocations run serially under one process-wide lock. A revocation waits for writes already in progress and rejects anything after it. Lookups inside a folder check at most 2000 entries, duplicate file names are refused for writing, and targets are never chosen by guessing a path.

Before an update the current version is checked, and after writing the file is read back to verify. Android document providers have no general atomic replace: a failed write tries to restore the old content or delete the partial file it created; if restoring fails, the error says plainly that the file may have changed instead of reporting success. The hash check catches edits made after the read, but cannot stop another app from editing the same file between the last check and the write.

Imports stream the copy and reuse the workspace attachment space checks and failure cleanup. Access time for remote document providers depends on how fast they respond.
