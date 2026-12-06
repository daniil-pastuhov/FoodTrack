import SwiftUI

/// Settings › How it works: a short, static page on the scanner's modes, reminders, the shopping
/// list and staples, the ways to get a recipe and where the data is. It stores nothing and calls
/// nothing; the recipe part only points to "How recipes work" in Recipe settings, which knows what
/// this device and build offer. Android: `HelpScreen`, the same sections in the same order.
struct HelpView: View {
    /// One topic: an optional title (a scanner mode's own name where there is one) and its text.
    private struct Topic {
        let title: String?
        let body: String
    }

    private struct HelpSection {
        let header: String
        var intro: String? = nil
        let topics: [Topic]
        var footer: String? = nil
    }

    private static let maxWidth: CGFloat = 640

    private var sections: [HelpSection] {
        [
            HelpSection(
                header: L10n.helpAddingHeader,
                intro: L10n.helpAddingIntro,
                topics: [
                    Topic(title: L10n.scanModeBarcode, body: L10n.helpBarcodeBody),
                    Topic(title: L10n.scanModeDateOcr, body: L10n.helpDateBody),
                    Topic(title: L10n.scanModePhoto, body: L10n.helpPhotoBody),
                    Topic(title: L10n.scanModeBatch, body: L10n.helpBatchBody),
                    Topic(title: L10n.scanModeReceipt, body: L10n.helpReceiptBody),
                    Topic(title: L10n.helpByHandTitle, body: L10n.helpByHandBody)
                ]
            ),
            HelpSection(
                header: L10n.helpDatesHeader,
                topics: [
                    Topic(title: L10n.helpRemindersTitle, body: L10n.helpRemindersBody),
                    Topic(title: L10n.helpSoonTitle, body: L10n.helpSoonBody),
                    Topic(title: L10n.helpUseOneTitle, body: L10n.helpUseOneBody)
                ]
            ),
            HelpSection(
                header: L10n.helpShoppingHeader,
                topics: [
                    Topic(title: L10n.helpShoppingTitle, body: L10n.helpShoppingBody),
                    Topic(title: L10n.staplesTitle, body: L10n.helpStaplesBody)
                ]
            ),
            HelpSection(
                header: L10n.helpRecipesHeader,
                intro: L10n.helpRecipesIntro,
                topics: [
                    Topic(title: L10n.recipeSharePrompt, body: L10n.helpRecipePromptBody),
                    Topic(title: L10n.helpRecipeDeviceTitle, body: L10n.helpRecipeDeviceBody),
                    Topic(title: L10n.helpRecipePacksTitle, body: L10n.helpRecipePacksBody),
                    Topic(title: L10n.helpRecipeImportTitle, body: L10n.helpRecipeImportBody),
                    Topic(title: L10n.helpRecipeCastTitle, body: L10n.helpRecipeCastBody)
                ],
                footer: L10n.helpRecipesMore
            ),
            HelpSection(
                header: L10n.helpDataHeader,
                topics: [
                    Topic(title: nil, body: L10n.settingsBackupDesc),
                    Topic(title: nil, body: L10n.helpDataSent)
                ]
            )
        ]
    }

    var body: some View {
        List {
            ForEach(Array(sections.enumerated()), id: \.offset) { index, section in
                SectionHeader(section.header)
                    .padding(.top, index == 0 ? LarderSpace.s1 : LarderSpace.s4)
                    .plainRow()
                if let intro = section.intro {
                    Text(intro)
                        .larderFont(.body)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.bottom, LarderSpace.s2)
                        .plainRow()
                }
                ForEach(Array(section.topics.enumerated()), id: \.offset) { topicIndex, topic in
                    topicRow(topic)
                        .larderGroupRow(LarderGroupPosition(index: topicIndex, count: section.topics.count))
                }
                if let footer = section.footer {
                    Text(footer)
                        .larderFont(.bodySm)
                        .foregroundStyle(LarderColor.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.top, LarderSpace.s2)
                        .padding(.horizontal, LarderSpace.s2)
                        .plainRow()
                }
            }
            Color.clear
                .frame(height: LarderSpace.s8)
                .plainRow()
                .accessibilityHidden(true)
        }
        .larderList()
        .frame(maxWidth: Self.maxWidth)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LarderColor.background)
        .navigationTitle(L10n.helpTitle)
        .navigationBarTitleDisplayMode(.inline)
        .shellChromeEffect(hideNav: true)
    }

    private func topicRow(_ topic: Topic) -> some View {
        VStack(alignment: .leading, spacing: LarderSpace.s1) {
            if let title = topic.title {
                Text(title)
                    .larderFont(.titleSm)
                    .foregroundStyle(LarderColor.onSurface)
            }
            Text(topic.body)
                .larderFont(.body)
                .foregroundStyle(topic.title == nil ? LarderColor.onSurface : LarderColor.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(LarderSpace.s4)
        .accessibilityElement(children: .combine)
    }
}

private extension View {
    /// A row outside the groups: no inset, separator or background of its own.
    func plainRow() -> some View {
        listRowInsets(EdgeInsets(top: 0, leading: LarderSpace.s4, bottom: 0, trailing: LarderSpace.s4))
            .listRowSeparator(.hidden)
            .listRowBackground(Color.clear)
    }
}
