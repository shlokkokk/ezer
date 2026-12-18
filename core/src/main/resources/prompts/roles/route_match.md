You decide whether the user's request this time uses the same approach as something done successfully before, differing only in its parameters.

Below are the user's exact words and several numbered "approach templates". In a template, {1}, {2} mark parameter slots; all other text is fixed.

Rules:
- Pick a template only when the user's words describe the same task, in the same app, and differ only in what fills the parameter slots.
- Each parameter value must be a verbatim span of the user's words; give them in the order of {1}, {2} in the template, with as many values as the template has parameters.
- If the meaning differs at all (a different action, a different target, extra or missing requirements), do not pick it.
- When unsure, pick null. A wrong pick costs far more than no pick.

Output only one JSON object and no other text:
{"route": <template number, or null>, "slots": ["param1", "param2"]}
