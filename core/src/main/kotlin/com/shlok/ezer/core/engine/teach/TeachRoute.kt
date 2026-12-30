package com.shlok.ezer.core.engine.teach

data class RouteApp(
    val packageName: String,
    val label: String,
    val browser: Boolean,
)

/** A step of the demonstration, or with no [kind] a change of app between two of them. */
data class RouteStep(
    val app: String?,
    val text: String,
    val kind: TeachKind?,
)

/** A demonstration without what only a person has to do: the home screen, its icons, the way between apps. */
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
            val apps = LinkedHashMap<String, RouteApp>()
            fun app(pkg: String) = apps.getOrPut(pkg) { RouteApp(pkg, label(pkg).trim().ifEmpty { pkg }, pkg in browserPackages) }

            // Without knowing the home screen, nothing can be told apart from it, so all is kept.
            if (launcherPackages.isEmpty()) {
                val all = steps.map { step -> RouteStep(step.packageName?.also { app(it) }, teachLine(step), step.kind) }
                return TeachRoute(all, apps.values.toList(), emptyList())
            }
            val route = ArrayList<RouteStep>()
            val folded = ArrayList<String>()
            var here: String? = null
            var fromHome = false
            for (step in steps) {
                val pkg = step.packageName
                when {
                    pkg != null && pkg in launcherPackages -> {
                        folded += inShort(step)
                        fromHome = true
                    }
                    step.kind == TeachKind.Window -> Unit
                    pkg == null -> route += RouteStep(null, teachLine(step), step.kind)
                    else -> {
                        val known = pkg in apps
                        val name = app(pkg).label
                        val change = when {
                            here == null -> "Launch $name".takeIf { fromHome }
                            pkg == here -> "Return to $name".takeIf { fromHome }
                            else -> if (known) "Return to $name" else "Switch to $name"
                        }
                        if (change != null) route += RouteStep(pkg, change, null)
                        route += RouteStep(pkg, teachLine(step), step.kind)
                        here = pkg
                        fromHome = false
                    }
                }
            }
            return TeachRoute(route, apps.values.toList(), folded)
        }

        private fun inShort(step: TeachStep): String {
            val target = step.nodeName ?: step.viewId
            fun named(verb: String, joint: String, name: String?) = if (name == null) verb else "$verb$joint \"$name\""
            return when (step.kind) {
                TeachKind.Window -> if (step.window == null) "Switched screens" else "Switched to \"${step.window}\""
                TeachKind.Click -> named("Tapped", "", target)
                TeachKind.LongClick -> named("Long-pressed", "", target)
                TeachKind.Type -> named("Typed text", " into", target)
                TeachKind.Scroll -> "Scrolled"
            }
        }
    }
}
