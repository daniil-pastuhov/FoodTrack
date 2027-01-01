import Foundation

// HeldLink: a link that comes while a form is open.

var failures = 0
func check(_ condition: Bool, _ what: String) {
    if !condition {
        failures += 1
        print("FAIL: \(what)")
    }
}

// 1. No form open, or one with nothing typed: the link opens at once and nothing is left waiting.
do {
    var held = HeldLink<String, String>()
    check(held.open("scan") == "scan", "no unsaved changes: opens at once")
    check(held.waiting == nil && held.formClosed("item") == nil, "no unsaved changes: nothing waits")
}

// 2. Unsaved changes: the link waits, and goes on once, when the form has gone (Discard).
do {
    var held = HeldLink<String, String>()
    held.formShown("item", hasChanges: true)
    check(held.open("scan") == nil, "unsaved changes: doesn't open")
    check(held.waiting == "scan", "unsaved changes: waits")
    check(held.formClosed("item") == "scan", "the form gone: goes on")
    check(held.formClosed("item") == nil, "goes on once")
    check(held.open("home") == "home", "the form gone: the next link opens at once")
}

// 3. Keep editing drops the link, and the form still asks for the next one.
do {
    var held = HeldLink<String, String>()
    held.formShown("item", hasChanges: true)
    _ = held.open("scan")
    held.keepEditing()
    check(held.waiting == nil, "keep editing: the link is dropped")
    check(held.open("home") == nil && held.waiting == "home", "keep editing: the next link asks too")
    held.keepEditing()
    check(held.formClosed("item") == nil, "the form left later goes nowhere else")
}

// 4. Two links before an answer: the latest one.
do {
    var held = HeldLink<String, String>()
    held.formShown("item", hasChanges: true)
    _ = held.open("scan")
    _ = held.open("home")
    check(held.formClosed("item") == "home", "the latest link wins")
}

// 5. Two forms with changes, one over the other: each asks before the link goes on.
do {
    var held = HeldLink<String, String>()
    held.formShown("note", hasChanges: true)
    held.formShown("own", hasChanges: true)
    _ = held.open("scan")
    check(held.formClosed("own") == nil, "the one under it still has to ask")
    check(held.waiting == "scan", "the link waits for it")
    check(held.formClosed("note") == "scan", "both gone: goes on")
}

// 6. A form saved or emptied no longer holds links up, and another's closing doesn't matter to it.
do {
    var held = HeldLink<String, String>()
    held.formShown("own", hasChanges: true)
    check(held.formClosed("note") == nil, "another form gone: nothing waits")
    check(held.open("scan") == nil, "another form gone: still asks")
    held.keepEditing()
    held.formShown("own", hasChanges: false)
    check(held.open("home") == "home", "nothing unsaved any more: opens at once")
}

if failures > 0 {
    print("\(failures) failure(s)")
    exit(1)
}
print("HeldLink: all checks passed")
