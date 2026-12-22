package ru.psa.launcher.home.ui.settings

import ru.psa.launcher.home.data.calendar.CalendarCatalogState
import ru.psa.launcher.home.data.display.SettingsSectionId
import ru.psa.launcher.home.data.location.VehicleMotion
import ru.psa.launcher.home.data.video.VideoSettings
import ru.psa.launcher.home.data.video.adoptSource
import ru.psa.launcher.home.testfixtures.FakeCalendarPreferencesStore
import ru.psa.launcher.home.testfixtures.FakeDisplaySettingsStore
import ru.psa.launcher.home.testfixtures.FakeDockSettingsStore
import ru.psa.launcher.home.testfixtures.FakeFontSelectionStore
import ru.psa.launcher.home.testfixtures.FakeLocationSettingsStore
import ru.psa.launcher.home.testfixtures.FakeTrackLogPort
import ru.psa.launcher.home.testfixtures.FakeUpdateSettingsStore
import ru.psa.launcher.home.testfixtures.FakeUpdaterPort
import ru.psa.launcher.home.testfixtures.FakeVideoSettingsStore
import ru.psa.launcher.home.testfixtures.FakeVideoSourceGrants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals

// The Panels category's video rows (issue #390). Pure JVM: the video store and
// the read grants are in-memory fakes.
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelVideoTest {
    private val dispatcher = StandardTestDispatcher()
    private val grants = FakeVideoSourceGrants(names = mapOf(FILE to FILE_NAME, OTHER_FILE to OTHER_NAME))
    private val videoStore = FakeVideoSettingsStore()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `SetVideoWindow writes the switch to the video store`() =
        runTest(dispatcher) {
            viewModel().onAction(SettingsAction.SetVideoWindow(true))
            advanceUntilIdle()

            assertEquals(true, videoStore.current.windowEnabled)
        }

    @Test
    fun `SetVideoHidePicture writes the gate to the video store`() =
        runTest(dispatcher) {
            viewModel().onAction(SettingsAction.SetVideoHidePicture(false))
            advanceUntilIdle()

            assertEquals(false, videoStore.current.hidePictureWhileDriving)
        }

    @Test
    fun `SetVideoFile keeps the picked file with its read grant`() =
        runTest(dispatcher) {
            viewModel().onAction(SettingsAction.SetVideoFile(FILE))
            advanceUntilIdle()

            assertEquals(FILE, videoStore.current.sourceUri)
            assertEquals(setOf(FILE), grants.held)
        }

    @Test
    fun `a file whose grant the provider refuses says so`() =
        runTest(dispatcher) {
            val refusing = FakeVideoSourceGrants(grantable = emptySet())
            val vm = viewModel(grants = refusing)
            subscribe(vm)

            vm.onAction(SettingsAction.SetVideoFile(FILE))
            advanceUntilIdle()

            assertEquals(true, vm.uiState.value.video.pickFailed)
            assertEquals(null, videoStore.current.sourceUri)
        }

    @Test
    fun `a file picked on the dashboard after a refused pick here clears the refusal`() =
        runTest(dispatcher) {
            val refusing = FakeVideoSourceGrants(grantable = emptySet())
            val vm = viewModel(grants = refusing)
            subscribe(vm)
            vm.onAction(SettingsAction.SetVideoFile(FILE))
            advanceUntilIdle()
            assertEquals(true, vm.uiState.value.video.pickFailed)

            // The dashboard adopts a file through the same store.
            videoStore.adoptSource(OTHER_FILE, FakeVideoSourceGrants())
            advanceUntilIdle()

            assertEquals(false, vm.uiState.value.video.pickFailed)
        }

    @Test
    fun `the state mirrors the video switches`() =
        runTest(dispatcher) {
            videoStore.setWindowEnabled(true)
            videoStore.setHidePictureWhileDriving(false)
            val vm = viewModel()
            subscribe(vm)

            assertEquals(true, vm.uiState.value.video.windowEnabled)
            assertEquals(false, vm.uiState.value.video.hidePictureWhileDriving)
        }

    @Test
    fun `no picked file reads as none`() =
        runTest(dispatcher) {
            val vm = viewModel()
            subscribe(vm)

            assertEquals(VideoFileSummary.None, vm.uiState.value.video.file)
        }

    @Test
    fun `a held file reads as its name`() =
        runTest(dispatcher) {
            val vm = viewModel()
            subscribe(vm)

            vm.onAction(SettingsAction.SetVideoFile(OTHER_FILE))
            advanceUntilIdle()

            assertEquals(VideoFileSummary.Named(OTHER_NAME), vm.uiState.value.video.file)
        }

    @Test
    fun `a file whose grant is gone reads as unavailable`() =
        runTest(dispatcher) {
            videoStore.setSourceUri(FILE)
            val vm = viewModel()
            subscribe(vm)

            assertEquals(VideoFileSummary.Unavailable, vm.uiState.value.video.file)
        }

    @Test
    fun `ResetSection(PANELS) restores the video switches and keeps the file`() =
        runTest(dispatcher) {
            videoStore.setWindowEnabled(true)
            videoStore.setHidePictureWhileDriving(false)
            videoStore.setSourceUri(FILE)

            viewModel().onAction(SettingsAction.ResetSection(SettingsSectionId.PANELS))
            advanceUntilIdle()

            assertEquals(VideoSettings.Default.copy(sourceUri = FILE), videoStore.current)
        }

    @Test
    fun `ResetToDefaults restores the video switches`() =
        runTest(dispatcher) {
            videoStore.setWindowEnabled(true)
            videoStore.setHidePictureWhileDriving(false)

            viewModel().onAction(SettingsAction.ResetToDefaults)
            advanceUntilIdle()

            assertEquals(VideoSettings.Default, videoStore.current)
        }

    private fun TestScope.subscribe(vm: SettingsViewModel) {
        backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()
    }

    private fun viewModel(grants: FakeVideoSourceGrants = this.grants) =
        SettingsViewModel(
            FakeDisplaySettingsStore(),
            FakeFontSelectionStore(),
            FakeLocationSettingsStore(),
            FakeCalendarPreferencesStore(),
            FakeDockSettingsStore(),
            trackLog = FakeTrackLogPort(),
            availableCalendars = flowOf(CalendarCatalogState(hasAccess = true, calendars = emptyList())),
            updater = FakeUpdaterPort(),
            updatePreferences = FakeUpdateSettingsStore(),
            motion = flowOf(VehicleMotion.PARKED),
            videoPreferences = videoStore,
            videoGrants = grants,
            ioDispatcher = dispatcher,
        )

    private companion object {
        const val FILE = "content://com.example.documents/document/video%3A1"
        const val OTHER_FILE = "content://com.example.documents/document/video%3A2"
        const val FILE_NAME = "drive.mp4"
        const val OTHER_NAME = "parked.mkv"
    }
}
