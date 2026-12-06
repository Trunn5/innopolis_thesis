// Thesis progress talk — slides with diagrams
// Build: typst compile talk/slides.typ talk/build/slides.pdf

#import "@preview/polylux:0.4.0": *
#import "@preview/cetz:0.3.4": canvas, draw

#set page(
  paper: "presentation-16-9",
  footer: context {
    let n = counter(page).get().first()
    if n > 1 {
      align(right)[#text(size: 13pt, fill: rgb("#6b6b6b"))[#n]]
    }
  },
)
#set text(size: 21pt, font: "Helvetica Neue")
#set par(justify: false, leading: 0.65em)

#let accent = rgb("#1f4e79")
#let muted = rgb("#6b6b6b")
#let soft = rgb("#eef3f8")
#let ink = rgb("#1a1a1a")
#let warn = rgb("#b03a2e")
#let warn-soft = rgb("#fdecea")
#let ok = rgb("#2e7d32")
#let ok-soft = rgb("#e8f5e9")
#let amber = rgb("#f0b429")
#let grey-bar = rgb("#d9d9d9")

#show heading.where(level: 2): it => block(
  below: 0.7em,
  text(size: 31pt, weight: "semibold", fill: accent, it.body),
)

#let small(body) = text(size: 16pt, fill: muted, body)

// cetz helpers (flow diagrams only)

#let node(pos, body, name: none, fill: soft, stroke: accent, size: 12pt) = draw.content(
  pos,
  text(size: size, body),
  frame: "rect",
  padding: 5pt,
  fill: fill,
  stroke: stroke + 1pt,
  name: name,
)

#let edge(a, b, color: accent, dash: none, thickness: 1pt) = draw.line(
  a,
  b,
  mark: (end: ">"),
  stroke: (paint: color, thickness: thickness, dash: dash),
)

#let note(pos, body, size: 10pt, color: muted) = draw.content(
  pos,
  text(size: size, fill: color, body),
)

#let frame-box(pos, size, name: none) = draw.rect(
  pos,
  size,
  fill: none,
  stroke: (paint: muted, thickness: 0.9pt, dash: "dashed"),
  name: name,
)

// native helpers (chips, bars, grids)

#let chip(body, fill: soft, stroke: accent, size: 15pt) = box(
  stroke: stroke + 0.8pt,
  fill: fill,
  inset: (x: 7pt, y: 4pt),
  radius: 2pt,
  text(size: size, body),
)

#let bar-label(text-body) = text(size: 10pt, fill: muted, text-body)

#let bar(height, color, label) = align(bottom + center, stack(
  spacing: 3pt,
  bar-label(label),
  rect(width: 30pt, height: height, fill: color),
))

// ---------------------------------------------------------------- 1 title

#slide[
  #set align(horizon)
  #text(size: 31pt, weight: "bold")[
    Comparative Analysis of Concurrency Models for JVM-based Backend Services
  ]
  #v(1em)
  Dmitrii Prosvirkin, Innopolis University \
  #small[Supervisor: Eugene Zouev]
  #v(0.6em)
  #small[Thesis progress talk · November 2026]
]

// ---------------------------------------------------------------- 2 problem

#slide[
  == The problem

  #canvas({
    node((0, 2), [request], name: "r", size: 13pt)
    node((9, 4.6), [thread pool], name: "pool", fill: warn-soft, stroke: warn, size: 13pt)
    node((9, 2), [dependency cap], name: "cap", size: 13pt)
    node((9, -0.6), [memory, CPU], name: "mem", size: 13pt)
    edge("r.east", "pool.west", color: warn, thickness: 1.8pt)
    edge("r.east", "cap.west")
    edge("r.east", "mem.west")
    note((13.6, 5.4), [runs out first?], size: 12pt, color: warn)
  })

  #v(0.5em)
  The same request meets several limits. The concurrency model decides
  *which one breaks first* — and where the bound must be placed.
]

