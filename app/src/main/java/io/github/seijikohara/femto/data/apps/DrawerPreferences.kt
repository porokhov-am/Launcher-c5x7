package io.github.seijikohara.femto.data.apps

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Process
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.seijikohara.femto.data.common.catchIoAsDefaults
import io.github.seijikohara.femto.data.common.editOrLog
import io.github.seijikohara.femto.data.common.joinStoredList
import io.github.seijikohara.femto.data.common.resetOnCorruption
import io.github.seijikohara.femto.data.common.splitStoredList
import io.github.seijikohara.femto.data.common.toEnumOr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** App-drawer tile layout. */
internal enum class DrawerLayout { GRID, LIST }

/**
 * App-drawer icon size preset, smallest first; MEDIUM matches the pre-preset dimensions. Persisted by name, so
 * entries can be added in any position without moving a saved choice.
 */
internal enum class DrawerIconSize { EXTRA_SMALL, SMALL, MEDIUM, LARGE, EXTRA_LARGE }

/** What the store reads for the tile layout and the icon size when nothing is persisted. */
internal val DEFAULT_DRAWER_LAYOUT = DrawerLayout.GRID
internal val DEFAULT_DRAWER_ICON_SIZE = DrawerIconSize.MEDIUM

/**
 * Persisted app-drawer preferences: the tile [layout], the [iconSize] preset, and
 * the [pinned] apps (each a flattened [android.content.ComponentName]) in the
 * order they were pinned. Pinned apps surface in the dock fixed at the bottom of
 * the apps panel.
 */
internal interface DrawerSettingsStore {
    val layout: Flow<DrawerLayout>
    val iconSize: Flow<DrawerIconSize>
    val pinned: Flow<List<String>>

    /**
     * Components (flattened [android.content.ComponentName]) hidden from the
     * all-apps list — a user-curated declutter, unordered. Distinct from a
     * pin: a hidden app is filtered out of the grid / list / Recent row, while
     * a pin surfaces it in the bottom dock. The two are independent sets.
     */
    val hidden: Flow<Set<String>>

    suspend fun setLayout(value: DrawerLayout)

    suspend fun setIconSize(value: DrawerIconSize)

    /** Append the component if absent, remove it if present. */
    suspend fun togglePinned(flattenedComponent: String)

    /**
     * Replace the pin order wholesale (drag-reorder commit). Entries not
     * currently pinned are persisted as-is — the caller derives [value] from
     * the rendered dock, which is itself resolved from the persisted order.
     */
    suspend fun setPinnedOrder(value: List<String>)

    /** Hide the component if visible, unhide it if hidden. */
    suspend fun toggleHidden(flattenedComponent: String)
}

// A flattened ComponentName ("package/class") can never contain a newline, so it
// is a safe join separator for the ordered pin list.
private const val PIN_SEPARATOR = "\n"

/**
 * Resolve the ordered pin list from the persisted [order] string, falling back to
 * the legacy unordered [legacy] set (sorted for determinism) written by versions
 * that pinned into a section instead of the dock.
 */
internal fun resolvePinnedOrder(
    order: String?,
    legacy: Set<String>?,
): List<String> =
    order?.splitStoredList(PIN_SEPARATOR)
        ?: legacy?.sorted()
        ?: emptyList()

// Internal (not private): DrawerPreferencesTest clears the raw store between
// tests, because the store has no reset of its own.

/**
 * Фаза B: пакеты наших приложений для однократного посева дока. Порядок в
 * списке — порядок в доке: Карты, Навигатор, Алиса, Яндекс Музыка, ВК Музыка,
 * КиноПоиск, Погода. Неустановленные пакеты посев пропускает — кладутся только
 * те ярлыки, чья launch-активность реально существует. Алиса ожидается как
 * standalone-пакет ru.yandex.aliceassistant; если на устройстве стоит только
 * «Яндекс — с Алисой», замените строку на "ru.yandex.searchplugin".
 */
internal val DEFAULT_PIN_PACKAGES =
    listOf(
        "ru.yandex.yandexmaps", // Яндекс Карты
        "ru.yandex.navigator", // Яндекс Навигатор
        "ru.yandex.aliceassistant", // Алиса (standalone)
        "ru.yandex.music", // Яндекс Музыка
        "com.vk.music", // ВК Музыка
        "ru.kinopoisk", // КиноПоиск
        "ru.yandex.weather", // Яндекс Погода
    )

// Internal (not private): DrawerPreferencesTest clears the raw store between
// tests, because the store has no reset of its own.
internal val Context.drawerDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "drawer_preferences",
    corruptionHandler = resetOnCorruption(TAG),
)

