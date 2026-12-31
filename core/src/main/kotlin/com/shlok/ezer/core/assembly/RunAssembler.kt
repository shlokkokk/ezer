package com.shlok.ezer.core.assembly

import com.shlok.ezer.core.engine.assembly.GeneralTools
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.engine.agent.context.CoreSections
import com.shlok.ezer.core.engine.screen.session.Interfaces
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.tool.NoSurfaces
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.Verb

internal interface CapabilityProvider {
    val id: String
    fun open(spec: RunSpec): Capability?
}

internal class RunAssembler(private val providers: List<CapabilityProvider>) {
    fun assemble(spec: RunSpec, config: ToolConfig, stableRefs: Boolean,
        formerPrefix: Map<String, String>, renamed: Map<String, String>,
        retired: Map<String, String>, moved: Map<String, List<String>>): ToolDispatcher {
        check(providers.map { it.id }.distinct().size == providers.size) { "duplicate capability provider ids" }
        val readOnly = spec.readOnly
        val capabilities = providers.filter { !spec.guest && (spec.capabilities == null || it.id in spec.capabilities) }
            .mapNotNull { it.open(spec) }
        lateinit var made: ToolDispatcher
        val general = GeneralTools(spec, config, capabilities) { made.ctx }.all()
        val capabilityTools = capabilities.flatMap { it.tools() }.filter { !readOnly || it.risk == Risk.Read ||
            it.capability == "web" && it.verb == Verb.Navigate }
        return ToolDispatcher(capabilities, general + capabilityTools,
            listOf(CoreSections) + capabilities, config, { ctx -> capabilities.mapNotNull { it.surface }.takeIf { it.isNotEmpty() }?.let {
                val sight = config.vision?.let { v -> com.shlok.ezer.core.engine.screen.sight.VisionService(v.chain, v.ops) }
                Interfaces.attach(ctx, it, stableRefs, sight)
            } ?: NoSurfaces },
            formerPrefix, renamed, retired, moved,
            dynamicCapabilities = capabilities.filter { it.dynamicAvailability }.map { it.id }.toSet()).also { made = it }
    }
}
