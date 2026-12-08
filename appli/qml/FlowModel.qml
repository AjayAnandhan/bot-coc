import QtQuick

// The automation flows of the Automations page: data and rules only (no screen).
// The defaults below are a copy of templates/flows_default.json: the Android app reads that file,
// this page carries it inline. Keep the two in step when you change one.
QtObject {
    id: modele

    // ------------------------------------------------------------ constants (same as the Android app)
    readonly property var actions: [
        { key: "tap_image", title: "Find an image and tap it", hint: "Looks for a button on the screen and taps it.", image: true },
        { key: "wait_image", title: "Wait for an image", hint: "Waits until a button or screen shows up.", image: true },
        { key: "if_image", title: "If an image is on screen", hint: "Goes one way if the image is found, another way if not.", image: true },
        { key: "scroll_find", title: "Scroll until an image is found", hint: "Scrolls a list until the image appears (e.g. the wall segments).", image: true },
        { key: "check_amount", title: "Check if a resource is enough", hint: "Brighter amount = enough, darker or red = not enough.", image: true },
        { key: "tap_point", title: "Tap a position", hint: "Taps a fixed point, given as a percentage of the screen.", image: false },
        { key: "swipe", title: "Swipe", hint: "Drags from one point to another.", image: false },
        { key: "wait", title: "Wait", hint: "Pauses for a number of seconds.", image: false },
        { key: "back", title: "Press Back", hint: "Presses the Back key.", image: false },
        { key: "run_flow", title: "Run another flow", hint: "Runs a flow, then comes back here.", image: false },
        { key: "builtin", title: "Built-in routine", hint: "A part of the original bot (troop deployment, battle watching...).", image: false },
        { key: "end", title: "Finish the flow", hint: "Ends the flow here, as success or as failure.", image: false }
    ]
    readonly property var triggers: [
        ["manual", "Started by hand (Start on the Bot page)"],
        ["after_flow", "After another flow finishes"],
        ["storage_full", "When a storage is full"],
        ["unknown_screen", "When the screen is not recognised"],
        ["interval", "Every few minutes"]
    ]
    readonly property var repeats: [
        ["once", "Run once"], ["count", "Run a number of times"], ["until_fail", "Repeat until a step fails"],
        ["forever", "Repeat forever"], ["bot_attacks", "Follow the attack count of the Bot page"]
    ]
    readonly property var villages: [["any", "Any village"], ["home", "Home village"], ["builder", "Builder Base"]]
    readonly property var resources: [["gold", "Gold"], ["elixir", "Elixir"], ["dark", "Dark Elixir"]]
    readonly property var directions: [["down", "Down"], ["up", "Up"], ["left", "Left"], ["right", "Right"]]
    readonly property var methods: [["brightness", "Bright enough = affordable"], ["red_text", "Not red = affordable"]]
    readonly property var picks: [["best", "The best match"], ["top", "The top-most match"], ["bottom", "The bottom-most match"], ["left", "The left-most match"], ["right", "The right-most match"]]
    readonly property var routines: [
        ["search_loot", "Search for a village with enough loot"], ["deploy_troops", "Deploy troops, heroes and siege machine"],
        ["cast_spells", "Cast spells"], ["watch_battle", "Watch the battle and end it"]
    ]

    // ------------------------------------------------------------ state
    property var flows: []
    property var templates: []
    property var defaults: JSON.parse(defaultsText)

    signal modified()

    // ------------------------------------------------------------ small helpers
    function copy(o) { return JSON.parse(JSON.stringify(o)) }
    function clamp(v, lo, hi) { v = Math.round(Number(v)); if (isNaN(v)) v = lo; return Math.max(lo, Math.min(hi, v)) }
    function label(table, key) { for (let i = 0; i < table.length; i++) if (table[i][0] === key) return table[i][1]; return table[0][1] }
    function isKey(table, key) { for (let i = 0; i < table.length; i++) if (table[i][0] === key) return true; return false }
    function pick(key, table) { return isKey(table, key) ? key : table[0][0] }
    function action(key) { for (let i = 0; i < actions.length; i++) if (actions[i].key === key) return actions[i]; return actions[0] }
    function newId(prefix) {
        let id
        do { id = prefix + Date.now().toString(36) + Math.floor(Math.random() * 1296).toString(36) } while (flow(id) !== null)
        return id
    }
    function flow(id) { for (let i = 0; i < flows.length; i++) if (flows[i].id === id) return flows[i]; return null }
    function indexOf(id) { for (let i = 0; i < flows.length; i++) if (flows[i].id === id) return i; return -1 }
    function step(f, sid) { for (let i = 0; i < f.steps.length; i++) if (f.steps[i].id === sid) return f.steps[i]; return null }
    function stepIndex(f, sid) { for (let i = 0; i < f.steps.length; i++) if (f.steps[i].id === sid) return i; return -1 }
    function freeStepId(f) {
        const used = {}
        for (const s of f.steps) used[s.id] = true
        let n = 1
        while (used["s" + n]) n++
        return "s" + n
    }
    function num(v, def) { const n = Number(v); return (v === undefined || v === null || v === "" || isNaN(n)) ? def : n }

    // ------------------------------------------------------------ load / save
    // Takes the saved text (empty or damaged = start from the defaults). Returns true when it had to start over.
    function load(text) {
        let root = null
        let reset = false
        try { root = JSON.parse(text) } catch (e) { root = null }
        if (root === null || typeof root !== "object" || !Array.isArray(root.flows)) {
            root = { schema: 1, flows: copy(defaults.flows) }
            reset = true
        }
        templates = copy(defaults.templates)
        flows = root.flows
        seeded = Array.isArray(root.seeded) ? root.seeded.filter(x => typeof x === "string") : []
        sanitize()
        if (seed()) modified()
        return reset
    }
    property var seeded: []
    // Ready-made flows that are not built-in (the wall upgrade) are added once: a deleted one stays deleted.
    function seed() {
        let change = false
        for (const d of defaults.flows) {
            if (seeded.indexOf(d.id) >= 0) continue
            if (!flow(d.id)) flows.push(copy(d))
            seeded.push(d.id)
            change = true
        }
        if (change) sanitize()
        return change
    }
    function toJson() { return JSON.stringify({ schema: 1, seeded: seeded, flows: flows }, null, 1) }
    function toJsonCompact() { return JSON.stringify({ schema: 1, flows: flows }) }     // for the bot's command line
    function touch() { flows = flows.slice(); modified() }

    // ------------------------------------------------------------ flows
    function addFromTemplate(key) {
        for (const t of templates)
            if (t.key === key) return addFlow(copy(t.flow))
        return null
    }
    function addFlow(f) {
        f.id = newId("f")
        f.builtin = false
        flows.push(f)
        sanitize()
        touch()
        return f
    }
    function duplicate(id) {
        const f = flow(id)
        if (!f) return null
        const c = copy(f)
        c.name = f.name + " (copy)"
        const n = addFlow(c)
        moveTo(n.id, indexOf(id) + 1)
        return n
    }
    function remove(id) {
        const f = flow(id)
        if (!f || f.builtin) return false
        flows = flows.filter(x => x.id !== id)
        sanitize()
        touch()
        return true
    }
    function move(id, delta) { const i = indexOf(id); if (i >= 0) moveTo(id, i + delta) }
    function moveTo(id, to) {
        const from = indexOf(id)
        if (from < 0) return
        to = Math.max(0, Math.min(flows.length - 1, to))
        if (to === from) return
        const l = flows.slice()
        const x = l.splice(from, 1)[0]
        l.splice(to, 0, x)
        flows = l
        modified()
    }
    function defaultFlow(id) { for (const f of defaults.flows) if (f.id === id) return f; return null }
    function restoreBuiltin(id) {
        const d = defaultFlow(id), i = indexOf(id)
        if (!d || i < 0) return false
        const l = flows.slice()
        l[i] = copy(d)
        flows = l
        sanitize()
        touch()
        return true
    }
    function restoreAll() {
        for (const d of defaults.flows) {
            if (!d.builtin) continue
            if (flow(d.id)) restoreBuiltin(d.id)
            else flows.push(copy(d))
        }
        sanitize()
        touch()
    }

    // ------------------------------------------------------------ steps
    function newStep(f, act) {
        const s = { id: freeStepId(f), action: act, name: action(act).title }
        fillStep(s)
        return s
    }
    function addStep(f, act) {
        const s = newStep(f, act)
        f.steps.push(s)
        sanitize()
        touch()
        return s
    }
    function duplicateStep(f, sid) {
        const s = step(f, sid)
        if (!s) return null
        const c = copy(s)
        c.id = freeStepId(f)
        c.name = s.name + " (copy)"
        f.steps.splice(stepIndex(f, sid) + 1, 0, c)
        sanitize()
        touch()
        return c
    }
    function removeStep(f, sid) {
        f.steps = f.steps.filter(s => s.id !== sid)
        sanitize()
        touch()
    }
    function moveStep(f, sid, delta) {
        const from = stepIndex(f, sid)
        if (from < 0) return
        const to = Math.max(0, Math.min(f.steps.length - 1, from + delta))
        if (to === from) return
        const x = f.steps.splice(from, 1)[0]
        f.steps.splice(to, 0, x)
        touch()
    }

    // ------------------------------------------------------------ texts and checks
    function resourcesText(r) {
        const l = (r || []).map(k => label(resources, k).toLowerCase())
        return l.length ? l.join(" or ") : "no resource"
    }
    function triggerSummary(f) {
        const t = f.trigger
        switch (t.type) {
        case "after_flow": { const o = flow(t.flow); return o ? "After \u201c" + o.name + "\u201d" : "After another flow (not chosen)" }
        case "storage_full": return "When " + resourcesText(t.resources) + " storage is " + t.percent + "% full"

        case "unknown_screen": return "When the screen is unknown for " + t.seconds + " s"
        case "interval": return "Every " + t.minutes + " min"
        default: return "Started by hand"
        }
    }
    function hasImage(s) { return s.image && s.image.kind !== "none" && s.image.ref !== "" }
    function problems(f) {
        const p = []
        if (f.steps.length === 0) p.push("The flow has no step.")
        for (let i = 0; i < f.steps.length; i++) {
            const s = f.steps[i]
            if (!s.enabled) continue
            const nom = "Step " + (i + 1)
            if (action(s.action).image && !hasImage(s)) p.push(nom + " needs an image.")
            if (s.action === "run_flow" && !flow(s.flow)) p.push(nom + ": choose the flow to run.")
        }
        const t = f.trigger
        if (t.type === "after_flow" && !flow(t.flow)) p.push("Choose which flow this one follows.")
        if (t.type === "storage_full" && t.resources.length === 0) p.push("Choose at least one resource for the trigger.")
        return p
    }
    function imageName(s) {
        if (!hasImage(s)) return "no image"
        if (s.image.kind === "builtin") return "built-in \u201c" + s.image.ref + "\u201d"
        return String(s.image.ref).split("/").pop()
    }
    function stepSummary(s) {
        const a = action(s.action)
        let d = ""
        switch (a.key) {
        case "tap_point": d = s.x + "%, " + s.y + "%"; break
        case "swipe": d = s.x + "%," + s.y + "% \u2192 " + s.x2 + "%," + s.y2 + "%"; break
        case "wait": d = s.seconds + " s"; break
        case "run_flow": { const o = flow(s.flow); d = o ? o.name : "no flow chosen"; break }
        case "builtin": d = label(routines, s.routine); break
        case "end": d = s.result === "fail" ? "as failure" : s.result === "done" ? "done: stop repeating" : "as success"; break
        case "back": d = ""; break
        case "check_amount": d = label(resources, s.resource) + " \u00b7 " + imageName(s); break
        default: d = a.image ? imageName(s) : ""
        }
        return d === "" ? a.title : a.title + "  \u00b7  " + d
    }

    // ------------------------------------------------------------ clean-up (same rules as the Android app)
    function sanitize() {
        const out = []
        const ids = {}
        for (let f of flows) {
            if (f === null || typeof f !== "object" || Array.isArray(f)) continue
            if (typeof f.id !== "string" || f.id === "" || ids[f.id]) f.id = newId("f")
            ids[f.id] = true
            fillFlow(f)
            fillKeys(f)
            out.push(f)
        }
        for (const d of defaults.flows) {
            if (d.builtin && !ids[d.id]) { out.push(copy(d)); ids[d.id] = true }
        }
        for (const f of out) fixLinks(f, ids)
        flows = out
    }
    // Built-in flows: each step that uses a button of the attack loop remembers its original name (key),
    // so a button you replace is the one the loop looks for. Older files get the keys here.
    function fillKeys(f) {
        if (!f.builtin) return
        const d = defaultFlow(f.id)
        if (!d) return
        for (const s of f.steps) {
            if (s.key !== "") continue
            for (const x of d.steps) if (x.id === s.id && x.key) s.key = x.key
        }
    }
    function fillFlow(f) {
        if (typeof f.name !== "string" || f.name.trim() === "") f.name = "Untitled flow"
        f.note = typeof f.note === "string" ? f.note : ""
        f.builtin = f.builtin === true
        f.enabled = f.enabled !== false
        f.village = pick(f.village, villages)
        const t = (f.trigger && typeof f.trigger === "object") ? f.trigger : (f.trigger = {})
        if (t.type === "amount") t.type = "storage_full"        // older files
        t.type = pick(t.type, triggers)
        t.flow = typeof t.flow === "string" ? t.flow : ""
        const hadRes = Array.isArray(t.resources)
        const rs = []
        for (const k of (hadRes ? t.resources : [])) if ((k === "gold" || k === "elixir") && rs.indexOf(k) < 0) rs.push(k)
        if (!hadRes) { rs.push("gold"); rs.push("elixir") }
        t.resources = rs
        delete t.amount
        t.percent = clamp(num(t.percent, 98), 50, 100)
        t.minutes = clamp(num(t.minutes, 30), 1, 1440)
        t.seconds = clamp(num(t.seconds, 20), 1, 3600)
        const r = (f.repeat && typeof f.repeat === "object") ? f.repeat : (f.repeat = {})
        r.mode = pick(r.mode, repeats)
        r.count = clamp(num(r.count, 1), 1, 9999)
        f.pauseOthers = f.pauseOthers !== false
        f.onFinish = (typeof f.onFinish === "string" && f.onFinish !== "") ? f.onFinish : "resume"
        f.maxMinutes = clamp(num(f.maxMinutes, 0), 0, 1440)
        f.cooldown = clamp(num(f.cooldown, 0), 0, 1440)
        const st = []
        const ids = {}
        for (const s of (Array.isArray(f.steps) ? f.steps : [])) {
            if (s === null || typeof s !== "object" || Array.isArray(s)) continue
            if (typeof s.id !== "string" || s.id === "" || ids[s.id]) {
                let n = 1
                while (ids["s" + n]) n++
                s.id = "s" + n
            }
            ids[s.id] = true
            fillStep(s)
            st.push(s)
        }
        f.steps = st
    }
    function fillStep(s) {
        let known = false
        for (const a of actions) if (a.key === s.action) known = true
        if (!known) s.action = "tap_image"
        if (typeof s.name !== "string" || s.name.trim() === "") s.name = action(s.action).title
        s.enabled = s.enabled !== false
        const im = (s.image && typeof s.image === "object") ? s.image : {}
        let kind = (im.kind === "builtin" || im.kind === "file") ? im.kind : "none"
        const ref = typeof im.ref === "string" ? im.ref : ""
        if (ref === "") kind = "none"
        s.image = { kind: kind, ref: kind === "none" ? "" : ref }
        const sh = Math.round(num(im.srcH, 0))
        if (kind === "builtin" && sh > 0) s.image.srcH = clamp(sh, 100, 8000)
        s.match = Math.max(0.5, Math.min(1.0, num(s.match, 0.8)))
        s.timeout = clamp(num(s.timeout, 10), 0, 600)
        s.retries = clamp(num(s.retries, 2), 0, 20)
        s.waitAfter = clamp(num(s.waitAfter, 500), 0, 60000)
        s.ok = (typeof s.ok === "string" && s.ok !== "") ? s.ok : "next"
        s.fail = (typeof s.fail === "string" && s.fail !== "") ? s.fail : "stop"
        s.direction = pick(s.direction, directions)
        s.maxScrolls = clamp(num(s.maxScrolls, 12), 1, 100)
        s.tapFound = s.tapFound === true
        s.resource = pick(s.resource, resources)
        s.method = pick(s.method, methods)
        s.brightness = clamp(num(s.brightness, 55), 0, 100)
        s.x = clamp(num(s.x, 50), 0, 100)
        s.y = clamp(num(s.y, 50), 0, 100)
        s.x2 = clamp(num(s.x2, 50), 0, 100)
        s.y2 = clamp(num(s.y2, 30), 0, 100)
        s.swipeMs = clamp(num(s.swipeMs, 400), 50, 5000)
        s.seconds = Math.max(0, Math.min(3600, num(s.seconds, 1)))
        s.flow = typeof s.flow === "string" ? s.flow : ""
        s.routine = pick(s.routine, routines)
        s.result = (s.result === "fail" || s.result === "done") ? s.result : "success"
        const z = Array.isArray(s.zone) ? s.zone.slice(0, 4).map(v => clamp(num(v, 0), 0, 100)) : []
        while (z.length < 4) z.push(z.length < 2 ? 0 : 100)
        s.zone = (z[2] - z[0] < 2 || z[3] - z[1] < 2) ? [0, 0, 100, 100] : z
        s.offX = Math.max(-20, Math.min(20, num(s.offX, 0)))
        s.offY = Math.max(-20, Math.min(20, num(s.offY, 0)))
        s.areaX = clamp(num(s.areaX, 50), 0, 100)
        s.areaY = clamp(num(s.areaY, 50), 0, 100)
        s.scrollPct = clamp(num(s.scrollPct, 30), 5, 90)
        s.pick = pick(s.pick, picks)
        s.affordableOnly = s.affordableOnly === true
        s.afterLast = s.afterLast === true
        s.key = typeof s.key === "string" ? s.key : ""
        s.textSpan = Math.max(1, Math.min(12, num(s.textSpan, 5.2)))
    }
    function validLink(l, stepIds, flowIds, self, def) {
        if (l === "next" || l === "stop") return l
        if (l.startsWith("step:") && stepIds[l.substring(5)]) return l
        if (l.startsWith("flow:") && flowIds[l.substring(5)] && l.substring(5) !== self) return l
        return def
    }
    function fixLinks(f, flowIds) {
        const stepIds = {}
        for (const s of f.steps) stepIds[s.id] = true
        for (const s of f.steps) {
            s.ok = validLink(s.ok, stepIds, flowIds, f.id, "next")
            s.fail = validLink(s.fail, stepIds, flowIds, f.id, "stop")
            if (s.flow !== "" && (!flowIds[s.flow] || s.flow === f.id)) s.flow = ""
        }
        if (f.trigger.flow !== "" && (!flowIds[f.trigger.flow] || f.trigger.flow === f.id)) f.trigger.flow = ""
        if (f.onFinish !== "resume" && f.onFinish !== "stop") {
            const c = f.onFinish.startsWith("flow:") ? f.onFinish.substring(5) : ""
            if (!(flowIds[c] && c !== f.id)) f.onFinish = "resume"
        }
    }

    readonly property string defaultsText: `{"schema":1,"flows":[{"id":"home-attack","name":"Attack - Home village","note":"The built-in attack loop. Change a button image to match your game; the settings on the Bot page (loot, duration...) still apply.","builtin":true,"enabled":true,"village":"home","trigger":{"type":"manual","flow":"","resources":["gold","elixir"],"percent":98,"minutes":30,"seconds":20},"repeat":{"mode":"bot_attacks","count":1},"pauseOthers":true,"onFinish":"stop","maxMinutes":0,"cooldown":0,"steps":[{"id":"s1","name":"Open the attack menu","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"combat"},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"combat"},{"id":"s2","name":"Find a match","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"trouver_partie"},"match":0.65,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"trouver_partie"},{"id":"s3","name":"Search for a village with enough loot","action":"builtin","enabled":true,"image":{"kind":"builtin","ref":"suivant"},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"suivant","routine":"search_loot"},{"id":"s4","name":"Deploy troops, heroes and siege machine","action":"builtin","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","routine":"deploy_troops"},{"id":"s5","name":"Cast spells","action":"builtin","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","routine":"cast_spells"},{"id":"s6","name":"Watch the battle and end it","action":"builtin","enabled":true,"image":{"kind":"builtin","ref":"terminer_bataille"},"match":0.8,"timeout":120,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"terminer_bataille","routine":"watch_battle"},{"id":"s7","name":"Confirm surrender","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"confirmer"},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"next","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"confirmer"},{"id":"s8","name":"Return home","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"rentrer_village"},"match":0.8,"timeout":25,"retries":2,"waitAfter":500,"ok":"next","fail":"next","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"rentrer_village"}]},{"id":"night-attack","name":"Attack - Builder Base","note":"The built-in Builder Base attack loop (two stages, played to the end).","builtin":true,"enabled":true,"village":"builder","trigger":{"type":"manual","flow":"","resources":["gold","elixir"],"percent":98,"minutes":30,"seconds":20},"repeat":{"mode":"bot_attacks","count":1},"pauseOthers":true,"onFinish":"stop","maxMinutes":0,"cooldown":0,"steps":[{"id":"s1","name":"Open the Builder Base attack menu","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"nuit/combat"},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"nuit/combat"},{"id":"s2","name":"Find a match","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"nuit/trouver"},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"nuit/trouver"},{"id":"s3","name":"Deploy all around the enemy base","action":"builtin","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","routine":"deploy_troops"},{"id":"s4","name":"Use abilities and play the battle to the end","action":"builtin","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":300,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","routine":"watch_battle"},{"id":"s5","name":"Return home","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"nuit/rentrer"},"match":0.8,"timeout":25,"retries":2,"waitAfter":500,"ok":"next","fail":"next","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"nuit/rentrer"}]},{"id":"wall-upgrade","name":"Wall upgrade","note":"Runs by itself when a storage is full: opens the Build list, taps the first wall row, upgrades with gold or elixir (whichever price is white, not red); if neither is affordable it tries the next, cheaper wall row, scrolling the whole list, and repeats until no wall row is affordable. Images come from a screen recording; if a step does not find its button on your phone, replace its image with a screenshot crop from your own game.","builtin":false,"enabled":true,"village":"home","trigger":{"type":"storage_full","flow":"","resources":["gold","elixir"],"percent":98,"minutes":30,"seconds":20},"repeat":{"mode":"until_fail","count":1},"pauseOthers":true,"onFinish":"resume","maxMinutes":30,"cooldown":20,"steps":[{"id":"s1","name":"Is the Build list already open?","action":"if_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_list_title","srcH":592},"match":0.85,"timeout":1,"retries":2,"waitAfter":500,"ok":"step:s3","fail":"next","zone":[68,0,100,14],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s2","name":"Tap the Build button","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_build","srcH":592},"match":0.85,"timeout":8,"retries":2,"waitAfter":1200,"ok":"next","fail":"stop","zone":[55,60,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s3","name":"Wait for the list","action":"wait_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_list_title","srcH":592},"match":0.85,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[68,0,100,14],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s4","name":"Scroll to the first wall row","action":"scroll_find","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_row_label","srcH":592},"match":0.85,"timeout":10,"retries":2,"waitAfter":1300,"ok":"next","fail":"step:s11","zone":[68,8,100,92],"offX":0,"offY":0,"areaX":84,"areaY":55,"scrollPct":28,"pick":"top","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","direction":"down","maxScrolls":30,"tapFound":true},{"id":"s5","name":"Gold price white? (not red)","action":"check_amount","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_coin","srcH":592},"match":0.78,"timeout":10,"retries":2,"waitAfter":500,"ok":"step:s6","fail":"step:s7","zone":[18,62,64,94],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","resource":"gold","method":"red_text"},{"id":"s6","name":"Tap Upgrade (gold)","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_coin","srcH":592},"match":0.78,"timeout":10,"retries":2,"waitAfter":1000,"ok":"step:s9","fail":"stop","zone":[18,62,64,94],"offX":-2.5,"offY":2.4,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s7","name":"Elixir price white? (not red)","action":"check_amount","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_drop","srcH":592},"match":0.78,"timeout":10,"retries":2,"waitAfter":500,"ok":"step:s8","fail":"step:s14","zone":[18,62,64,94],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","resource":"elixir","method":"red_text"},{"id":"s8","name":"Tap Upgrade (elixir)","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_drop","srcH":592},"match":0.78,"timeout":10,"retries":2,"waitAfter":1000,"ok":"step:s9","fail":"stop","zone":[18,62,64,94],"offX":-2.5,"offY":2.4,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s9","name":"Confirm the upgrade","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_confirm","srcH":592},"match":0.85,"timeout":8,"retries":2,"waitAfter":1500,"ok":"next","fail":"stop","zone":[40,60,92,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s10","name":"Wait for the upgrade to start","action":"wait","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"step:s13","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","seconds":1.5},{"id":"s11","name":"Nothing left to upgrade: close the list","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_list_close","srcH":592},"match":0.85,"timeout":3,"retries":2,"waitAfter":500,"ok":"next","fail":"next","zone":[90,0,100,12],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s12","name":"Finish (stop repeating)","action":"end","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","result":"done"},{"id":"s13","name":"Upgrade done: run again","action":"end","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","result":"success"},{"id":"s14","name":"Not enough for this row: try the next (cheaper) wall row","action":"scroll_find","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_row_label","srcH":592},"match":0.85,"timeout":10,"retries":2,"waitAfter":1300,"ok":"step:s5","fail":"step:s11","zone":[68,8,100,92],"offX":0,"offY":0,"areaX":84,"areaY":55,"scrollPct":28,"pick":"top","affordableOnly":false,"afterLast":true,"textSpan":5.2,"key":"","direction":"down","maxScrolls":30,"tapFound":true}]}],"templates":[{"key":"blank","title":"Blank flow","hint":"One empty step, you fill in the rest.","flow":{"id":"template-blank","name":"New flow","note":"","builtin":false,"enabled":true,"village":"any","trigger":{"type":"manual","flow":"","resources":["gold","elixir"],"percent":98,"minutes":30,"seconds":20},"repeat":{"mode":"once","count":1},"pauseOthers":true,"onFinish":"resume","maxMinutes":0,"cooldown":0,"steps":[{"id":"s1","name":"Step 1","action":"tap_image","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""}]}},{"key":"wall","title":"Wall upgrade","hint":"Open the Build list, upgrade a wall with gold or elixir, repeat.","flow":{"id":"wall-upgrade","name":"Wall upgrade","note":"Runs by itself when a storage is full: opens the Build list, taps the first wall row, upgrades with gold or elixir (whichever price is white, not red); if neither is affordable it tries the next, cheaper wall row, scrolling the whole list, and repeats until no wall row is affordable. Images come from a screen recording; if a step does not find its button on your phone, replace its image with a screenshot crop from your own game.","builtin":false,"enabled":true,"village":"home","trigger":{"type":"storage_full","flow":"","resources":["gold","elixir"],"percent":98,"minutes":30,"seconds":20},"repeat":{"mode":"until_fail","count":1},"pauseOthers":true,"onFinish":"resume","maxMinutes":30,"cooldown":20,"steps":[{"id":"s1","name":"Is the Build list already open?","action":"if_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_list_title","srcH":592},"match":0.85,"timeout":1,"retries":2,"waitAfter":500,"ok":"step:s3","fail":"next","zone":[68,0,100,14],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s2","name":"Tap the Build button","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_build","srcH":592},"match":0.85,"timeout":8,"retries":2,"waitAfter":1200,"ok":"next","fail":"stop","zone":[55,60,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s3","name":"Wait for the list","action":"wait_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_list_title","srcH":592},"match":0.85,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[68,0,100,14],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s4","name":"Scroll to the first wall row","action":"scroll_find","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_row_label","srcH":592},"match":0.85,"timeout":10,"retries":2,"waitAfter":1300,"ok":"next","fail":"step:s11","zone":[68,8,100,92],"offX":0,"offY":0,"areaX":84,"areaY":55,"scrollPct":28,"pick":"top","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","direction":"down","maxScrolls":30,"tapFound":true},{"id":"s5","name":"Gold price white? (not red)","action":"check_amount","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_coin","srcH":592},"match":0.78,"timeout":10,"retries":2,"waitAfter":500,"ok":"step:s6","fail":"step:s7","zone":[18,62,64,94],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","resource":"gold","method":"red_text"},{"id":"s6","name":"Tap Upgrade (gold)","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_coin","srcH":592},"match":0.78,"timeout":10,"retries":2,"waitAfter":1000,"ok":"step:s9","fail":"stop","zone":[18,62,64,94],"offX":-2.5,"offY":2.4,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s7","name":"Elixir price white? (not red)","action":"check_amount","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_drop","srcH":592},"match":0.78,"timeout":10,"retries":2,"waitAfter":500,"ok":"step:s8","fail":"step:s14","zone":[18,62,64,94],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","resource":"elixir","method":"red_text"},{"id":"s8","name":"Tap Upgrade (elixir)","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_drop","srcH":592},"match":0.78,"timeout":10,"retries":2,"waitAfter":1000,"ok":"step:s9","fail":"stop","zone":[18,62,64,94],"offX":-2.5,"offY":2.4,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s9","name":"Confirm the upgrade","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_confirm","srcH":592},"match":0.85,"timeout":8,"retries":2,"waitAfter":1500,"ok":"next","fail":"stop","zone":[40,60,92,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s10","name":"Wait for the upgrade to start","action":"wait","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"step:s13","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","seconds":1.5},{"id":"s11","name":"Nothing left to upgrade: close the list","action":"tap_image","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_list_close","srcH":592},"match":0.85,"timeout":3,"retries":2,"waitAfter":500,"ok":"next","fail":"next","zone":[90,0,100,12],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s12","name":"Finish (stop repeating)","action":"end","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","result":"done"},{"id":"s13","name":"Upgrade done: run again","action":"end","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":"","result":"success"},{"id":"s14","name":"Not enough for this row: try the next (cheaper) wall row","action":"scroll_find","enabled":true,"image":{"kind":"builtin","ref":"flows/wall_row_label","srcH":592},"match":0.85,"timeout":10,"retries":2,"waitAfter":1300,"ok":"step:s5","fail":"step:s11","zone":[68,8,100,92],"offX":0,"offY":0,"areaX":84,"areaY":55,"scrollPct":28,"pick":"top","affordableOnly":false,"afterLast":true,"textSpan":5.2,"key":"","direction":"down","maxScrolls":30,"tapFound":true}]}},{"key":"unknown","title":"Unknown screen handler","hint":"Look for specific buttons when the screen is not recognised.","flow":{"id":"template-unknown","name":"Unknown screen handler","note":"When the bot no longer recognises the screen, look for these buttons in order. Replace the images with the buttons of your screens.","builtin":false,"enabled":true,"village":"any","trigger":{"type":"unknown_screen","flow":"","resources":["gold","elixir"],"percent":98,"minutes":30,"seconds":20},"repeat":{"mode":"once","count":1},"pauseOthers":true,"onFinish":"resume","maxMinutes":5,"cooldown":0,"steps":[{"id":"s1","name":"Tap the button of the first screen","action":"tap_image","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"next","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s2","name":"Wait for the next screen","action":"wait_image","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"next","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s3","name":"Tap the button of the next screen","action":"tap_image","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"next","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""},{"id":"s4","name":"Press Back as a last resort","action":"back","enabled":true,"image":{"kind":"none","ref":""},"match":0.8,"timeout":10,"retries":2,"waitAfter":500,"ok":"next","fail":"stop","zone":[0,0,100,100],"offX":0,"offY":0,"areaX":50,"areaY":50,"scrollPct":30,"pick":"best","affordableOnly":false,"afterLast":false,"textSpan":5.2,"key":""}]}}]}`
}
