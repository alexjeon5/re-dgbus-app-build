import SwiftUI

struct SearchView: View {
    @EnvironmentObject private var env: AppEnvironment

    var body: some View {
        StoreLoader(make: { $0.searchStore() }) { store in
            SearchContent(store: store, recents: env.backend.recents)
        }
    }
}

private struct SearchRouteGroup: Identifiable {
    var id: String { routeNo }
    let routeNo: String
    let branches: [RouteHit]
}

private struct SearchContent: View {
    @EnvironmentObject private var router: Router
    @ObservedObject var store: Store<SearchUiState>
    @ObservedObject var recents: Store<[RecentUi]>
    @State private var text = ""
    @State private var debounceTask: Task<Void, Never>?
    @State private var pendingSubmitQuery: String?
    @FocusState private var focused: Bool

    private var trimmedText: String {
        text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var routeGroups: [SearchRouteGroup] {
        var order: [String] = []
        var map: [String: [RouteHit]] = [:]
        for hit in store.state.routes {
            if map[hit.routeNo] == nil {
                order.append(hit.routeNo)
                map[hit.routeNo] = [hit]
            } else {
                map[hit.routeNo]?.append(hit)
            }
        }
        return order.compactMap { no in
            guard let branches = map[no], !branches.isEmpty else { return nil }
            return SearchRouteGroup(routeNo: no, branches: branches)
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            searchBar
            RowDivider()

            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if trimmedText.isEmpty {
                        HomeRecentsSection(
                            recents: recents,
                            onSelectStop: { bsId, _ in
                                router.push(.stop(bsId))
                                router.showSearch = false
                            },
                            onSelectRoute: { routeNo, routeId, _ in
                                let id = routeId.isEmpty ? routeNo : routeId
                                router.push(.route(id, routeNo: routeNo))
                                router.showSearch = false
                            }
                        )
                    } else {
                        resultsContent
                    }
                }
                .padding(.horizontal, 14)
                .padding(.bottom, 20)
            }
        }
        .background(Tokens.bg)
        .foregroundStyle(Tokens.fg)
        .presentationDetents([.large])
        .onAppear { focused = true }
        .sensoryFeedback(.error, trigger: store.state.error) { old, new in
            (old ?? "").isEmpty && !(new ?? "").isEmpty
        }
        .onDisappear { debounceTask?.cancel() }
        .onChange(of: text) { _, newValue in
            if newValue.count > 20 {
                text = String(newValue.prefix(20))
                return
            }
            pendingSubmitQuery = nil
            scheduleQuery(for: newValue)
        }
        .onChange(of: store.state) { _, next in
            guard let pending = pendingSubmitQuery,
                  next.query == pending,
                  !next.searching else { return }
            pendingSubmitQuery = nil
            _ = tryAutoOpen(query: pending, routes: next.routes, stops: next.stops)
        }
    }

    // MARK: search bar

    private var searchBar: some View {
        HStack(spacing: 8) {
            HStack(spacing: 8) {
                DgIconView(icon: .search, size: 18)
                    .foregroundStyle(Tokens.muted)
                TextField("노선 또는 정류장", text: $text)
                    .font(.system(size: 16))
                    .focused($focused)
                    .submitLabel(.search)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .accessibilityLabel("노선 번호 또는 정류장")
                    .onSubmit { handleSubmit() }
                if !text.isEmpty {
                    Button {
                        debounceTask?.cancel()
                        pendingSubmitQuery = nil
                        text = ""
                    } label: {
                        DgIconView(icon: .close, size: 16)
                            .foregroundStyle(Tokens.muted)
                            .frame(width: Tokens.touch, height: Tokens.touch)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressableSmall)
                    .accessibilityLabel("지우기")
                }
            }
            .padding(.leading, 12)
            .padding(.trailing, text.isEmpty ? 12 : 0)
            .frame(minHeight: Tokens.touch)
            .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))

            Button {
                router.showSearch = false
            } label: {
                Text("닫기")
                    .dgFont(.body, weight: .medium)
                    .foregroundStyle(Tokens.fg)
                    .padding(.horizontal, 6)
                    .frame(minHeight: Tokens.touch)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.pressable)
            .accessibilityLabel("검색 닫기")
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }

    // MARK: results

    @ViewBuilder
    private var resultsContent: some View {
        let hasRoutes = !routeGroups.isEmpty
        let hasStops = !store.state.stops.isEmpty

        if let err = store.state.error, !err.isEmpty {
            StateLine(text: "검색 실패: \(err)")
        }

        if store.state.searching && !hasRoutes && !hasStops {
            StateLine(text: "검색 중…", loading: true)
        } else if !store.state.searching && store.state.error == nil && !hasRoutes && !hasStops && store.state.query == trimmedText {
            StateLine(text: "검색 결과 없음")
        }

        if hasRoutes {
            sectionHeader("노선")
            ForEach(Array(routeGroups.enumerated()), id: \.element.id) { gIdx, group in
                if gIdx > 0 { RowDivider() }
                routeGroupRows(group)
            }
        }

        if hasStops {
            sectionHeader("정류장")
            ForEach(Array(store.state.stops.enumerated()), id: \.element.id) { sIdx, stop in
                if sIdx > 0 { RowDivider() }
                stopRow(stop)
            }
        }
    }

    private func sectionHeader(_ title: String) -> some View {
        Text(title)
            .dgFont(.footnote, weight: .semibold)
            .foregroundStyle(Tokens.muted)
            .padding(.top, 14)
            .padding(.bottom, 4)
    }

    @ViewBuilder
    private func routeGroupRows(_ group: SearchRouteGroup) -> some View {
        if let first = group.branches.first {
            if group.branches.count == 1 {
                routeHitRow([first], title: routeEndsText(first), subtitle: singleRouteSubtitle(first))
            } else {
                let countNote = "가지노선 \(group.branches.count)개 전체"
                let sub = first.typeLabel.isEmpty ? countNote : "\(first.typeLabel) · \(countNote)"
                routeHitRow(group.branches, title: routeEndsText(first), subtitle: sub)

                ForEach(group.branches) { branch in
                    RowDivider()
                    branchRow(branch)
                }
            }
        }
    }

    /// One branch opens directly; a head row of several branches opens the route with all of them (web).
    private func routeHitRow(_ hits: [RouteHit], title: String, subtitle: String) -> some View {
        let hit = hits[0]
        return Button {
            openRoute(hits)
        } label: {
            HStack(spacing: 10) {
                RouteSign(no: hit.routeNo, region: hit.region, express: hit.express)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .dgFont(.body, weight: .medium)
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(1)
                    if !subtitle.isEmpty {
                        Text(subtitle)
                            .dgFont(.caption)
                            .foregroundStyle(Tokens.muted)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 8)
                DgIconView(icon: .chevronRight, size: 16)
                    .foregroundStyle(Tokens.muted)
            }
            .padding(.vertical, 7)
            .frame(minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressableRow)
        .accessibilityLabel([hit.routeNo + "번", title, subtitle].filter { !$0.isEmpty }.joined(separator: ", "))
    }

    private func branchRow(_ branch: RouteHit) -> some View {
        let label = !branch.branchLabel.isEmpty ? branch.branchLabel : routeEndsText(branch)
        return Button {
            openRoute(branch)
        } label: {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(label)
                        .dgFont(.subhead, weight: .medium)
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(1)
                    if !branch.typeLabel.isEmpty {
                        Text(branch.typeLabel)
                            .dgFont(.caption)
                            .foregroundStyle(Tokens.muted)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 8)
                DgIconView(icon: .chevronRight, size: 14)
                    .foregroundStyle(Tokens.muted)
            }
            .padding(.leading, Tokens.signMinWidth + 10)
            .padding(.vertical, 6)
            .frame(minHeight: Tokens.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressableRow)
        .accessibilityLabel("\(branch.routeNo)번 \(label)")
    }

    private func stopRow(_ stop: StopSummary) -> some View {
        let subtitle = stopSubtitle(stop)
        let trailingDist = (!stop.distanceText.isEmpty && stop.distanceText != stop.routesText && !subtitle.contains(stop.distanceText))
            ? stop.distanceText
            : ""

        return Button {
            openStop(stop)
        } label: {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(stop.name)
                        .dgFont(.body, weight: .medium)
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(1)
                    if !subtitle.isEmpty {
                        Text(subtitle)
                            .dgFont(.caption)
                            .foregroundStyle(Tokens.muted)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 8)
                if !trailingDist.isEmpty {
                    Text(trailingDist)
                        .dgFont(.footnote).monospacedDigit()
                        .foregroundStyle(Tokens.muted)
                }
                DgIconView(icon: .chevronRight, size: 16)
                    .foregroundStyle(Tokens.muted)
            }
            .padding(.vertical, 7)
            .frame(minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressableRow)
        .accessibilityLabel([stop.name, subtitle, trailingDist].filter { !$0.isEmpty }.joined(separator: ", "))
    }

    // MARK: formatting

    private func routeEndsText(_ hit: RouteHit) -> String {
        if hit.roundTrip, let start = hit.startName, !start.isEmpty {
            return "\(start) 왕복"
        }
        if let start = hit.startName, !start.isEmpty, let end = hit.endName, !end.isEmpty {
            return start == end ? "\(start) 순환" : "\(start) ↔ \(end)"
        }
        if !hit.title.isEmpty { return hit.title }
        if !hit.branchLabel.isEmpty { return hit.branchLabel }
        return hit.routeNo
    }

    private func singleRouteSubtitle(_ hit: RouteHit) -> String {
        let title = routeEndsText(hit)
        var parts: [String] = []
        if !hit.branchLabel.isEmpty && hit.branchLabel != title {
            parts.append(hit.branchLabel)
        }
        if !hit.typeLabel.isEmpty {
            parts.append(hit.typeLabel)
        }
        return parts.joined(separator: " · ")
    }

    private func stopSubtitle(_ stop: StopSummary) -> String {
        var parts: [String] = []
        if let winc = stop.wincId, !winc.isEmpty {
            parts.append(winc.hasPrefix("번호") ? winc : "번호 \(winc)")
        }
        if let routes = stop.routesText, !routes.isEmpty {
            parts.append(routes.hasPrefix("경유") ? routes : "경유 \(routes)")
        }
        if parts.isEmpty && !stop.distanceText.isEmpty {
            parts.append(stop.distanceText)
        }
        return parts.joined(separator: " · ")
    }

    // MARK: query & submit

    private func scheduleQuery(for raw: String) {
        debounceTask?.cancel()
        let q = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if q.isEmpty {
            store.send(.query(""))
            return
        }
        debounceTask = Task {
            try? await Task.sleep(nanoseconds: 150_000_000)
            guard !Task.isCancelled else { return }
            store.send(.query(q))
        }
    }

    private func handleSubmit() {
        debounceTask?.cancel()
        let q = trimmedText
        guard !q.isEmpty else { return }
        if store.state.query == q && !store.state.searching {
            _ = tryAutoOpen(query: q, routes: store.state.routes, stops: store.state.stops)
        } else {
            pendingSubmitQuery = q
            store.send(.query(q))
        }
    }

    @discardableResult
    private func tryAutoOpen(query: String, routes: [RouteHit], stops: [StopSummary]) -> Bool {
        var groups: [String: [RouteHit]] = [:]
        var order: [String] = []
        for hit in routes {
            if groups[hit.routeNo] == nil {
                order.append(hit.routeNo)
                groups[hit.routeNo] = [hit]
            } else {
                groups[hit.routeNo]?.append(hit)
            }
        }
        if let exact = groups[query], !exact.isEmpty {
            openRoute(exact)
            return true
        }
        if order.count == 1, stops.isEmpty, let only = order.first.flatMap({ groups[$0] }), !only.isEmpty {
            openRoute(only)
            return true
        }
        if routes.isEmpty, stops.count == 1 {
            openStop(stops[0])
            return true
        }
        return false
    }

    // MARK: navigation

    private func openRoute(_ hit: RouteHit) {
        openRoute([hit])
    }

    /// Several branches open as one route with the branch chips (shared `RouteStore` takes comma-joined ids).
    private func openRoute(_ hits: [RouteHit]) {
        guard let first = hits.first else { return }
        debounceTask?.cancel()
        pendingSubmitQuery = nil
        var seen = Set<String>()
        let id = hits.map(\.id).filter { seen.insert($0).inserted }.joined(separator: ",")
        recents.send(.pushRecent(.route(routeNo: first.routeNo, routeId: id, routeTCd: first.routeTCd)))
        router.push(.route(id, routeNo: first.routeNo))
        router.showSearch = false
    }

    private func openStop(_ stop: StopSummary) {
        debounceTask?.cancel()
        pendingSubmitQuery = nil
        if let lat = stop.lat, let lng = stop.lng {
            router.focusMap(lat: lat, lng: lng, zoom: 17)
        }
        recents.send(.pushRecent(.stop(bsId: stop.id, name: stop.name)))
        router.push(.stop(stop.id))
        router.showSearch = false
    }
}
