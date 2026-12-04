package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Timelapse
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.ripple.rememberRipple
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.navigation.VesperNavRoutes
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerLow

private data class DockDestination(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
    val testTag: String,
)

@Composable
fun VesperBottomDock(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val destinations = remember {
        listOf(
            DockDestination(
                route = VesperNavRoutes.ROUTE_OVERLAY,
                labelRes = R.string.nav_overlay,
                icon = Icons.Outlined.Timelapse,
                testTag = "nav_overlay",
            ),
            DockDestination(
                route = VesperNavRoutes.ROUTE_SCHEDULES,
                labelRes = R.string.nav_schedules,
                icon = Icons.Outlined.Alarm,
                testTag = "nav_schedules",
            ),
            DockDestination(
                route = VesperNavRoutes.ROUTE_TIMERS,
                labelRes = R.string.nav_timers,
                icon = Icons.Outlined.Timer,
                testTag = "nav_timers",
            ),
            DockDestination(
                route = VesperNavRoutes.ROUTE_RULES,
                labelRes = R.string.nav_rules,
                icon = Icons.Outlined.Tune,
                testTag = "nav_rules",
            ),
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 520.dp)
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        destinations.forEach { dest ->
            val selected = currentRoute == dest.route
            val tint = if (selected) VesperPrimary else VesperOnSurfaceVariant
            val shape = RoundedCornerShape(16.dp)
            val label = stringResource(dest.labelRes)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .testTag(dest.testTag)
                    .then(
                        if (selected) {
                            Modifier.neuPressed(
                                cornerRadius = 16.dp,
                                backgroundColor = VesperSurfaceContainerLow,
                            )
                        } else {
                            Modifier.neuRaised(
                                cornerRadius = 16.dp,
                                backgroundColor = VesperSurfaceContainer,
                                depth = NeuDepth.RaisedSmall,
                            )
                        }
                    )
                    .clip(shape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = VesperPrimary),
                        role = Role.Tab,
                        onClick = { onNavigate(dest.route) },
                    )
                    .padding(vertical = 12.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = dest.icon,
                    contentDescription = label,
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
