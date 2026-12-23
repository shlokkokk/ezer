package com.shlok.ezer.settings

import android.content.SharedPreferences
import com.shlok.ezer.core.model.ModelEndpoint
import com.shlok.ezer.core.model.ModelGroup

/** Opens the few inner parts of the settings stores that tests in other modules check. */
object SettingsStoreForTest {
    fun prefs(flags: FeatureFlags): SharedPreferences = flags.prefs

    fun adapterFor(config: ProviderConfig, endpoint: ModelEndpoint?) = ProviderStore.adapterFor(config, endpoint)

    /** Puts back a saved set of model services, as a device test does when it is done. */
    fun restore(store: ProviderStore, providers: List<Provider>, configs: List<ProviderConfig>, roles: RoleChoices, groups: List<ModelGroup>) {
        store._providers.value = providers
        store._configs.value = configs
        store._roles.value = roles
        store._groups.value = groups
        store.writeConfig()
    }
}
