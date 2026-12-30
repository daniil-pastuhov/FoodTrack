import Foundation

// HeldLink: a link that comes while the add/edit form is open.

var failures = 0
func check(_ condition: Bool, _ what: String) {
    if !condition {
        failures += 1
        print("FAIL: \(what)")
    }
}

// 1. No form open, or one with nothing typed: the link opens at once and nothing is left waiting.
do {
    var held = HeldLink<String>()
    check(held.open("scan") == "scan", "no unsaved changes: opens at once")
    check(held.waiting == nil && held.formClosed() == nil, "no unsaved changes: nothing waits")
}

// 2. Unsaved changes: the link waits, and goes on once, when the form has gone (Discard).
do {
    var held = HeldLink<String>()
    held.formHasChanges = true
    check(held.open("scan") == nil, "unsaved changes: doesn't open")
    check(held.waiting == "scan", "unsaved changes: waits")
    check(held.formClosed() == "scan", "the form gone: goes on")
    check(held.formClosed() == nil, "goes on once")
    check(held.open("home") == "home", "the form gone: the next link opens at once")
}

// 3. Keep editing drops the link, and the form still asks for the next one.
do {
    var held = HeldLink<String>()
    held.formHasChanges = true
    _ = held.open("scan")
    held.keepEditing()
    check(held.waiting == nil, "keep editing: the link is dropped")
    check(held.open("home") == nil && held.waiting == "home", "keep editing: the next link asks too")
    held.keepEditing()
    check(held.formClosed() == nil, "the form left later goes nowhere else")
}

// 4. Two links before an answer: the latest one.
do {
    var held = HeldLink<String>()
    held.formHasChanges = true
    _ = held.open("scan")
    _ = held.open("home")
    check(held.formClosed() == "home", "the latest link wins")
}

if failures > 0 {
    print("\(failures) failure(s)")
    exit(1)
}
print("HeldLink: all checks passed")
