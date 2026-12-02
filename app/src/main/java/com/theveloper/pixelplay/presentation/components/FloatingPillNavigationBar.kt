package com.theveloper.pixelplay.presentation.components

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.theveloper.pixelplay.BottomNavItem
import com.theveloper.pixelplay.presentation.navigation.Screen
import com.theveloper.pixelplay.presentation.navigation.navigateToTopLevelSafely
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val FloatingNavHeight = 64.dp

/** Margen lateral compartido por la barra flotante y la burbuja de reproducción. */
internal val FloatingBarHorizontalMargin = 32.dp

/**
 * Barra de navegación flotante en forma de píldora:
 *  - una píldora con los apartados (el seleccionado se expande con icono + texto),
 *  - y el botón de búsqueda como círculo flotante aparte.
 * Al cambiar de apartado, el ancho y el color del indicador se animan con un resorte.
 */
@Composable
internal fun FloatingPillNavigationBar(
    navController: NavHostController,
    navItems: ImmutableList<BottomNavItem>,
    currentRoute: String?,
    compactMode: Boolean,
    bottomBarPadding: Dp,
    onSearchIconDoubleTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val navBarInsetPadding = sanitizeNavigationBarBottomInset(
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    )
    val innerRowPadding = (navBarInsetPadding - bottomBarPadding).coerceAtLeast(0.dp)
    val scope = rememberCoroutineScope()
    val latestCurrentRoute by rememberUpdatedState(currentRoute)
    val latestOnSearchIconDoubleTap by rememberUpdatedState(onSearchIconDoubleTap)
    var lastSearchTapTimestamp by remember { mutableStateOf(0L) }

    val searchItem = navItems.firstOrNull { it.screen.route == Screen.Search.route }
    val pillItems = navItems.filter { it.screen.route != Screen.Search.route }

    fun handleClick(itemRoute: String) {
        if (latestCurrentRoute == null) {
            lastSearchTapTimestamp = 0L
            return
        }
        val isSearchTab = itemRoute == Screen.Search.route
        val isAlreadySelected = latestCurrentRoute == itemRoute

        if (isSearchTab) {
            val now = SystemClock.elapsedRealtime()
            val isDoubleTap = now - lastSearchTapTimestamp <= 350L
            lastSearchTapTimestamp = now

            if (!isAlreadySelected) {
                if (!navController.navigateToTopLevelSafely(itemRoute)) {
                    lastSearchTapTimestamp = 0L
                    return
                }
            }
            if (isDoubleTap) {
                lastSearchTapTimestamp = 0L
                if (isAlreadySelected) {
                    latestOnSearchIconDoubleTap()
                } else {
                    scope.launch {
                        delay(160L)
                        latestOnSearchIconDoubleTap()
                    }
                }
            }
        } else {
            lastSearchTapTimestamp = 0L
            if (!isAlreadySelected) navController.navigateToTopLevelSafely(itemRoute)
        }
    }

    val containerColor = MaterialTheme.colorScheme.surfaceContainerHigh

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = innerRowPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .height(FloatingNavHeight),
            shape = CircleShape,
            color = containerColor,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                pillItems.forEach { item ->
                    FloatingNavItem(
                        item = item,
                        selected = currentRoute != null && currentRoute == item.screen.route,
                        showLabel = !compactMode,
                        onClick = { handleClick(item.screen.route) }
                    )
                }
            }
        }

        if (searchItem != null) {
            val searchSelected = currentRoute != null && currentRoute == searchItem.screen.route
            val searchBackground by animateColorAsState(
                targetValue = if (searchSelected) MaterialTheme.colorScheme.primary else containerColor,
                animationSpec = tween(280),
                label = "FloatingSearchBackground"
            )
            val searchTint by animateColorAsState(
                targetValue = if (searchSelected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = tween(280),
                label = "FloatingSearchTint"
            )
            val searchLabel = stringResource(id = searchItem.labelResId)
            val searchIconRes = searchItem.selectedIconResId
                ?.takeIf { searchSelected && it != 0 } ?: searchItem.iconResId
            Surface(
                modifier = Modifier.size(FloatingNavHeight),
                shape = CircleShape,
                color = searchBackground,
                tonalElevation = 3.dp,
                shadowElevation = 6.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .clickable(role = Role.Tab) { handleClick(searchItem.screen.route) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(id = searchIconRes),
                        contentDescription = searchLabel,
                        tint = searchTint,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.FloatingNavItem(
    item: BottomNavItem,
    selected: Boolean,
    showLabel: Boolean,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    // El ítem seleccionado "crece" con un resorte: eso da el efecto fluido al cambiar de apartado.
    val itemWeight by animateFloatAsState(
        targetValue = if (selected) 2.4f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "FloatingNavItemWeight"
    )
    val indicatorColor by animateColorAsState(
        targetValue = if (selected) colors.primary else Color.Transparent,
        animationSpec = tween(280),
        label = "FloatingNavIndicator"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
        animationSpec = tween(280),
        label = "FloatingNavContent"
    )
    val label = stringResource(id = item.labelResId)
    val iconRes = item.selectedIconResId?.takeIf { selected && it != 0 } ?: item.iconResId

    Box(
        modifier = Modifier
            .weight(itemWeight.coerceAtLeast(0.01f))
            .fillMaxHeight()
            .clip(CircleShape)
            .background(indicatorColor)
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(24.dp)
            )
            if (showLabel) {
                AnimatedVisibility(
                    visible = selected,
                    enter = fadeIn(tween(220, delayMillis = 80)) + expandHorizontally(tween(260)),
                    exit = fadeOut(tween(90)) + shrinkHorizontally(tween(200))
                ) {
                    Text(
                        text = label,
                        color = contentColor,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    }
}
