package net.hanggok.dgbus.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.hanggok.dgbus.store.SearchHit
import net.hanggok.dgbus.store.SearchKind
import net.hanggok.dgbus.store.SearchStore
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.EmptyHint
import net.hanggok.dgbus.android.ui.GlassPanel
import net.hanggok.dgbus.android.ui.IconButtonGlass
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.android.ui.SectionHeader
import net.hanggok.dgbus.android.ui.StopRowItem

internal fun routeNoFromHit(hit: SearchHit): String? =
    hit.title.takeIf { it.isNotBlank() }

internal fun stopCenterFromHit(hit: SearchHit): LatLngD? {
    val lat = hit.lat ?: return null
    val lng = hit.lng ?: return null
    return LatLngD(lat, lng)
}

@Composable
fun SearchScreen(
    store: SearchStore,
    onOpenRoute: (routeId: String, routeNo: String?) -> Unit,
    onOpenStop: (bsId: String, lat: Double?, lng: Double?) -> Unit,
    onBack: () -> Unit,
) {
    val colors = Dg.colors
    val state by store.state.collectAsStateWithLifecycle()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    val routeHits = state.routes
    val stopHits = state.stops
    val noHits = routeHits.isEmpty() && stopHits.isEmpty()

    fun openHit(hit: SearchHit) {
        keyboard?.hide()
        when (hit.kind) {
            SearchKind.Route -> onOpenRoute(hit.id, routeNoFromHit(hit))
            SearchKind.Stop -> {
                val center = stopCenterFromHit(hit)
                onOpenStop(hit.id, center?.lat, center?.lng)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .imePadding(),
    ) {
        GlassPanel(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            shape = RoundedCornerShape(DgTokens.Radius.panel),
            strong = true,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButtonGlass(
                    icon = DgIcons.Back,
                    onClick = {
                        keyboard?.hide()
                        onBack()
                    },
                    contentDescription = "뒤로",
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = DgTokens.Size.touch)
                        .clip(RoundedCornerShape(DgTokens.Radius.control))
                        .background(colors.bg2)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = DgIcons.Search,
                        contentDescription = null,
                        tint = colors.muted,
                        modifier = Modifier.size(18.dp),
                    )
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (state.query.isEmpty()) {
                            Text(
                                text = "노선 · 정류장",
                                color = colors.muted,
                                fontSize = DgTokens.Type.bodySize,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = state.query,
                            onValueChange = { store.query(it) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                            singleLine = true,
                            textStyle = TextStyle(
                                color = colors.fg,
                                fontSize = DgTokens.Type.bodySize,
                                fontWeight = FontWeight.Normal,
                            ),
                            cursorBrush = SolidColor(colors.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    val trimmed = state.query.trim()
                                    val exactRoute = routeHits.firstOrNull {
                                        it.title.equals(trimmed, ignoreCase = true)
                                    }
                                    val sole = (routeHits + stopHits).singleOrNull()
                                    val target = exactRoute ?: sole
                                    if (target != null) {
                                        openHit(target)
                                    } else {
                                        keyboard?.hide()
                                    }
                                },
                            ),
                        )
                    }
                    if (state.query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(DgTokens.Radius.pill))
                                .clickable(role = Role.Button) { store.query("") },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = DgIcons.Close,
                                contentDescription = "지우기",
                                tint = colors.muted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            if (state.searching && noHits) {
                item(key = "search-loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent,
                        )
                    }
                }
            } else if (state.query.isNotBlank() && !state.searching && noHits) {
                item(key = "search-empty") {
                    EmptyHint(state.error ?: "검색 결과 없음")
                }
            } else {
                if (routeHits.isNotEmpty()) {
                    item(key = "hdr-routes") {
                        SectionHeader("노선")
                    }
                    itemsIndexed(
                        items = routeHits,
                        key = { idx, it -> "route-$idx-${it.id}" },
                    ) { _, hit ->
                        RouteSearchRow(
                            hit = hit,
                            onClick = { openHit(hit) },
                        )
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = colors.line,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }

                if (stopHits.isNotEmpty()) {
                    item(key = "hdr-stops") {
                        SectionHeader("정류장")
                    }
                    itemsIndexed(
                        items = stopHits,
                        key = { idx, it -> "stop-$idx-${it.id}" },
                    ) { _, hit ->
                        StopRowItem(
                            name = hit.title,
                            subtitle = hit.subtitle,
                            onClick = { openHit(hit) },
                        )
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = colors.line,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteSearchRow(
    hit: SearchHit,
    onClick: () -> Unit,
) {
    val colors = Dg.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RouteSign(
            routeNo = hit.title,
            region = hit.region,
            express = hit.express,
        )
        Text(
            text = hit.subtitle?.takeIf { it.isNotBlank() } ?: hit.title,
            color = colors.fg,
            fontSize = DgTokens.Type.bodySize,
            fontWeight = FontWeight.Medium,
            lineHeight = 20.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = DgIcons.Chevron,
            contentDescription = null,
            tint = colors.muted,
            modifier = Modifier.size(16.dp),
        )
    }
}
