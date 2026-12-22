import SwiftUI
import UIKit

/// Full screen: the new version, what changed, install or later.
struct UpdateView: View {
    let update: AppUpdateUi
    let onLater: () -> Void
    @State private var failed = false

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    Image(systemName: "bus.fill")
                        .font(.system(size: 26))
                        .foregroundStyle(Tokens.signFg)
                        .frame(width: 56, height: 56)
                        .background(Tokens.sign, in: RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous))
                        .accessibilityHidden(true)
                    Text("새 버전이 나왔어요")
                        .dgFont(.title, weight: .bold)
                        .foregroundStyle(Tokens.fg)
                        .padding(.top, 12)
                        .accessibilityAddTraits(.isHeader)
                    Text(update.versionName)
                        .dgFont(.body).foregroundStyle(Tokens.muted)
                    if !update.notes.isEmpty {
                        Text("바뀐 점")
                            .dgFont(.headline, weight: .semibold)
                            .foregroundStyle(Tokens.fg)
                            .padding(.top, 20)
                            .accessibilityAddTraits(.isHeader)
                        ForEach(Array(update.notes.enumerated()), id: \.offset) { _, note in
                            HStack(alignment: .firstTextBaseline, spacing: 10) {
                                Circle().fill(Tokens.accent).frame(width: 5, height: 5)
                                    .alignmentGuide(.firstTextBaseline) { $0[.bottom] + 3 }
                                Text(note).dgFont(.body).foregroundStyle(Tokens.fg)
                            }
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.top, 48)
            }
            if failed {
                Text("설치를 열지 못했어요")
                    .dgFont(.footnote).foregroundStyle(Tokens.err)
                    .padding(.top, 12)
            }
            Button { Task { failed = !(await AppInstaller.install(update)) } } label: {
                Text("업데이트")
                    .dgFont(.body, weight: .semibold)
                    .foregroundStyle(Tokens.onAccent)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(Tokens.accent, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
            }
            .buttonStyle(.pressable)
            .padding(.top, 12)
            Button(action: onLater) {
                Text("나중에")
                    .dgFont(.body)
                    .foregroundStyle(Tokens.fg)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.pressable)
            .padding(.top, 4)
        }
        .padding(.horizontal, 24)
        .padding(.bottom, 12)
        .frame(maxWidth: 480)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Tokens.bg)
    }
}

/// iOS cannot install by itself. Inside LiveContainer its own installer gets the manifest; anywhere else the IPA
/// opens in Safari, for the sideloading tool.
@MainActor
enum AppInstaller {
    static func install(_ update: AppUpdateUi) async -> Bool {
        if getenv("LC_HOME_PATH") != nil, let url = liveContainerUrl(manifest: update.manifestUrl, scheme: liveContainerScheme),
           await UIApplication.shared.open(url) {
            return true
        }
        guard let ipa = URL(string: update.ipaUrl) else { return false }
        return await UIApplication.shared.open(ipa)
    }

    /// `install?url=` does nothing while an app is running in LiveContainer; `open-web-page` restarts it and then
    /// hands the itms-services link to its installer.
    static func liveContainerUrl(manifest: String, scheme: String) -> URL? {
        let plain = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))
        guard let address = manifest.addingPercentEncoding(withAllowedCharacters: plain) else { return nil }
        let link = Data("itms-services://?action=download-manifest&url=\(address)".utf8).base64EncodedString()
        return link.addingPercentEncoding(withAllowedCharacters: plain).flatMap { URL(string: "\(scheme)://open-web-page?url=\($0)") }
    }

    /// A second LiveContainer has a scheme of its own (`livecontainer2`...); LiveContainer adds it to `NSUserDefaults`.
    private static var liveContainerScheme: String {
        let selector = NSSelectorFromString("lcAppUrlScheme")
        let defaults: AnyObject = UserDefaults.self
        guard defaults.responds(to: selector),
              let scheme = defaults.perform(selector)?.takeUnretainedValue() as? String, !scheme.isEmpty else { return "livecontainer" }
        return scheme
    }
}
