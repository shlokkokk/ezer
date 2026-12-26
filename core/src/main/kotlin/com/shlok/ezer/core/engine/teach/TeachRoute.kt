package com.shlok.ezer.core.engine.teach

data class RouteApp(
    val packageName: String,
    val label: String,
    val browser: Boolean,
)

data class RouteStep(
    val app: String,
    val text: String,
    val kind: TeachKind,
)

data class TeachRoute(
    val steps: List<RouteStep>,
    val apps: List<RouteApp>,
    val folded: List<String>,
) {
    companion object {
        fun fold(
            steps: List<TeachStep>,
            launcherPackages: Set<String>,
            browserPackages: Set<String>,
            label: (String) -> String,
        ): TeachRoute {
            val outSteps = mutableListOf<RouteStep>()
            val appMap = LinkedHashMap<String, RouteApp>()
            val folded = mutableListOf<String>()
            var previousApp: String? = null
            var viaLauncher = false

            for (step in steps) {
                val pkg = step.packageName
                if (pkg != null && launcherPackages.isNotEmpty() && pkg in launcherPackages) {
                    viaLauncher = true
                    folded += foldedText(step)
                    continue
                }

                if (step.kind == TeachKind.Window) continue

                val appLabel = pkg?.let(label) ?: ""
                if (pkg != null && (pkg != previousApp || viaLauncher)) {
                    val alreadySeen = pkg in appMap
                    appMap.putIfAbsent(pkg, RouteApp(pkg, appLabel, pkg in browserPackages))
                    val transition = when {
                        previousApp == null && viaLauncher -> "Launch $appLabel"
                        viaLauncher && (pkg == previousApp || alreadySeen) -> "Return to $appLabel"
                        else -> "Switch to $appLabel"
                    }
                    outSteps += RouteStep(app = appLabel, text = transition, kind = TeachKind.Window)
                    previousApp = pkg
                    viaLauncher = false
                }

                outSteps += RouteStep(app = appLabel, text = stepText(step), kind = step.kind)
            }

            return TeachRoute(
                steps = outSteps,
                apps = appMap.values.toList(),
                folded = folded,
            )
        }

        private fun foldedText(step: TeachStep): String = when (step.kind) {
            TeachKind.Window -> step.window?.let { "Switched to \"$it\"" } ?: "Switched screens"
            TeachKind.Click -> step.nodeName?.let { "Tapped \"$it\"" } ?: "Tapped"
            TeachKind.LongClick -> step.nodeName?.let { "Long-pressed \"$it\"" } ?: "Long-pressed"
            TeachKind.Type -> step.nodeName?.let { "Typed text into \"$it\"" } ?: "Typed text"
            TeachKind.Scroll -> "Scrolled"
        }

        private fun stepText(step: TeachStep): String {
            val base = foldedText(step)
            val correction = step.correction?.takeIf { it.isNotBlank() }
            val explanation = step.explanation?.takeIf { it.isNotBlank() }
            return buildString {
                append(base)
                if (correction != null) append(" (corrected: $correction)")
                if (explanation != null) append(" (note: $explanation)")
            }
        }
    }
}
