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
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Timelapse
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
                route = VesperNavRoutes.ROUTE_FOCUS,
                labelRes = R.string.nav_focus,
                icon = Icons.Outlined.Timelapse,
                testTag = "nav_focus",
            ),
            DockDestination(
                route = VesperNavRoutes.ROUTE_PLAN,
                labelRes = R.string.nav_plan,
                icon = Icons.Outlined.CalendarMonth,
                testTag = "nav_plan",
            ),
            DockDestination(
                route = VesperNavRoutes.ROUTE_APPS,
                labelRes = R.string.nav_apps,
                icon = Icons.Outlined.Apps,
                testTag = "nav_apps",
            ),
            DockDestination(
                route = VesperNavRoutes.ROUTE_SETTINGS,
                labelRes = R.string.nav_settings,
                icon = Icons.Outlined.Settings,
                testTag = "nav_settings",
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
