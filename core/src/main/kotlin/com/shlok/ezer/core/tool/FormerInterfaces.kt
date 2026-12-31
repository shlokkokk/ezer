package com.shlok.ezer.core.engine.screen.session

import com.shlok.ezer.core.tool.ToolDispatcher

/** For the dispatcher from before, as long as it is still compared with the new one. */
internal val ToolDispatcher.interfaces: Interfaces get() = ctx.interfaces