// ---------------------------------------------------------------- 3 gap

#slide[
  == Why this is hard to compare today

  #canvas({
    edge((0, 0), (12, 0))
    edge((0, 0), (0, 5.6))
    note((4.8, -0.9), [abstraction: blocking → fibers], size: 11pt)
    note((0.1, 5.8), [substrate: platform → virtual], size: 11pt)
    node((2.4, 1.6), [platform, blocking], size: 12pt)
    node((8.8, 1.6), [platform, fibers], size: 12pt)
    node((2.4, 4.2), [virtual, blocking], size: 12pt)
    node((8.8, 4.2), [virtual, fibers], size: 12pt)
  })

  #v(0.2em)
  Benchmarks usually compare points from *different cells* — substrate and
  abstraction are confounded.
]

// ---------------------------------------------------------------- 4 RQ

#slide[
  == Research question

  #block(stroke: accent + 0.8pt, fill: soft, inset: 8pt, radius: 2pt, width: 100%)[
    #text(size: 18pt)[
      *RQ0.* How does the choice of concurrency model change the limits of a
      JVM backend, and where in the architecture must the bound go?
    ]
  ]

  #v(1em)
  #grid(
    columns: (1fr,) * 5,
    column-gutter: 8pt,
    for t in (
      [*RQ1* saturation],
      [*RQ2* CPU overhead],
      [*RQ3* tail latency],
      [*RQ4* cancellation],
      [*RQ5* prediction],
    ) {
      box(stroke: accent + 0.8pt, inset: 7pt, radius: 2pt, align(center, text(size: 14pt, t)))
    },
  )
]

// ---------------------------------------------------------------- 5 models

#slide[
  == Five models, one workload

  #table(
    columns: (auto, 1fr, auto),
    inset: 8pt,
    stroke: (bottom: 0.5pt + muted),
    [*Model*], [*Scheduling*], [*Wait*],
    [platform threads], [fixed pool of OS threads], [blocking],
    [virtual threads], [one virtual thread per request], [blocking],
    [scala `Future`], [`ExecutionContext` over a pool], [blocking],
    [ZIO fibers], [fibers on a fixed pool], [blocking],
    [kotlin coroutines], [dispatcher over a pool], [blocking],
  )

  #v(0.6em)
  Same request logic everywhere; only scheduling and waiting differ.
]

// ---------------------------------------------------------------- 6 request

#slide[
  == One request, identical for all models

  #canvas({
    node((0, 0), [CPU loop], name: "cpu", size: 13pt)
    node((7, 1.9), [call 1], name: "c1", size: 12pt)
    node((7, 0), [call 2], name: "c2", size: 12pt)
    node((7, -1.9), [call k], name: "ck", size: 12pt)
    node((13, 0), [response], name: "resp", size: 13pt)
    edge("cpu.east", "c1.west")
    edge("cpu.east", "c2.west")
    edge("cpu.east", "ck.west")
    edge("c1.east", "resp.west")
    edge("c2.east", "resp.west")
    edge("ck.east", "resp.west")
    edge((-1.5, 4.2), (14.5, 4.2), color: warn, dash: "dashed")
    note((5.4, 4.8), [timeout → cancel], size: 12pt, color: warn)
  })

  #v(0.2em)
  Same CPU loop and the same stub for every model. Fan-out is really
  parallel: 4 calls of 20 ms take ≈ 20 ms, not 80 ms.
]

// ---------------------------------------------------------------- 7 properties

