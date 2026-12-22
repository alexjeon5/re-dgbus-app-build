import SwiftUI
import UIKit
import AuthenticationServices

/// The original server without a usable token: sign in through Cloudflare Access in the system browser.
struct LoginView: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var auth: Store<AuthState>
    @StateObject private var runner = WebLoginRunner()
    @State private var failed = false

    var body: some View {
        VStack(spacing: 20) {
            Spacer()
            Image(systemName: "bus.fill").font(.system(size: 44)).foregroundStyle(Tokens.accent)
            if auth.state == .expired || failed {
                Text(failed ? "로그인하지 못했어" : "로그인이 만료됐어")
                    .dgFont(.body).foregroundStyle(Tokens.muted)
            }
            Button {
                guard !runner.isRunning else { return }
                Task {
                    if let ok = await runner.run(env.backend) {
                        failed = !ok
                    }
                }
            } label: {
                Text(auth.state == .expired ? "다시 연결" : "로그인")
                    .dgFont(.body, weight: .semibold)
                    .frame(maxWidth: 280, minHeight: Tokens.touch)
            }
            .disabled(runner.isRunning)
            .glassButtonStyle()
            Button("테스트 서버 사용") { env.backend.server.send(.setServer(.test)) }
                .dgFont(.body)
                .foregroundStyle(Tokens.accent)
                .frame(minHeight: Tokens.touch)
                .disabled(runner.isRunning)
            Spacer()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Tokens.bg)
    }
}

/// Shows the login page while the shared core waits for the token, and closes the page when it is there.
@MainActor
final class WebLoginRunner: NSObject, ObservableObject, ASWebAuthenticationPresentationContextProviding {
    @Published private(set) var isRunning = false
    private var closedByUser = false

    /// nil when the user closed the page.
    func run(_ backend: DgbusBackend) async -> Bool? {
        guard !isRunning else { return nil }
        isRunning = true
        closedByUser = false
        defer { isRunning = false }
        guard let url = await backend.beginLogin() else { return false }
        let wait = Task { await backend.awaitLogin() }
        // The page never calls back: the token comes from the transfer service.
        let session = ASWebAuthenticationSession(url: url, callbackURLScheme: "dgbus") { [weak self] _, _ in
            Task { @MainActor in
                // Closed right after signing in: the token may still be on its way.
                try? await Task.sleep(nanoseconds: 4_000_000_000)
                self?.closedByUser = true
                wait.cancel()
            }
        }
        session.presentationContextProvider = self
        session.prefersEphemeralWebBrowserSession = false
        guard session.start() else {
            wait.cancel()
            return false
        }
        let ok = await wait.value
        session.cancel()
        return ok ? true : (closedByUser ? nil : false)
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let activeScenes = scenes.filter { $0.activationState == .foregroundActive }
        if let window = activeScenes.compactMap({ $0.keyWindow ?? $0.windows.first }).first {
            return window
        }
        if let window = scenes.compactMap({ $0.keyWindow ?? $0.windows.first }).first {
            return window
        }
        if let scene = activeScenes.first ?? scenes.first {
            return UIWindow(windowScene: scene)
        }
        return ASPresentationAnchor()
    }
}
