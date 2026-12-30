package dev.jetplugins.blood

internal val examples =
    linkedMapOf(
            "Borrow a longer string" to
                """
fn longer(x: str, y: str) -> view str {
    if x.len() > y.len() { x } else { y }
}

test "keep the source alive" {
    let name = "Andromeda"
    let best = longer(name, "Sun")
    assert best.len() == 9
}""",
            "Constrain an integer" to
                """
type Month = u8 where self >= 1 && self <= 12

fn is_january(m: Month) -> bool { m == 1 }

test "first month" { assert is_january(1) }""",
            "Match an enum payload" to
                """
enum Event { Idle, Progress(u64) }

fn completed(e: Event) -> u64 {
    match e {
        .Idle => 0,
        .Progress(n) => n,
    }
}

test "progress" { assert completed(.Progress(42)) == 42 }""",
            "Provide a fixed clock" to
                """
fn now() -> u64 needs { std.sys.Clock } { std.sys.Clock.now() }

test "predictable clock" {
    provide { std.sys.Clock.Fixed } { assert now() == 0 }
}""",
            "Run two tasks" to
                """
fn square(n: u64) -> u64 { n * n }

test "collect both results" {
    provide { std.tasks.PoolTasks } {
        let (a, b) = all { square(3), square(4) }
        assert a + b == 25
    }
}""",
            "Check a property" to
                """
test "bounded choice" (seed: u64, mut t: std.Tape) {
    let n = t.pick(100)
    assert n < 100
}""",
        )
        .mapValues { "namespace scratch\n\n" + it.value.trim() + "\n" }
