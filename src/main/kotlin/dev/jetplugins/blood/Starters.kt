package dev.jetplugins.blood

internal fun starter(kind: ProjectKind, name: String): Map<String, String> {
    val main = kind != ProjectKind.VERIFY
    val deps =
        when (kind) {
            ProjectKind.UI ->
                """deps: [Dep { name: "ui", source: .Blood, allow_ffi: true, allow_callbacks: ["blood_ui_live_relayout_cb"] }]"""
            ProjectKind.HTTP ->
                """deps: [Dep { name: "http", source: .Blood, caps: [.Clock, .Fs, .Net, .Process, .Random, .Scheduler] }]
    grants: [
        Grant { via: ["http", "schedule"], source: .Blood, caps: [.Clock] }
        Grant { via: ["http", "tls"], source: .Blood, caps: [.Fs] }
        Grant { via: ["http", "tls.io"], source: .Blood, caps: [.Fs, .Net] }
    ]"""
            else -> ""
        }
    val manifest =
        "Package {\n    name: \"$name\"\n" +
            (if (main) "    entry: \"$name.main\"\n" else "") +
            (if (deps.isEmpty()) "" else "    $deps\n") +
            "}\n"
    val body =
        when (kind) {
            ProjectKind.CLI ->
                """
pub fn main() needs { std.sys.Env, std.sys.Stdio } fails { std.sys.IoError } {
    let args = std.os.args()
    for arg in args {
        std.sys.Stdio.write_out("${'$'}arg\n")?
    }
}

test "accepts an empty list" {
    let args: Vec<str> = []
    assert args.len() == 0
}
"""
            ProjectKind.VERIFY ->
                """
fn clamp(n: u64) -> u64 {
    if n > 100 { 100 } else { n }
}

test "clamping is idempotent" (seed: u64, mut t: std.Tape) {
    let x = t.pick(1000)
    assert clamp(clamp(x)) == clamp(x)
}
"""
            ProjectKind.UI ->
                """
@derive(Copy) enum Msg { Next }
@derive(Copy) struct Model { count: u64 = 0 }

fn draw(s: Model, mut v: ui.View<Msg>) {
    v.col("panel", ui.Box { gap: 12.0 }) { mut v =>
        v.label("Items: ${'$'}{s.count}")
        v.button("next", "Add item", .Next)
    }
}

fn on(mut s: Model, move msg: Msg, move cmds: ui.Cmds<Msg>) -> ui.Cmds<Msg> {
    match msg { .Next => s.count += 1 }
    move cmds
}

pub fn main() -> u8 {
    provide { ui.WindowHost } { ui.run("Items", 420.0, 300.0, Model {}, draw, on) }
}
"""
            ProjectKind.HTTP ->
                """
@derive(http.Api)
service Status {
    @http.get(path: "/status")
    fn health() -> str
}

layer Status.Local: Status {
    fn health() -> str { "ready" }
}

pub fn main() fails { std.sys.IoError, http.RouteConflict } {
    provide { std.sys.Host, Status.Local, Status.Http.App } {
        http.serve(8080)?
    }
}
"""
            else -> error("Unknown starter")
        }
    return mapOf("package.blood" to manifest, kind.entry to "namespace $name\n$body")
}
