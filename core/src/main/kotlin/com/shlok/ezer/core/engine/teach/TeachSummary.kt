package com.shlok.ezer.core.engine.teach

import com.shlok.ezer.core.engine.skills.PersonalSkill
import kotlinx.coroutines.CancellationException

object TeachSummary {
    sealed interface Outcome {
        data class Drafted(
            val draftId: String,
            val skill: PersonalSkill,
            val byModel: Boolean,
        ) : Outcome

        data object Failed : Outcome
        data object Abandoned : Outcome
    }

    suspend fun run(
        current: () -> Boolean,
        build: suspend () -> TeachDraft.Result?,
        store: (String, TeachDraft.Result) -> Boolean,
        newId: () -> String,
    ): Outcome {
        if (!current()) return Outcome.Abandoned
        val built = try {
            build()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return if (current()) Outcome.Failed else Outcome.Abandoned
        } ?: return if (current()) Outcome.Failed else Outcome.Abandoned

        if (!current()) return Outcome.Abandoned

        val draftId = newId()
        val stored = try {
            store(draftId, built)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return if (current()) Outcome.Failed else Outcome.Abandoned
        }
        // Once stored it is there, whatever happened meanwhile: the caller must know its id.
        return when {
            stored -> Outcome.Drafted(draftId, built.skill, built.byModel)
            current() -> Outcome.Failed
            else -> Outcome.Abandoned
        }
    }
}
