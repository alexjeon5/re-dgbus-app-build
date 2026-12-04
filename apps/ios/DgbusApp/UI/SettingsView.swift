import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var theme: Store<ThemePref>
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var auth: Store<AuthState>
    @EnvironmentObject private var favorites: Store<[Favorite]>
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Picker("테마", selection: Binding(get: { theme.state }, set: { theme.send(.setTheme($0)) })) {
                    Text("시스템").tag(ThemePref.system)
                    Text("라이트").tag(ThemePref.light)
                    Text("다크").tag(ThemePref.dark)
                }
                .pickerStyle(.segmented)

                Section {
                    ForEach(favorites.state) { f in
                        HStack {
                            Circle().fill(Tokens.region(f.region)).frame(width: 10, height: 10)
                            Text(f.name)
                        }
                    }
                    .onDelete { idx in idx.map { favorites.state[$0].id }.forEach { favorites.send(.removeFavorite($0)) } }
                    .onMove { from, to in
                        if let f = from.first { favorites.send(.moveFavorite(from: f, to: to > f ? to - 1 : to)) }
                    }
                }

                if case .authenticated = auth.state {
                    Button("로그아웃", role: .destructive) { Task { await env.backend.logout() } }
                }

                Section {
                } footer: {
                    Text("\(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "") · \(Bundle.main.bundleIdentifier ?? "")")
                        .frame(maxWidth: .infinity)
                        .textSelection(.enabled)
                }
            }
            .navigationTitle("설정")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("완료") { dismiss() } }
                ToolbarItem(placement: .topBarLeading) { EditButton() }
            }
        }
    }
}