#slide[
  == What we compare: the property list

  #{
    let rows = (
      [*Resources and limits* — first bottleneck, OS threads, overhead],
      [*Behaviour under load* — throughput, p95/p99, overload],
      [*Cancellation* — is the dependency slot released?],
      [*Waiting* — blocking vs non-blocking],
      [*Engineering* — errors, where limits are configured, effort],
    )
    table(
      columns: (1fr, auto),
      stroke: none,
      inset: (y: 6pt, x: 4pt),
      ..for (i, t) in rows.enumerate() {
        let measured = i < 3
        (
          align(left, chip(t, fill: if measured { soft } else { rgb("#f5f5f5") }, stroke: if measured { accent } else { muted }, size: 15pt)),
          align(right + horizon, text(size: 13pt, fill: if measured { ok } else { muted }, if measured { [measured] } else { [discussed] })),
        )
      }.flatten(),
    )
  }
]

// ---------------------------------------------------------------- 8 design

#slide[
  == Benchmark architecture

  #canvas({
    node((6, 9), [runner · CLI], name: "run", size: 12pt)
    frame-box((0, 0), (10, 6.5), name: "h")
    note((0.3, 6.0), [harness], size: 10pt)
    node((0.9, 4.2), [stub · delay D, cap N], name: "stub", size: 11pt)
    node((0.9, 2.1), [warm-up · window · metrics], name: "met", size: 11pt)
    frame-box((12.5, 0), (7, 6.5), name: "m")
    note((12.8, 6.0), [model], size: 10pt)
    node((13.4, 4.2), [worker loops], name: "wl", size: 11pt)
    node((13.4, 2.1), [fan-out, cancel], name: "fo", size: 11pt)
    edge("run.south", "h.north")
    edge("run.south", "m.north")
    edge("m.west", "h.east")
    note((1.8, -0.9), [owns the conditions], size: 11pt)
    note((12.6, -0.9), [owns the mechanics], size: 11pt)
  })
]

// ---------------------------------------------------------------- 9 stub

#slide[
  == Stub external service

  #grid(
    columns: (auto, auto, auto),
    column-gutter: 16pt,
    align: horizon,
    grid(
      columns: (auto,) * 3,
      column-gutter: 5pt,
      for _ in range(3) { box(stroke: muted, inset: 5pt, text(size: 12pt, fill: muted)[queue]) },
    ),
    text(size: 26pt, fill: accent)[→],
    box(stroke: accent + 1pt, inset: 10pt, radius: 2pt, [
      #text(size: 12pt, fill: muted)[stub]
      #v(4pt)
      #grid(
        columns: (auto,) * 4,
        column-gutter: 6pt,
        for _ in range(4) { rect(width: 16pt, height: 16pt, fill: accent) },
      )
    ]),
  )

  #v(1em)
  #small[4 of N slots busy · fixed delay D · fair queue]
]

// ---------------------------------------------------------------- 10 metrics

#slide[
  == Metrics

  #block(width: 100%)[
    #stack(
      dir: ltr,
      spacing: 0pt,
      rect(width: 12%, height: 14pt, fill: grey-bar),
      rect(width: 18%, height: 14pt, fill: accent),
      rect(width: 18%, height: 14pt, fill: amber),
      rect(width: 32%, height: 14pt, fill: ok),
    )
    #v(3pt)
    #line(length: 100%, stroke: 0.8pt + muted)
    #v(3pt)
    #grid(
      columns: (1fr,),
      align(left, text(size: 10pt, fill: muted)[submitted → completed · latency of one request]),
    )
  ]

  #v(0.4em)
  #grid(
    columns: (1fr,) * 4,
    column-gutter: 10pt,
    [#box(width: 12pt, height: 12pt, fill: grey-bar) #text(size: 12pt)[queue — not counted]],
    [#box(width: 12pt, height: 12pt, fill: accent) #text(size: 12pt)[CPU]],
    [#box(width: 12pt, height: 12pt, fill: amber) #text(size: 12pt)[slot wait]],
    [#box(width: 12pt, height: 12pt, fill: ok) #text(size: 12pt)[delay D]],
  )

  #v(0.6em)
  From these intervals: throughput, p50, p95, p99, OS threads,
  occupied slots, `timed_out`.
]

// ---------------------------------------------------------------- 11 status

#slide[
  == Current status: v0 prototype

  #canvas({
    node((0, 3.5), [benchmark/], name: "root", size: 12pt)
    node((7, 6), [Main · CLI], name: "main", size: 11pt)
    node((7, 3.5), [ConcurrencyModel], name: "cm", size: 11pt)
    node((7, 1), [Workload], name: "wl", size: 11pt)
    node((14, 2.5), [BlockingExecutorModel], name: "em", size: 11pt)
    node((14, 0.2), [platform · virtual], name: "models", size: 11pt)
    edge("root.east", "main.west")
    edge("root.east", "cm.west")
    edge("root.east", "wl.west")
    edge("cm.east", "em.west")
    edge("em.east", "models.west")
  })

  #v(0.4em)
  Java 21, Gradle, about 150 lines of code.
]