private const val TAG = "DrawerPreferences"

internal class DrawerPreferences(
    private val context: Context,
) : DrawerSettingsStore {
    private val prefs: Flow<Preferences> = context.drawerDataStore.data.catchIoAsDefaults(TAG)

    override val layout: Flow<DrawerLayout> =
        prefs.map { prefs -> prefs[LAYOUT_KEY].toEnumOr(DEFAULT_DRAWER_LAYOUT) }

    override val iconSize: Flow<DrawerIconSize> =
        prefs.map { prefs -> prefs[ICON_SIZE_KEY].toEnumOr(DEFAULT_DRAWER_ICON_SIZE) }

    override val pinned: Flow<List<String>> =
        prefs.map { prefs -> resolvePinnedOrder(prefs[PINNED_ORDER_KEY], prefs[LEGACY_PINNED_KEY]) }

    override val hidden: Flow<Set<String>> =
        prefs.map { prefs -> prefs[HIDDEN_KEY].orEmpty() }

    override suspend fun setLayout(value: DrawerLayout) {
        context.drawerDataStore.editOrLog(TAG) { it[LAYOUT_KEY] = value.name }
    }

    override suspend fun setIconSize(value: DrawerIconSize) {
        context.drawerDataStore.editOrLog(TAG) { it[ICON_SIZE_KEY] = value.name }
    }

    override suspend fun togglePinned(flattenedComponent: String) {
        context.drawerDataStore.editOrLog(TAG) { prefs ->
            val current = resolvePinnedOrder(prefs[PINNED_ORDER_KEY], prefs[LEGACY_PINNED_KEY])
            val updated =
                if (flattenedComponent in current) current - flattenedComponent else current + flattenedComponent
            prefs[PINNED_ORDER_KEY] = updated.joinStoredList(PIN_SEPARATOR)
            // The ordered key is authoritative from the first write on.
            prefs.remove(LEGACY_PINNED_KEY)
        }
    }

    override suspend fun setPinnedOrder(value: List<String>) {
        context.drawerDataStore.editOrLog(TAG) { prefs ->
            prefs[PINNED_ORDER_KEY] = value.joinStoredList(PIN_SEPARATOR)
            prefs.remove(LEGACY_PINNED_KEY)
        }
    }

    override suspend fun toggleHidden(flattenedComponent: String) {
        context.drawerDataStore.editOrLog(TAG) { prefs ->
            val current = prefs[HIDDEN_KEY].orEmpty()
            prefs[HIDDEN_KEY] =
                if (flattenedComponent in current) current - flattenedComponent else current + flattenedComponent
        }
    }

    /**
     * Фаза B: однократный посев дока нашими приложениями. Пишется ровно один
     * раз: флаг ставится в той же транзакции, что и список пинов. Дока,
     * собранная пользователем до обновления (непустой порядок пинов), не
     * перезаписывается — непустой порядок важнее флага. Если ни одно из
     * приложений ещё не установлено, флаг не ставится и посев повторится при
     * следующем открытии панели приложений. Вынесен из интерфейса
     * [DrawerSettingsStore] сознательно: контракт стора для тестов не менялся.
     */
    suspend fun seedDefaultPinsOnce() {
        withContext(Dispatchers.IO) {
            val launcherApps = context.getSystemService(LauncherApps::class.java) ?: return@withContext
            val components =
                DEFAULT_PIN_PACKAGES.mapNotNull { pkg ->
                    launcherApps.getLaunchActivityForPackage(pkg, Process.myUserHandle())
                }
            if (components.isEmpty()) return@withContext
            context.drawerDataStore.editOrLog(TAG) { prefs ->
                val existing = resolvePinnedOrder(prefs[PINNED_ORDER_KEY], prefs[LEGACY_PINNED_KEY])
                if (existing.isEmpty()) {
                    prefs[PINNED_ORDER_KEY] =
                        components.map { it.flattenToShortString() }.joinStoredList(PIN_SEPARATOR)
                }
                prefs[SEEDED_KEY] = true
            }
        }
    }

    private companion object {
        val LAYOUT_KEY = stringPreferencesKey("drawer_layout")
        val ICON_SIZE_KEY = stringPreferencesKey("drawer_icon_size")
        val PINNED_ORDER_KEY = stringPreferencesKey("drawer_pinned_order")
        val LEGACY_PINNED_KEY = stringSetPreferencesKey("drawer_pinned")
        val HIDDEN_KEY = stringSetPreferencesKey("drawer_hidden")
        val SEEDED_KEY = booleanPreferencesKey("drawer_pin_seeded")
    }
}
