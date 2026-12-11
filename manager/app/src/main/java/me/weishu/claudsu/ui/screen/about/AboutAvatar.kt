package me.weishu.claudsu.ui.screen.about

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R

/**
 * One developer's picture, round, so the roster reads as people rather than rows.
 *
 * Falls back to the app mark when a build has no picture for an entry, which keeps
 * [DeveloperInfo.avatar] optional for forks that only want to add a name.
 */
@Composable
fun DeveloperAvatar(avatar: Int, size: Dp = 40.dp) {
    Image(
        painter = painterResource(id = if (avatar != 0) avatar else R.drawable.lumisu_icon),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
    )
}