// ---------------------------------------------------------------- 12 smoke

#slide[
  == First smoke run (preliminary)

  #grid(
    columns: (1fr, 1fr),
    column-gutter: 30pt,
    [
      #text(size: 11pt, fill: muted)[throughput, req/s]
      #v(2pt)
      #block(height: 3.8cm, grid(
        columns: (1fr, 1fr),
        align(bottom + center)[#stack(spacing: 3pt, bar-label[342], align(center)[#rect(width: 30pt, height: 0.9cm, fill: accent)])],
        align(bottom + center)[#stack(spacing: 6pt, bar-label[1 380], align(center)[#rect(width: 30pt, height: 2.5cm, fill: accent)])],
      ))
      #v(2pt)
      #line(length: 100%, stroke: 0.8pt + muted)
      #grid(columns: (1fr, 1fr), align(center, text(size: 10pt, fill: muted)[platform]), align(center, text(size: 10pt, fill: muted)[virtual]))
    ],
    [
      #text(size: 11pt, fill: muted)[p99, ms]
      #v(2pt)
      #block(height: 3.8cm, grid(
        columns: (1fr, 1fr),
        align(bottom + center)[#stack(spacing: 3pt, bar-label[25], align(center)[#rect(width: 30pt, height: 1.4cm, fill: amber)])],
        align(bottom + center)[#stack(spacing: 6pt, bar-label[50], align(center)[#rect(width: 30pt, height: 2.4cm, fill: amber)])],
      ))
      #v(2pt)
      #line(length: 100%, stroke: 0.8pt + muted)
      #grid(columns: (1fr, 1fr), align(center, text(size: 10pt, fill: muted)[platform]), align(center, text(size: 10pt, fill: muted)[virtual]))
    ],
  )

  #v(0.4em)
  #small[64 workers · delay 20 ms · cap 32 · 1 s · *not a conclusion*:
    no warm-up, and queueing time is not counted, so p99 is understated.]
]

// ---------------------------------------------------------------- 13 gaps

#slide[
  == Not implemented yet

  #grid(
    columns: (1fr, 1fr),
    column-gutter: 30pt,
    align(left + top)[
      #text(size: 14pt, fill: ok, weight: "semibold")[works]
      #v(6pt)
      #stack(
        spacing: 10pt,
        ..([two models], [latency and throughput], [CLI contract]).map(t => align(left, chip(t, fill: ok-soft, stroke: ok, size: 14pt))),
      )
    ],
    align(left + top)[
      #text(size: 14pt, fill: warn, weight: "semibold")[missing]
      #v(6pt)
      #stack(
        spacing: 10pt,
        ..(
          [fan-out — one call, not k],
          [timeout and cancellation],
          [slot counters],
          [scenarios and CSV],
          [`Future`, ZIO, coroutines],
        ).map(t => align(left, chip(t, fill: warn-soft, stroke: warn, size: 14pt))),
      )
    ],
  )
]

// ---------------------------------------------------------------- 14 roadmap

