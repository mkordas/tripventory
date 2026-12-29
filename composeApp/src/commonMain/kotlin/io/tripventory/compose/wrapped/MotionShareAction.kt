package io.tripventory.compose.wrapped

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.flight.journey.JourneyGlobeIcons
import io.tripventory.shared.domain.motion.StoryContextKind
import io.tripventory.shared.domain.wrapped.WrappedStoryLaunch

/** Opens the single Wrapped Studio on a typed story. Default is a no-op outside the app host. */
internal val LocalOpenMotionStory = staticCompositionLocalOf<(WrappedStoryLaunch) -> Unit> { {} }

/** Secondary share-video action. Opening Studio never starts a local render. */
@Composable
internal fun MotionShareAction(
    visible: Boolean,
    labelKey: String,
    testTag: String,
    launch: WrappedStoryLaunch,
    modifier: Modifier = Modifier,
    onOpened: () -> Unit = {},
) {
    if (!visible || io.tripventory.compose.LocalDemoPrivateActionsBlocked.current) return
    val strings = LocalUiStrings.current
    val label = strings.text(labelKey)
    val video = strings.text(UiTextMotion.TAB_VIDEO)
    val focus = LocalFocusManager.current
    val open = LocalOpenMotionStory.current
    OutlinedButton(
        onClick = {
            focus.clearFocus(force = true)
            open(launch)
            onOpened()
        },
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(testTag)
            .semantics { contentDescription = "$label, $video" },
    ) {
        Icon(JourneyGlobeIcons.Film, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

internal fun overviewStory(year: Int?) = if (year == null) {
    WrappedStoryLaunch(StoryContextKind.LIFETIME)
} else {
    WrappedStoryLaunch(StoryContextKind.YEAR, year = year)
}

internal fun entityStory(entityId: String) = WrappedStoryLaunch(StoryContextKind.COLLECTED_ENTITY, ref = entityId)
internal fun setStory(setId: String) = WrappedStoryLaunch(StoryContextKind.SET_PROGRESS, ref = setId)
internal fun trophyStory(familyId: String) = WrappedStoryLaunch(StoryContextKind.TROPHY, ref = familyId)
internal fun recordStory() = WrappedStoryLaunch(StoryContextKind.RECORD, ref = "personal")
internal fun activityStory(id: String) = WrappedStoryLaunch(StoryContextKind.SELECTED_ACTIVITIES, ref = id)
internal fun periodStory(from: String, to: String) = WrappedStoryLaunch(
    StoryContextKind.SELECTED_ACTIVITIES, ref = WrappedStoryLaunch.periodRef(from, to), from = from, to = to,
)
internal fun importStory(batchId: String) = WrappedStoryLaunch(StoryContextKind.IMPORT_RESULT, ref = batchId)
internal fun experienceStory(confirmationId: String) =
    WrappedStoryLaunch(StoryContextKind.CONFIRMED_EXPERIENCE, ref = confirmationId)

internal object MotionShareLabels {
    const val OVERVIEW = UiTextWrapped.SHARE_VIDEO_OVERVIEW
    const val PLACE = UiTextWrapped.SHARE_VIDEO_PLACE
    const val SET = UiTextWrapped.SHARE_VIDEO_SET
    const val TROPHY = UiTextWrapped.SHARE_VIDEO_TROPHY
    const val RECORD = UiTextWrapped.SHARE_VIDEO_RECORD
    const val JOURNEY = UiTextWrapped.SHARE_VIDEO_JOURNEY
    const val IMPORT = UiTextWrapped.SHARE_VIDEO_IMPORT
    const val EXPERIENCE = UiTextWrapped.SHARE_VIDEO_EXPERIENCE
}
