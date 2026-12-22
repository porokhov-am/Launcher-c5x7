package ru.psa.launcher.home.testfixtures

import ru.psa.launcher.home.ui.video.VideoFileState
import ru.psa.launcher.home.ui.video.VideoUiState

/** A video window that is on, defaulting to a loaded file, paused. */
internal fun fakeVideoUiState(
    file: VideoFileState = VideoFileState.READY,
    playing: Boolean = false,
    pickFailed: Boolean = false,
): VideoUiState =
    VideoUiState(
        windowEnabled = true,
        file = file,
        playing = playing,
        pickFailed = pickFailed,
    )