#slide[
  == Plans for the rest of the year

  #canvas({
    edge((-0.5, 0), (24.5, 0))
    for (i, m) in ([Nov], [Dec], [Jan], [Feb], [Mar–Apr], [May]).enumerate() {
      let x = i * 4.6
      draw.line((x, -0.2), (x, 0.2), stroke: (paint: ink, thickness: 1pt))
      note((x - 0.5, -1.1), m, size: 10pt, color: ink)
    }
    for (i, t) in (
      [meter, stub, CSV],
      [fan-out, cancel],
      [Future, ZIO],
      [Kotlin, matrix],
      [RQ5, repeats],
      [repro package],
    ).enumerate() {
      let x = i * 4.6
      node((x, 1.5), t, size: 10pt)
      draw.line((x, 0.2), (x, 0.7), stroke: (paint: muted, thickness: 0.7pt, dash: "dashed"))
    }
  })
]

// ---------------------------------------------------------------- 15 outcome

#slide[
  == Expected outcome

  #text(size: 15pt)[
    #table(
      columns: (auto,) + (1fr,) * 4,
      inset: 5pt,
      stroke: 0.5pt + rgb("#c9c9c9"),
      align: center + horizon,
      [], [throughput], [tail latency], [cancellation], [overhead],
      [platform], table.cell(fill: accent)[], table.cell(fill: accent)[],
      table.cell(fill: grey-bar)[], table.cell(fill: rgb("#f5f5f5"))[],
      [virtual], table.cell(fill: accent)[], table.cell(fill: accent)[],
      table.cell(fill: grey-bar)[], table.cell(fill: rgb("#f5f5f5"))[],
      [future], table.cell(fill: accent)[], table.cell(fill: accent)[],
      table.cell(fill: grey-bar)[], table.cell(fill: rgb("#f5f5f5"))[],
      [ZIO], table.cell(fill: accent)[], table.cell(fill: accent)[],
      table.cell(fill: grey-bar)[], table.cell(fill: rgb("#f5f5f5"))[],
      [coroutines], table.cell(fill: accent)[], table.cell(fill: accent)[],
      table.cell(fill: grey-bar)[], table.cell(fill: rgb("#f5f5f5"))[],
    )
  ]

  #v(0.4em)
  #text(size: 11pt)[
    #box(width: 11pt, height: 11pt, fill: accent) measured #h(1.2em)
    #box(width: 11pt, height: 11pt, fill: grey-bar) literature #h(1.2em)
    #box(width: 11pt, height: 11pt, fill: rgb("#f5f5f5"), stroke: 0.4pt + rgb("#c9c9c9")) out of scope
  ]

  #v(0.3em)
  #text(size: 15pt, fill: muted)[Plus a reproducible benchmark behind Chapters 3–5.]
]

// ---------------------------------------------------------------- 16 threats

#slide[
  == Threats to validity

  #canvas({
    node((0, 3), [worker], name: "w", size: 12pt)
    node((7.5, 3), [stub · D, N], name: "s", size: 12pt)
    edge("w.east", "s.west")
    edge("s.south", (7.5, 0), dash: "dashed")
    edge((7.5, 0), (0, 0), dash: "dashed")
    edge((0, 0), "w.south", dash: "dashed")
    note((2.5, -0.8), [next request only after completion], size: 10pt)
  })

  #v(0.3em)
  - Closed-loop load: no open-loop arrival process (coordinated omission).
  - In-process stub, not a real network call.
  - One JVM, fixed hardware; JIT and GC noise.
]

// ---------------------------------------------------------------- 17 thanks

#slide[
  #set align(horizon)
  #text(size: 36pt, weight: "bold", fill: accent)[Thank you]

  #v(0.8em)
  Questions and discussion

  #v(1em)
  #small[Code: `benchmark/` · design: `benchmark/docs/DESIGN.md` ·
    plan: `benchmark/docs/TASKS.md`]
]
