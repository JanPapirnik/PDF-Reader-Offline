import AppKit
import PDFKit
import UniformTypeIdentifiers

// MARK: - Texty

let czech = Locale.preferredLanguages.first?.hasPrefix("cs") ?? false
func L(_ cs: String, _ en: String) -> String { czech ? cs : en }
let appName = L("PDF Čtečka", "PDF Reader")

func showError(_ text: String, in window: NSWindow? = nil) {
    let alert = NSAlert()
    alert.alertStyle = .warning
    alert.messageText = text
    if let window = window { alert.beginSheetModal(for: window) } else { alert.runModal() }
}

// MARK: - Uložené soubory (Stažené/PDF Čtečka)

enum Library {
    static var folder: URL {
        FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("PDF Čtečka", isDirectory: true)
    }

    static func list() -> [URL] {
        let files = (try? FileManager.default.contentsOfDirectory(
            at: folder, includingPropertiesForKeys: [.contentModificationDateKey, .fileSizeKey],
            options: .skipsHiddenFiles)) ?? []
        return files.filter { $0.pathExtension.lowercased() == "pdf" }
            .sorted { modified($0) > modified($1) }
    }

    static func modified(_ url: URL) -> Date {
        (try? url.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate ?? .distantPast
    }

    static func size(_ url: URL) -> Int {
        (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0
    }

    static func contains(_ url: URL) -> Bool {
        url.deletingLastPathComponent().standardizedFileURL.path == folder.standardizedFileURL.path
    }

    /// Existující soubor nikdy nepřepíše, přidá číslo.
    static func save(_ source: URL) throws {
        let fm = FileManager.default
        try fm.createDirectory(at: folder, withIntermediateDirectories: true)
        let base = source.deletingPathExtension().lastPathComponent
        var target = folder.appendingPathComponent(base + ".pdf")
        var n = 1
        while fm.fileExists(atPath: target.path) {
            target = folder.appendingPathComponent("\(base) (\(n)).pdf")
            n += 1
        }
        try fm.copyItem(at: source, to: target)
    }
}

// MARK: - Noční čtení

/// V nočním režimu obrátí barvy stránky: bílá -> tmavě šedá, černá -> světle šedá.
final class NightPage: PDFPage {
    static var night = UserDefaults.standard.bool(forKey: "night")

    override func draw(with box: PDFDisplayBox, to context: CGContext) {
        guard NightPage.night else {
            super.draw(with: box, to: context)
            return
        }
        // Celá oblast ořezu, aby to platilo i pro otočené stránky.
        let area = context.boundingBoxOfClipPath
        context.saveGState()
        context.setFillColor(CGColor(gray: 1, alpha: 1))
        context.fill(area)
        super.draw(with: box, to: context)
        context.restoreGState()
        context.saveGState()
        context.setBlendMode(.difference)
        context.setFillColor(CGColor(gray: 0.88, alpha: 1))
        context.fill(area)
        context.restoreGState()
    }
}

// MARK: - Okno čtečky

final class ReaderController: NSWindowController, NSWindowDelegate, PDFDocumentDelegate, NSMenuItemValidation {
    let url: URL
    private let pdfView = PDFView()
    private let pageButton = NSButton(title: "", target: nil, action: nil)
    private let nightButton = NSButton(title: "", target: nil, action: nil)
    private let saveButton = NSButton(title: "", target: nil, action: nil)
    private var positionKey: String { "page:\(url.lastPathComponent):\(Library.size(url))" }

    init(url: URL, document: PDFDocument) {
        self.url = url
        let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 900, height: 1000),
                              styleMask: [.titled, .closable, .miniaturizable, .resizable],
                              backing: .buffered, defer: false)
        super.init(window: window)
        window.isReleasedWhenClosed = false
        window.title = url.lastPathComponent
        window.representedURL = url
        window.minSize = NSSize(width: 480, height: 360)
        window.tabbingMode = .preferred
        window.delegate = self
        window.center()

        let bar = NSStackView(views: [pageButton, NSView(), nightButton, saveButton])
        bar.orientation = .horizontal
        bar.edgeInsets = NSEdgeInsets(top: 6, left: 12, bottom: 6, right: 12)
        for (button, action) in [(pageButton, #selector(goToPage(_:))),
                                 (nightButton, #selector(toggleNight(_:))),
                                 (saveButton, #selector(saveCopy(_:)))] {
            button.bezelStyle = .rounded
            button.target = self
            button.action = action
        }
        saveButton.title = L("Uložit", "Save")
        saveButton.isHidden = Library.contains(url)

        let content = NSView()
        for view in [bar, pdfView] as [NSView] {
            view.translatesAutoresizingMaskIntoConstraints = false
            content.addSubview(view)
        }
        NSLayoutConstraint.activate([
            bar.topAnchor.constraint(equalTo: content.topAnchor),
            bar.leadingAnchor.constraint(equalTo: content.leadingAnchor),
            bar.trailingAnchor.constraint(equalTo: content.trailingAnchor),
            bar.heightAnchor.constraint(equalToConstant: 40),
            pdfView.topAnchor.constraint(equalTo: bar.bottomAnchor),
            pdfView.leadingAnchor.constraint(equalTo: content.leadingAnchor),
            pdfView.trailingAnchor.constraint(equalTo: content.trailingAnchor),
            pdfView.bottomAnchor.constraint(equalTo: content.bottomAnchor)
        ])
        window.contentView = content

        document.delegate = self
        pdfView.displayMode = .singlePageContinuous
        pdfView.autoScales = true
        pdfView.document = document
        content.layoutSubtreeIfNeeded()
        go(to: UserDefaults.standard.integer(forKey: positionKey))
        applyNight()
        NotificationCenter.default.addObserver(self, selector: #selector(pageChanged(_:)),
                                               name: .PDFViewPageChanged, object: pdfView)
        pageChanged(nil)
        window.makeFirstResponder(pdfView)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) není podporováno") }

    func classForPage() -> AnyClass { NightPage.self }

    private var pageIndex: Int {
        guard let page = pdfView.currentPage, let document = pdfView.document else { return 0 }
        return document.index(for: page)
    }

    private func go(to index: Int) {
        guard let document = pdfView.document, document.pageCount > 0,
              let page = document.page(at: max(0, min(index, document.pageCount - 1))) else { return }
        pdfView.go(to: page)
    }

    @objc private func pageChanged(_ note: Notification?) {
        pageButton.title = "\(pageIndex + 1) / \(pdfView.document?.pageCount ?? 0)"
    }

    func applyNight() {
        nightButton.title = NightPage.night ? L("Den", "Day") : L("Noc", "Night")
        pdfView.backgroundColor = NSColor(white: NightPage.night ? 0.17 : 0.6, alpha: 1)
        // PDFView si vykreslené stránky pamatuje; nové vložení dokumentu je zahodí.
        let index = pageIndex, auto = pdfView.autoScales, scale = pdfView.scaleFactor
        let document = pdfView.document
        pdfView.document = nil
        pdfView.document = document
        if auto { pdfView.autoScales = true } else { pdfView.scaleFactor = scale }
        go(to: index)
    }

    @objc func toggleNight(_ sender: Any?) {
        NightPage.night.toggle()
        UserDefaults.standard.set(NightPage.night, forKey: "night")
        AppDelegate.shared.readers.forEach { $0.applyNight() }
    }

    @objc func saveCopy(_ sender: Any?) {
        guard let window = window else { return }
        do {
            try Library.save(url)
            saveButton.title = L("Uloženo", "Saved")
            saveButton.isEnabled = false
            AppDelegate.shared.library.reload()
        } catch {
            showError(L("Uložení se nezdařilo: ", "Could not save: ") + error.localizedDescription, in: window)
        }
    }

    @objc func goToPage(_ sender: Any?) {
        guard let window = window, let count = pdfView.document?.pageCount, count > 0 else { return }
        let alert = NSAlert()
        alert.messageText = L("Přejít na stranu (1–\(count))", "Go to page (1–\(count))")
        let field = NSTextField(frame: NSRect(x: 0, y: 0, width: 220, height: 24))
        alert.accessoryView = field
        alert.addButton(withTitle: "OK")
        alert.addButton(withTitle: L("Zrušit", "Cancel"))
        alert.window.initialFirstResponder = field
        alert.beginSheetModal(for: window) { [weak self] response in
            if response == .alertFirstButtonReturn, let page = Int(field.stringValue) {
                self?.go(to: page - 1)
            }
        }
    }

    @objc func zoomInPage(_ sender: Any?) { pdfView.zoomIn(sender) }
    @objc func zoomOutPage(_ sender: Any?) { pdfView.zoomOut(sender) }
    @objc func zoomToFit(_ sender: Any?) { pdfView.autoScales = true }

    func validateMenuItem(_ item: NSMenuItem) -> Bool {
        if item.action == #selector(saveCopy(_:)) { return !saveButton.isHidden && saveButton.isEnabled }
        if item.action == #selector(toggleNight(_:)) { item.state = NightPage.night ? .on : .off }
        return true
    }

    func rememberPage() { UserDefaults.standard.set(pageIndex, forKey: positionKey) }

    func windowWillClose(_ notification: Notification) {
        rememberPage()
        AppDelegate.shared.closed(self)
    }
}

// MARK: - Okno se seznamem

final class LibraryController: NSWindowController, NSTableViewDataSource, NSTableViewDelegate {
    private var files: [URL] = []
    private let table = NSTableView()
    private let empty = NSTextField(wrappingLabelWithString: L(
        "Zatím nemáte uložené žádné PDF.\n\nOtevřete soubor a klikněte na Uložit.",
        "You have no saved PDFs yet.\n\nOpen a file and click Save."))

    init() {
        let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 560, height: 480),
                              styleMask: [.titled, .closable, .miniaturizable, .resizable],
                              backing: .buffered, defer: false)
        super.init(window: window)
        window.isReleasedWhenClosed = false
        window.title = appName
        window.minSize = NSSize(width: 360, height: 280)
        window.tabbingMode = .disallowed
        window.center()

        for (id, title, width) in [("name", L("Název", "Name"), 300), ("size", L("Velikost", "Size"), 80),
                                   ("date", L("Uloženo", "Saved"), 130)] {
            let column = NSTableColumn(identifier: NSUserInterfaceItemIdentifier(id))
            column.title = title
            column.width = CGFloat(width)
            table.addTableColumn(column)
        }
        table.dataSource = self
        table.delegate = self
        table.usesAlternatingRowBackgroundColors = true
        table.target = self
        table.doubleAction = #selector(openSelected(_:))
        let menu = NSMenu()
        for (title, action) in [(L("Otevřít", "Open"), #selector(openSelected(_:))),
                                (L("Sdílet…", "Share…"), #selector(shareSelected(_:))),
                                (L("Zobrazit ve Finderu", "Show in Finder"), #selector(revealSelected(_:))),
                                (L("Přesunout do koše", "Move to Trash"), #selector(trashSelected(_:)))] {
            menu.addItem(withTitle: title, action: action, keyEquivalent: "").target = self
        }
        table.menu = menu

        let scroll = NSScrollView()
        scroll.documentView = table
        scroll.hasVerticalScroller = true
        empty.alignment = .center
        empty.textColor = .secondaryLabelColor
        let open = NSButton(title: L("Otevřít PDF", "Open PDF"), target: nil,
                            action: #selector(AppDelegate.openDocument(_:)))
        open.bezelStyle = .rounded
        open.keyEquivalent = "\r"

        let content = NSView()
        for view in [scroll, empty, open] as [NSView] {
            view.translatesAutoresizingMaskIntoConstraints = false
            content.addSubview(view)
        }
        NSLayoutConstraint.activate([
            scroll.topAnchor.constraint(equalTo: content.topAnchor),
            scroll.leadingAnchor.constraint(equalTo: content.leadingAnchor),
            scroll.trailingAnchor.constraint(equalTo: content.trailingAnchor),
            scroll.bottomAnchor.constraint(equalTo: open.topAnchor, constant: -12),
            empty.centerXAnchor.constraint(equalTo: scroll.centerXAnchor),
            empty.centerYAnchor.constraint(equalTo: scroll.centerYAnchor),
            empty.widthAnchor.constraint(lessThanOrEqualTo: scroll.widthAnchor, constant: -40),
            open.centerXAnchor.constraint(equalTo: content.centerXAnchor),
            open.bottomAnchor.constraint(equalTo: content.bottomAnchor, constant: -12)
        ])
        window.contentView = content
        reload()
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) není podporováno") }

    func reload() {
        files = Library.list()
        table.reloadData()
        empty.isHidden = !files.isEmpty
    }

    /// Řádek pod kurzorem při pravém kliknutí, jinak vybraný.
    private var selected: URL? {
        let row = table.clickedRow >= 0 ? table.clickedRow : table.selectedRow
        return files.indices.contains(row) ? files[row] : nil
    }

    @objc private func openSelected(_ sender: Any?) {
        if let url = selected { AppDelegate.shared.open(url) }
    }

    @objc private func shareSelected(_ sender: Any?) {
        guard let url = selected, let row = files.firstIndex(of: url) else { return }
        NSSharingServicePicker(items: [url]).show(relativeTo: table.rect(ofRow: row), of: table, preferredEdge: .maxY)
    }

    @objc private func revealSelected(_ sender: Any?) {
        if let url = selected { NSWorkspace.shared.activateFileViewerSelecting([url]) }
    }

    @objc private func trashSelected(_ sender: Any?) {
        guard let url = selected else { return }
        do {
            try FileManager.default.trashItem(at: url, resultingItemURL: nil)
        } catch {
            showError(L("Soubor se nepodařilo smazat.", "Could not delete the file."), in: window)
        }
        reload()
    }

    func numberOfRows(in tableView: NSTableView) -> Int { files.count }

    func tableView(_ tableView: NSTableView, viewFor column: NSTableColumn?, row: Int) -> NSView? {
        let url = files[row]
        let text: String
        switch column?.identifier.rawValue {
        case "size":
            text = ByteCountFormatter.string(fromByteCount: Int64(Library.size(url)), countStyle: .file)
        case "date":
            text = DateFormatter.localizedString(from: Library.modified(url), dateStyle: .medium, timeStyle: .none)
        default:
            text = url.lastPathComponent
        }
        let label = NSTextField(labelWithString: text)
        label.lineBreakMode = .byTruncatingMiddle
        return label
    }
}

// MARK: - Aplikace

final class AppDelegate: NSObject, NSApplicationDelegate {
    static let shared = AppDelegate()
    private(set) lazy var library = LibraryController()
    private(set) var readers: [ReaderController] = []

    func applicationWillFinishLaunching(_ notification: Notification) { buildMenu() }

    func applicationDidFinishLaunching(_ notification: Notification) {
        if readers.isEmpty { showLibrary(nil) }
        NSApp.activate(ignoringOtherApps: true)
    }

    func application(_ application: NSApplication, open urls: [URL]) { urls.forEach(open) }

    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        if !flag { showLibrary(nil) }
        return true
    }

    func applicationDidBecomeActive(_ notification: Notification) { library.reload() }

    func applicationWillTerminate(_ notification: Notification) { readers.forEach { $0.rememberPage() } }

    @objc func showLibrary(_ sender: Any?) {
        library.reload()
        library.showWindow(nil)
        library.window?.makeKeyAndOrderFront(nil)
    }

    @objc func openDocument(_ sender: Any?) {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.pdf]
        panel.allowsMultipleSelection = true
        if panel.runModal() == .OK { panel.urls.forEach(open) }
    }

    func open(_ url: URL) {
        if let existing = readers.first(where: { $0.url == url }) {
            existing.window?.makeKeyAndOrderFront(nil)
            return
        }
        guard let document = PDFDocument(url: url) else {
            showError(L("Soubor nelze otevřít. Může být poškozený.", "Cannot open this file. It may be damaged."))
            return
        }
        guard unlock(document, name: url.lastPathComponent) else { return }
        let reader = ReaderController(url: url, document: document)
        readers.append(reader)
        reader.showWindow(nil)
        reader.window?.makeKeyAndOrderFront(nil)
    }

    private func unlock(_ document: PDFDocument, name: String) -> Bool {
        var wrong = false
        while document.isLocked {
            let alert = NSAlert()
            alert.messageText = wrong ? L("Nesprávné heslo, zkuste to znovu", "Wrong password, try again")
                                      : L("PDF je chráněné heslem", "This PDF is password-protected")
            alert.informativeText = name
            let field = NSSecureTextField(frame: NSRect(x: 0, y: 0, width: 240, height: 24))
            field.placeholderString = L("Heslo", "Password")
            alert.accessoryView = field
            alert.addButton(withTitle: L("Otevřít", "Open"))
            alert.addButton(withTitle: L("Zrušit", "Cancel"))
            alert.window.initialFirstResponder = field
            guard alert.runModal() == .alertFirstButtonReturn else { return false }
            wrong = !document.unlock(withPassword: field.stringValue)
        }
        return true
    }

    func closed(_ reader: ReaderController) {
        readers.removeAll { $0 === reader }
        if readers.isEmpty { showLibrary(nil) }
    }

    private func buildMenu() {
        let main = NSMenu()
        func menu(_ title: String, _ items: [(String, Selector, String)?]) -> NSMenu {
            let sub = NSMenu(title: title)
            for item in items {
                if let (name, action, key) = item {
                    sub.addItem(withTitle: name, action: action, keyEquivalent: key)
                } else {
                    sub.addItem(.separator())
                }
            }
            let holder = NSMenuItem()
            holder.submenu = sub
            main.addItem(holder)
            return sub
        }
        _ = menu(appName, [
            (L("O aplikaci ", "About ") + appName, #selector(NSApplication.orderFrontStandardAboutPanel(_:)), ""),
            nil,
            (L("Skrýt ", "Hide ") + appName, #selector(NSApplication.hide(_:)), "h"),
            (L("Ukončit ", "Quit ") + appName, #selector(NSApplication.terminate(_:)), "q")])
        _ = menu(L("Soubor", "File"), [
            (L("Otevřít…", "Open…"), #selector(openDocument(_:)), "o"),
            (L("Uložené soubory", "Saved Files"), #selector(showLibrary(_:)), "l"),
            nil,
            (L("Uložit kopii", "Save Copy"), #selector(ReaderController.saveCopy(_:)), "s"),
            (L("Zavřít", "Close"), #selector(NSWindow.performClose(_:)), "w")])
        _ = menu(L("Úpravy", "Edit"), [
            (L("Kopírovat", "Copy"), #selector(NSText.copy(_:)), "c"),
            (L("Vložit", "Paste"), #selector(NSText.paste(_:)), "v"),
            (L("Vybrat vše", "Select All"), #selector(NSText.selectAll(_:)), "a")])
        let view = menu(L("Zobrazení", "View"), [
            (L("Přiblížit", "Zoom In"), #selector(ReaderController.zoomInPage(_:)), "+"),
            (L("Oddálit", "Zoom Out"), #selector(ReaderController.zoomOutPage(_:)), "-"),
            (L("Přizpůsobit oknu", "Zoom to Fit"), #selector(ReaderController.zoomToFit(_:)), "0"),
            nil,
            (L("Přejít na stranu…", "Go to Page…"), #selector(ReaderController.goToPage(_:)), "g"),
            (L("Noční čtení", "Night Reading"), #selector(ReaderController.toggleNight(_:)), "n"),
            nil])
        let full = view.addItem(withTitle: L("Celá obrazovka", "Full Screen"),
                                action: #selector(NSWindow.toggleFullScreen(_:)), keyEquivalent: "f")
        full.keyEquivalentModifierMask = [.command, .control]
        NSApp.windowsMenu = menu(L("Okno", "Window"), [
            (L("Minimalizovat", "Minimize"), #selector(NSWindow.performMiniaturize(_:)), "m")])
        NSApp.mainMenu = main
    }
}

let app = NSApplication.shared
app.delegate = AppDelegate.shared
app.setActivationPolicy(.regular)
app.run()
