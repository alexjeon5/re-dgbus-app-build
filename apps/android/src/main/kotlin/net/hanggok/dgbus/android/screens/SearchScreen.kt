package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.ui.DgHaptic
import net.hanggok.dgbus.android.ui.rememberDgHaptics
import androidx.compose.foundation.background
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import net.hanggok.dgbus.android.nav.LocalDgbus
import net.hanggok.dgbus.android.screens.search.SEARCH_MAX_LENGTH
import net.hanggok.dgbus.android.screens.search.RouteOpen
import net.hanggok.dgbus.android.screens.search.SearchRow
import net.hanggok.dgbus.android.screens.search.SubmitTarget
import net.hanggok.dgbus.android.screens.search.recentOfRoute
import net.hanggok.dgbus.android.screens.search.recentOfStop
import net.hanggok.dgbus.android.screens.search.recentRows
import net.hanggok.dgbus.android.screens.search.routeOpenOf
import net.hanggok.dgbus.android.screens.search.searchRows
import net.hanggok.dgbus.android.screens.search.submitTarget
import net.hanggok.dgbus.android.screens.stop.signRegion
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.EmptyHint
import net.hanggok.dgbus.android.ui.FlatIconButton
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.android.ui.SectionHeader
import net.hanggok.dgbus.android.ui.StopRowItem
import net.hanggok.dgbus.store.RecentItem
import net.hanggok.dgbus.store.SearchHit
import net.hanggok.dgbus.store.SearchStore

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
    /** Drawn inside a sheet over the map: the sheet supplies the surface, the status bar and keyboard room. */
    overlay: Boolean = false,
) {
    val colors = Dg.colors
    val dgbus = LocalDgbus.current
    val recents = remember(dgbus) { dgbus.recents() }
    val favorites = dgbus.favorites
    val haptics = rememberDgHaptics()
    val state by store.state.collectAsStateWithLifecycle()
    val recentItems by recents.items.collectAsStateWithLifecycle()
    val favItems by favorites.items.collectAsStateWithLifecycle()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    // The field keeps what was typed (spaces included); the store trims it.
    var text by remember { mutableStateOf("") }
    // Autocomplete shows route numbers only; a submit lists their branches too.
    var auto by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    val typed = text.isNotBlank()
    val rows = remember(state, typed, auto, recentItems) {
        if (typed) searchRows(state, auto) else recentRows(recentItems)
    }

    fun openRoute(open: RouteOpen) {
        keyboard?.hide()
        recents.push(recentOfRoute(open))
        onOpenRoute(open.routeId, open.routeNo.takeIf { it.isNotBlank() })
    }

    fun openBranches(branches: List<SearchHit>) {
        routeOpenOf(branches)?.let(::openRoute)
    }

    fun openStop(hit: SearchHit) {
        keyboard?.hide()
        recents.push(recentOfStop(hit))
        val center = stopCenterFromHit(hit)
        onOpenStop(hit.id, center?.lat, center?.lng)
    }

    fun openRecent(item: RecentItem) {
        keyboard?.hide()
        recents.push(item)
        when (item) {
            is RecentItem.Route -> onOpenRoute(item.routeId, item.routeNo)
            is RecentItem.Stop -> onOpenStop(item.bsId, null, null)
        }
    }

    fun submit() {
        val q = text.trim()
        if (q.isEmpty()) return
        scope.launch {
            when (val target = submitTarget(store.submitNow(q))) {
                is SubmitTarget.Route -> openRoute(target.open)
                is SubmitTarget.Stop -> openStop(target.hit)
                SubmitTarget.None -> {
                    auto = false
                    keyboard?.hide()
                }
            }
        }
    }

    Column(
        modifier = if (overlay) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxSize()
                .background(colors.bg)
                .statusBarsPadding()
                .imePadding()
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlatIconButton(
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
                    .height(DgTokens.Size.touch)
                    .clip(RoundedCornerShape(DgTokens.Radius.control))
                    .background(colors.bg2)
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(DgIcons.Search, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) {
                        Text(
                            text = "노선 또는 정류장",
                            color = colors.muted,
                            fontSize = DgTokens.Type.bodySize,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = { raw ->
                            val next = raw.take(SEARCH_MAX_LENGTH)
                            if (next != text) {
                                text = next
                                auto = true
                                store.query(next, auto = true)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                        singleLine = true,
                        textStyle = TextStyle(color = colors.fg, fontSize = DgTokens.Type.bodySize, fontWeight = FontWeight.Normal),
                        cursorBrush = SolidColor(colors.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                    )
                }
                if (text.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(DgTokens.Size.touch)
                            .clip(CircleShape)
                            .dgClickable(role = Role.Button) {
                                text = ""
                                auto = true
                                store.query("")
                            },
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

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(items = rows, key = { it.key }) { row ->
                when (row) {
                    is SearchRow.Header -> if (row.action == null) {
                        SectionHeader(row.text)
                    } else {
                        RecentHeader(row.text, row.action, onAction = { recents.clear() })
                    }
                    is SearchRow.Group -> RouteGroupRow(
                        row = row,
                        favorite = favItems.any { it.routeNo == row.routeNo && it.kind == net.hanggok.dgbus.store.FavoriteKind.Route },
                        onClick = { openBranches(row.branches) },
                        onToggleFavorite = {
                            if (favorites.toggleRoute(row.routeNo, row.primary.id, row.primary.routeTCd.orEmpty(), null)) {
                                haptics.perform(DgHaptic.FavoriteOn)
                            }
                        },
                    )
                    is SearchRow.Branch -> BranchRow(row.label, onClick = { openBranches(listOf(row.hit)) })
                    is SearchRow.Stop -> Column {
                        StopRowItem(name = row.hit.title, subtitle = row.sub, onClick = { openStop(row.hit) })
                        HorizontalDivider(thickness = 0.5.dp, color = colors.line, modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    is SearchRow.Recent -> RecentRow(
                        item = row.item,
                        onClick = { openRecent(row.item) },
                        onRemove = { recents.remove(row.item) },
                    )
                    is SearchRow.Note -> if (row.loading) {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = colors.accent)
                        }
                    } else {
                        EmptyHint(row.text)
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteGroupRow(
    row: SearchRow.Group,
    favorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val colors = Dg.colors
    val hit = row.primary
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .dgClickable(role = Role.Button, onClick = onClick)
                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RouteSign(routeNo = row.routeNo, region = hit.region, express = hit.express)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = row.title,
                    color = colors.fg,
                    fontSize = DgTokens.Type.bodySize,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.sub.isNotBlank()) {
                    Text(
                        text = row.sub,
                        color = colors.muted,
                        fontSize = DgTokens.Type.chipSize,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            FlatIconButton(
                icon = if (favorite) DgIcons.StarFilled else DgIcons.Star,
                onClick = onToggleFavorite,
                contentDescription = if (favorite) "즐겨찾기 해제" else "즐겨찾기",
                tint = if (favorite) colors.warn else colors.muted,
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.line, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
private fun BranchRow(label: String, onClick: () -> Unit) {
    val colors = Dg.colors
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = DgTokens.Size.touch)
                .dgClickable(role = Role.Button, onClick = onClick)
                .padding(start = 16.dp + 48.dp + 12.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                color = colors.fg,
                fontSize = DgTokens.Type.smallSize,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(DgIcons.Chevron, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp))
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.line, modifier = Modifier.padding(start = 16.dp + 48.dp + 12.dp, end = 16.dp))
    }
}

@Composable
private fun RecentHeader(text: String, action: String, onAction: () -> Unit) {
    val colors = Dg.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            color = colors.muted,
            fontSize = DgTokens.Type.chipSize,
            fontWeight = DgTokens.Type.strongWeight,
        )
        Box(
            modifier = Modifier
                .height(DgTokens.Size.touch)
                .clip(RoundedCornerShape(DgTokens.Radius.control))
                .dgClickable(role = Role.Button, onClick = onAction)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = action, color = colors.muted, fontSize = DgTokens.Type.chipSize, fontWeight = DgTokens.Type.strongWeight)
        }
    }
}

@Composable
private fun RecentRow(item: RecentItem, onClick: () -> Unit, onRemove: () -> Unit) {
    val colors = Dg.colors
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .dgClickable(role = Role.Button, onClick = onClick)
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (item) {
                is RecentItem.Route -> {
                    RouteSign(routeNo = item.routeNo, region = signRegion(item.routeTCd), express = item.routeTCd == "1" || item.routeTCd == "7")
                    Spacer0(Modifier.weight(1f))
                }
                is RecentItem.Stop -> Text(
                    text = item.bsNm,
                    modifier = Modifier.weight(1f),
                    color = colors.fg,
                    fontSize = DgTokens.Type.bodySize,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .size(DgTokens.Size.touch)
                    .clip(CircleShape)
                    .dgClickable(role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = "최근 검색에서 지우기" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(DgIcons.Close, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp))
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.line, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
private fun Spacer0(modifier: Modifier) {
    Box(modifier = modifier)
}
