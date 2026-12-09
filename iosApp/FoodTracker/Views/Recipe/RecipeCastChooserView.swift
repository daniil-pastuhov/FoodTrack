import SwiftUI
import UIKit

/// "Choose a screen": the app's own chooser for Google Cast devices (never Google's stock dialog
/// or GCKUICastButton), opened by "Show on the big screen" when no screen is connected and Google
/// Cast is on. Discovery runs only while it is open (RecipeCastDeviceSession; the first time, iOS
/// asks for Local Network access over it). Searching, the devices by name, nothing found, and local
/// network access refused, each with a way on; picking a device connects to it, nothing connects
/// by itself.
struct RecipeCastChooserSheet: View {
    let chooser: RecipeCastDeviceSession.Chooser
    let onChoose: (RecipeCastDevice) -> Void
    let onCancel: () -> Void

    @Environment(\.scenePhase) private var scenePhase

    /// While the system's Local Network alert is up the app is inactive and a browse may already
    /// read as refused (TN3179): "refused" is said only once the app is active again.
    private var status: RecipeCastDeviceSession.Chooser.Status {
        chooser.status == .refused && scenePhase != .active ? .searching : chooser.status
    }

    var body: some View {
        LarderSheet(L10n.recipeCastChoose) {
            if let failed = chooser.failed {
                LarderCallout(.error, message: L10n.recipeCastFailed(failed.name))
            }
            switch status {
            case .searching:
                searching
            case .devices:
                LarderGroup {
                    ForEach(chooser.devices) { device in
                        deviceRow(device)
                    }
                }
            case .noneFound:
                note(L10n.recipeCastNoneFound)
            case .refused:
                LarderCallout(
                    .warning,
                    icon: .wifiOff,
                    message: L10n.recipeCastLocalNetworkOff,
                    actionTitle: L10n.cameraOffOpenSettings,
                    action: {
                        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                    }
                )
            }
            if let connecting = chooser.connecting {
                HStack(spacing: LarderSpace.s3) {
                    ProgressView()
                    Text(L10n.recipeCastConnecting(connecting.name))
                        .larderFont(.body)
                        .foregroundStyle(LarderColor.onSurface)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .accessibilityElement(children: .combine)
            }
            LarderButton(L10n.cancelButton, variant: .text, action: onCancel)
                .frame(maxWidth: .infinity, alignment: .trailing)
        }
    }

    private var searching: some View {
        HStack(spacing: LarderSpace.s3) {
            ProgressView()
            Text(L10n.recipeCastSearching)
                .larderFont(.body)
                .foregroundStyle(LarderColor.onSurfaceVariant)
        }
        .frame(minHeight: LarderSize.touch)
        .accessibilityElement(children: .combine)
    }

    private func note(_ text: String) -> some View {
        Text(text)
            .larderFont(.body)
            .foregroundStyle(LarderColor.onSurfaceVariant)
            .fixedSize(horizontal: false, vertical: true)
    }

    private func deviceRow(_ device: RecipeCastDevice) -> some View {
        let connecting = chooser.connecting == device
        return LarderListItem(device.name, onTap: chooser.connecting == nil ? { onChoose(device) } : nil) {
            LarderIcon(.cast).foregroundStyle(LarderColor.primary).accessibilityHidden(true)
        } trailing: {
            if connecting { ProgressView() }
        }
        .opacity(chooser.connecting != nil && !connecting ? 0.5 : 1)
    }
}

#Preview("Devices") {
    RecipeCastChooserSheet(
        chooser: .init(devices: [.init(id: "1", name: "Living room TV"), .init(id: "2", name: "Kitchen")]),
        onChoose: { _ in }, onCancel: {}
    )
}

#Preview("Connecting") {
    RecipeCastChooserSheet(
        chooser: .init(devices: [.init(id: "1", name: "Living room TV"), .init(id: "2", name: "Kitchen")], connecting: .init(id: "1", name: "Living room TV")),
        onChoose: { _ in }, onCancel: {}
    )
}

#Preview("None found") {
    RecipeCastChooserSheet(chooser: .init(searchedLong: true), onChoose: { _ in }, onCancel: {})
}

#Preview("Refused") {
    RecipeCastChooserSheet(chooser: .init(localNetworkDenied: true), onChoose: { _ in }, onCancel: {})
}
