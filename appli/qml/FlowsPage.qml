import QtCore
import QtQuick
import QtQuick.Controls as QQC2
import QtQuick.Dialogs
import QtQuick.Layouts

// "Automations" page: the list of flows (built-in attack loops and the ones you made) on the left, the
// editor of the selected flow on the right (narrow window: one at a time). Everything is saved on the
// spot in the app's settings and loaded again at the next start. For now this only edits the saved
// flows: running them comes in the next phase. The page does not depend on Kirigami.
Item {
    id: page

    readonly property color noir: "#000000"
    readonly property color carte: "#0a0a0a"
    readonly property color bord: "#3a0a55"
    readonly property color violet: "#61008a"
    readonly property color violetClair: "#c79be0"
    readonly property color texte: "#eeeeee"
    readonly property color doux: "#9a8aa6"
    readonly property color rouge: "#ff6b6b"
    readonly property color vert: "#7fd18b"
    readonly property color champ: "#0a0a0a"

    readonly property bool etroit: width < 760
    property string selectedId: ""
    property string vue: "list"            // narrow window only: "list" or "edit"
    property var current: null
    property var ouvertes: ({})            // ids of the steps shown open
    property bool sauveEnAttente: false
    property var avancees: ({})            // ids of the steps whose advanced options are shown

    // what the main window plugs in: is the bot running, start a flow alone, stop, and the engine's log lines
    property bool running: false
    signal runRequested(string id)
    signal stopRequested()
    property bool followLog: true
    ListModel { id: logModel }
    function ajouterLigne(l) {
        const i = l.indexOf("[flow] ")
        if (i < 0) return
        logModel.append({ ligne: l.substring(0, i) + l.substring(i + 7) })
        while (logModel.count > 100) logModel.remove(0)
    }
    function logCount() { return logModel.count }
    function logFirst() { return logModel.count ? logModel.get(0).ligne : "" }
    // The flows as base64 of their UTF-8 JSON: what the bot receives on its command line (--flux).
    function exporterFlux() {
        const s = unescape(encodeURIComponent(fm.toJsonCompact()))
        const A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        let out = ""
        for (let i = 0; i < s.length; i += 3) {
            const a = s.charCodeAt(i), b = i + 1 < s.length ? s.charCodeAt(i + 1) : 0, c = i + 2 < s.length ? s.charCodeAt(i + 2) : 0
            const n = (a << 16) | (b << 8) | c
            out += A[(n >> 18) & 63] + A[(n >> 12) & 63] + (i + 1 < s.length ? A[(n >> 6) & 63] : "=") + (i + 2 < s.length ? A[n & 63] : "=")
        }
        return out
    }

    function ouvrir(id) { selectedId = id; vue = "edit"; ouvertes = ({}); refresh() }

    // ------------------------------------------------------------ data
    Settings {
        id: stock
        category: "automations"
        property string flowsJson: ""
    }

    FlowModel { id: fm }

    Connections {
        target: fm
        function onFlowsChanged() { page.refresh() }
        function onModified() { page.sauveEnAttente = true; sauvegarde.restart() }
    }

    Timer {
        id: sauvegarde
        interval: 400
        onTriggered: page.sauver()
    }

    function sauver() {
        if (!sauveEnAttente) return
        stock.flowsJson = fm.toJson()
        sauveEnAttente = false
    }

    Component.onCompleted: {
        const neuf = fm.load(stock.flowsJson)
        if (neuf || stock.flowsJson === "") { sauveEnAttente = true; sauver() }
        if (fm.flows.length > 0) selectedId = fm.flows[0].id
        current = fm.flow(selectedId)
        listeLoader.active = true
        editeurLoader.active = true
    }
    Component.onDestruction: sauver()

    // Rebuild both panes from the data (after any change of structure), keeping the scroll position.
    function refresh() { Qt.callLater(doRefresh) }
    function doRefresh() {
        current = fm.flow(selectedId)
        if (current === null && fm.flows.length > 0) { selectedId = fm.flows[0].id; current = fm.flows[0] }
        if (current === null) vue = "list"
        const y = flickEditeur.contentY, yl = flickListe.contentY
        listeLoader.active = false
        editeurLoader.active = false
        listeLoader.active = true
        editeurLoader.active = true
        Qt.callLater(() => {
            flickEditeur.contentY = Math.max(0, Math.min(y, Math.max(0, flickEditeur.contentHeight - flickEditeur.height)))
            flickListe.contentY = Math.max(0, Math.min(yl, Math.max(0, flickListe.contentHeight - flickListe.height)))
        })
    }
    // only the list (a name changed): keeps the editor and its focus
    function refreshListe() { Qt.callLater(() => { const y = flickListe.contentY; listeLoader.active = false; listeLoader.active = true; Qt.callLater(() => flickListe.contentY = y) }) }

    // ------------------------------------------------------------ small building blocks
    component Cap: QQC2.Label {
        color: page.doux
        font.pixelSize: 12
        wrapMode: Text.Wrap
        Layout.fillWidth: true
    }
    component Section: QQC2.Label {
        color: page.doux
        font.pixelSize: 12
        font.capitalization: Font.AllUppercase
        font.letterSpacing: 1
        Layout.topMargin: 18
        Layout.leftMargin: 4
    }
    component Card: Rectangle {
        default property alias contenu: colonne.data
        Layout.fillWidth: true
        radius: 10
        color: page.carte
        border.color: page.bord
        implicitHeight: colonne.implicitHeight + 24
        ColumnLayout {
            id: colonne
            anchors.fill: parent
            anchors.margins: 12
            spacing: 10
        }
    }
    component Btn: QQC2.Button {
        id: b
        property bool principal: false
        property color encre: "#ffffff"
        implicitHeight: 38
        leftPadding: 14
        rightPadding: 14
        contentItem: QQC2.Label {
            text: b.text
            color: b.enabled ? b.encre : page.doux
            font.bold: b.principal
            horizontalAlignment: Text.AlignHCenter
            verticalAlignment: Text.AlignVCenter
        }
        background: Rectangle {
            radius: 10
            opacity: b.enabled ? 1 : 0.5
            color: b.principal ? (b.hovered ? "#7a10ab" : page.violet) : (b.hovered ? "#14001f" : page.noir)
            border.color: b.principal ? page.violet : page.bord
        }
    }
    component Chip: Rectangle {
        property alias text: t.text
        property color encre: page.doux
        implicitWidth: t.implicitWidth + 16
        implicitHeight: 20
        radius: 8
        color: page.noir
        border.color: encre
        QQC2.Label { id: t; anchors.centerIn: parent; color: parent.encre; font.pixelSize: 11 }
    }
    component Sw: QQC2.Switch {
        id: sw
        contentItem: QQC2.Label {
            text: sw.text
            color: page.texte
            leftPadding: sw.indicator.width + 8
            verticalAlignment: Text.AlignVCenter
            wrapMode: Text.Wrap
        }
        indicator: Rectangle {
            implicitWidth: 40
            implicitHeight: 22
            x: sw.leftPadding
            y: (sw.height - height) / 2
            radius: 11
            color: sw.checked ? page.violet : "#2b1838"
            Rectangle {
                x: sw.checked ? parent.width - width - 3 : 3
                y: 3
                width: 16
                height: 16
                radius: 8
                color: sw.checked ? "#ffffff" : page.doux
            }
        }
    }
    component Fld: QQC2.TextField {
        id: f
        Layout.fillWidth: true
        color: "#ffffff"
        selectByMouse: true
        placeholderTextColor: "#5f5068"
        leftPadding: 10
        rightPadding: 10
        Component.onCompleted: cursorPosition = 0
        background: Rectangle {
            radius: 8
            color: page.champ
            border.color: f.activeFocus ? page.violetClair : page.violet
        }
    }
    // a drop-down; options = [{text, value}], current = value
    component Pick: QQC2.ComboBox {
        id: pk
        property var options: []
        property string valeur: ""
        signal chosen(string v)
        Layout.fillWidth: true
        implicitHeight: 38
        model: options.map(o => o.text)
        currentIndex: { for (let i = 0; i < options.length; i++) if (options[i].value === valeur) return i; return options.length ? 0 : -1 }
        displayText: options.length ? (currentIndex >= 0 ? options[currentIndex].text : "") : "(nothing to choose)"
        onActivated: i => { if (i >= 0 && i < options.length) chosen(options[i].value) }
        contentItem: QQC2.Label {
            leftPadding: 10
            rightPadding: 28
            text: pk.displayText
            color: "#ffffff"
            elide: Text.ElideRight
            verticalAlignment: Text.AlignVCenter
        }
        indicator: QQC2.Label {
            x: pk.width - width - 10
            y: (pk.height - height) / 2
            text: "\u25be"
            color: page.violetClair
        }
        background: Rectangle {
            radius: 8
            color: page.champ
            border.color: pk.activeFocus || pk.popup.visible ? page.violetClair : page.violet
        }
        delegate: QQC2.ItemDelegate {
            id: d
            required property int index
            required property string modelData
            width: pk.width
            highlighted: pk.highlightedIndex === index
            contentItem: QQC2.Label {
                text: d.modelData
                color: "#ffffff"
                elide: Text.ElideRight
                verticalAlignment: Text.AlignVCenter
            }
            background: Rectangle { color: d.highlighted ? page.violet : page.carte }
        }
        popup: QQC2.Popup {
            y: pk.height + 2
            width: pk.width
            implicitHeight: Math.min(contentItem.implicitHeight + 2, 320)
            padding: 1
            contentItem: ListView {
                clip: true
                implicitHeight: contentHeight
                model: pk.popup.visible ? pk.delegateModel : null
                currentIndex: pk.highlightedIndex
                QQC2.ScrollIndicator.vertical: QQC2.ScrollIndicator {}
            }
            background: Rectangle { radius: 8; color: page.carte; border.color: page.violet }
        }
    }
    component Sld: QQC2.Slider {
        id: s
        Layout.fillWidth: true
        background: Rectangle {
            x: s.leftPadding
            y: s.topPadding + s.availableHeight / 2 - 2
            width: s.availableWidth
            height: 4
            radius: 2
            color: "#1c0029"
            Rectangle { width: s.visualPosition * parent.width; height: 4; radius: 2; color: page.violet }
        }
        handle: Rectangle {
            x: s.leftPadding + s.visualPosition * (s.availableWidth - width)
            y: s.topPadding + (s.availableHeight - height) / 2
            width: 20
            height: 20
            radius: 10
            color: "#d7a6f0"
        }
    }

    component Dlg: QQC2.Dialog {
        id: dlg
        modal: true
        anchors.centerIn: parent
        padding: 16
        background: Rectangle { radius: 10; color: page.carte; border.color: page.violet }
        header: QQC2.Label {
            text: dlg.title
            color: "#ffffff"
            font.bold: true
            font.pixelSize: 16
            padding: 16
            bottomPadding: 0
        }
        footer: QQC2.DialogButtonBox {
            standardButtons: dlg.standardButtons
            background: Item {}
            padding: 12
            delegate: Btn {}
        }
    }

    component Zone: ColumnLayout {
        id: zn
        property int index
        property string titre
        property var st
        spacing: 4
        Layout.fillWidth: true
        Cap { text: zn.titre }
        Fld {
            text: String(zn.st.zone[zn.index])
            inputMethodHints: Qt.ImhDigitsOnly
            onTextEdited: {
                const v = parseInt(text)
                if (isNaN(v)) return
                const z = zn.st.zone.slice()
                z[zn.index] = Math.max(0, Math.min(100, v))
                zn.st.zone = z
                fm.modified()
            }
        }
    }

    component LogCard: Rectangle {
        Layout.fillWidth: true
        radius: 10
        color: page.carte
        border.color: page.bord
        implicitHeight: 300
        ColumnLayout {
            anchors.fill: parent
            anchors.margins: 12
            spacing: 8
            RowLayout {
                Layout.fillWidth: true
                QQC2.Label { text: "Log (last 100 lines)"; color: "#ffffff"; font.bold: true; Layout.fillWidth: true }
                Btn { text: "Clear"; encre: page.violetClair; implicitHeight: 30; onClicked: logModel.clear() }
            }
            Rectangle {
                Layout.fillWidth: true
                Layout.fillHeight: true
                radius: 8
                color: page.noir
                border.color: page.bord
                ListView {
                    id: lv
                    anchors.fill: parent
                    anchors.margins: 6
                    clip: true
                    model: logModel
                    boundsBehavior: Flickable.StopAtBounds
                    QQC2.ScrollBar.vertical: QQC2.ScrollBar {}
                    onCountChanged: if (page.followLog) Qt.callLater(lv.positionViewAtEnd)
                    onMovementEnded: page.followLog = lv.atYEnd
                    delegate: QQC2.Label {
                        required property string ligne
                        width: lv.width - 12
                        text: ligne
                        wrapMode: Text.Wrap
                        color: /error|not found|fail|too many|time limit/.test(ligne) ? page.rouge : page.texte
                        font.family: "monospace"
                        font.pixelSize: 12
                    }
                    QQC2.Label {
                        anchors.centerIn: parent
                        visible: logModel.count === 0
                        width: parent.width - 20
                        horizontalAlignment: Text.AlignHCenter
                        wrapMode: Text.Wrap
                        color: page.doux
                        font.pixelSize: 12
                        text: "Nothing yet. Start a flow, or let the bot run: each step of a flow is written here."
                    }
                }
            }
        }
    }

    // text box tied to one field of the data
    component Row1: ColumnLayout {
        id: r
        property string titre
        property var obj
        property string cle
        property string genre: "text"      // text, int, real
        property int lo: 0
        property int hi: 100
        property bool long: false
        property string indice: ""
        property bool nom: false           // the flow name: the list shows it too
        spacing: 4
        Layout.fillWidth: true
        Cap { text: r.titre; visible: r.titre !== "" }
        Fld {
            text: String(r.obj[r.cle])
            placeholderText: r.indice
            inputMethodHints: r.genre === "text" ? Qt.ImhNone : (r.genre === "real" ? Qt.ImhFormattedNumbersOnly : Qt.ImhDigitsOnly)
            onTextEdited: {
                if (r.genre === "text") r.obj[r.cle] = text
                else if (r.genre === "int") {
                    const v = parseInt(text.replace(/\s/g, ""))
                    if (!isNaN(v)) r.obj[r.cle] = Math.max(r.lo, Math.min(r.hi, v))
                } else {
                    const v = parseFloat(text.replace(",", "."))
                    if (!isNaN(v)) r.obj[r.cle] = Math.max(r.lo, Math.min(r.hi, v))
                }
                fm.modified()
                if (r.nom) page.refreshListe()
            }
        }
    }
    component Row2: ColumnLayout {
        id: r2
        property string titre
        property var options: []
        property string valeur
        signal chosen(string v)
        spacing: 4
        Layout.fillWidth: true
        Cap { text: r2.titre; visible: r2.titre !== "" }
        Pick { options: r2.options; valeur: r2.valeur; onChosen: v => r2.chosen(v) }
    }

    function opts(table) { return table.map(t => ({ text: t[1], value: t[0] })) }
    function flowOptions(withEmpty, vide) {
        const o = []
        if (withEmpty) o.push({ text: vide, value: "" })
        for (const f of fm.flows) if (f.id !== selectedId) o.push({ text: f.name, value: f.id })
        return o
    }
    function targetOptions(f, st) {
        const o = [{ text: "Continue with the next step", value: "next" }, { text: "Stop this flow", value: "stop" }]
        for (let i = 0; i < f.steps.length; i++)
            if (f.steps[i].id !== st.id) o.push({ text: "Go to step " + (i + 1) + ": " + f.steps[i].name, value: "step:" + f.steps[i].id })
        for (const o2 of fm.flows) if (o2.id !== f.id) o.push({ text: "Run flow: " + o2.name, value: "flow:" + o2.id })
        return o
    }
    function hasRes(t, k) { return t.resources.indexOf(k) >= 0 }
    function toggleRes(t, k, on) {
        t.resources = t.resources.filter(x => x !== k)
        if (on) t.resources.push(k)
        fm.touch()
    }

    // ------------------------------------------------------------ image of a step
    FileDialog {
        id: dialogueImage
        property var cible: null
        title: "Choose the button image"
        nameFilters: ["Images (*.png *.jpg *.jpeg *.bmp *.webp)"]
        onAccepted: page.poserImage(cible, selectedFile.toString())
    }
    function poserImage(st, url) {
        if (!st || url === "") return
        st.image = { kind: "file", ref: url }
        fm.touch()
    }
    function effacerImage(st) { st.image = { kind: "none", ref: "" }; fm.touch() }

    component ImageBox: ColumnLayout {
        id: ib
        property string titre
        property var st
        spacing: 6
        Layout.fillWidth: true
        Cap { text: ib.titre }
        RowLayout {
            Layout.fillWidth: true
            spacing: 12
            Rectangle {
                Layout.preferredWidth: 120
                Layout.preferredHeight: 90
                radius: 8
                color: page.noir
                border.color: drop.containsDrag ? page.violetClair : page.bord
                Image {
                    id: miniature
                    anchors.fill: parent
                    anchors.margins: 4
                    fillMode: Image.PreserveAspectFit
                    asynchronous: true
                    source: ib.st.image.kind === "file" ? ib.st.image.ref : ""
                }
                QQC2.Label {
                    anchors.centerIn: parent
                    width: parent.width - 12
                    horizontalAlignment: Text.AlignHCenter
                    wrapMode: Text.Wrap
                    font.pixelSize: 11
                    color: ib.st.image.kind === "none" ? page.rouge : page.doux
                    text: ib.st.image.kind === "none" ? "No image yet\n(drop one here)"
                        : ib.st.image.kind === "builtin" ? "built-in\n\u201c" + ib.st.image.ref + "\u201d"
                        : miniature.status === Image.Error ? "file missing" : ""
                }
                DropArea {
                    id: drop
                    anchors.fill: parent
                    keys: ["text/uri-list"]
                    onDropped: d => { if (d.hasUrls && d.urls.length > 0) page.poserImage(ib.st, d.urls[0].toString()) }
                }
            }
            ColumnLayout {
                Layout.fillWidth: true
                spacing: 6
                QQC2.Label {
                    Layout.fillWidth: true
                    elide: Text.ElideMiddle
                    color: ib.st.image.kind === "none" ? page.rouge : page.texte
                    text: fm.hasImage(ib.st) ? fm.imageName(ib.st) : "No image yet"
                }
                RowLayout {
                    spacing: 6
                    Btn {
                        text: ib.st.image.kind === "none" ? "Choose image\u2026" : "Change\u2026"
                        encre: page.violetClair
                        onClicked: { dialogueImage.cible = ib.st; dialogueImage.open() }
                    }
                    Btn {
                        text: "Clear"
                        visible: ib.st.image.kind !== "none"
                        encre: page.rouge
                        onClicked: page.effacerImage(ib.st)
                    }
                }
                Btn { text: "Capture from game screen (soon)"; enabled: false }
            }
        }
    }

    component Match: ColumnLayout {
        id: m
        property var st
        spacing: 2
        Layout.fillWidth: true
        Cap { id: mt; text: "How closely it must match: " + Math.round(m.st.match * 100) + " %" }
        Sld {
            from: 50; to: 100; stepSize: 1
            value: m.st.match * 100
            onMoved: { m.st.match = value / 100; mt.text = "How closely it must match: " + Math.round(value) + " %"; fm.modified() }
        }
    }
    component Level: ColumnLayout {
        id: lv
        property var st
        spacing: 2
        Layout.fillWidth: true
        Cap { id: lt; text: "Brightness level that counts as bright: " + lv.st.brightness }
        Sld {
            from: 0; to: 100; stepSize: 1
            value: lv.st.brightness
            onMoved: { lv.st.brightness = Math.round(value); lt.text = "Brightness level that counts as bright: " + Math.round(value); fm.modified() }
        }
    }

    // ------------------------------------------------------------ layout
    RowLayout {
        anchors.fill: parent
        spacing: 16

        // ---------------------------------------------------- list of flows
        ColumnLayout {
            visible: !page.etroit || page.vue === "list"
            Layout.fillHeight: true
            Layout.fillWidth: page.etroit
            Layout.preferredWidth: page.etroit ? -1 : 300
            Layout.maximumWidth: page.etroit ? -1 : 340
            spacing: 10

            RowLayout {
                Layout.fillWidth: true
                QQC2.Label {
                    text: "Automations"
                    color: "#ffffff"
                    font.pixelSize: 22
                    font.bold: true
                    Layout.fillWidth: true
                }
                Btn {
                    id: boutonNouveau
                    text: "+ New flow"
                    principal: true
                    onClicked: menuNouveau.popup(boutonNouveau, 0, boutonNouveau.height + 4)
                }
                QQC2.Menu {
                    id: menuNouveau
                    Instantiator {
                        model: fm.templates
                        delegate: QQC2.MenuItem {
                            required property var modelData
                            text: modelData.title + "  \u2014  " + modelData.hint
                            onTriggered: { const f = fm.addFromTemplate(modelData.key); if (f) page.ouvrir(f.id) }
                        }
                        onObjectAdded: (i, o) => menuNouveau.insertItem(i, o)
                        onObjectRemoved: (i, o) => menuNouveau.removeItem(o)
                    }
                }
            }
            QQC2.Label {
                Layout.fillWidth: true
                wrapMode: Text.Wrap
                color: page.doux
                font.pixelSize: 12
                text: "A flow is a list of steps the bot follows: find a button, tap it, scroll, check a resource... "
                    + "The attack loops are built in: you can change their buttons but not remove them. "
                    + "Everything is saved on this computer and loaded each time you open the app."
            }
            Flickable {
                id: flickListe
                Layout.fillWidth: true
                Layout.fillHeight: true
                clip: true
                contentWidth: width
                contentHeight: listeLoader.item ? listeLoader.item.implicitHeight : 0
                boundsBehavior: Flickable.StopAtBounds
                QQC2.ScrollBar.vertical: QQC2.ScrollBar {}
                Loader {
                    id: listeLoader
                    active: false
                    width: flickListe.width
                    sourceComponent: ColumnLayout {
                        spacing: 8
                        Repeater {
                            model: fm.flows.slice()
                            delegate: Rectangle {
                                id: c
                                required property var modelData
                                readonly property var pb: fm.problems(modelData)
                                Layout.fillWidth: true
                                implicitHeight: lc.implicitHeight + 22
                                radius: 10
                                color: modelData.id === page.selectedId && !page.etroit ? "#14001f" : page.carte
                                border.color: modelData.id === page.selectedId && !page.etroit ? page.violet : page.bord
                                MouseArea { anchors.fill: parent; onClicked: page.ouvrir(c.modelData.id) }
                                ColumnLayout {
                                    id: lc
                                    anchors.fill: parent
                                    anchors.margins: 11
                                    spacing: 6
                                    RowLayout {
                                        Layout.fillWidth: true
                                        ColumnLayout {
                                            Layout.fillWidth: true
                                            spacing: 2
                                            QQC2.Label { text: c.modelData.name; color: "#ffffff"; font.bold: true; font.pixelSize: 15; elide: Text.ElideRight; Layout.fillWidth: true }
                                            QQC2.Label {
                                                text: fm.triggerSummary(c.modelData) + "  \u00b7  " + c.modelData.steps.length + (c.modelData.steps.length === 1 ? " step" : " steps")
                                                color: page.doux
                                                font.pixelSize: 12
                                                wrapMode: Text.Wrap
                                                Layout.fillWidth: true
                                            }
                                        }
                                        Sw {
                                            checked: c.modelData.enabled
                                            onToggled: { c.modelData.enabled = checked; fm.modified() }
                                        }
                                    }
                                    RowLayout {
                                        spacing: 6
                                        visible: c.modelData.builtin || c.modelData.village !== "any" || c.pb.length > 0
                                        Chip { visible: c.modelData.builtin; text: "Built-in"; encre: page.violetClair }
                                        Chip { visible: c.modelData.village !== "any"; text: fm.label(fm.villages, c.modelData.village); encre: page.doux }
                                        Chip { visible: c.pb.length > 0; text: "\u26a0 " + c.pb.length + (c.pb.length === 1 ? " thing to fill in" : " things to fill in"); encre: page.rouge }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Btn {
                visible: page.running
                text: "\u25a0  Stop the bot (and any running flow)"
                encre: page.rouge
                Layout.fillWidth: true
                onClicked: page.stopRequested()
            }
            RowLayout {
                Layout.fillWidth: true
                spacing: 6
                Btn {
                    text: "Restore built-in flows"
                    encre: page.violetClair
                    Layout.fillWidth: true
                    onClicked: dialogueRestaurer.open()
                }
                Btn { text: "Backup / restore (soon)"; enabled: false; Layout.fillWidth: true }
            }
        }

        // ---------------------------------------------------- editor
        ColumnLayout {
            visible: !page.etroit || page.vue === "edit"
            Layout.fillHeight: true
            Layout.fillWidth: true
            spacing: 8

            RowLayout {
                Layout.fillWidth: true
                spacing: 8
                Btn { visible: page.etroit; text: "\u2190"; onClicked: page.vue = "list" }
                QQC2.Label {
                    Layout.fillWidth: true
                    text: page.current === null ? "" : (page.current.builtin ? "Built-in flow" : "Flow")
                    color: "#ffffff"
                    font.pixelSize: 20
                    font.bold: true
                }
                Btn { text: "More \u22ef"; visible: page.current !== null; onClicked: menuFlow.popup() }
                QQC2.Menu {
                    id: menuFlow
                    QQC2.MenuItem { text: "Duplicate this flow"; onTriggered: { const n = fm.duplicate(page.selectedId); if (n) page.ouvrir(n.id) } }
                    QQC2.MenuItem { text: "Move up in the list"; onTriggered: fm.move(page.selectedId, -1) }
                    QQC2.MenuItem { text: "Move down in the list"; onTriggered: fm.move(page.selectedId, 1) }
                    QQC2.MenuSeparator {}
                    QQC2.MenuItem {
                        text: page.current !== null && page.current.builtin ? "Restore the original steps" : "Delete this flow"
                        onTriggered: dialogueFlow.open()
                    }
                }
            }

            QQC2.Label {
                visible: page.current === null
                Layout.fillWidth: true
                Layout.fillHeight: true
                horizontalAlignment: Text.AlignHCenter
                verticalAlignment: Text.AlignVCenter
                color: page.doux
                text: "Choose a flow on the left, or create one with \u201c+ New flow\u201d."
            }

            Flickable {
                id: flickEditeur
                visible: page.current !== null
                Layout.fillWidth: true
                Layout.fillHeight: true
                clip: true
                contentWidth: width
                contentHeight: editeurLoader.item ? editeurLoader.item.implicitHeight + 24 : 0
                boundsBehavior: Flickable.StopAtBounds
                QQC2.ScrollBar.vertical: QQC2.ScrollBar {}
                Loader {
                    id: editeurLoader
                    active: false
                    width: flickEditeur.width - 14
                    sourceComponent: page.current === null ? null : editeurComp
                }
            }
        }
    }

    // ------------------------------------------------------------ dialogs
    Dlg {
        id: dialogueRestaurer
        title: "Restore built-in flows?"
        width: Math.min(420, page.width - 40)
        standardButtons: QQC2.Dialog.Ok | QQC2.Dialog.Cancel
        contentItem: QQC2.Label {
            wrapMode: Text.Wrap
            color: page.texte
            text: "The Home village and Builder Base attack flows go back to their original steps and buttons. Flows you made are not touched."
        }
        onAccepted: { fm.restoreAll(); page.ouvertes = ({}) }
    }
    Dlg {
        id: dialogueFlow
        readonly property bool integre: page.current !== null && page.current.builtin
        title: integre ? "Restore the original steps?" : "Delete this flow?"
        width: Math.min(420, page.width - 40)
        standardButtons: QQC2.Dialog.Ok | QQC2.Dialog.Cancel
        contentItem: QQC2.Label {
            wrapMode: Text.Wrap
            color: page.texte
            text: dialogueFlow.integre ? "This flow goes back to its original steps and buttons."
                : "\u201c" + (page.current ? page.current.name : "") + "\u201d will be removed. Flows that used it will forget it."
        }
        onAccepted: {
            if (integre) { fm.restoreBuiltin(page.selectedId); page.ouvertes = ({}) }
            else { fm.remove(page.selectedId); page.vue = "list" }
        }
    }
    Dlg {
        id: dialogueEtape
        property var flux: null
        property string sid: ""
        title: "Delete this step?"
        width: Math.min(420, page.width - 40)
        standardButtons: QQC2.Dialog.Ok | QQC2.Dialog.Cancel
        contentItem: QQC2.Label {
            wrapMode: Text.Wrap
            color: page.texte
            text: "Steps that jumped to it will go to the next step instead."
        }
        onAccepted: { if (flux) fm.removeStep(flux, sid) }
    }
    Dlg {
        id: dialogueAjout
        title: "What should this step do?"
        width: Math.min(460, page.width - 40)
        standardButtons: QQC2.Dialog.Cancel
        contentItem: ListView {
            clip: true
            implicitHeight: Math.min(contentHeight, 380)
            model: fm.actions
            spacing: 2
            delegate: QQC2.ItemDelegate {
                id: da
                required property var modelData
                width: ListView.view.width
                contentItem: ColumnLayout {
                    spacing: 0
                    QQC2.Label { text: da.modelData.title; font.bold: true; color: "#ffffff" }
                    QQC2.Label { text: da.modelData.hint; color: page.doux; font.pixelSize: 12; wrapMode: Text.Wrap; Layout.fillWidth: true }
                }
                background: Rectangle { color: da.hovered ? "#14001f" : "transparent"; radius: 6 }
                onClicked: {
                    const f = page.current
                    if (f) { const n = fm.addStep(f, da.modelData.key); const o = page.ouvertes; o[n.id] = true; page.ouvertes = o }
                    dialogueAjout.close()
                }
            }
        }
    }

    // ------------------------------------------------------------ the editor of one flow
    Component {
        id: editeurComp
        ColumnLayout {
            id: ed
            readonly property var f: page.current
            spacing: 8

            // what is still missing
            Rectangle {
                readonly property var pb: fm.problems(ed.f)
                visible: pb.length > 0
                Layout.fillWidth: true
                implicitHeight: pbt.implicitHeight + 16
                radius: 10
                color: page.noir
                border.color: page.rouge
                QQC2.Label {
                    id: pbt
                    anchors.fill: parent
                    anchors.margins: 8
                    wrapMode: Text.Wrap
                    color: page.rouge
                    text: "To fill in before this flow can run:\n\u2022 " + parent.pb.join("\n\u2022 ")
                }
            }

            Section { text: "General" }
            Card {
                Row1 { titre: "Name"; obj: ed.f; cle: "name"; nom: true; indice: "Flow name" }
                Row1 { titre: "Note (optional)"; obj: ed.f; cle: "note"; indice: "What this flow is for" }
                Cap {
                    visible: ed.f.builtin
                    color: page.violetClair
                    text: "Built-in attack flow: the steps run the original code of the bot. Replacing a button image on a step changes the button the loop looks for; the other options of those steps are not used. Switching the flow off stops the bot from attacking in this village (the automations keep running)."
                }
                Sw { text: "Enabled"; checked: ed.f.enabled; onToggled: { ed.f.enabled = checked; fm.modified(); page.refreshListe() } }
                Row2 {
                    titre: "Village"
                    options: page.opts(fm.villages)
                    valeur: ed.f.village
                    onChosen: v => { ed.f.village = v; fm.touch() }
                }
            }

            Section { text: "When to run" }
            Card {
                id: quand
                readonly property var t: ed.f.trigger
                Row2 {
                    titre: "Start this flow"
                    options: page.opts(fm.triggers)
                    valeur: quand.t.type
                    onChosen: v => { quand.t.type = v; fm.touch() }
                }
                Row2 {
                    visible: quand.t.type === "after_flow"
                    titre: "Runs after"
                    options: page.flowOptions(true, "Choose a flow\u2026")
                    valeur: quand.t.flow
                    onChosen: v => { quand.t.flow = v; fm.touch() }
                }
                Cap { visible: quand.t.type === "storage_full"; text: "Storage (any of them)" }
                Repeater {
                    model: quand.t.type === "storage_full" ? fm.resources.filter(r => r[0] !== "dark") : []
                    delegate: Sw {
                        required property var modelData
                        text: modelData[1]
                        checked: page.hasRes(ed.f.trigger, modelData[0])
                        onToggled: page.toggleRes(ed.f.trigger, modelData[0], checked)
                    }
                }
                Row1 { visible: quand.t.type === "storage_full"; titre: "Counts as full from (% of the bar)"; obj: quand.t; cle: "percent"; genre: "int"; lo: 50; hi: 100 }
                Cap { visible: quand.t.type === "storage_full"; text: "The bot looks at the gold and elixir bars at the top right of the village, between two attacks." }
                Row1 { visible: quand.t.type === "unknown_screen"; titre: "Screen not recognised for (seconds)"; obj: quand.t; cle: "seconds"; genre: "int"; lo: 1; hi: 3600 }
                Row1 { visible: quand.t.type === "interval"; titre: "Every (minutes)"; obj: quand.t; cle: "minutes"; genre: "int"; lo: 1; hi: 1440 }
                Sw {
                    visible: quand.t.type !== "manual"
                    text: "Pause the other flows while this one runs"
                    checked: ed.f.pauseOthers
                    onToggled: { ed.f.pauseOthers = checked; fm.modified() }
                }
                Row1 { visible: quand.t.type !== "manual"; titre: "Wait this long before it can start again (minutes, 0 = no wait)"; obj: ed.f; cle: "cooldown"; genre: "int"; lo: 0; hi: 1440 }
                Row1 { titre: "Stop it after (minutes, 0 = no limit)"; obj: ed.f; cle: "maxMinutes"; genre: "int"; lo: 0; hi: 1440 }
            }

            Section { text: "Repeat and finish" }
            Card {
                Row2 {
                    titre: "Repeat"
                    options: page.opts(fm.repeats)
                    valeur: ed.f.repeat.mode
                    onChosen: v => { ed.f.repeat.mode = v; fm.touch() }
                }
                Row1 { visible: ed.f.repeat.mode === "count"; titre: ed.f.builtin ? "Number of attacks" : "Number of times"; obj: ed.f.repeat; cle: "count"; genre: "int"; lo: 1; hi: 9999 }
                Row2 {
                    titre: "When it is finished"
                    options: {
                        const o = [{ text: "Go back to what the bot was doing", value: "resume" }, { text: "Stop the bot", value: "stop" }]
                        for (const x of fm.flows) if (x.id !== ed.f.id) o.push({ text: "Run flow: " + x.name, value: "flow:" + x.id })
                        return o
                    }
                    valeur: ed.f.onFinish
                    onChosen: v => { ed.f.onFinish = v; fm.touch() }
                }
                Cap {
                    visible: ed.f.builtin
                    color: page.violetClair
                    text: "For this attack flow, \u201cRepeat\u201d is how many attacks make one run (\u201cFollow the attack count of the Bot page\u201d uses the number set on the Bot tab). When the run is done, the flows set to follow it start, then the flow chosen in \u201cWhen it is finished\u201d; \u201cGo back to what the bot was doing\u201d starts another run of attacks, \u201cStop the bot\u201d ends it."
                }
            }

            Section { text: "Steps (" + ed.f.steps.length + ")" }
            Repeater {
                model: ed.f.steps.slice()
                delegate: Loader {
                    required property var modelData
                    required property int index
                    Layout.fillWidth: true
                    sourceComponent: carteEtape
                    onLoaded: { item.st = modelData; item.rang = index }
                }
            }
            Btn { text: "+ Add step"; principal: true; Layout.fillWidth: true; Layout.topMargin: 4; onClicked: dialogueAjout.open() }

            Btn {
                text: page.running ? "\u25a0  Stop the bot" : "\u25b6  Run this flow now"
                principal: true
                encre: "#ffffff"
                Layout.fillWidth: true
                Layout.topMargin: 16
                onClicked: {
                    if (page.running) { page.stopRequested(); return }
                    if (fm.problems(ed.f).length > 0) {
                        page.ajouterLigne(Qt.formatTime(new Date(), "HH:mm:ss") + " [flow] Fill in what is missing (the red box at the top of this flow) before running it.")
                        return
                    }
                    page.sauver(); page.runRequested(ed.f.id)
                }
            }
            Cap {
                text: ed.f.builtin ? "Starts the built-in attack loop of this village with the settings of the Bot tab (number of attacks, loot, duration), even if the flow is switched off. The button images above are the ones the loop looks for. The Stop button stops it at any moment."
                    : "Runs only this flow, once the bot is connected to the phone. The Stop button (here or on the Bot tab) stops it at any moment. Changes made while the bot runs apply the next time it starts."
            }
            LogCard { Layout.topMargin: 8 }
            QQC2.Label {
                Layout.fillWidth: true
                horizontalAlignment: Text.AlignHCenter
                color: page.doux
                font.pixelSize: 12
                text: "Changes are saved automatically on this computer."
            }
        }
    }

    // ------------------------------------------------------------ one step
    Component {
        id: carteEtape
        Rectangle {
            id: cs
            property var st: null
            property int rang: 0
            readonly property var f: page.current
            readonly property bool ouverte: st !== null && page.ouvertes[st.id] === true
            readonly property bool avance: st !== null && page.avancees[st.id] === true
            readonly property var ac: st === null ? fm.actions[0] : fm.action(st.action)
            readonly property bool sansImage: st !== null && ac.image && st.enabled && !fm.hasImage(st)
            readonly property bool detecte: ["tap_image", "wait_image", "if_image", "scroll_find", "check_amount", "run_flow", "builtin"].indexOf(ac.key) >= 0
            radius: 10
            color: page.carte
            border.color: page.bord
            opacity: st !== null && !st.enabled ? 0.55 : 1
            implicitHeight: corps.implicitHeight + 24

            ColumnLayout {
                id: corps
                anchors.fill: parent
                anchors.margins: 12
                spacing: 10

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 10
                    Rectangle {
                        Layout.preferredWidth: 28
                        Layout.preferredHeight: 28
                        radius: 14
                        color: page.violet
                        QQC2.Label { anchors.centerIn: parent; text: cs.rang + 1; color: "#ffffff"; font.bold: true }
                    }
                    ColumnLayout {
                        Layout.fillWidth: true
                        spacing: 0
                        QQC2.Label { text: cs.st ? cs.st.name : ""; color: "#ffffff"; font.bold: true; elide: Text.ElideRight; Layout.fillWidth: true }
                        QQC2.Label { text: cs.st ? fm.stepSummary(cs.st) : ""; color: page.doux; font.pixelSize: 12; elide: Text.ElideRight; Layout.fillWidth: true }
                    }
                    QQC2.Label { visible: cs.sansImage; text: "\u26a0"; color: page.rouge; font.bold: true }
                    QQC2.Label { text: cs.ouverte ? "\u25b4" : "\u25be"; color: page.violetClair }
                    TapHandler {
                        onTapped: { const o = page.ouvertes; if (o[cs.st.id]) delete o[cs.st.id]; else o[cs.st.id] = true; page.ouvertes = o; page.refresh() }
                    }
                }

                ColumnLayout {
                    visible: cs.ouverte
                    Layout.fillWidth: true
                    spacing: 10

                    Row1 { titre: "Step name"; obj: cs.st; cle: "name"; indice: "Step name" }
                    Row2 {
                        titre: "What to do"
                        options: fm.actions.map(a => ({ text: a.title, value: a.key }))
                        valeur: cs.st ? cs.st.action : ""
                        onChosen: v => { cs.st.action = v; fm.touch() }
                    }

                    // --- what this kind of step needs
                    ImageBox {
                        visible: cs.ac.image || (cs.ac.key === "builtin" && (cs.st.routine === "search_loot" || cs.st.routine === "watch_battle"))
                        st: cs.st
                        titre: cs.ac.key === "tap_image" ? "Button to find and tap"
                            : cs.ac.key === "wait_image" ? "Wait until this shows up"
                            : cs.ac.key === "if_image" ? "Is this on the screen?"
                            : cs.ac.key === "scroll_find" ? "Scroll until this is found"
                            : cs.ac.key === "check_amount" ? "Button or amount to look at"
                            : cs.st.routine === "search_loot" ? "Button used to skip a village (\u201cNext\u201d)" : "Button used to end the battle"
                    }
                    Match { visible: cs.ac.image; st: cs.st }
                    Row2 {
                        visible: cs.ac.key === "scroll_find"
                        titre: "Scroll direction"
                        options: page.opts(fm.directions)
                        valeur: cs.st ? cs.st.direction : ""
                        onChosen: v => { cs.st.direction = v; fm.modified() }
                    }
                    Row1 { visible: cs.ac.key === "scroll_find"; titre: "Scroll at most (times)"; obj: cs.st; cle: "maxScrolls"; genre: "int"; lo: 1; hi: 100 }
                    Sw {
                        visible: cs.ac.key === "scroll_find"
                        text: "Tap it once found"
                        checked: cs.st ? cs.st.tapFound : false
                        onToggled: { cs.st.tapFound = checked; fm.modified() }
                    }
                    Sw {
                        visible: cs.ac.key === "scroll_find"
                        text: "Continue below the row tapped before (try the next row down)"
                        checked: cs.st ? cs.st.afterLast : false
                        onToggled: { cs.st.afterLast = checked; fm.modified() }
                    }
                    Sw {
                        visible: cs.ac.key === "scroll_find"
                        text: "Only rows whose price is not red (affordable)"
                        checked: cs.st ? cs.st.affordableOnly : false
                        onToggled: { cs.st.affordableOnly = checked; fm.modified() }
                    }
                    Row2 {
                        visible: cs.ac.key === "check_amount"
                        titre: "Resource used by this button"
                        options: page.opts(fm.resources)
                        valeur: cs.st ? cs.st.resource : ""
                        onChosen: v => { cs.st.resource = v; fm.touch() }
                    }
                    Row2 {
                        visible: cs.ac.key === "check_amount"
                        titre: "How to tell it is affordable"
                        options: page.opts(fm.methods)
                        valeur: cs.st ? cs.st.method : ""
                        onChosen: v => { cs.st.method = v; fm.touch() }
                    }
                    Level { visible: cs.ac.key === "check_amount" && cs.st.method === "brightness"; st: cs.st }
                    Cap {
                        visible: cs.ac.key === "check_amount"
                        text: "The bot finds this image (the coin or drop next to a price), then reads the price text to its left: white means you have enough, red means you do not (the game\u2019s own colours). The brightness method is for other buttons that grey out."
                    }
                    Row1 { visible: ["tap_image", "wait_image", "if_image", "builtin"].indexOf(cs.ac.key) >= 0 && (cs.ac.key !== "builtin" || cs.st.routine === "watch_battle")
                           titre: cs.ac.key === "if_image" ? "Look for it for (seconds)" : cs.ac.key === "builtin" ? "Longest wait (seconds)" : "Give up after (seconds)"
                           obj: cs.st; cle: "timeout"; genre: "int"; lo: 0; hi: 600 }
                    Row1 { visible: cs.ac.key === "tap_point" || cs.ac.key === "swipe"; titre: cs.ac.key === "swipe" ? "From across (%)" : "Across (% of the screen width)"; obj: cs.st; cle: "x"; genre: "int"; lo: 0; hi: 100 }
                    Row1 { visible: cs.ac.key === "tap_point" || cs.ac.key === "swipe"; titre: cs.ac.key === "swipe" ? "From down (%)" : "Down (% of the screen height)"; obj: cs.st; cle: "y"; genre: "int"; lo: 0; hi: 100 }
                    Row1 { visible: cs.ac.key === "swipe"; titre: "To across (%)"; obj: cs.st; cle: "x2"; genre: "int"; lo: 0; hi: 100 }
                    Row1 { visible: cs.ac.key === "swipe"; titre: "To down (%)"; obj: cs.st; cle: "y2"; genre: "int"; lo: 0; hi: 100 }
                    Row1 { visible: cs.ac.key === "swipe"; titre: "Swipe time (milliseconds)"; obj: cs.st; cle: "swipeMs"; genre: "int"; lo: 50; hi: 5000 }
                    Btn { visible: cs.ac.key === "tap_point"; text: "Pick the point on the screen (soon)"; enabled: false }
                    Row1 { visible: cs.ac.key === "wait"; titre: "Seconds to wait"; obj: cs.st; cle: "seconds"; genre: "real"; lo: 0; hi: 3600 }
                    Row2 {
                        visible: cs.ac.key === "run_flow"
                        titre: "Flow to run"
                        options: page.flowOptions(true, "Choose a flow\u2026")
                        valeur: cs.st ? cs.st.flow : ""
                        onChosen: v => { cs.st.flow = v; fm.touch() }
                    }
                    Cap {
                        visible: cs.ac.key === "builtin"
                        color: page.violetClair
                        text: (cs.st ? fm.label(fm.routines, cs.st.routine) : "") + "\nThis part of the original bot keeps working as before and follows the settings of the Bot page."
                    }
                    Row2 {
                        visible: cs.ac.key === "end"
                        titre: "Finish as"
                        options: [{ text: "Success (run again if the flow repeats)", value: "success" }, { text: "Done (stop repeating)", value: "done" }, { text: "Failure", value: "fail" }]
                        valeur: cs.st ? cs.st.result : ""
                        onChosen: v => { cs.st.result = v; fm.touch() }
                    }

                    // --- advanced options of the steps that look at the screen
                    Btn {
                        visible: cs.ac.image || cs.ac.key === "scroll_find"
                        text: cs.avance ? "Advanced options \u25b4" : "Advanced options \u25be"
                        encre: page.violetClair
                        Layout.fillWidth: true
                        onClicked: { const o = page.avancees; if (o[cs.st.id]) delete o[cs.st.id]; else o[cs.st.id] = true; page.avancees = o; page.refresh() }
                    }
                    ColumnLayout {
                        visible: (cs.ac.image || cs.ac.key === "scroll_find") && cs.avance
                        Layout.fillWidth: true
                        spacing: 10
                        Cap { text: "Look only in this part of the screen (% of its width and height)" }
                        RowLayout {
                            Layout.fillWidth: true
                            spacing: 8
                            Zone { index: 0; titre: "Left"; st: cs.st }
                            Zone { index: 1; titre: "Top"; st: cs.st }
                            Zone { index: 2; titre: "Right"; st: cs.st }
                            Zone { index: 3; titre: "Bottom"; st: cs.st }
                        }
                        Row2 {
                            titre: "If it appears several times, use"
                            options: page.opts(fm.picks)
                            valeur: cs.st ? cs.st.pick : ""
                            onChosen: v => { cs.st.pick = v; fm.modified() }
                        }
                        Row1 { visible: cs.ac.key === "tap_image"; titre: "Tap this far from the image centre, across (in image widths, negative = left)"; obj: cs.st; cle: "offX"; genre: "real"; lo: -20; hi: 20 }
                        Row1 { visible: cs.ac.key === "tap_image"; titre: "Tap this far from the image centre, down (in image widths)"; obj: cs.st; cle: "offY"; genre: "real"; lo: -20; hi: 20 }
                        Row1 { visible: cs.ac.key === "scroll_find"; titre: "Scroll in the list centred at, across (% of the screen)"; obj: cs.st; cle: "areaX"; genre: "int"; lo: 0; hi: 100 }
                        Row1 { visible: cs.ac.key === "scroll_find"; titre: "Scroll in the list centred at, down (%)"; obj: cs.st; cle: "areaY"; genre: "int"; lo: 0; hi: 100 }
                        Row1 { visible: cs.ac.key === "scroll_find"; titre: "Length of each scroll (% of the screen)"; obj: cs.st; cle: "scrollPct"; genre: "int"; lo: 5; hi: 90 }
                        Row1 { visible: cs.ac.key === "check_amount"; titre: "Price text width (in image widths, left of the image)"; obj: cs.st; cle: "textSpan"; genre: "real"; lo: 1; hi: 12 }
                    }

                    // --- after the step
                    Row1 { visible: cs.ac.key !== "end"; titre: "Wait after this step (milliseconds)"; obj: cs.st; cle: "waitAfter"; genre: "int"; lo: 0; hi: 60000 }
                    Row2 {
                        visible: cs.ac.key !== "end"
                        titre: cs.ac.key === "if_image" ? "If the image is found" : cs.ac.key === "check_amount" ? "If there is enough (bright)" : cs.detecte ? "If it worked" : "Then"
                        options: cs.f ? page.targetOptions(cs.f, cs.st) : []
                        valeur: cs.st ? cs.st.ok : ""
                        onChosen: v => { cs.st.ok = v; fm.touch() }
                    }
                    Row2 {
                        visible: cs.ac.key !== "end" && cs.detecte
                        titre: cs.ac.key === "if_image" ? "If the image is not found" : cs.ac.key === "check_amount" ? "If not enough (dark)" : "If it failed"
                        options: cs.f ? page.targetOptions(cs.f, cs.st) : []
                        valeur: cs.st ? cs.st.fail : ""
                        onChosen: v => { cs.st.fail = v; fm.touch() }
                    }
                    Sw {
                        text: "Step enabled"
                        checked: cs.st ? cs.st.enabled : true
                        onToggled: { cs.st.enabled = checked; fm.touch() }
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 6
                        Btn { text: "\u25b2 Up"; Layout.fillWidth: true; onClicked: fm.moveStep(cs.f, cs.st.id, -1) }
                        Btn { text: "\u25bc Down"; Layout.fillWidth: true; onClicked: fm.moveStep(cs.f, cs.st.id, 1) }
                        Btn { text: "Copy"; Layout.fillWidth: true; onClicked: { const n = fm.duplicateStep(cs.f, cs.st.id); if (n) { const o = page.ouvertes; o[n.id] = true; page.ouvertes = o } } }
                        Btn { text: "Delete"; encre: page.rouge; Layout.fillWidth: true; onClicked: { dialogueEtape.flux = cs.f; dialogueEtape.sid = cs.st.id; dialogueEtape.open() } }
                    }
                }
            }
        }
    }
}
