import SwiftUI

/// Map display and settings, same groups and wording as the web settings panel.
struct SettingsView: View {
    @EnvironmentObject private var theme: Store<ThemePref>
    @EnvironmentObject private var layers: Store<MapLayersUi>
    @EnvironmentObject private var env: AppEnvironment
    /// Developer error log under the version. On by default while the app is in development; switch the default to false for release.
    @AppStorage("devLog") private var showDevLog = true
    @EnvironmentObject private var auth: Store<AuthState>
    @EnvironmentObject private var server: Store<ServerUi>
    @State private var checking = false
    @State private var checked: UpdateCheckUi?
    @EnvironmentObject private var favorites: Store<[Favorite]>
    @Environment(\.dismiss) private var dismiss

    private struct Toggle2: Identifiable {
        let key: LayerKeyUi
        let title: String
        var note: String? = nil
        var id: LayerKeyUi { key }
    }

    private let info: [Toggle2] = [
        .init(key: .showVno, title: "차량 번호"),
        .init(key: .showSpeed, title: "속도"),
        .init(key: .showNextBus, title: "다음 버스", note: "두 번째 도착 시간"),
        .init(key: .showNextStop, title: "다음 정류장 이름"),
        .init(key: .vehType, title: "상세 차종·연식"),
        .init(key: .showStopNo, title: "정류장 번호"),
        .init(key: .showLiveTime, title: "갱신 시각"),
        .init(key: .strip, title: "배차 간격 띠", note: "노선 전체 버스"),
        .init(key: .showAway, title: "멀어지는 버스"),
    ]
    private let map: [Toggle2] = [
        .init(key: .stops, title: "정류장"),
        .init(key: .names, title: "정류장 이름", note: "지도를 가까이 볼 때"),
        .init(key: .nearby, title: "주변 버스", note: "노선 화면의 다른 버스"),
        .init(key: .tail, title: "버스 지나온 꼬리", note: "실시간 위치일 때만"),
    ]
    private let alerts: [Toggle2] = [
        .init(key: .detect, title: "탑승 알림", note: "버스와 이동 시 확인"),
        .init(key: .rideAlert, title: "하차 알림·진동", note: "하차 한 정거장 전"),
    ]
    private let advanced: [Toggle2] = [
        .init(key: .followMe, title: "내 위치 따라가기", note: "주변 버스 지도 이동"),
        .init(key: .approachSort, title: "다가오는 버스 먼저"),
        .init(key: .cluster, title: "겹친 버스 묶어 보기"),
        .init(key: .stopHi, title: "정차 중인 정류장 강조"),
        .init(key: .expressHi, title: "급행·직행 정차 정류장 강조"),
    ]

    var body: some View {
        NavigationStack {
            Form {
                Section("화면") {
                    SegmentBar(
                        items: [
                            .init(id: ThemePref.light, title: "라이트"),
                            .init(id: ThemePref.dark, title: "다크"),
                            .init(id: ThemePref.system, title: "시스템 따라"),
                        ],
                        selection: theme.state
                    ) { theme.send(.setTheme($0)) }
                        .frame(minHeight: Tokens.touch)
                        .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
                        .listRowBackground(Color.clear)
                        .accessibilityLabel("화면 테마")
                }

                Section("서버") {
                    SegmentBar(
                        items: ServerUi.allCases.map { .init(id: $0, title: $0.title) },
                        selection: server.state
                    ) { server.send(.setServer($0)) }
                        .frame(minHeight: Tokens.touch)
                        .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
                        .listRowBackground(Color.clear)
                        .accessibilityLabel("서버")
                }

                group("표시할 정보", info)
                group("지도", map)
                group("알림", alerts)

                Section {
                    DisclosureGroup {
                        ForEach(advanced) { row($0) }
                        Toggle("오류 로그 표시", isOn: $showDevLog)
                            .frame(minHeight: Tokens.touch)
                    } label: {
                        Text("고급")
                            .frame(minHeight: Tokens.touch, alignment: .leading)
                    }
                }

                if !favorites.state.isEmpty {
                    Section("즐겨찾기") {
                        ForEach(favorites.state) { f in
                            HStack(spacing: 8) {
                                if f.kind == .route, let no = f.routeNo {
                                    RouteSign(
                                        no: no,
                                        region: f.region,
                                        express: HomeHelpers.isExpress(routeNo: no, routeTCd: f.routeTCd),
                                        size: .small
                                    )
                                }
                                Text(f.kind == .stop && !f.alias.isEmpty ? f.alias : f.name)
                                    .lineLimit(1)
                                if f.kind == .stop, !f.alias.isEmpty, f.alias != f.name {
                                    Text(f.name)
                                        .dgFont(.caption)
                                        .foregroundStyle(Tokens.muted)
                                        .lineLimit(1)
                                }
                                Spacer(minLength: 0)
                            }
                            .frame(minHeight: Tokens.touch)
                        }
                        .onDelete { idx in
                            idx.map { favorites.state[$0].id }.forEach { favorites.send(.removeFavorite($0)) }
                        }
                        .onMove { from, to in
                            if let f = from.first {
                                favorites.send(.moveFavorite(from: f, to: to > f ? to - 1 : to))
                            }
                        }
                    }
                }

                if env.backend.updatesEnabled {
                    Section {
                        Button {
                            checking = true
                            Task {
                                checked = await env.backend.checkForUpdate()
                                checking = false
                            }
                        } label: {
                            HStack {
                                Text("업데이트 확인").foregroundStyle(Tokens.fg)
                                Spacer()
                                if checking {
                                    ProgressView()
                                } else if checked == .upToDate {
                                    Text("최신 버전").foregroundStyle(Tokens.muted)
                                } else if checked == .failed {
                                    Text("확인 실패").foregroundStyle(Tokens.muted)
                                }
                            }
                            .frame(minHeight: Tokens.touch)
                        }
                        .disabled(checking)
                    }
                }

                if case .authenticated = auth.state {
                    Section {
                        Button(role: .destructive) {
                            Task { await env.backend.logout() }
                        } label: {
                            Text("로그아웃")
                                .frame(maxWidth: .infinity, minHeight: Tokens.touch, alignment: .leading)
                        }
                        .accessibilityLabel("로그아웃")
                    }
                }

                Section {
                } footer: {
                    VStack(spacing: 6) {
                        Text("\(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "") (\(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "")) · \(Bundle.main.bundleIdentifier ?? "")")
                        if showDevLog, let err = env.backend.lastError {
                            Text(err).font(.system(size: 10, design: .monospaced))
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .textSelection(.enabled)
                }
            }
            .navigationTitle("설정")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("완료") { dismiss() }
                        .frame(minHeight: Tokens.touch)
                        .accessibilityLabel("설정 닫기")
                }
                if !favorites.state.isEmpty {
                    ToolbarItem(placement: .topBarLeading) {
                        EditButton()
                            .frame(minHeight: Tokens.touch)
                    }
                }
            }
        }
    }

    private func group(_ title: String, _ items: [Toggle2]) -> some View {
        Section(title) { ForEach(items) { row($0) } }
    }

    private func row(_ t: Toggle2) -> some View {
        Toggle(isOn: Binding(get: { layers.state[t.key] }, set: { layers.send(.setLayer(t.key, $0)) })) {
            VStack(alignment: .leading, spacing: 2) {
                Text(t.title)
                    .dgFont(.body)
                if let n = t.note {
                    Text(n)
                        .dgFont(.caption)
                        .foregroundStyle(Tokens.muted)
                }
            }
        }
        .frame(minHeight: Tokens.touch)
    }
}
